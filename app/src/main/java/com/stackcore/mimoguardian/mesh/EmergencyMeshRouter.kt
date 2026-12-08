package com.stackcore.mimoguardian.mesh

import com.stackcore.mimoguardian.data.EmergencyRepository
import com.stackcore.mimoguardian.security.EmergencyEnvelopeAuthenticator
import kotlinx.coroutines.CancellationException

/** Application-level persistent multi-hop store-and-forward router. */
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
        val bytes = authenticator.encode(authenticator.seal(packet))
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
            val incomingEnvelope = authenticator.decode(encodedEnvelope)
            val incomingPacket = authenticator.open(incomingEnvelope)
            val result = repository.accept(incomingPacket, nowEpochMs, encodedEnvelope)
            if (result.rejectedReason != null) {
                onRejected(result.rejectedReason)
                return false
            }
            if (result.firstAlert) onFirstAlert(incomingPacket)
            if (!result.changed) return false

            val stored = repository.getStoredEnvelope(incomingPacket.sosId) ?: return false
            val storedBytes = stored.signedEnvelopeBytes ?: return false
            val latestEnvelope = authenticator.decode(storedBytes)
            val latestSignedPacket = authenticator.open(latestEnvelope)
            val routeAdjusted = latestEnvelope.copy(
                packetBytes = EmergencyWireCodec.encode(
                    latestSignedPacket.copy(hopCount = stored.packet.hopCount)
                )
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
