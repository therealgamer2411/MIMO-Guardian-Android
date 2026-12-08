package com.stackcore.mimoguardian.mesh

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EmergencyRelayStoreTest {
    private fun packet(
        id: String = "sos-1",
        status: EmergencyStatus = EmergencyStatus.ACTIVE,
        revision: Long = 0,
        location: LocationFix? = null
    ) = EmergencyPacket(
        sosId = id, originId = "device-a",
        kind = EmergencyKind.POSSIBLE_FALL,
        createdAtEpochMs = 100, expiresAtEpochMs = 10_000,
        status = status, revision = revision,
        updatedAtEpochMs = 100 + revision, location = location
    )

    @Test fun acceptsFirstEmergencyOnlyOnce() {
        val store = EmergencyRelayStore()
        assertTrue(store.accept(packet(), 200))
        assertFalse(store.accept(packet(), 201))
    }

    @Test fun newerLocationReplacesOlderLocation() {
        val store = EmergencyRelayStore()
        val first = packet(location = LocationFix(25.0, 32.0, 20f, 200, 1))
        val update = first.copy(
            hopCount = 1,
            location = LocationFix(25.1, 32.1, 12f, 300, 2)
        )
        assertTrue(store.accept(first, 250))
        assertFalse(store.accept(update, 350))
        assertEquals(2L, store.get("sos-1")?.location?.sequence)
    }

    @Test fun staleLocationNeverReplacesNewerLocation() {
        val store = EmergencyRelayStore()
        val newer = packet(location = LocationFix(25.1, 32.1, 8f, 500, 5))
        val stale = packet(location = LocationFix(25.0, 32.0, 30f, 300, 3))
        store.accept(newer, 600)
        store.accept(stale, 601)
        assertEquals(5L, store.get("sos-1")?.location?.sequence)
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
        assertNotNull(forwarded.sosId)
    }
}
