package com.stackcore.mimoguardian.voice

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceSosPolicyTest {
    @Test
    fun recognizedDistressIsAcceptedWhenBiometricIsMissing() {
        val result = VoiceSosPolicy.assess(true, null)
        assertTrue(result.shouldPublish)
        assertFalse(result.ownerMatched)
    }

    @Test
    fun recognizedDistressIsAcceptedWhenSpeakerDoesNotMatch() {
        val result = VoiceSosPolicy.assess(true, 0.21f)
        assertTrue(result.shouldPublish)
        assertFalse(result.ownerMatched)
    }

    @Test
    fun recognizedDistressIsAcceptedWhenOwnerMatches() {
        val result = VoiceSosPolicy.assess(true, 0.82f)
        assertTrue(result.shouldPublish)
        assertTrue(result.ownerMatched)
    }

    @Test
    fun ordinarySpeechDoesNotCreateVoiceSos() {
        val result = VoiceSosPolicy.assess(false, 0.99f)
        assertFalse(result.shouldPublish)
    }
}
