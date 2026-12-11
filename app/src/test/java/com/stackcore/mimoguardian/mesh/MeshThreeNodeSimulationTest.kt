package com.stackcore.mimoguardian.mesh

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Deterministic three-node simulation. It exercises application-level
 * store-and-forward semantics without requiring physical radios or internet.
 */
class MeshThreeNodeSimulationTest {
    private fun originPacket() = EmergencyPacket(
        sosId = "simulation-sos-001",
        originId = "origin-A",
        kind = EmergencyKind.MANUAL_SOS,
        createdAtEpochMs = 1_000,
        expiresAtEpochMs = 100_000,
        maxHops = 8
    )

    @Test
    fun offlineRelayStoresThenForwardsToThirdNode() {
        val origin = EmergencyRelayStore()
        val relay = EmergencyRelayStore()
        val destination = EmergencyRelayStore()

        val initial = originPacket()
        assertTrue(origin.accept(initial, 1_001))

        // Node B receives the alert while node C is unreachable.
        assertTrue(relay.accept(initial.forwarded(), 1_002))
        assertEquals(1, relay.get(initial.sosId)?.hopCount)
        assertEquals(1, relay.pendingForRelay(1_003).size)
        assertNullPacket(destination.get(initial.sosId))

        // C reconnects later. B forwards the durable stored snapshot.
        val forwardedByB = relay.pendingForRelay(1_004).single().forwarded()
        assertTrue(destination.accept(forwardedByB, 1_005))
        assertEquals(2, destination.get(initial.sosId)?.hopCount)
        assertEquals(initial.sosId, destination.get(initial.sosId)?.sosId)
    }

    @Test
    fun duplicateAtRelayDoesNotCreateSecondAlertOrExtraHop() {
        val relay = EmergencyRelayStore()
        val incoming = originPacket().forwarded()

        assertTrue(relay.accept(incoming, 1_010))
        assertFalse(relay.accept(incoming, 1_011))
        assertEquals(1, relay.get(incoming.sosId)?.hopCount)
    }

    @Test
    fun cancellationPropagatesAcrossTwoRelayHops() {
        val nodeB = EmergencyRelayStore()
        val nodeC = EmergencyRelayStore()
        val active = originPacket()

        nodeB.accept(active.forwarded(), 1_020)
        assertTrue(nodeC.accept(active.forwarded().forwarded(), 1_021))
        assertEquals(EmergencyStatus.ACTIVE, nodeC.get(active.sosId)?.status)

        val cancelledAtOrigin = active.copy(
            status = EmergencyStatus.CANCELLED,
            revision = 1,
            updatedAtEpochMs = 1_030
        )
        nodeB.accept(cancelledAtOrigin.copy(hopCount = 1), 1_031)
        val forwardedCancellation = nodeB.pendingForRelay(1_032).single().forwarded()

        assertFalse(nodeC.accept(forwardedCancellation, 1_033))
        assertEquals(EmergencyStatus.CANCELLED, nodeC.get(active.sosId)?.status)
        assertEquals(2, nodeC.get(active.sosId)?.hopCount)
    }

    private fun assertNullPacket(packet: EmergencyPacket?) {
        assertEquals(null, packet)
    }
}
