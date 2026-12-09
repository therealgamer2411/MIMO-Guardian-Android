package com.stackcore.mimoguardian.voice

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class YamnetAcousticEvidenceTest {
    @Test
    fun requiresTwoPositiveWindowsOutOfThree() {
        val policy = AcousticEvidenceWindow(threshold = 0.30f)
        val scream = listOf(SoundEventScore("Screaming", 0.80f))
        val silence = listOf(SoundEventScore("Silence", 0.99f))

        assertFalse(policy.observe(scream))
        assertTrue(policy.observe(scream))
        assertTrue(policy.observe(silence))
    }

    @Test
    fun isolatedFalsePositiveDoesNotBecomeEvidence() {
        val policy = AcousticEvidenceWindow()
        val scream = listOf(SoundEventScore("Screaming", 0.80f))
        val ordinary = listOf(SoundEventScore("Speech", 0.90f))

        assertFalse(policy.observe(scream))
        assertFalse(policy.observe(ordinary))
        assertFalse(policy.observe(ordinary))
    }

    @Test
    fun belowThresholdCueDoesNotCount() {
        val policy = AcousticEvidenceWindow(threshold = 0.30f)
        val weak = listOf(SoundEventScore("Screaming", 0.29f))

        assertFalse(policy.observe(weak))
        assertFalse(policy.observe(weak))
    }

    @Test
    fun resetClearsPreviousEvidence() {
        val policy = AcousticEvidenceWindow()
        val scream = listOf(SoundEventScore("Screaming", 0.80f))

        assertFalse(policy.observe(scream))
        policy.reset()
        assertFalse(policy.observe(scream))
    }
}
