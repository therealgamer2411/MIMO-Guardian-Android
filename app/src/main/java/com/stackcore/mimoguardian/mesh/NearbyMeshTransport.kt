package com.stackcore.mimoguardian.mesh

import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.content.Context
import com.stackcore.mimoguardian.platform.GuardianPermissionPolicy
import com.google.android.gms.nearby.Nearby
import com.google.android.gms.nearby.connection.ConnectionInfo
import com.google.android.gms.nearby.connection.ConnectionLifecycleCallback
import com.google.android.gms.nearby.connection.ConnectionResolution
import com.google.android.gms.nearby.connection.ConnectionsClient
import com.google.android.gms.nearby.connection.DiscoveredEndpointInfo
import com.google.android.gms.nearby.connection.EndpointDiscoveryCallback
import com.google.android.gms.nearby.connection.Payload
import com.google.android.gms.nearby.connection.PayloadCallback
import com.google.android.gms.nearby.connection.PayloadTransferUpdate
import com.google.android.gms.nearby.connection.Strategy

/**
 * Offline peer link adapter. It only provides nearby byte transport; it is NOT itself a
 * multi-hop mesh router. The application layer must authenticate envelopes, persist them,
 * deduplicate incidents and decide what to forward.
 *
 * Start only after the user enables relay and all required Android runtime permissions
 * have been granted. Google Play services must be present on the device.
 */
