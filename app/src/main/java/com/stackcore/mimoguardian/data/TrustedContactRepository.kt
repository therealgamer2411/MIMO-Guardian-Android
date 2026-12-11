package com.stackcore.mimoguardian.data

import androidx.room.withTransaction
import com.stackcore.mimoguardian.security.ContactPairingPayload
import com.stackcore.mimoguardian.security.ContactPairingQrCodec
import com.stackcore.mimoguardian.security.EmergencyEnvelopeAuthenticator

enum class ContactTrustState { TRUSTED, REVOKED }

data class TrustedContact(
    val fingerprint: String,
    val displayName: String,
    val publicKeyX509: ByteArray,
    val state: ContactTrustState,
    val createdAtEpochMs: Long,
    val updatedAtEpochMs: Long
)

sealed interface TrustContactResult {
    data class Added(val contact: TrustedContact) : TrustContactResult
    data class AlreadyTrusted(val contact: TrustedContact) : TrustContactResult
    data class Rejected(val reason: String) : TrustContactResult
}

/**
 * A QR code only transports a public key. Trust is granted only after the user
 * independently compares the displayed fingerprint with the other person.
 */
class TrustedContactRepository(private val db: GuardianDatabase) {
    private val dao = db.emergencyDao()

    suspend fun trustFromPairing(
        payload: ContactPairingPayload,
        independentlyConfirmedFingerprint: String,
        nowEpochMs: Long
    ): TrustContactResult {
        val normalized = independentlyConfirmedFingerprint
            .filterNot { it == ':' || it == ' ' }
            .lowercase()
        if (normalized != payload.fingerprint) {
            return TrustContactResult.Rejected("Fingerprint confirmation did not match")
        }
        if (payload.publicKeyX509.isEmpty() || payload.publicKeyX509.size > 4096) {
            return TrustContactResult.Rejected("Invalid public key")
        }
        val calculated = EmergencyEnvelopeAuthenticator.fingerprint(payload.publicKeyX509)
        if (calculated != payload.fingerprint) {
            return TrustContactResult.Rejected("Public key fingerprint is invalid")
        }

        return db.withTransaction {
            val existing = dao.findTrustedContact(payload.fingerprint)
            if (existing != null) {
                if (!existing.publicKeyX509.contentEquals(payload.publicKeyX509)) {
                    return@withTransaction TrustContactResult.Rejected("Fingerprint collision or key substitution detected")
                }
                if (existing.trustState == ContactTrustState.TRUSTED.name) {
                    return@withTransaction TrustContactResult.AlreadyTrusted(existing.toModel())
                }
                val restored = existing.copy(
                    displayName = payload.displayName,
                    trustState = ContactTrustState.TRUSTED.name,
                    updatedAtEpochMs = nowEpochMs
                )
                dao.updateTrustedContact(restored)
                return@withTransaction TrustContactResult.Added(restored.toModel())
            }
            val entity = TrustedContactEntity(
                fingerprint = payload.fingerprint,
                displayName = payload.displayName,
                publicKeyX509 = payload.publicKeyX509,
                trustState = ContactTrustState.TRUSTED.name,
                createdAtEpochMs = nowEpochMs,
                updatedAtEpochMs = nowEpochMs
            )
            dao.insertTrustedContact(entity)
            TrustContactResult.Added(entity.toModel())
        }
    }

    suspend fun find(fingerprint: String): TrustedContact? =
        dao.findTrustedContact(fingerprint.lowercase())?.toModel()

    suspend fun trustedContacts(): List<TrustedContact> =
        dao.allTrustedContacts().filter { it.trustState == ContactTrustState.TRUSTED.name }.map { it.toModel() }

    suspend fun revoke(fingerprint: String, nowEpochMs: Long): Boolean =
        dao.revokeTrustedContact(fingerprint.lowercase(), nowEpochMs) > 0

    private fun TrustedContactEntity.toModel() = TrustedContact(
        fingerprint, displayName, publicKeyX509,
        ContactTrustState.valueOf(trustState), createdAtEpochMs, updatedAtEpochMs
    )
}
