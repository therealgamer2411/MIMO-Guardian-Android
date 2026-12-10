package com.stackcore.mimoguardian.voice

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceModelStoragePolicyTest {
    @Test
    fun acceptsExactlyTheRequiredFreeSpace() {
        assertTrue(VoiceModelStoragePolicy.hasEnoughSpace(VoiceModelStoragePolicy.MINIMUM_FREE_BYTES))
    }

    @Test
    fun rejectsStorageBelowTheRequiredThreshold() {
        assertFalse(VoiceModelStoragePolicy.hasEnoughSpace(VoiceModelStoragePolicy.MINIMUM_FREE_BYTES - 1L))
    }

    @Test
    fun acceptsMoreThanTheRequiredFreeSpace() {
        assertTrue(VoiceModelStoragePolicy.hasEnoughSpace(VoiceModelStoragePolicy.MINIMUM_FREE_BYTES + 64L * 1024L * 1024L))
    }

    @Test
    fun storageWarningExplainsOfflineSetupRequirement() {
        val message = VoiceModelStoragePolicy.insufficientStorageMessage(100L * 1024L * 1024L)
        assertTrue(message.contains("100MB"))
        assertTrue(message.contains("360MB"))
        assertTrue(message.contains("لن يتم تنزيل"))
    }
}
