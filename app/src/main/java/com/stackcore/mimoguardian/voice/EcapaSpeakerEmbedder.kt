package com.stackcore.mimoguardian.voice

import android.content.Context
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import java.io.File
import java.nio.FloatBuffer
import kotlin.math.*

/**
 * Local ECAPA-TDNN speaker embedding. Input frontend follows the documented
 * 3D-Speaker Kaldi-style 16 kHz fbank recipe; output is a 192-D embedding.
 */
internal class EcapaSpeakerEmbedder(context: Context) : AutoCloseable {
    private val env = OrtEnvironment.getEnvironment()
    private val modelFile = File(context.noBackupFilesDir, "ecapa-tdnn-3dspeaker.onnx")
    private val session: OrtSession

    init {
        if (!modelFile.isFile || modelFile.length() != MODEL_BYTES) {
            context.assets.open("voice_models/ecapa-tdnn.onnx").use { input ->
                val temp = File(modelFile.parentFile, modelFile.name + ".part")
                temp.outputStream().buffered().use { output -> input.copyTo(output) }
                check(temp.length() == MODEL_BYTES) { "ملف نموذج ECAPA غير مكتمل." }
                check(temp.renameTo(modelFile)) { "تعذر تثبيت نموذج ECAPA." }
            }
        }
        val options = OrtSession.SessionOptions().apply {
            setIntraOpNumThreads(2)
            setInterOpNumThreads(1)
        }
        session = env.createSession(modelFile.absolutePath, options)
        options.close()
        require(session.inputNames.contains("feature")) { "اسم مدخل نموذج ECAPA غير متوقع." }
        require(session.outputNames.contains("embedding")) { "اسم مخرج نموذج ECAPA غير متوقع." }
    }

    @Synchronized
    fun embed(audio16k: FloatArray): FloatArray {
        require(audio16k.size >= SAMPLE_RATE * MIN_SECONDS) {
            "سجّل 3.6 ثوانٍ على الأقل من الكلام الواضح."
        }
        val features = MelFrontend.compute(audio16k)
        val flat = FloatArray(FRAMES * MEL_BINS)
        for (t in 0 until FRAMES) {
            val row = features[t]
            for (m in 0 until MEL_BINS) flat[t * MEL_BINS + m] = row[m]
        }
        OnnxTensor.createTensor(env, FloatBuffer.wrap(flat), longArrayOf(1, FRAMES.toLong(), MEL_BINS.toLong())).use { tensor ->
            session.run(mapOf("feature" to tensor)).use { result ->
                val raw = result.get("embedding").orElseThrow().value
                val vector = when (raw) {
                    is Array<*> -> {
                        val batch = raw[0]
                        when (batch) {
                            is FloatArray -> batch
                            is Array<*> -> FloatArray((batch as Array<*>).size) { (batch[it] as Number).toFloat() }
                            else -> error("صيغة متجه ECAPA غير معروفة.")
                        }
                    }
                    else -> error("لم يُرجع نموذج ECAPA متجهًا.")
                }
                require(vector.size == EMBEDDING_SIZE && vector.all { it.isFinite() }) {
                    "متجه ECAPA غير صالح."
                }
                val norm = sqrt(vector.sumOf { (it * it).toDouble() }).toFloat()
                require(norm > 1e-6f && norm.isFinite()) { "متجه ECAPA فارغ." }
                return FloatArray(vector.size) { vector[it] / norm }
            }
        }
    }

    override fun close() {
        runCatching { session.close() }
    }

    private object MelFrontend {
        private const val WINDOW = 400
        private const val HOP = 160
        private const val FFT = 512
        private val window = DoubleArray(WINDOW) { i ->
            (0.5 - 0.5 * cos(2.0 * PI * i / (WINDOW - 1))).pow(0.85)
        }
        private val bank = buildBank()

