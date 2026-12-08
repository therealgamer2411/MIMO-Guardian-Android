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
    private val impactThresholdG: Double = 2.6,
    private val minimumFreeFallMs: Long = 80,
    private val maximumFreeFallMs: Long = 1_200,
    private val stillnessDeviationG: Double = 0.22,
    private val maximumStillnessAngularVelocity: Double = 0.65,
    private val requiredStillnessMs: Long = 3_000,
    private val postImpactTimeoutMs: Long = 20_000,
    private val cooldownMs: Long = 30_000,
    private val minimumConfidence: Double = 0.72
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
        angularVelocity = sqrt(x.toDouble() * x.toDouble() + y.toDouble() * y.toDouble() + z.toDouble() * z.toDouble())
        lastGyroscopeAt = elapsedMs
        if (impactAt != null) peakAngularVelocity = maxOf(peakAngularVelocity, angularVelocity)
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
                    peakAngularVelocity = currentAngularVelocity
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
            if (stillFor >= requiredStillnessMs) {
                val confidence = calculateConfidence()
                val candidate = if (confidence >= minimumConfidence) {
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
        cooldownUntil = 0L
    }

    private fun calculateConfidence(): Double {
        val freeFallScore = 0.25
        val impactScore = 0.25 + min(0.15, ((peakImpactG - impactThresholdG) / 5.0).coerceAtLeast(0.0))
        // Rotation is captured at impact and during the post-impact window.
        // Do not discard valid impact-time evidence merely because the gyro sample
        // is no longer "fresh" several seconds later when stillness is confirmed.
        val rotationScore = when {
            peakAngularVelocity >= 1.5 -> 0.20
            peakAngularVelocity >= 0.65 -> 0.12
            else -> 0.05
        }
        val stillnessScore = 0.25
        return (freeFallScore + impactScore + rotationScore + stillnessScore).coerceIn(0.0, 1.0)
    }

    private fun resetTransientState() {
        freeFallStartedAt = null
        impactAt = null
        impactFreeFallDuration = 0L
        peakImpactG = 0.0
        peakAngularVelocity = 0.0
        stillnessStartedAt = null
    }

    companion object {
        private const val GRAVITY_EARTH = 9.80665
        private const val GYRO_FRESHNESS_MS = 250L
    }
}
