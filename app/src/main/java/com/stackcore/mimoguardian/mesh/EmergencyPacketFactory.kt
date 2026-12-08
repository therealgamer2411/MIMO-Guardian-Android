package com.stackcore.mimoguardian.mesh

import com.stackcore.mimoguardian.security.EmergencyEnvelopeAuthenticator

/** Creates origin-owned SOS events. Every snapshot change receives a strictly higher revision. */
class EmergencyPacketFactory(private val authenticator: EmergencyEnvelopeAuthenticator) {
    fun manualSos(
        nowEpochMs: Long,
        location: LocationFix? = null,
        lifetimeMs: Long = DEFAULT_LIFETIME_MS
    ): EmergencyPacket {
        require(lifetimeMs in MIN_LIFETIME_MS..MAX_LIFETIME_MS)
        return EmergencyPacket(
            originId = authenticator.localOriginId(),
            kind = EmergencyKind.MANUAL_SOS,
            createdAtEpochMs = nowEpochMs,
            expiresAtEpochMs = nowEpochMs + lifetimeMs,
            location = location
        )
    }

    fun withLocationUpdate(current: EmergencyPacket, location: LocationFix): EmergencyPacket {
        require(current.originId == authenticator.localOriginId()) {
            "Only the origin device can publish location updates"
        }
        require(current.status == EmergencyStatus.ACTIVE) {
            "Cannot update location for a terminal incident"
        }
        require(location.sequence > (current.location?.sequence ?: -1L)) {
            "Location sequence must increase"
        }
        require(location.capturedAtEpochMs >= current.updatedAtEpochMs) {
            "Location timestamp cannot move backwards"
        }
        return current.copy(
            location = location,
            revision = current.revision + 1,
            updatedAtEpochMs = location.capturedAtEpochMs
        )
    }

    fun withStatusUpdate(
        current: EmergencyPacket,
        status: EmergencyStatus,
        nowEpochMs: Long
    ): EmergencyPacket {
        require(current.originId == authenticator.localOriginId()) {
            "Only the origin device can change emergency status"
        }
        require(nowEpochMs < current.expiresAtEpochMs) { "Incident has expired" }
        require(nowEpochMs >= current.updatedAtEpochMs) { "Update timestamp cannot move backwards" }
        require(current.status == EmergencyStatus.ACTIVE) { "Terminal incident cannot change status again" }
        require(status != EmergencyStatus.ACTIVE) { "Status update must be terminal" }
        return current.copy(
            status = status,
            revision = current.revision + 1,
            updatedAtEpochMs = nowEpochMs
        )
    }

    companion object {
        const val DEFAULT_LIFETIME_MS = 6 * 60 * 60 * 1000L
        const val MIN_LIFETIME_MS = 60 * 1000L
        const val MAX_LIFETIME_MS = 24 * 60 * 60 * 1000L
    }
}