class NearbyMeshTransport(
    context: Context,
    private val endpointName: String,
    private val listener: Listener
) {
    interface Listener {
        fun onPeerConnected(endpointId: String)
        fun onPeerDisconnected(endpointId: String)
        fun onBytesReceived(endpointId: String, bytes: ByteArray)
        fun onTransportError(message: String)
    }

    private val appContext = context.applicationContext
    private val client: ConnectionsClient = Nearby.getConnectionsClient(appContext)
    private val connectedEndpoints = linkedSetOf<String>()
    private val pendingEndpoints = linkedSetOf<String>()
    @Volatile private var started = false
    @Volatile private var starting = false
    @Volatile private var startGeneration = 0
    private val strategy = Strategy.P2P_CLUSTER
    private val serviceId = context.applicationContext.packageName + ".guardian.mesh.v1"

    private val payloadCallback = object : PayloadCallback() {
        override fun onPayloadReceived(endpointId: String, payload: Payload) {
            if (payload.type != Payload.Type.BYTES) return
            val bytes = payload.asBytes() ?: return
            listener.onBytesReceived(endpointId, bytes.copyOf())
        }

        override fun onPayloadTransferUpdate(endpointId: String, update: PayloadTransferUpdate) = Unit
    }

    private val lifecycleCallback = object : ConnectionLifecycleCallback() {
        override fun onConnectionInitiated(endpointId: String, info: ConnectionInfo) {
            // Relay acceptance is governed by the app's explicit relay-enabled preference.
            client.acceptConnection(endpointId, payloadCallback)
                .addOnFailureListener { reportFailure("Accept connection", it) }
        }

        override fun onConnectionResult(endpointId: String, result: ConnectionResolution) {
            synchronized(connectedEndpoints) { pendingEndpoints.remove(endpointId) }
            if (result.status.isSuccess) {
                synchronized(connectedEndpoints) { connectedEndpoints.add(endpointId) }
                listener.onPeerConnected(endpointId)
            } else {
                reportFailure("Connection failed: ${result.status.statusCode}", null)
            }
        }

        override fun onDisconnected(endpointId: String) {
            synchronized(connectedEndpoints) {
                connectedEndpoints.remove(endpointId)
                pendingEndpoints.remove(endpointId)
            }
            listener.onPeerDisconnected(endpointId)
        }
    }

    private val discoveryCallback = object : EndpointDiscoveryCallback() {
        override fun onEndpointFound(endpointId: String, info: DiscoveredEndpointInfo) {
            val shouldRequest = synchronized(connectedEndpoints) {
                if (endpointId in connectedEndpoints || endpointId in pendingEndpoints ||
                    connectedEndpoints.size + pendingEndpoints.size >= MAX_PEERS
                ) false else {
                    pendingEndpoints.add(endpointId)
                    true
                }
            }
            if (shouldRequest) {
                client.requestConnection(endpointName, endpointId, lifecycleCallback)
                    .addOnFailureListener {
                        synchronized(connectedEndpoints) { pendingEndpoints.remove(endpointId) }
                        reportFailure("Request connection", it)
                    }
            }
        }

        override fun onEndpointLost(endpointId: String) {
            synchronized(connectedEndpoints) { pendingEndpoints.remove(endpointId) }
        }
    }

    @SuppressLint("MissingPermission")
    fun start() {
        val missing = GuardianPermissionPolicy.missing(appContext, GuardianPermissionPolicy.meshPermissions())
        if (missing.isNotEmpty()) {
            started = false
            listener.onTransportError("Missing runtime permissions: ${missing.joinToString()}")
            return
        }
        val bluetoothOn = runCatching {
            appContext.getSystemService(BluetoothManager::class.java)?.adapter?.isEnabled == true
        }.getOrDefault(false)
        // Nearby Connections can negotiate its own available transports. Requiring the
        // Wi-Fi toggle to be ON unnecessarily blocks Bluetooth-based discovery on many phones.
        if (!bluetoothOn) {
            synchronized(this) {
                startGeneration += 1
                started = false
                starting = false
            }
            client.stopAdvertising()
            client.stopDiscovery()
            client.stopAllEndpoints()
            synchronized(connectedEndpoints) {
                connectedEndpoints.clear()
                pendingEndpoints.clear()
            }
            listener.onTransportError("البلوتوث متوقف — سيُعاد تشغيل اكتشاف الأجهزة تلقائيًا عند تفعيله")
            return
        }
        val attemptGeneration = synchronized(this) {
            if (started || starting) return
            starting = true
            startGeneration += 1
            startGeneration
        }

        var completedStarts = 0
        fun markStartSucceeded() {
            synchronized(this) {
                if (startGeneration != attemptGeneration) return@synchronized
                completedStarts += 1
                if (completedStarts == 2) {
                    starting = false
                    started = true
                }
            }
        }
        fun markStartFailed(operation: String, error: Exception) {
            val isCurrentAttempt = synchronized(this) {
                if (startGeneration != attemptGeneration) false
                else {
                    starting = false
                    started = false
                    startGeneration += 1
                    true
                }
            }
            if (!isCurrentAttempt) return
            client.stopAdvertising()
            client.stopDiscovery()
            reportFailure(operation, error)
        }

        client.startAdvertising(
            endpointName,
            serviceId,
            lifecycleCallback,
            com.google.android.gms.nearby.connection.AdvertisingOptions.Builder()
                .setStrategy(strategy)
                .build()
        ).addOnSuccessListener {
            markStartSucceeded()
        }.addOnFailureListener {
            markStartFailed("تعذر بدء إعلان الجهاز", it)
        }

        client.startDiscovery(
            serviceId,
            discoveryCallback,
            com.google.android.gms.nearby.connection.DiscoveryOptions.Builder()
                .setStrategy(strategy)
                .build()
        ).addOnSuccessListener {
            markStartSucceeded()
        }.addOnFailureListener {
            markStartFailed("تعذر بدء البحث عن الأجهزة", it)
        }
    }

    fun connectedPeerCount(): Int = synchronized(connectedEndpoints) { connectedEndpoints.size }

    fun sendTo(endpointId: String, bytes: ByteArray) {
        require(bytes.size <= 72 * 1024) { "Mesh payload exceeds 72 KiB limit" }
        val isConnected = synchronized(connectedEndpoints) { endpointId in connectedEndpoints }
        if (!isConnected) return
        client.sendPayload(endpointId, Payload.fromBytes(bytes.copyOf()))
            .addOnFailureListener { reportFailure("Send direct payload", it) }
    }

    fun sendToAll(bytes: ByteArray) {
        require(bytes.size <= 72 * 1024) { "Mesh payload exceeds 72 KiB limit" }
        val endpoints = synchronized(connectedEndpoints) { connectedEndpoints.toList() }
        if (endpoints.isEmpty()) return
        client.sendPayload(endpoints, Payload.fromBytes(bytes.copyOf()))
            .addOnFailureListener { reportFailure("Send payload", it) }
    }

    fun stop() {
        synchronized(this) {
            startGeneration += 1
            started = false
            starting = false
        }
        client.stopAdvertising()
        client.stopDiscovery()
        client.stopAllEndpoints()
        synchronized(connectedEndpoints) {
            connectedEndpoints.clear()
            pendingEndpoints.clear()
        }
    }

    private fun reportFailure(operation: String, error: Exception?) {
        val detail = error?.localizedMessage?.take(180) ?: "Unknown transport error"
        listener.onTransportError("$operation: $detail")
    }

    companion object {
        private const val MAX_PEERS = 12
    }
}
