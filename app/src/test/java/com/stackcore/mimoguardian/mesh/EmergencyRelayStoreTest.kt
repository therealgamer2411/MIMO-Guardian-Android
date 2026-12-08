package com.stackcore.mimoguardian.mesh

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EmergencyRelayStoreTest {
    @Test fun acceptsFirstEmergencyOnlyOnce() {
        val store = EmergencyRelayStore()
        val packet = EmergencyPacket(
            sosId = "sos-1", originId = "device-a",
            kind = EmergencyKind.POSSIBLE_FALL,
            createdAtEpochMs = 100, expiresAtEpochMs = 10_000
        )
        assertTrue(store.accept(packet, 200))
        assertFalse(store.accept(packet, 201))
    }

    @Test fun newerLocationReplacesOlderLocation() {
        val store = EmergencyRelayStore()
        val base = EmergencyPacket(
            sosId = "sos-2", originId = "device-a",
            kind = EmergencyKind.MANUAL_SOS,
            createdAtEpochMs = 100, expiresAtEpochMs = 10_000,
            location = LocationFix(25.0, 32.0, 20f, 200, 1)
        )
        val update = base.copy(
            hopCount = 1,
            location = LocationFix(25.1, 32.1, 12f, 300, 2)
        )
        assertTrue(store.accept(base, 250))
        assertFalse(store.accept(update, 350))
        assertEquals(2L, store.get("sos-2")?.location?.sequence)
    }

    @Test fun rejectsExpiredPackets() {
        val store = EmergencyRelayStore()
        val packet = EmergencyPacket(
            sosId = "sos-3", originId = "device-a",
            kind = EmergencyKind.OTHER,
            createdAtEpochMs = 100, expiresAtEpochMs = 200
        )
        assertFalse(store.accept(packet, 200))
    }
}
