package com.stackcore.mimoguardian.mesh

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MeshTransportDiagnosticsTest {
    @Test
    fun recordsConnectionLifecycleAndPeerCount() {
        val diagnostics = MeshTransportDiagnostics()
        diagnostics.recordConnectionAttempt()
        diagnostics.recordConnected(100)
        diagnostics.recordDisconnected(200)

        val snapshot = diagnostics.snapshot(2)
        assertEquals(1L, snapshot.connectionAttempts)
        assertEquals(1L, snapshot.connectionsEstablished)
        assertEquals(1L, snapshot.disconnections)
        assertEquals(2, snapshot.connectedPeers)
        assertEquals(200L, snapshot.lastPeerEventAtEpochMs)
    }

    @Test
    fun distinguishesTransportAcceptanceFromRemoteReceipt() {
        val diagnostics = MeshTransportDiagnostics()
        diagnostics.recordSendAccepted(120)
        diagnostics.recordReceived(80, 300)

        val snapshot = diagnostics.snapshot(1)
        assertEquals(1L, snapshot.payloadSendRequestsAccepted)
        assertEquals(120L, snapshot.bytesAcceptedForSending)
        assertEquals(1L, snapshot.payloadsReceived)
        assertEquals(80L, snapshot.bytesReceived)
        assertEquals(300L, snapshot.lastPayloadAtEpochMs)
    }

    @Test
    fun recordsFailuresAndNoPeerDropsWithoutClaimingDelivery() {
        val diagnostics = MeshTransportDiagnostics()
        diagnostics.recordSendFailure("temporary failure")
        diagnostics.recordSendDroppedWithoutPeer()
        diagnostics.recordError("radio unavailable")

        val snapshot = diagnostics.snapshot(0)
        assertEquals(1L, snapshot.payloadSendRequestFailures)
        assertEquals(1L, snapshot.sendsDroppedWithoutPeer)
        assertEquals("radio unavailable", snapshot.lastError)
        assertEquals(0L, snapshot.payloadSendRequestsAccepted)
        assertNull(snapshot.lastPayloadAtEpochMs)
    }
}
