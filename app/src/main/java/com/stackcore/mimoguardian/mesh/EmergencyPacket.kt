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
 * A packet is an origin-signed incident snapshot. Every origin state change (including a
 * location update) increments revision. hopCount is mutable routing metadata and is not
 * covered by the origin signature.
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
    fun canRelay(nowEpochMs: Long): Boolean = !isExpired(nowEpochMs) && hopCount < maxHops

    fun forwarded(): EmergencyPacket {
        require(hopCount < maxHops) { "Maximum relay hop count reached" }
        return copy(hopCount = hopCount + 1)
    }
}

/** Merge whole origin snapshots by revision; routing hops are authenticated by a per-hop hash chain. */
object EmergencyPacketMerger {
    data class Result(
        val packet: EmergencyPacket?,
        val isFirstReceipt: Boolean,
        val changed: Boolean,
        val rejectedReason: String? = null
    )

    fun merge(current: EmergencyPacket?, incoming: EmergencyPacket, nowEpochMs: Long): Result {
        if (incoming.isExpired(nowEpochMs)) return Result(current, false, false, "expired")
        if (current == null) return Result(incoming, incoming.status == EmergencyStatus.ACTIVE, true)

        if (current.sosId != incoming.sosId ||
            current.originId != incoming.originId ||
            current.kind != incoming.kind ||
            current.createdAtEpochMs != incoming.createdAtEpochMs ||
            current.expiresAtEpochMs != incoming.expiresAtEpochMs ||
            current.maxHops != incoming.maxHops
        ) return Result(current, false, false, "incident identity mismatch")

        if (incoming.revision > current.revision) {
            val currentLocationSequence = current.location?.sequence ?: -1L
            val incomingLocationSequence = incoming.location?.sequence ?: -1L
            if (incoming.updatedAtEpochMs < current.updatedAtEpochMs ||
                incomingLocationSequence < currentLocationSequence
            ) {
                return Result(current, false, false, "signed snapshot regresses timestamp or location sequence")
            }
        } else if (incoming.revision == current.revision) {
            val sameOriginSnapshot = sameSnapshotAndRoute(
                incoming.copy(hopCount = current.hopCount),
                current
            )
            if (!sameOriginSnapshot) {
                return Result(current, false, false, "conflicting signed snapshot at same revision")
            }
            if (incoming.hopCount != current.hopCount) {
                // Keep the first authenticated route for this revision. This prevents
                // a later duplicate from resetting or cycling the hop counter.
                return Result(current, false, false, "duplicate route with different hop count ignored")
            }
        }

        // A route proof belongs to one exact signed revision; never mix route metadata across revisions.
        val next = when {
            incoming.revision > current.revision -> incoming
            incoming.revision < current.revision -> current
            else -> current
        }
        val changed = !sameSnapshotAndRoute(next, current)
        return Result(next, false, changed)
    }

    private fun sameSnapshotAndRoute(a: EmergencyPacket, b: EmergencyPacket): Boolean =
        a.sosId == b.sosId &&
            a.originId == b.originId &&
            a.kind == b.kind &&
            a.createdAtEpochMs == b.createdAtEpochMs &&
            a.expiresAtEpochMs == b.expiresAtEpochMs &&
            a.hopCount == b.hopCount &&
            a.maxHops == b.maxHops &&
            a.location == b.location &&
            a.status == b.status &&
            a.revision == b.revision &&
            a.updatedAtEpochMs == b.updatedAtEpochMs &&
            a.opaqueEncryptedDetails.contentEqualsNullable(b.opaqueEncryptedDetails)

    private fun ByteArray?.contentEqualsNullable(other: ByteArray?): Boolean = when {
        this == null && other == null -> true
        this == null || other == null -> false
        else -> contentEquals(other)
    }
}
