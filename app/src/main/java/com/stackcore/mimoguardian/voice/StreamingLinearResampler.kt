package com.stackcore.mimoguardian.voice

/**
 * Stateful linear PCM resampler. Keeps the fractional source position and the
 * previous input sample across AudioRecord reads, so output is independent of
 * how the platform splits a continuous stream into chunks.
 *
 * Input and output are mono Float PCM in [-1, 1].
 */
internal class StreamingLinearResampler(
    private val sourceRate: Int,
    private val targetRate: Int
) {
    init {
        require(sourceRate > 0) { "sourceRate must be positive" }
        require(targetRate > 0) { "targetRate must be positive" }
    }

    private var previousSample: Float? = null
    private var totalInputSamples = 0L
    private var nextOutputPosition = 0.0

    @Synchronized
    fun process(input: FloatArray): FloatArray {
        if (input.isEmpty()) return FloatArray(0)
        if (sourceRate == targetRate) {
            totalInputSamples += input.size
            return input.copyOf()
        }

        val previous = previousSample
        val prefixSize = if (previous == null) 0 else 1
        val combined = FloatArray(prefixSize + input.size)
        if (previous != null) combined[0] = previous
        input.copyInto(combined, prefixSize)

        val segmentStart = totalInputSamples - prefixSize
        val segmentEndExclusive = segmentStart + combined.size
        val step = sourceRate.toDouble() / targetRate.toDouble()
        val output = ArrayList<Float>(
            ((input.size.toLong() * targetRate) / sourceRate + 2L).toInt()
        )

        while (nextOutputPosition + 1.0 < segmentEndExclusive.toDouble()) {
            val leftGlobal = kotlin.math.floor(nextOutputPosition).toLong()
            val localLeft = (leftGlobal - segmentStart).toInt()
            if (localLeft < 0 || localLeft + 1 >= combined.size) break

            val fraction = (nextOutputPosition - leftGlobal).toFloat()
            val left = combined[localLeft]
            val right = combined[localLeft + 1]
            output.add(left + (right - left) * fraction)
            nextOutputPosition += step
        }

        previousSample = input.last()
        totalInputSamples += input.size
        return FloatArray(output.size) { output[it] }
    }

    @Synchronized
    fun reset() {
        previousSample = null
        totalInputSamples = 0L
        nextOutputPosition = 0.0
    }
}
