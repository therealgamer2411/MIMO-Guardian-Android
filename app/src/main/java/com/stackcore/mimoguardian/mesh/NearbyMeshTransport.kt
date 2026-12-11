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
 * Nearby Connections selects available transports automatically: Bluetooth remains usable
 * when Wi-Fi is disabled; Wi-Fi-capable links may be used as an additional/faster medium.
 * Start only after relay is enabled and Android runtime permissions are granted.
 * Google Play services must be present on the device.
 */
class NearbyMeshTransport(
    context: Context,
    private val endpointName: String,
    private val listener: Listener
) {
    interface Listener {
        fun onPeerConnected(endpointId: String)
        fun onPeerDisconnected(endpointId: String)
        fun onPeerDiscoveryChanged(discoveredCount: Int)
        fun onBytesReceived(endpointId: String, bytes: ByteArray)
        fun onTransportError(message: String)
    }

    private val appContext = context.applicationContext
    private val client: ConnectionsClient = Nearby.getConnectionsClient(appContext)
    private val connectedEndpoints = linkedSetOf<String>()
    private val pendingEndpoints = linkedSetOf<String>()
    private val discoveredEndpoints = linkedSetOf<String>()
    @Volatile private var started = false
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
                val discoveredCount = synchronized(connectedEndpoints) {
                    connectedEndpoints.add(endpointId)
                    (discoveredEndpoints + connectedEndpoints).size
                }
                listener.onPeerDiscoveryChanged(discoveredCount)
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
            listener.onPeerDiscoveryChanged(
                synchronized(connectedEndpoints) { (discoveredEndpoints + connectedEndpoints).size }
            )
            listener.onPeerDisconnected(endpointId)
        }
    }

    private val discoveryCallback = object : EndpointDiscoveryCallback() {
        override fun onEndpointFound(endpointId: String, info: DiscoveredEndpointInfo) {
            // Track discovery separately from successful connections so the UI can
            // show that a peer was found even while the connection handshake is pending.
            val discoveredCount = synchronized(connectedEndpoints) {
                discoveredEndpoints.add(endpointId)
                (discoveredEndpoints + connectedEndpoints).size
            }
            listener.onPeerDiscoveryChanged(discoveredCount)

            // Both phones advertise and discover at the same time. If both call
            // requestConnection, the connection can race and fail on both sides.
            // Give each pair one deterministic initiator using per-install endpoint names.
            if (info.endpointName == endpointName) return
            if (info.endpointName.isNotBlank() &&
                endpointName.compareTo(info.endpointName, ignoreCase = true) > 0
            ) return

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
            val discoveredCount = synchronized(connectedEndpoints) {
                pendingEndpoints.remove(endpointId)
                discoveredEndpoints.remove(endpointId)
                (discoveredEndpoints + connectedEndpoints).size
            }
            listener.onPeerDiscoveryChanged(discoveredCount)
        }
    }

    @SuppressLint("MissingPermission")
    fun start() {
        val missing = GuardianPermissionPolicy.missing(appContext, GuardianPermissionPolicy.meshPermissions())
        if (missing.isNotEmpty()) {
            started = false
            listener.onTransportError("لا يمكن تشغيل شبكة الأجهزة القريبة. اسمح بصلاحيات الأجهزة القريبة من إعدادات التطبيق.")
            return
        }
        val bluetoothOn = appContext.getSystemService(BluetoothManager::class.java)?.adapter?.isEnabled == true
        if (!bluetoothOn) {
            started = false
            client.stopAdvertising()
            client.stopDiscovery()
            listener.onTransportError("فعّل البلوتوث على الهاتفين لتشغيل الاتصال القريب دون إنترنت. لا يلزم اتصال Wi-Fi أو بيانات الهاتف.")
            return
        }
        if (started) return
        started = true
        client.startAdvertising(
            endpointName,
            serviceId,
            lifecycleCallback,
            com.google.android.gms.nearby.connection.AdvertisingOptions.Builder()
                .setStrategy(strategy)
                .build()
        ).addOnFailureListener {
            started = false
            client.stopAdvertising()
            client.stopDiscovery()
            reportFailure("تعذر بدء الإعلان عن الهاتف", it)
        }

        client.startDiscovery(
            serviceId,
            discoveryCallback,
            com.google.android.gms.nearby.connection.DiscoveryOptions.Builder()
                .setStrategy(strategy)
                .build()
        ).addOnFailureListener {
            started = false
            client.stopAdvertising()
            client.stopDiscovery()
            reportFailure("تعذر البحث عن الهواتف القريبة", it)
        }
    }

    fun connectedPeerCount(): Int = synchronized(connectedEndpoints) { connectedEndpoints.size }

    fun sendTo(endpointId: String, bytes: ByteArray) {
        require(bytes.size <= 72 * 1024) { "Mesh payload exceeds 72 KiB limit" }
        val isConnected = synchronized(connectedEndpoints) { endpointId in connectedEndpoints }
        if (!isConnected) return
        client.sendPayload(endpointId, Payload.fromBytes(bytes.copyOf()))
            .addOnFailureListener { reportFailure("فشل إرسال البلاغ إلى الهاتف القريب", it) }
    }

    fun sendToAll(bytes: ByteArray) {
        require(bytes.size <= 72 * 1024) { "Mesh payload exceeds 72 KiB limit" }
        val endpoints = synchronized(connectedEndpoints) { connectedEndpoints.toList() }
        if (endpoints.isEmpty()) return
        client.sendPayload(endpoints, Payload.fromBytes(bytes.copyOf()))
            .addOnFailureListener { reportFailure("فشل تمرير البلاغ إلى الأجهزة القريبة", it) }
    }

    fun stop() {
        started = false
        client.stopAdvertising()
        client.stopDiscovery()
        client.stopAllEndpoints()
        synchronized(connectedEndpoints) {
            connectedEndpoints.clear()
            pendingEndpoints.clear()
            discoveredEndpoints.clear()
        }
        listener.onPeerDiscoveryChanged(0)
    }

    private fun reportFailure(operation: String, error: Exception?) {
        val detail = error?.localizedMessage?.take(180) ?: "Unknown transport error"
        listener.onTransportError("$operation: $detail")
    }

    companion object {
        private const val MAX_PEERS = 12
    }
}
