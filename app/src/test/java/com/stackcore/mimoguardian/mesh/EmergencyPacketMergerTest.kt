package com.stackcore.mimoguardian.mesh

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EmergencyPacketMergerTest {
    private fun packet(
        revision: Long = 0,
        hopCount: Int = 0,
        status: EmergencyStatus = EmergencyStatus.ACTIVE,
        location: LocationFix? = null,
        updatedAt: Long = 100
    ) = EmergencyPacket(
        sosId = "incident-1",
        originId = "origin-key-fingerprint",
        kind = EmergencyKind.MANUAL_SOS,
        createdAtEpochMs = 100,
        expiresAtEpochMs = 50_000,
        hopCount = hopCount,
        status = status,
        revision = revision,
        updatedAtEpochMs = updatedAt,
        location = location
    )

    @Test fun firstAuthenticatedRouteIsStableAndHopRollbackIsIgnored() {
        val current = packet(hopCount = 2)
        val longer = EmergencyPacketMerger.merge(current, packet(hopCount = 5), 200)
        assertFalse(longer.changed)
        assertEquals(2, longer.packet?.hopCount)
        val shorter = EmergencyPacketMerger.merge(current, packet(hopCount = 1), 200)
        assertFalse(shorter.changed)
        assertEquals("duplicate route with different hop count ignored", shorter.rejectedReason)
        assertEquals(2, shorter.packet?.hopCount)
    }

    @Test fun newerRevisionReplacesSnapshotWithItsOwnAuthenticatedRoute() {
        val current = packet(
            hopCount = 2,
            location = LocationFix(25.0, 32.0, 15f, 100, 1)
        )
        val incoming = packet(
            revision = 1,
            hopCount = 3,
            location = LocationFix(25.1, 32.1, 8f, 200, 2),
            updatedAt = 200
        )
        val result = EmergencyPacketMerger.merge(current, incoming, 300)
        assertTrue(result.changed)
        assertEquals(1L, result.packet?.revision)
        assertEquals(2L, result.packet?.location?.sequence)
        assertEquals(3, result.packet?.hopCount)
    }

    @Test fun olderRevisionCannotReactivateCancelledIncident() {
        val current = packet(revision = 4, hopCount = 1, status = EmergencyStatus.CANCELLED, updatedAt = 400)
        val incoming = packet(revision = 2, hopCount = 4, status = EmergencyStatus.ACTIVE, updatedAt = 200)
        val result = EmergencyPacketMerger.merge(current, incoming, 500)
        assertFalse(result.changed)
        assertEquals(EmergencyStatus.CANCELLED, result.packet?.status)
        assertEquals(1, result.packet?.hopCount)
    }

    @Test fun newerRevisionWithRegressingLocationIsRejected() {
        val current = packet(
            revision = 5,
            location = LocationFix(25.1, 32.1, 8f, 500, 5),
            updatedAt = 500
        )
        val incoming = packet(
            revision = 6,
            location = LocationFix(25.0, 32.0, 20f, 450, 4),
            updatedAt = 600
        )
        val result = EmergencyPacketMerger.merge(current, incoming, 700)
        assertFalse(result.changed)
        assertEquals("signed snapshot regresses timestamp or location sequence", result.rejectedReason)
        assertEquals(5L, result.packet?.location?.sequence)
    }

    @Test fun conflictingPayloadAtSameRevisionIsRejected() {
        val current = packet(revision = 2, hopCount = 2, status = EmergencyStatus.CANCELLED, updatedAt = 300)
        val conflicting = packet(revision = 2, hopCount = 1, status = EmergencyStatus.ACTIVE, updatedAt = 300)
        val result = EmergencyPacketMerger.merge(current, conflicting, 400)
        assertFalse(result.changed)
        assertEquals("conflicting signed snapshot at same revision", result.rejectedReason)
        assertEquals(EmergencyStatus.CANCELLED, result.packet?.status)
        assertEquals(2, result.packet?.hopCount)
    }

    @Test fun expiredPacketCannotBeAccepted() {
        val result = EmergencyPacketMerger.merge(null, packet(), 50_000)
        assertFalse(result.changed)
        assertEquals("expired", result.rejectedReason)
    }
}
