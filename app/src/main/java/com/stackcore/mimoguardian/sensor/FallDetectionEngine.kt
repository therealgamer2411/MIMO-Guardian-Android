package com.stackcore.mimoguardian.sensor

import kotlin.math.abs
import kotlin.math.sqrt

data class PossibleFallCandidate(
    val impactAtElapsedMs: Long,
    val detectedAtElapsedMs: Long
)

/**
 * Conservative motion heuristic. It reports a possible fall only after a free-fall interval,
 * a high-impact sample, and a sustained near-stationary period. It is not a medical detector.
 */
class FallDetectionEngine(
    private val freeFallThresholdG: Double = 0.55,
    private val impactThresholdG: Double = 2.6,
    private val minimumFreeFallMs: Long = 80,
    private val maximumFreeFallMs: Long = 1_200,
    private val stillnessDeviationG: Double = 0.25,
    private val requiredStillnessMs: Long = 5_000,
    private val postImpactTimeoutMs: Long = 20_000,
    private val cooldownMs: Long = 30_000
) {
    private var freeFallStartedAt: Long? = null
    private var impactAt: Long? = null
    private var stillnessStartedAt: Long? = null
    private var lastSampleAt: Long? = null
    private var cooldownUntil: Long = 0

    init {
        require(freeFallThresholdG in 0.1..0.9)
        require(impactThresholdG in 1.5..8.0)
        require(minimumFreeFallMs > 0 && maximumFreeFallMs > minimumFreeFallMs)
        require(stillnessDeviationG in 0.05..0.8)
        require(requiredStillnessMs >= 500)
        require(postImpactTimeoutMs > requiredStillnessMs)
        require(cooldownMs >= 0)
    }

    /** Feed raw accelerometer values in m/s² and a monotonic elapsed-realtime timestamp. */
    fun onAcceleration(x: Float, y: Float, z: Float, elapsedMs: Long): PossibleFallCandidate? {
        require(elapsedMs >= 0)
        val previous = lastSampleAt
        if (previous != null && elapsedMs - previous > 1_500) resetTransientState()
        lastSampleAt = elapsedMs
        if (elapsedMs < cooldownUntil) return null

        val magnitudeG = sqrt(x.toDouble() * x.toDouble() + y.toDouble() * y.toDouble() + z.toDouble() * z.toDouble()) / GRAVITY_EARTH
        val activeImpactAt = impactAt

        if (activeImpactAt == null) {
            if (magnitudeG < freeFallThresholdG) {
                if (freeFallStartedAt == null) freeFallStartedAt = elapsedMs
                return null
            }

            if (magnitudeG >= impactThresholdG) {
                val freeFallAt = freeFallStartedAt
                if (freeFallAt != null) {
                    val duration = elapsedMs - freeFallAt
                    if (duration in minimumFreeFallMs..maximumFreeFallMs) {
                        impactAt = elapsedMs
                        stillnessStartedAt = null
                    }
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

        if (abs(magnitudeG - 1.0) <= stillnessDeviationG) {
            if (stillnessStartedAt == null) stillnessStartedAt = elapsedMs
            if (elapsedMs - stillnessStartedAt!! >= requiredStillnessMs) {
                val candidate = PossibleFallCandidate(activeImpactAt, elapsedMs)
                resetTransientState()
                cooldownUntil = elapsedMs + cooldownMs
                return candidate
            }
        } else {
            stillnessStartedAt = null
        }
        return null
    }

    fun reset() {
        resetTransientState()
        cooldownUntil = 0
    }

    private fun resetTransientState() {
        freeFallStartedAt = null
        impactAt = null
        stillnessStartedAt = null
    }

    companion object {
        private const val GRAVITY_EARTH = 9.80665
    }
}
