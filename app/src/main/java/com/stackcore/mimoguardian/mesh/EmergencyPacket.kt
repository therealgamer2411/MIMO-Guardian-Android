package com.stackcore.mimoguardian.mesh

import java.util.UUID

enum class EmergencyKind { POSSIBLE_FALL, MANUAL_SOS, VOICE_DISTRESS, OTHER }
enum class EmergencyStatus { ACTIVE, CANCELLED, RESOLVED }

data class LocationFix(
    val latitude: Double,
    val longitude: Double,
    val accuracyMeters: Float?,
    val capturedAtEpochMs: Long,
    val sequence: Long
) {
    init {
        require(latitude in -90.0..90.0)
        require(longitude in -180.0..180.0)
        require(sequence >= 0)
    }
}

/**
 * End-to-end emergency envelope. Keep routing metadata separate from sensitive victim details.
 * The payload must be authenticated/encrypted before it is sent over an untrusted relay.
 */
data class EmergencyPacket(
    val sosId: String = UUID.randomUUID().toString(),
    val originId: String,
    val kind: EmergencyKind,
    val createdAtEpochMs: Long,
    val expiresAtEpochMs: Long,
    val hopCount: Int = 0,
    val maxHops: Int = 8,
    val location: LocationFix? = null,
    val status: EmergencyStatus = EmergencyStatus.ACTIVE,
    val opaqueEncryptedDetails: ByteArray? = null
) {
    init {
        require(sosId.isNotBlank())
        require(originId.isNotBlank())
        require(expiresAtEpochMs > createdAtEpochMs)
        require(hopCount >= 0)
        require(maxHops in 1..32)
        require(hopCount <= maxHops)
    }

    fun isExpired(nowEpochMs: Long): Boolean = nowEpochMs >= expiresAtEpochMs
    fun canRelay(nowEpochMs: Long): Boolean =
        status == EmergencyStatus.ACTIVE && !isExpired(nowEpochMs) && hopCount < maxHops

    fun forwarded(): EmergencyPacket = copy(hopCount = hopCount + 1)
}
