package com.stackcore.mimoguardian.mesh

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EmergencyRelayStoreTest {
    private fun packet(
        id: String = "sos-1",
        status: EmergencyStatus = EmergencyStatus.ACTIVE,
        revision: Long = 0,
        hopCount: Int = 0,
        location: LocationFix? = null
    ) = EmergencyPacket(
        sosId = id, originId = "device-a",
        kind = EmergencyKind.POSSIBLE_FALL,
        createdAtEpochMs = 100, expiresAtEpochMs = 10_000,
        status = status, revision = revision,
        updatedAtEpochMs = 100 + revision,
        hopCount = hopCount,
        location = location
    )

    @Test fun acceptsFirstEmergencyOnlyOnce() {
        val store = EmergencyRelayStore()
        assertTrue(store.accept(packet(), 200))
        assertFalse(store.accept(packet(), 201))
    }

    @Test fun newerLocationSnapshotReplacesOlderLocation() {
        val store = EmergencyRelayStore()
        val first = packet(location = LocationFix(25.0, 32.0, 20f, 200, 1))
        val update = first.copy(
            hopCount = 1,
            revision = 1,
            updatedAtEpochMs = 300,
            location = LocationFix(25.1, 32.1, 12f, 300, 2)
        )
        assertTrue(store.accept(first, 250))
        assertFalse(store.accept(update, 350))
        assertEquals(2L, store.get("sos-1")?.location?.sequence)
        assertEquals(1L, store.get("sos-1")?.revision)
        assertEquals(1, store.get("sos-1")?.hopCount)
    }

    @Test fun staleSnapshotCannotReplaceNewerLocationOrStatus() {
        val store = EmergencyRelayStore()
        val newer = packet(
            status = EmergencyStatus.CANCELLED,
            revision = 5,
            hopCount = 4,
            location = LocationFix(25.1, 32.1, 8f, 500, 5)
        )
        val stale = packet(
            status = EmergencyStatus.ACTIVE,
            revision = 3,
            hopCount = 2,
            location = LocationFix(25.0, 32.0, 30f, 300, 3)
        )
        store.accept(newer, 600)
        store.accept(stale, 601)
        val stored = store.get("sos-1")!!
        assertEquals(5L, stored.revision)
        assertEquals(EmergencyStatus.CANCELLED, stored.status)
        assertEquals(5L, stored.location?.sequence)
        assertEquals(4, stored.hopCount)
    }

    @Test fun firstRouteIsStableAndLaterHopRollbackIsIgnored() {
        val store = EmergencyRelayStore()
        store.accept(packet(hopCount = 4), 200)
        store.accept(packet(hopCount = 1), 201)
        assertEquals(4, store.get("sos-1")?.hopCount)
        assertFalse(store.accept(packet(hopCount = 3), 202))
        assertEquals(4, store.get("sos-1")?.hopCount)
    }

    @Test fun newerRevisionCancelsAndCancellationRemainsRelayable() {
        val store = EmergencyRelayStore()
        store.accept(packet(), 200)
        val cancelled = packet(status = EmergencyStatus.CANCELLED, revision = 1)
        assertFalse(store.accept(cancelled, 300))
        assertEquals(EmergencyStatus.CANCELLED, store.get("sos-1")?.status)
        assertEquals(1, store.pendingForRelay(301).size)
    }

    @Test fun olderStatusRevisionCannotReactivateCancelledIncident() {
        val store = EmergencyRelayStore()
        store.accept(packet(status = EmergencyStatus.CANCELLED, revision = 2), 300)
        store.accept(packet(status = EmergencyStatus.ACTIVE, revision = 1), 301)
        assertEquals(EmergencyStatus.CANCELLED, store.get("sos-1")?.status)
    }

    @Test fun rejectsExpiredPackets() {
        val store = EmergencyRelayStore()
        assertFalse(store.accept(packet(), 10_000))
        assertNull(store.get("sos-1"))
    }

    @Test fun forwardedPacketIncrementsHopCount() {
        val forwarded = packet().forwarded()
        assertEquals(1, forwarded.hopCount)
        assertEquals(0, packet().hopCount)
    }
}
