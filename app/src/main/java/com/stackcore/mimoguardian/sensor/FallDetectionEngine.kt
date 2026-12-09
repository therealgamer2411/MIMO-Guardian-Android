package com.stackcore.mimoguardian.sensor

import kotlin.math.abs
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Streaming, rule-based sensor-fusion detector.
 *
 * Input acceleration is in m/s^2; gyroscope is in rad/s; timestamps are monotonic elapsed ms.
 * A fall candidate requires a free-fall -> impact -> post-impact stillness sequence.
 * Gyroscope contributes rotational evidence and helps reject ordinary phone movement.
 * This is a safety heuristic, not a clinically validated detector.
 */
class FallDetectionEngine(
    private val freeFallThresholdG: Double = 0.55,
    private val impactThresholdG: Double = 3.0,
    private val minimumFreeFallMs: Long = 120,
    private val maximumFreeFallMs: Long = 1_200,
    private val stillnessDeviationG: Double = 0.22,
    private val maximumStillnessAngularVelocity: Double = 0.65,
    private val requiredStillnessMs: Long = 4_500,
    private val postImpactTimeoutMs: Long = 30_000,
    private val cooldownMs: Long = 45_000,
    private val minimumConfidence: Double = 0.78
) {
    private var freeFallStartedAt: Long? = null
    private var impactAt: Long? = null
    private var impactFreeFallDuration = 0L
    private var peakImpactG = 0.0
    private var peakAngularVelocity = 0.0
    private var stillnessStartedAt: Long? = null
    private var lastAccelerationAt: Long? = null
    private var lastGyroscopeAt: Long? = null
    private var angularVelocity = 0.0
    private var gyroscopeObserved = false
    // True only when a gyro sample belongs to the current fall sequence.
    private var impactGyroscopeObserved = false
    private var cooldownUntil = 0L

    init {
        require(freeFallThresholdG in 0.1..0.9)
        require(impactThresholdG in 1.5..8.0)
        require(minimumFreeFallMs > 0 && maximumFreeFallMs > minimumFreeFallMs)
        require(stillnessDeviationG in 0.05..0.8)
        require(maximumStillnessAngularVelocity > 0.0)
        require(requiredStillnessMs >= 500)
        require(postImpactTimeoutMs > requiredStillnessMs)
        require(cooldownMs >= 0)
        require(minimumConfidence in 0.0..1.0)
    }

    /** Gyroscope magnitude in rad/s. A stale gyro sample is ignored by the fusion stage. */
    fun onGyroscope(x: Float, y: Float, z: Float, elapsedMs: Long) {
        require(elapsedMs >= 0)
        // Sensor callbacks can be delayed or reordered under scheduler pressure. Never let
        // an older gyro sample overwrite newer rotational evidence or make it look fresh.
        val previous = lastGyroscopeAt
        if (previous != null && elapsedMs <= previous) return
        val magnitude = sqrt(x.toDouble() * x.toDouble() + y.toDouble() * y.toDouble() + z.toDouble() * z.toDouble())
        if (!magnitude.isFinite()) return
        gyroscopeObserved = true
        angularVelocity = magnitude
        lastGyroscopeAt = elapsedMs
        val activeImpactAt = impactAt
        if (activeImpactAt != null && elapsedMs >= activeImpactAt) {
            impactGyroscopeObserved = true
            peakAngularVelocity = maxOf(peakAngularVelocity, angularVelocity)
        }
    }

    /** Feed raw accelerometer values in m/s² and a monotonic elapsed-realtime timestamp. */
    fun onAcceleration(x: Float, y: Float, z: Float, elapsedMs: Long): PossibleFallCandidate? {
        require(elapsedMs >= 0)
        val previous = lastAccelerationAt
        if (previous != null && (elapsedMs <= previous || elapsedMs - previous > 1_500L)) {
            resetTransientState()
        }
        lastAccelerationAt = elapsedMs
        if (elapsedMs < cooldownUntil) return null

        val magnitudeG = sqrt(
            x.toDouble() * x.toDouble() +
                y.toDouble() * y.toDouble() +
                z.toDouble() * z.toDouble()
        ) / GRAVITY_EARTH
        val gyroFresh = lastGyroscopeAt?.let { elapsedMs - it in 0..GYRO_FRESHNESS_MS } == true
        val currentAngularVelocity = if (gyroFresh) angularVelocity else 0.0

        val activeImpactAt = impactAt
        if (activeImpactAt == null) {
            if (magnitudeG < freeFallThresholdG) {
                if (freeFallStartedAt == null) freeFallStartedAt = elapsedMs
                return null
            }

            if (magnitudeG >= impactThresholdG) {
                val freeFallAt = freeFallStartedAt
                val duration = if (freeFallAt == null) -1L else elapsedMs - freeFallAt
                if (duration in minimumFreeFallMs..maximumFreeFallMs) {
                    impactAt = elapsedMs
                    impactFreeFallDuration = duration
                    peakImpactG = magnitudeG
                    impactGyroscopeObserved = gyroFresh
                    peakAngularVelocity = if (gyroFresh) currentAngularVelocity else 0.0
                    stillnessStartedAt = null
                }
                freeFallStartedAt = null
                return null
            }

            val freeFallAt = freeFallStartedAt
            if (freeFallAt != null && elapsedMs - freeFallAt > maximumFreeFallMs) {
                freeFallStartedAt = null
            }
            return null
        }

        if (elapsedMs - activeImpactAt > postImpactTimeoutMs) {
            resetTransientState()
            cooldownUntil = elapsedMs + cooldownMs
            return null
        }

        peakImpactG = maxOf(peakImpactG, magnitudeG)
        peakAngularVelocity = maxOf(peakAngularVelocity, currentAngularVelocity)

        val accelerationLooksStill = abs(magnitudeG - 1.0) <= stillnessDeviationG
        val rotationLooksStill = !gyroFresh || currentAngularVelocity <= maximumStillnessAngularVelocity
        if (accelerationLooksStill && rotationLooksStill) {
            if (stillnessStartedAt == null) stillnessStartedAt = elapsedMs
            val stillFor = elapsedMs - (stillnessStartedAt ?: elapsedMs)
            // Without a gyroscope, wait for the longer accelerometer-only evidence window
            // instead of discarding the candidate at the normal gyro confirmation time.
            val confirmationStillnessMs = if (impactGyroscopeObserved) {
                requiredStillnessMs
            } else {
                maxOf(requiredStillnessMs, ACCELEROMETER_ONLY_STILLNESS_MS)
            }
            if (stillFor >= confirmationStillnessMs) {
                val rotationEvidence = if (impactGyroscopeObserved) {
                    peakAngularVelocity >= MINIMUM_FALL_ROTATION_RAD_PER_SEC
                } else {
                    // Devices without a gyroscope require a much stronger impact and longer immobility.
                    peakImpactG >= ACCELEROMETER_ONLY_IMPACT_G && stillFor >= ACCELEROMETER_ONLY_STILLNESS_MS
                }
                val confidence = calculateConfidence(stillFor)
                val candidate = if (rotationEvidence && confidence >= minimumConfidence) {
                    PossibleFallCandidate(
                        impactAtElapsedMs = activeImpactAt,
                        detectedAtElapsedMs = elapsedMs,
                        confidence = confidence,
                        peakImpactG = peakImpactG,
                        peakAngularVelocityRadPerSec = peakAngularVelocity,
                        freeFallDurationMs = impactFreeFallDuration,
                        stillnessDurationMs = stillFor
                    )
                } else null
                resetTransientState()
                cooldownUntil = elapsedMs + cooldownMs
                return candidate
            }
        } else {
            // Any meaningful movement restarts the post-impact stillness window.
            stillnessStartedAt = null
        }
        return null
    }

    fun reset() {
        resetTransientState()
        lastAccelerationAt = null
        lastGyroscopeAt = null
        angularVelocity = 0.0
        gyroscopeObserved = false
        impactGyroscopeObserved = false
        cooldownUntil = 0L
    }

    private fun calculateConfidence(stillnessMs: Long): Double {
        val freeFallScore = if (impactFreeFallDuration >= 160L) 0.24 else 0.16
        val impactScore = when {
            peakImpactG >= 4.5 -> 0.28
            peakImpactG >= 3.5 -> 0.24
            peakImpactG >= impactThresholdG -> 0.18
            else -> 0.0
        }
        val rotationScore = when {
            peakAngularVelocity >= 2.0 -> 0.30
            peakAngularVelocity >= 1.3 -> 0.24
            peakAngularVelocity >= MINIMUM_FALL_ROTATION_RAD_PER_SEC -> 0.18
            else -> 0.0
        }
        val stillnessScore = 0.10 + 0.14 * min(1.0, stillnessMs / 4_500.0)
        val accelerometerOnlyBonus = if (
            !impactGyroscopeObserved && peakImpactG >= ACCELEROMETER_ONLY_IMPACT_G &&
            stillnessMs >= ACCELEROMETER_ONLY_STILLNESS_MS
        ) 0.15 else 0.0
        return (freeFallScore + impactScore + rotationScore + stillnessScore + accelerometerOnlyBonus)
            .coerceIn(0.0, 1.0)
    }

    private fun resetTransientState() {
        freeFallStartedAt = null
        impactAt = null
        impactFreeFallDuration = 0L
        peakImpactG = 0.0
        peakAngularVelocity = 0.0
        stillnessStartedAt = null
        impactGyroscopeObserved = false
    }

    companion object {
        private const val GRAVITY_EARTH = 9.80665
        private const val GYRO_FRESHNESS_MS = 250L
        private const val MINIMUM_FALL_ROTATION_RAD_PER_SEC = 1.2
        private const val ACCELEROMETER_ONLY_IMPACT_G = 5.5
        private const val ACCELEROMETER_ONLY_STILLNESS_MS = 8_000L
    }
}
