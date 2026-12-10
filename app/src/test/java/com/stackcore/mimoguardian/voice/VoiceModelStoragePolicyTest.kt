package com.stackcore.mimoguardian.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceModelStoragePolicyTest {
    @Test
    fun requiredSpaceIncludesTwentyPercentAndSafetyReserve() {
        val modelBytes = 100L * 1024L * 1024L
        assertEquals(
            modelBytes + 20L * 1024L * 1024L + 32L * 1024L * 1024L,
            VoiceModelStoragePolicy.requiredWithReserve(modelBytes)
        )
    }

    @Test
    fun acceptsExactlyTheMeasuredRequirement() {
        val required = VoiceModelStoragePolicy.requiredWithReserve(500L * 1024L * 1024L)
        assertTrue(VoiceModelStoragePolicy.hasEnoughSpace(required, required))
    }

    @Test
    fun rejectsStorageBelowTheMeasuredRequirement() {
        val required = VoiceModelStoragePolicy.requiredWithReserve(500L * 1024L * 1024L)
        assertFalse(VoiceModelStoragePolicy.hasEnoughSpace(required - 1L, required))
    }

    @Test
    fun acceptsMoreThanTheMeasuredRequirement() {
        val required = VoiceModelStoragePolicy.requiredWithReserve(500L * 1024L * 1024L)
        assertTrue(VoiceModelStoragePolicy.hasEnoughSpace(required + 64L * 1024L * 1024L, required))
    }

    @Test
    fun storageWarningShowsMeasuredRequirementAndOfflineBehavior() {
        val message = VoiceModelStoragePolicy.insufficientStorageMessage(
            100L * 1024L * 1024L,
            552L * 1024L * 1024L
        )
        assertTrue(message.contains("100MB"))
        assertTrue(message.contains("552MB"))
        assertTrue(message.contains("لن يتم تنزيل"))
    }
}
