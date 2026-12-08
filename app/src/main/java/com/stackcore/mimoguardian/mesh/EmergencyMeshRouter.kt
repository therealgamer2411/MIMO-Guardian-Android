package com.stackcore.mimoguardian.mesh

import com.stackcore.mimoguardian.data.EmergencyRepository
import com.stackcore.mimoguardian.security.AuthenticatedEmergencyEnvelope
import com.stackcore.mimoguardian.security.EmergencyEnvelopeAuthenticator
import kotlinx.coroutines.CancellationException

/**
 * Application-level store-and-forward router.
 * The caller supplies a peer broadcast function and serializes calls on an IO coroutine.
 */
class EmergencyMeshRouter(
    private val repository: EmergencyRepository,
    private val authenticator: EmergencyEnvelopeAuthenticator,
    private val broadcast: (ByteArray) -> Unit,
    private val onFirstAlert: (EmergencyPacket) -> Unit = {},
    private val onRejected: (String) -> Unit = {}
) {
    suspend fun publish(packet: EmergencyPacket, nowEpochMs: Long): Boolean {
        require(packet.originId == authenticator.localOriginId()) {
            "Only the originating device can publish a new signed incident"
        }
        val envelope = authenticator.seal(packet)
        val bytes = authenticator.encode(envelope)
        val result = repository.accept(packet, nowEpochMs, bytes)
        if (result.rejectedReason != null) {
            onRejected(result.rejectedReason)
            return false
        }
        if (!result.changed) return false
        broadcast(bytes)
        return true
    }

    suspend fun receive(encodedEnvelope: ByteArray, nowEpochMs: Long): Boolean {
        return try {
            val envelope = authenticator.decode(encodedEnvelope)
            val packet = authenticator.open(envelope)
            val result = repository.accept(packet, nowEpochMs, encodedEnvelope)
            if (result.rejectedReason != null) {
                onRejected(result.rejectedReason)
                return false
            }
            if (result.firstAlert) onFirstAlert(packet)
            if (!result.changed) return false

            val merged = repository.get(packet.sosId) ?: return false
            val routeAdjusted = envelope.copy(
                packetBytes = EmergencyWireCodec.encode(packet.copy(hopCount = merged.hopCount))
            )
            val forwarded = authenticator.forward(routeAdjusted, nowEpochMs) ?: return false
            val forwardedPacket = authenticator.open(forwarded)
            val forwardedBytes = authenticator.encode(forwarded)
            repository.updateRelayEnvelope(forwardedPacket, forwardedBytes)
            broadcast(forwardedBytes)
            true
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            onRejected(error.message ?: "Invalid emergency envelope")
            false
        }
    }

    /** Send queued, already-forwarded frames to a newly connected peer group. */
    suspend fun replayPending(nowEpochMs: Long) {
        repository.pruneExpired(nowEpochMs)
        repository.pendingEnvelopes(nowEpochMs).forEach { stored ->
            val bytes = stored.signedEnvelopeBytes ?: return@forEach
            try {
                val decoded = authenticator.decode(bytes)
                val signedPacket = authenticator.open(decoded)
                val replayFrame = decoded.copy(
                    packetBytes = EmergencyWireCodec.encode(
                        signedPacket.copy(hopCount = maxOf(signedPacket.hopCount, stored.packet.hopCount))
                    )
                )
                authenticator.open(replayFrame)
                broadcast(authenticator.encode(replayFrame))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                onRejected(error.message ?: "Stored relay frame failed validation")
            }
        }
    }
}