        fun compute(samples: FloatArray): Array<FloatArray> {
            val frames = if (samples.size < WINDOW) 0 else 1 + (samples.size - WINDOW) / HOP
            require(frames > 0) { "الصوت أقصر من نافذة التحليل." }
            val all = Array(frames) { FloatArray(MEL_BINS) }
            val re = DoubleArray(FFT)
            val im = DoubleArray(FFT)
            for (frameIndex in 0 until frames) {
                val start = frameIndex * HOP
                var mean = 0.0
                for (i in 0 until WINDOW) mean += samples[start + i]
                mean /= WINDOW
                for (i in 0 until WINDOW) {
                    val current = samples[start + i] - mean
                    val previous = if (i == 0) current else samples[start + i - 1] - mean
                    re[i] = (current - 0.97 * previous) * window[i]
                }
                for (i in WINDOW until FFT) re[i] = 0.0
                im.fill(0.0)
                fft(re, im)
                for (m in 0 until MEL_BINS) {
                    var energy = 0.0
                    for (k in 0..FFT / 2) {
                        val power = re[k] * re[k] + im[k] * im[k]
                        energy += power * bank[m][k]
                    }
                    all[frameIndex][m] = ln(max(energy, 1e-10)).toFloat()
                }
            }
            val means = DoubleArray(MEL_BINS)
            all.forEach { row -> for (m in 0 until MEL_BINS) means[m] += row[m] }
            for (m in 0 until MEL_BINS) means[m] /= frames
            all.forEach { row -> for (m in 0 until MEL_BINS) row[m] = (row[m] - means[m]).toFloat() }

            // Model contract fixes input to 360 frames: truncate excess and zero-pad short tails.
            return Array(FRAMES) { t ->
                if (t < all.size) all[t] else FloatArray(MEL_BINS)
            }
        }

        private fun buildBank(): Array<DoubleArray> {
            fun hzToMel(hz: Double) = 1127.0 * ln(1.0 + hz / 700.0)
            fun melToHz(mel: Double) = 700.0 * (exp(mel / 1127.0) - 1.0)
            val low = hzToMel(20.0)
            val high = hzToMel(7600.0)
            val points = DoubleArray(MEL_BINS + 2) { i ->
                melToHz(low + (high - low) * i / (MEL_BINS + 1))
            }
            val result = Array(MEL_BINS) { DoubleArray(FFT / 2 + 1) }
            val binWidth = SAMPLE_RATE.toDouble() / FFT
            for (m in 0 until MEL_BINS) for (k in 0..FFT / 2) {
                val freq = k * binWidth
                val value = when {
                    freq >= points[m] && freq <= points[m + 1] -> (freq - points[m]) / (points[m + 1] - points[m])
                    freq > points[m + 1] && freq <= points[m + 2] -> (points[m + 2] - freq) / (points[m + 2] - points[m + 1])
                    else -> 0.0
                }
                result[m][k] = max(0.0, value)
            }
            return result
        }

        private fun fft(re: DoubleArray, im: DoubleArray) {
            val n = re.size
            var j = 0
            for (i in 1 until n) {
                var bit = n shr 1
                while ((j and bit) != 0) { j = j xor bit; bit = bit shr 1 }
                j = j xor bit
                if (i < j) {
                    val tr = re[i]; re[i] = re[j]; re[j] = tr
                    val ti = im[i]; im[i] = im[j]; im[j] = ti
                }
            }
            var len = 2
            while (len <= n) {
                val angle = -2.0 * PI / len
                val wr0 = cos(angle); val wi0 = sin(angle)
                var base = 0
                while (base < n) {
                    var wr = 1.0; var wi = 0.0
                    for (k in 0 until len / 2) {
                        val a = base + k; val b = a + len / 2
                        val tr = re[b] * wr - im[b] * wi
                        val ti = re[b] * wi + im[b] * wr
                        re[b] = re[a] - tr; im[b] = im[a] - ti
                        re[a] += tr; im[a] += ti
                        val nextWr = wr * wr0 - wi * wi0
                        wi = wr * wi0 + wi * wr0; wr = nextWr
                    }
                    base += len
                }
                len = len shl 1
            }
        }
    }

    companion object {
        private const val SAMPLE_RATE = 16_000
        private const val MIN_SECONDS = 1.0
        private const val FRAMES = 360
        private const val MEL_BINS = 80
        private const val EMBEDDING_SIZE = 192
        private const val MODEL_BYTES = 83_303_532L
    }
}
