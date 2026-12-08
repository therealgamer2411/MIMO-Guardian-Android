package com.stackcore.mimoguardian.intelligence

import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Native streaming intelligence pipeline. Sensor values are observations, not diagnoses.
 * Confidence is an evidence score for triage only and must never be displayed as accuracy.
 */
enum class GuardianState { MONITORING, SUSPICIOUS, POTENTIAL_FALL, VERIFYING, PATIENT_INTERVIEW, CONFIRMED_EMERGENCY, REPORTING, MEDICAL_ASSISTANCE }
enum class IncidentKind { NONE, FALL, IMPACT, POSSIBLE_VEHICLE_EVENT, UNKNOWN }
data class SensorFrame(
    val elapsedMs: Long,
    val ax: Double, val ay: Double, val az: Double,
    val gx: Double? = null, val gy: Double? = null, val gz: Double? = null,
    val speedMetersPerSecond: Double? = null
)
data class GuardianFeatures(
    val accelerationG: Double, val jerkGPerSecond: Double, val angularVelocity: Double,
    val stillness: Boolean, val peakImpactG: Double, val speedMetersPerSecond: Double?
)
data class Evidence(val key: String, val weight: Double, val supports: Boolean)
data class IntelligenceSnapshot(
    val state: GuardianState, val kind: IncidentKind, val confidence: Double,
    val features: GuardianFeatures, val evidence: List<Evidence>, val timestampMs: Long,
    val reason: String
)

/** Small bounded filters; each instance belongs to one sensor stream. */
class MovingAverage(private val capacity: Int = 5) {
    private val values = ArrayDeque<Double>()
    init { require(capacity > 0) }
    fun add(value: Double): Double { values.addLast(value); if (values.size > capacity) values.removeFirst(); return values.average() }
    fun reset() = values.clear()
}
class MedianFilter(private val capacity: Int = 5) {
    private val values = ArrayDeque<Double>()
    init { require(capacity > 0) }
    fun add(value: Double): Double { values.addLast(value); if (values.size > capacity) values.removeFirst(); return values.sorted()[values.size / 2] }
    fun reset() = values.clear()
}
class LowPassFilter(private val alpha: Double = 0.18) {
    private var value: Double? = null
    init { require(alpha in 0.0..1.0) }
    fun add(input: Double): Double { val old=value; val next=if(old==null) input else alpha*input+(1-alpha)*old; value=next; return next }
    fun reset() { value=null }
}

/**
 * Sensor fusion + feature extraction + evidence/confidence + deterministic incident FSM.
 * Automatic emergency publication is deliberately NOT performed here; the service owns
 * confirmation, cancellation, idempotency and dispatch.
 */
class GuardianIntelligenceEngine(
    private val impactThresholdG: Double = 2.6,
    private val suspiciousThreshold: Double = 0.42,
    private val confirmationThreshold: Double = 0.86,
    private val staleGapMs: Long = 1_500
) {
    private val accelerationFilter = MedianFilter(5)
    private val jerkFilter = MovingAverage(4)
    private var previousMagnitude: Double? = null
    private var previousAt: Long? = null
    private var peakImpact = 0.0
    private var stillSince: Long? = null
    private var lastFrameAt: Long? = null
    private var state = GuardianState.MONITORING
    private var kind = IncidentKind.NONE
    private val timeline = ArrayDeque<IntelligenceSnapshot>()

    init {
        require(impactThresholdG > 1.0)
        require(suspiciousThreshold in 0.0..1.0 && confirmationThreshold in 0.0..1.0)
        require(staleGapMs > 0)
    }

    @Synchronized
    fun ingest(frame: SensorFrame): IntelligenceSnapshot {
        require(frame.elapsedMs >= 0)
        val last = lastFrameAt
        if (last != null && (frame.elapsedMs <= last || frame.elapsedMs - last > staleGapMs)) resetTransient()
        lastFrameAt = frame.elapsedMs

        val raw = sqrt(frame.ax*frame.ax + frame.ay*frame.ay + frame.az*frame.az) / 9.80665
        val magnitude = accelerationFilter.add(raw)
        val dt = previousAt?.let { (frame.elapsedMs-it).coerceAtLeast(1L) / 1000.0 } ?: 0.0
        val jerk = if (dt > 0) abs(magnitude-(previousMagnitude ?: magnitude))/dt else 0.0
        val smoothedJerk = jerkFilter.add(jerk)
        previousMagnitude=magnitude; previousAt=frame.elapsedMs

        val gyro = if (frame.gx != null && frame.gy != null && frame.gz != null)
            sqrt(frame.gx*frame.gx+frame.gy*frame.gy+frame.gz*frame.gz) else 0.0
        val still = abs(magnitude-1.0) < 0.18 && gyro < 0.55
        if (still) { if (stillSince == null) stillSince=frame.elapsedMs } else stillSince=null
        if (magnitude >= impactThresholdG) peakImpact=maxOf(peakImpact,magnitude)

        val evidence = buildList {
            add(Evidence("impact", 0.30, peakImpact >= impactThresholdG))
            add(Evidence("jerk", 0.15, smoothedJerk >= 8.0))
            add(Evidence("rotation", 0.15, gyro >= 1.0))
            add(Evidence("post_event_stillness", 0.25, (stillSince?.let { frame.elapsedMs-it >= 1_500 } ?: false) && peakImpact >= impactThresholdG))
            add(Evidence("mobility_speed", 0.15, (frame.speedMetersPerSecond ?: 0.0) >= 5.0 && peakImpact >= 1.8))
        }
        val positive = evidence.filter { it.supports }.sumOf { it.weight }
        val negative = if (peakImpact < impactThresholdG && smoothedJerk < 4.0) 0.12 else 0.0
        val confidence = (positive-negative).coerceIn(0.0,1.0)

        kind = when {
            peakImpact >= impactThresholdG -> IncidentKind.FALL
            (frame.speedMetersPerSecond ?: 0.0) >= 5.0 && smoothedJerk >= 8.0 -> IncidentKind.POSSIBLE_VEHICLE_EVENT
            smoothedJerk >= 8.0 -> IncidentKind.IMPACT
            else -> IncidentKind.NONE
        }
        state = when {
            confidence >= confirmationThreshold && still && kind != IncidentKind.NONE -> GuardianState.PATIENT_INTERVIEW
            confidence >= suspiciousThreshold && kind != IncidentKind.NONE -> GuardianState.VERIFYING
            confidence > 0.0 -> GuardianState.SUSPICIOUS
            else -> GuardianState.MONITORING
        }
        val features = GuardianFeatures(magnitude, smoothedJerk, gyro, still, peakImpact, frame.speedMetersPerSecond)
        val snapshot = IntelligenceSnapshot(state,kind,confidence,features,evidence,frame.elapsedMs,
            "Evidence score only; requires user confirmation and contextual validation.")
        timeline.addLast(snapshot); while(timeline.size>240) timeline.removeFirst()
        return snapshot
    }

    @Synchronized fun recentTimeline(): List<IntelligenceSnapshot> = timeline.toList()
    @Synchronized fun resetIncident() {
        resetTransient(); state=GuardianState.MONITORING; kind=IncidentKind.NONE; peakImpact=0.0
    }
    private fun resetTransient() {
        accelerationFilter.reset(); jerkFilter.reset(); previousMagnitude=null; previousAt=null
        stillSince=null; peakImpact=0.0
    }
}
