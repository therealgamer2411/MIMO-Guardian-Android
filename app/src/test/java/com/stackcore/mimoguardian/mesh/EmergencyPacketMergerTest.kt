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

    @Test fun hopCountNeverDecreases() {
        val current = packet(hopCount = 6)
        val result = EmergencyPacketMerger.merge(current, packet(hopCount = 2), 200)
        assertTrue(result.changed)
        assertEquals(6, result.packet?.hopCount)
    }

    @Test fun newerRevisionReplacesSnapshotAndIncreasesHopCount() {
        val current = packet(location = LocationFix(25.0, 32.0, 15f, 100, 1))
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
        val current = packet(revision = 4, hopCount = 4, status = EmergencyStatus.CANCELLED, updatedAt = 400)
        val incoming = packet(revision = 2, hopCount = 2, status = EmergencyStatus.ACTIVE, updatedAt = 200)
        val result = EmergencyPacketMerger.merge(current, incoming, 500)
        assertFalse(result.changed)
        assertEquals(EmergencyStatus.CANCELLED, result.packet?.status)
        assertEquals(4, result.packet?.hopCount)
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

    @Test fun expiredPacketCannotBeAccepted() {
        val result = EmergencyPacketMerger.merge(null, packet(), 50_000)
        assertFalse(result.changed)
        assertEquals("expired", result.rejectedReason)
    }
}
