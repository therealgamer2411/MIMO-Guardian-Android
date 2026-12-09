package com.stackcore.mimoguardian.voice

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.sin

class StreamingLinearResamplerTest {
    @Test
    fun outputIsIndependentOfInputChunkBoundaries() {
        val input = FloatArray(44_100) { index ->
            sin(2.0 * Math.PI * 440.0 * index / 44_100.0).toFloat()
        }
        val oneChunk = StreamingLinearResampler(44_100, 16_000).process(input)
        val chunkedResampler = StreamingLinearResampler(44_100, 16_000)
        val chunked = ArrayList<Float>()
        var offset = 0
        val chunkSizes = intArrayOf(137, 1_024, 319, 2_048, 73, 4_001)
        var chunkIndex = 0
        while (offset < input.size) {
            val count = minOf(chunkSizes[chunkIndex++ % chunkSizes.size], input.size - offset)
            chunkedResampler.process(input.copyOfRange(offset, offset + count)).forEach { chunked.add(it) }
            offset += count
        }
        assertEquals(oneChunk.size, chunked.size)
        for (index in oneChunk.indices) {
            assertTrue("sample $index differs", abs(oneChunk[index] - chunked[index]) < 1e-6f)
        }
    }

    @Test
    fun producesExpectedLongRunSampleCountWithoutPerChunkLoss() {
        val resampler = StreamingLinearResampler(48_000, 16_000)
        var outputCount = 0
        repeat(100) { outputCount += resampler.process(FloatArray(480)).size }
        assertEquals(16_000, outputCount)
        outputCount += resampler.process(FloatArray(6)).size
        assertEquals(16_002, outputCount)
    }

    @Test
    fun sameRatePassesSamplesThroughExactly() {
        val input = floatArrayOf(-1f, -0.5f, 0f, 0.5f, 1f)
        assertArrayEquals(input, StreamingLinearResampler(16_000, 16_000).process(input), 0f)
    }

    @Test
    fun resetStartsANewIndependentStream() {
        val resampler = StreamingLinearResampler(44_100, 16_000)
        val input = FloatArray(1_000) { it / 1_000f }
        val first = resampler.process(input)
        resampler.reset()
        val second = resampler.process(input)
        assertArrayEquals(first, second, 0f)
    }
}
