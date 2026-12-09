package com.stackcore.mimoguardian.mesh

/**
 * Thread-safe transport counters. "Accepted by transport" means the Nearby API accepted
 * the send request; it is deliberately not presented as proof of remote receipt.
 */
data class MeshTransportSnapshot(
    val connectedPeers: Int,
    val connectionAttempts: Long,
    val connectionsEstablished: Long,
    val disconnections: Long,
    val payloadSendRequestsAccepted: Long,
    val payloadSendRequestFailures: Long,
    val payloadsReceived: Long,
    val bytesAcceptedForSending: Long,
    val bytesReceived: Long,
    val sendsDroppedWithoutPeer: Long,
    val lastPeerEventAtEpochMs: Long?,
    val lastPayloadAtEpochMs: Long?,
    val lastError: String?
)

class MeshTransportDiagnostics {
    private val lock = Any()
    private var connectionAttempts = 0L
    private var connectionsEstablished = 0L
    private var disconnections = 0L
    private var payloadSendRequestsAccepted = 0L
    private var payloadSendRequestFailures = 0L
    private var payloadsReceived = 0L
    private var bytesAcceptedForSending = 0L
    private var bytesReceived = 0L
    private var sendsDroppedWithoutPeer = 0L
    private var lastPeerEventAtEpochMs: Long? = null
    private var lastPayloadAtEpochMs: Long? = null
    private var lastError: String? = null

    fun recordConnectionAttempt() = synchronized(lock) { connectionAttempts++ }

    fun recordConnected(nowEpochMs: Long) = synchronized(lock) {
        connectionsEstablished++
        lastPeerEventAtEpochMs = nowEpochMs
    }

    fun recordDisconnected(nowEpochMs: Long) = synchronized(lock) {
        disconnections++
        lastPeerEventAtEpochMs = nowEpochMs
    }

    fun recordSendAccepted(byteCount: Int) = synchronized(lock) {
        payloadSendRequestsAccepted++
        bytesAcceptedForSending += byteCount.coerceAtLeast(0)
    }

    fun recordSendFailure(message: String?) = synchronized(lock) {
        payloadSendRequestFailures++
        lastError = message?.take(180) ?: "Nearby send request failed"
    }

    fun recordSendDroppedWithoutPeer() = synchronized(lock) { sendsDroppedWithoutPeer++ }

    fun recordReceived(byteCount: Int, nowEpochMs: Long) = synchronized(lock) {
        payloadsReceived++
        bytesReceived += byteCount.coerceAtLeast(0)
        lastPayloadAtEpochMs = nowEpochMs
    }

    fun recordError(message: String?) = synchronized(lock) {
        lastError = message?.take(180) ?: "Unknown transport error"
    }

    fun snapshot(connectedPeers: Int): MeshTransportSnapshot = synchronized(lock) {
        MeshTransportSnapshot(
            connectedPeers = connectedPeers.coerceAtLeast(0),
            connectionAttempts = connectionAttempts,
            connectionsEstablished = connectionsEstablished,
            disconnections = disconnections,
            payloadSendRequestsAccepted = payloadSendRequestsAccepted,
            payloadSendRequestFailures = payloadSendRequestFailures,
            payloadsReceived = payloadsReceived,
            bytesAcceptedForSending = bytesAcceptedForSending,
            bytesReceived = bytesReceived,
            sendsDroppedWithoutPeer = sendsDroppedWithoutPeer,
            lastPeerEventAtEpochMs = lastPeerEventAtEpochMs,
            lastPayloadAtEpochMs = lastPayloadAtEpochMs,
            lastError = lastError
        )
    }
}
