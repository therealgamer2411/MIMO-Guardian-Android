package com.stackcore.mimoguardian.mesh

import com.stackcore.mimoguardian.data.EmergencyRepository
import com.stackcore.mimoguardian.data.ContactTrustState
import com.stackcore.mimoguardian.data.TrustedContactRepository
import com.stackcore.mimoguardian.security.AuthenticatedEmergencyEnvelope
import com.stackcore.mimoguardian.security.EmergencyEnvelopeAuthenticator
import kotlinx.coroutines.CancellationException

/** Application-level persistent multi-hop store-and-forward router. */
class EmergencyMeshRouter(
    private val repository: EmergencyRepository,
    private val authenticator: EmergencyEnvelopeAuthenticator,
    private val trustedContacts: TrustedContactRepository? = null,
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
        if (!result.changed) return true
        broadcast(bytes)
        return true
    }

    suspend fun receive(encodedEnvelope: ByteArray, nowEpochMs: Long): Boolean {
        return try {
            val incomingEnvelope = authenticator.decode(encodedEnvelope)
            val incomingPacket = openWithContactTrust(incomingEnvelope)
            val result = repository.accept(incomingPacket, nowEpochMs, encodedEnvelope)
            if (result.rejectedReason != null) {
                onRejected(result.rejectedReason)
                return false
            }
            if (result.firstAlert) onFirstAlert(incomingPacket)
            if (!result.changed) return true

            val stored = repository.getStoredEnvelope(incomingPacket.sosId) ?: return false
            val storedBytes = stored.signedEnvelopeBytes ?: return false
            val latestEnvelope = authenticator.decode(storedBytes)
            val forwarded = try {
                authenticator.forward(latestEnvelope, nowEpochMs)
            } catch (relayError: Exception) {
                onRejected(relayError.message ?: "Relay route validation failed")
                null
            } ?: return true
            val forwardedPacket = openWithContactTrust(forwarded)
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
                val signedPacket = openWithContactTrust(decoded)
                require(signedPacket.hopCount == stored.packet.hopCount) {
                    "Stored packet and authenticated route hop count disagree"
                }
                broadcast(authenticator.encode(decoded))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                onRejected(error.message ?: "Stored relay frame failed validation")
            }
        }
    }

    /**
     * A previously paired origin must keep using the exact pinned public key.
     * Unknown/revoked origins remain eligible for privacy-minimal emergency
     * forwarding, but are not treated as trusted identities by this check.
     */
    private suspend fun openWithContactTrust(
        envelope: AuthenticatedEmergencyEnvelope
    ): EmergencyPacket {
        val packet = authenticator.open(envelope)
        val contact = trustedContacts?.find(packet.originId)
        val pinnedKey = contact
            ?.takeIf { it.state == ContactTrustState.TRUSTED }
            ?.publicKeyX509
        return authenticator.open(envelope, pinnedKey)
    }
}
