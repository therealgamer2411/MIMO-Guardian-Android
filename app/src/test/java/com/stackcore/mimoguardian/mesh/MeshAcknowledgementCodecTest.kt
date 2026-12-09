package com.stackcore.mimoguardian.mesh

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.json.JSONObject

class MeshAcknowledgementCodecTest {
    @Test
    fun v2CanonicalReceiptIncludesTargetOrigin() {
        val bytes = MeshAcknowledgementCodec.canonicalBytes("sos-1", 3, 100L, "receiver", "origin-A")
        val json = JSONObject(bytes.toString(Charsets.UTF_8))
        assertEquals(2, json.getInt("v"))
        assertEquals("origin-A", json.getString("targetOriginId"))
        assertTrue(MeshAcknowledgementCodec.isAcknowledgement(bytes))
    }

    @Test
    fun receiptSignatureInputChangesWhenTargetOriginChanges() {
        val intended = MeshAcknowledgementCodec.canonicalBytes("sos-1", 3, 100L, "receiver", "origin-A")
        val other = MeshAcknowledgementCodec.canonicalBytes("sos-1", 3, 100L, "receiver", "origin-B")
        assertFalse(intended.contentEquals(other))
    }

    @Test
    fun legacyV1CanonicalBytesRemainUnboundForCompatibility() {
        val bytes = MeshAcknowledgementCodec.canonicalBytes("sos-1", 3, 100L, "receiver", version = 1)
        val json = JSONObject(bytes.toString(Charsets.UTF_8))
        assertEquals(1, json.getInt("v"))
        assertFalse(json.has("targetOriginId"))
        assertNotEquals("origin-A", json.optString("targetOriginId", null))
    }
}