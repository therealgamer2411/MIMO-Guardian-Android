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
        require(accuracyMeters == null || accuracyMeters >= 0f)
        require(capturedAtEpochMs >= 0)
        require(sequence >= 0)
    }
}

/**
 * Versioned incident envelope. Routing metadata is separate from the encrypted victim payload.
 * Signatures and recipient encryption must be verified by the transport boundary before trust.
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
    val revision: Long = 0,
    val updatedAtEpochMs: Long = createdAtEpochMs,
    val opaqueEncryptedDetails: ByteArray? = null
) {
    init {
        require(sosId.isNotBlank())
        require(originId.isNotBlank())
        require(createdAtEpochMs >= 0)
        require(expiresAtEpochMs > createdAtEpochMs)
        require(hopCount >= 0)
        require(maxHops in 1..32)
        require(hopCount <= maxHops)
        require(revision >= 0)
        require(updatedAtEpochMs >= createdAtEpochMs)
    }

    fun isExpired(nowEpochMs: Long): Boolean = nowEpochMs >= expiresAtEpochMs

    /** Terminal state updates are also relayed; otherwise cancellation could die at one hop. */
    fun canRelay(nowEpochMs: Long): Boolean =
        !isExpired(nowEpochMs) && hopCount < maxHops

    fun forwarded(): EmergencyPacket {
        require(hopCount < maxHops) { "Maximum relay hop count reached" }
        return copy(hopCount = hopCount + 1)
    }
}

/** Deterministic merge rules shared by memory and persistent repositories. */
object EmergencyPacketMerger {
    data class Result(
        val packet: EmergencyPacket?,
        val isFirstReceipt: Boolean,
        val changed: Boolean,
        val rejectedReason: String? = null
    )

    fun merge(
        current: EmergencyPacket?,
        incoming: EmergencyPacket,
        nowEpochMs: Long
    ): Result {
        if (incoming.isExpired(nowEpochMs)) {
            return Result(current, false, false, "expired")
        }
        if (current == null) {
            return Result(incoming, incoming.status == EmergencyStatus.ACTIVE, true)
        }
        if (current.sosId != incoming.sosId ||
            current.originId != incoming.originId ||
            current.kind != incoming.kind ||
            current.createdAtEpochMs != incoming.createdAtEpochMs
        ) {
            return Result(current, false, false, "incident identity mismatch")
        }

        val incomingFix = incoming.location
        val currentFix = current.location
        val locationIsNewer = incomingFix != null &&
            (currentFix == null ||
                incomingFix.sequence > currentFix.sequence ||
                (incomingFix.sequence == currentFix.sequence &&
                    incomingFix.capturedAtEpochMs > currentFix.capturedAtEpochMs))

        val statusIsNewer = incoming.revision > current.revision
        val nextStatus = if (statusIsNewer) incoming.status else current.status
        val nextRevision = maxOf(current.revision, incoming.revision)
        val nextUpdatedAt = if (statusIsNewer) {
            maxOf(current.updatedAtEpochMs, incoming.updatedAtEpochMs)
        } else current.updatedAtEpochMs
        val nextHops = minOf(current.hopCount, incoming.hopCount)
        val nextDetails = if (statusIsNewer && incoming.opaqueEncryptedDetails != null) {
            incoming.opaqueEncryptedDetails
        } else current.opaqueEncryptedDetails

        val merged = current.copy(
            hopCount = nextHops,
            location = if (locationIsNewer) incomingFix else currentFix,
            status = nextStatus,
            revision = nextRevision,
            updatedAtEpochMs = nextUpdatedAt,
            opaqueEncryptedDetails = nextDetails
        )
        val changed = merged != current ||
            !merged.opaqueEncryptedDetails.contentEqualsNullable(current.opaqueEncryptedDetails)
        return Result(merged, false, changed)
    }

    private fun ByteArray?.contentEqualsNullable(other: ByteArray?): Boolean = when {
        this == null && other == null -> true
        this == null || other == null -> false
        else -> contentEquals(other)
    }
}
