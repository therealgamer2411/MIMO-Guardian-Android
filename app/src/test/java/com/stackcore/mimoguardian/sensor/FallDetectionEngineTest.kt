package com.stackcore.mimoguardian.sensor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FallDetectionEngineTest {
    private fun sample(engine: FallDetectionEngine, g: Float, at: Long) =
        engine.onAcceleration(0f, 0f, g * 9.80665f, at)

    @Test fun requiresFreeFallImpactRotationAndSustainedStillness() {
        val engine = FallDetectionEngine(requiredStillnessMs = 1_000)
        assertNull(sample(engine, 0.2f, 0))
        assertNull(sample(engine, 0.2f, 120))
        engine.onGyroscope(1.8f, 0f, 0f, 200)
        assertNull(sample(engine, 3.5f, 240))
        engine.onGyroscope(0f, 0f, 0f, 300)
        assertNull(sample(engine, 1.0f, 300))
        val candidate = sample(engine, 1.0f, 1_300)
        assertNotNull(candidate)
        assertEquals(240L, candidate?.impactAtElapsedMs)
        assertEquals(1_300L, candidate?.detectedAtElapsedMs)
        assertTrue((candidate?.confidence ?: 0.0) >= 0.78)
    }

    @Test fun rejectsPhoneDropWithoutMeaningfulRotation() {
        val engine = FallDetectionEngine(requiredStillnessMs = 1_000)
        sample(engine, 0.2f, 0)
        sample(engine, 0.2f, 120)
        sample(engine, 3.5f, 240)
        sample(engine, 1.0f, 300)
        for (at in 1_300L..8_300L step 1_000L) {
            assertNull(sample(engine, 1.0f, at))
        }
    }

    @Test fun accelerometerOnlyDeviceUsesLongerConfirmationWindow() {
        val engine = FallDetectionEngine(requiredStillnessMs = 1_000)
        sample(engine, 0.2f, 0)
        sample(engine, 0.2f, 120)
        sample(engine, 6.0f, 240)
        assertNull(sample(engine, 1.0f, 300))
        // The regular gyro window is not enough on a phone without a gyroscope.
        for (at in 1_300L..7_300L step 1_000L) {
            assertNull(sample(engine, 1.0f, at))
        }
        val candidate = sample(engine, 1.0f, 8_300)
        assertNotNull(candidate)
        assertTrue((candidate?.confidence ?: 0.0) >= 0.78)
    }

    @Test fun staleGyroscopeFromBeforeImpactDoesNotBlockAccelerometerOnlyFallback() {
        val engine = FallDetectionEngine(requiredStillnessMs = 1_000)
        // A gyro exists on the device, but its last sample is stale by the impact time.
        engine.onGyroscope(0f, 0f, 0f, 100)
        sample(engine, 0.2f, 0)
        sample(engine, 0.2f, 120)
        sample(engine, 6.0f, 400)
        sample(engine, 1.0f, 500)
        for (at in 1_500L..7_500L step 1_000L) {
            assertNull(sample(engine, 1.0f, at))
        }
        val candidate = sample(engine, 1.0f, 8_500)
        assertNotNull(candidate)
        assertTrue((candidate?.confidence ?: 0.0) >= 0.78)
    }

    @Test fun rejectsImpactWithoutFreeFall() {
        val engine = FallDetectionEngine(requiredStillnessMs = 1_000)
        assertNull(sample(engine, 3.5f, 100))
        assertNull(sample(engine, 1.0f, 200))
        assertNull(sample(engine, 1.0f, 2_000))
    }

    @Test fun movementAfterImpactResetsStillnessWindow() {
        val engine = FallDetectionEngine(requiredStillnessMs = 1_000)
        sample(engine, 0.2f, 0)
        sample(engine, 0.2f, 120)
        sample(engine, 3.2f, 240)
        // The phone rotates rapidly at impact, then settles before the stillness window.
        engine.onGyroscope(0f, 0f, 0f, 300)
        sample(engine, 1.0f, 300)
        sample(engine, 1.0f, 800)
        sample(engine, 2.0f, 900)
        sample(engine, 1.0f, 1_000)
        assertNull(sample(engine, 1.0f, 1_900))
    }

    @Test fun freshRapidRotationAddsFusionEvidence() {
        val engine = FallDetectionEngine(requiredStillnessMs = 1_000)
        sample(engine, 0.2f, 0)
        sample(engine, 0.2f, 120)
        engine.onGyroscope(2.0f, 0f, 0f, 200)
        sample(engine, 3.2f, 240)
        // The device settles after impact; model the gyro dropping before stillness.
        engine.onGyroscope(0f, 0f, 0f, 300)
        sample(engine, 1.0f, 300)
        val candidate = sample(engine, 1.0f, 1_300)
        assertNotNull(candidate)
        assertTrue((candidate?.peakAngularVelocityRadPerSec ?: 0.0) >= 1.5)
    }

    @Test fun outOfOrderGyroscopeSampleCannotEraseRecentRotationEvidence() {
        val engine = FallDetectionEngine(requiredStillnessMs = 1_000)
        sample(engine, 0.2f, 0)
        sample(engine, 0.2f, 120)
        engine.onGyroscope(2.0f, 0f, 0f, 200)
        // A delayed callback from an earlier timestamp must not overwrite the newer sample.
        engine.onGyroscope(0f, 0f, 0f, 150)
        sample(engine, 3.2f, 240)
        engine.onGyroscope(0f, 0f, 0f, 300)
        sample(engine, 1.0f, 300)
        val candidate = sample(engine, 1.0f, 1_300)
        assertNotNull(candidate)
        assertTrue((candidate?.peakAngularVelocityRadPerSec ?: 0.0) >= 1.5)
    }

    @Test fun staleSamplesResetPartialSequence() {
        val engine = FallDetectionEngine(requiredStillnessMs = 1_000)
        sample(engine, 0.2f, 0)
        assertNull(sample(engine, 0.2f, 2_000))
        assertNull(sample(engine, 3.5f, 2_100))
    }
}
