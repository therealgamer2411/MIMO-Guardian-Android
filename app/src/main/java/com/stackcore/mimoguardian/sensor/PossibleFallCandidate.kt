package com.stackcore.mimoguardian.sensor

/** Sensor-derived evidence passed from the detector to the emergency decision workflow. */
data class PossibleFallCandidate(
    val impactAtElapsedMs: Long,
    val detectedAtElapsedMs: Long,
    val confidence: Double,
    val peakImpactG: Double,
    val peakAngularVelocityRadPerSec: Double,
    val freeFallDurationMs: Long,
    val stillnessDurationMs: Long
)
