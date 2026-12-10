package com.stackcore.mimoguardian.voice

import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.max
import kotlin.math.sqrt

/**
 * A user-controlled voice memo recorder for owner enrollment.
 * Captures one complete 16 kHz / mono / PCM16 WAV file; inference is performed
 * only after finish() has stopped and released the microphone.
 */
internal class VoiceEnrollmentRecorder(
    context: Context,
    private val onLevel: (Float, Long) -> Unit,
    private val onMaximumDuration: () -> Unit
) {
    private val appContext = context.applicationContext
    private val recording = AtomicBoolean(false)
    private val bytes = ByteArrayOutputStream()
    @Volatile private var recorder: AudioRecord? = null
    @Volatile private var captureThread: Thread? = null
    @Volatile private var startedAt = 0L
    private val finishLock = Any()

    fun start() {
        check(recording.compareAndSet(false, true)) { "التسجيل يعمل بالفعل." }
        val minimum = AudioRecord.getMinBufferSize(
            SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
        )
        check(minimum > 0) { "تعذر تحديد حجم مخزن التسجيل." }
        val audio = AudioRecord.Builder()
            .setAudioSource(MediaRecorder.AudioSource.MIC)
            .setAudioFormat(
                AudioFormat.Builder()
                    .setSampleRate(SAMPLE_RATE)
                    .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .build()
            )
            .setBufferSizeInBytes(max(minimum * 2, SAMPLE_RATE / 5 * 2))
            .build()
        check(audio.state == AudioRecord.STATE_INITIALIZED) {
            audio.release()
            "تعذر تهيئة مسجل الصوت على هذا الهاتف."
        }
        recorder = audio
        startedAt = System.currentTimeMillis()
        try {
            audio.startRecording()
            check(audio.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                "لم يبدأ الميكروفون التسجيل."
            }
        } catch (error: Throwable) {
            recording.set(false)
            recorder = null
            runCatching { audio.release() }
            throw error
        }

        captureThread = Thread({
            val buffer = ShortArray(SAMPLE_RATE / 5)
            var reachedLimit = false
            try {
                while (recording.get()) {
                    val elapsed = System.currentTimeMillis() - startedAt
                    if (elapsed >= MAX_DURATION_MS) {
                        reachedLimit = true
                        break
                    }
                    val count = audio.read(buffer, 0, buffer.size, AudioRecord.READ_BLOCKING)
                    if (count < 0) throw IllegalStateException("فشل قراءة الصوت من الميكروفون: $count")
                    if (count == 0) continue
                    val chunk = ByteArray(count * 2)
                    var sum = 0.0
                    for (i in 0 until count) {
                        val value = buffer[i]
                        chunk[i * 2] = (value.toInt() and 0xff).toByte()
                        chunk[i * 2 + 1] = ((value.toInt() shr 8) and 0xff).toByte()
                        val normalized = value / 32768.0
                        sum += normalized * normalized
                    }
                    synchronized(bytes) { bytes.write(chunk) }
                    onLevel(sqrt(sum / count).toFloat(), System.currentTimeMillis() - startedAt)
                }
            } finally {
                recording.set(false)
                if (reachedLimit) onMaximumDuration()
            }
        }, "mimo-voice-memo").apply {
            isDaemon = true
            start()
        }
    }

    fun finish(): Pair<File, FloatArray> = synchronized(finishLock) {
        recording.set(false)
        val audio = recorder
        recorder = null
        runCatching {
            if (audio?.recordingState == AudioRecord.RECORDSTATE_RECORDING) audio.stop()
        }
        val thread = captureThread
        captureThread = null
        if (thread != null && thread !== Thread.currentThread()) {
            thread.join(3_000L)
            check(!thread.isAlive) { "تعذر إيقاف التسجيل بأمان؛ حاول مرة أخرى." }
        }
        runCatching { audio?.release() }
        val pcm = synchronized(bytes) { bytes.toByteArray() }
        check(pcm.size >= MIN_PCM_BYTES) { "التسجيل قصير جدًا. سجّل ثلاث ثوانٍ على الأقل." }

        val output = File(appContext.cacheDir, "mimo-owner-voice-${System.currentTimeMillis()}.wav")
        FileOutputStream(output).use { stream ->
            stream.write(wavHeader(pcm.size))
            stream.write(pcm)
            stream.fd.sync()
        }
        val samples = FloatArray(pcm.size / 2) { index ->
            val low = pcm[index * 2].toInt() and 0xff
            val high = pcm[index * 2 + 1].toInt()
            (((high shl 8) or low).toShort()).toFloat() / 32768f
        }
        output to samples
    }

    fun cancel() {
        recording.set(false)
        val audio = recorder
        recorder = null
        runCatching {
            if (audio?.recordingState == AudioRecord.RECORDSTATE_RECORDING) audio.stop()
        }
        val thread = captureThread
        captureThread = null
        if (thread != null && thread !== Thread.currentThread()) runCatching { thread.join(2_000L) }
        runCatching { audio?.release() }
        synchronized(bytes) { bytes.reset() }
    }

    private fun wavHeader(dataLength: Int): ByteArray {
        val total = dataLength + 36
        val byteRate = SAMPLE_RATE * CHANNELS * BITS_PER_SAMPLE / 8
        val header = ByteArray(44)
        fun putAscii(offset: Int, value: String) {
            value.toByteArray(Charsets.US_ASCII).copyInto(header, offset)
        }
        fun putInt(offset: Int, value: Int) {
            for (i in 0..3) header[offset + i] = (value ushr (8 * i)).toByte()
        }
        fun putShort(offset: Int, value: Int) {
            header[offset] = value.toByte()
            header[offset + 1] = (value ushr 8).toByte()
        }
        putAscii(0, "RIFF"); putInt(4, total); putAscii(8, "WAVE")
        putAscii(12, "fmt "); putInt(16, 16); putShort(20, 1)
        putShort(22, CHANNELS); putInt(24, SAMPLE_RATE); putInt(28, byteRate)
        putShort(32, CHANNELS * BITS_PER_SAMPLE / 8); putShort(34, BITS_PER_SAMPLE)
        putAscii(36, "data"); putInt(40, dataLength)
        return header
    }

    companion object {
        private const val SAMPLE_RATE = 16_000
        private const val CHANNELS = 1
        private const val BITS_PER_SAMPLE = 16
        private const val MIN_PCM_BYTES = SAMPLE_RATE * 2 * 3
        const val MAX_DURATION_MS = 30_000L
    }
}
