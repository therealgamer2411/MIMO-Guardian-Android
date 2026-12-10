package com.stackcore.mimoguardian.voice

import ai.moonshine.voice.JNI
import ai.moonshine.voice.Transcriber
import ai.moonshine.voice.TranscriptEvent
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import java.io.Closeable
import java.io.File
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.max

/**
 * Owns the only microphone session and optionally fans PCM frames out to Moonshine
 * (speech) and YAMNet (acoustic events). Enrollment disables speech recognition because
 * speaker-vector extraction uses raw PCM and does not need Moonshine.
 */
internal class SharedAudioTranscriber(
    context: Context,
    private val modelRootPath: String,
    private val useDistressKeyterms: Boolean,
    private val enableAcousticEvents: Boolean,
    private val enableSpeechRecognition: Boolean = true,
    private val onAudioFrame: (FloatArray) -> Unit = {},
    private val onPartialText: (String) -> Unit,
    private val onCompletedLine: (ai.moonshine.voice.TranscriptLine) -> Unit,
    private val onAcousticEvidence: (String, Float) -> Unit,
    private val onStatus: (String) -> Unit,
    private val onError: (Throwable) -> Unit
) : Closeable {
    private val appContext = context.applicationContext
    private val running = AtomicBoolean(false)
    private val cleanupStarted = AtomicBoolean(false)
    private val acousticPending = AtomicBoolean(false)
    private val acousticWorker: ExecutorService = Executors.newSingleThreadExecutor { task ->
        Thread(task, "mimo-yamnet-inference").apply { isDaemon = true }
    }
    private val evidenceWindow = AcousticEvidenceWindow()
    private var transcriber: Transcriber? = null
    private var recorder: AudioRecord? = null
    private var captureThread: Thread? = null
    private var yamnet: YamnetSoundEventClassifier? = null
    private var window = FloatArray(YamnetSoundEventClassifier.WINDOW_SAMPLES)
    private var windowCount = 0

    val acousticAvailable: Boolean
        get() = yamnet != null
    @Volatile private var lastAcousticCallbackAt = 0L

    fun start() {
        check(running.compareAndSet(false, true)) { "Shared audio pipeline is already running." }
        try {
            if (enableSpeechRecognition) {
                onStatus("تحميل محرك فهم الكلام العربي...")
                val speechModelDirectory = File(modelRootPath, "stt-ar-2")
                    .takeIf { it.isDirectory } ?: File(modelRootPath)
                val speech = Transcriber()
                speech.loadFromFiles(speechModelDirectory.absolutePath, JNI.MOONSHINE_MODEL_ARCH_TINY_STREAMING)
                if (useDistressKeyterms) speech.setKeyterms(DISTRESS_KEYTERMS)
                speech.addListener { event ->
                    if (!running.get()) return@addListener
                    when (event) {
                        is TranscriptEvent.LineTextChanged -> {
                            event.line.text?.takeIf { it.isNotBlank() }?.let(onPartialText)
                        }
                        is TranscriptEvent.LineCompleted -> onCompletedLine(event.line)
                        is TranscriptEvent.Error -> onError(event.cause)
                    }
                }
                transcriber = speech
                speech.start()
            } else {
                onStatus("تهيئة الميكروفون لتسجيل بصمة الصوت مباشرة...")
            }

            if (enableAcousticEvents) {
                runCatching {
                    yamnet = YamnetSoundEventClassifier(appContext)
                    onStatus("محرك الكلام وتحليل الأصوات يعملان على تدفق ميكروفون واحد.")
                }.onFailure {
                    onStatus("تعذر تحميل مصنف الأصوات؛ سيستمر التعرف على الكلام وحده.")
                }
            }

            val (audioRecord, sampleRate) = createRecorder()
            recorder = audioRecord
            audioRecord.startRecording()
            check(audioRecord.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                "تعذر بدء تسجيل الميكروفون."
            }
            captureThread = Thread(
                { captureLoop(audioRecord, sampleRate) },
                "mimo-shared-microphone"
            ).apply {
                isDaemon = true
                start()
            }
        } catch (error: Throwable) {
            running.set(false)
            stop()
            throw error
        }
    }

    private fun createRecorder(): Pair<AudioRecord, Int> {
        val rates = intArrayOf(16_000, 44_100, 48_000)
        var lastError: Throwable? = null
        for (rate in rates) {
            val minBytes = AudioRecord.getMinBufferSize(
                rate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            )
            if (minBytes <= 0) continue
            val bufferBytes = max(minBytes * 2, rate / 5 * 2)
            try {
                val audioFormat = AudioFormat.Builder()
                    .setSampleRate(rate)
                    .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .build()
                val candidate = AudioRecord.Builder()
                    .setAudioSource(MediaRecorder.AudioSource.MIC)
                    .setAudioFormat(audioFormat)
                    .setBufferSizeInBytes(bufferBytes)
                    .build()
                if (candidate.state == AudioRecord.STATE_INITIALIZED) return candidate to rate
                candidate.release()
            } catch (error: Throwable) {
                lastError = error
            }
        }
        throw IllegalStateException("الهاتف لم يتمكن من تهيئة الميكروفون بدقة مناسبة.", lastError)
    }

    private fun captureLoop(audioRecord: AudioRecord, inputRate: Int) {
        val shortBuffer = ShortArray(max(1_600, inputRate / 10))
        val resampler = if (inputRate == TARGET_RATE) null
            else StreamingLinearResampler(inputRate, TARGET_RATE)
        try {
            while (running.get() && !Thread.currentThread().isInterrupted) {
                val count = audioRecord.read(shortBuffer, 0, shortBuffer.size, AudioRecord.READ_BLOCKING)
                if (count < 0) {
                    throw IllegalStateException("فشل التقاط الصوت من الميكروفون (AudioRecord: $count).")
                }
                if (count == 0) continue

                val source = FloatArray(count) { shortBuffer[it] / 32768.0f }
                val pcm16k = resampler?.process(source) ?: source
                if (pcm16k.isEmpty()) continue

                // Enrollment can consume the same local PCM stream without waiting for ASR.
                onAudioFrame(pcm16k)
                // Both models receive the same captured samples; no second AudioRecord is opened.
                transcriber?.addAudio(pcm16k, TARGET_RATE)
                feedYamnet(pcm16k)
            }
        } catch (error: Throwable) {
            if (running.get() && error !is InterruptedException) {
                running.set(false)
                onError(error)
            }
        }
    }

    private fun feedYamnet(samples: FloatArray) {
        if (yamnet == null) return
        var offset = 0
        while (offset < samples.size) {
            val count = minOf(window.size - windowCount, samples.size - offset)
            System.arraycopy(samples, offset, window, windowCount, count)
            windowCount += count
            offset += count
            if (windowCount == window.size) {
                val snapshot = window.copyOf()
                scheduleClassification(snapshot)
                val hop = YamnetSoundEventClassifier.HOP_SAMPLES
                System.arraycopy(window, hop, window, 0, window.size - hop)
                windowCount = window.size - hop
            }
        }
    }

    private fun scheduleClassification(samples: FloatArray) {
        if (!acousticPending.compareAndSet(false, true)) return
        try {
            acousticWorker.execute {
                try {
                    val scores = yamnet?.classify(samples).orEmpty()
                    if (evidenceWindow.observe(scores)) {
                        val cue = scores
                            .filter { it.label.trim().lowercase() in AcousticEvidenceWindow.TARGET_LABELS }
                            .maxByOrNull { it.score }
                        if (cue != null) {
                            val now = System.currentTimeMillis()
                            if (now - lastAcousticCallbackAt >= ACOUSTIC_CALLBACK_COOLDOWN_MS) {
                                lastAcousticCallbackAt = now
                                onAcousticEvidence(cue.label, cue.score)
                            }
                        }
                    }
                } catch (error: Throwable) {
                    onStatus("تعذر تحليل نافذة صوتية؛ يستمر التعرف على الكلام: ${error.message ?: "خطأ"}")
                } finally {
                    acousticPending.set(false)
                }
            }
        } catch (_: Exception) {
            acousticPending.set(false)
        }
    }

    /**
     * Stop the recorder first. If native speech inference does not return quickly,
     * hand cleanup to a daemon waiter instead of closing a Transcriber still in use.
     * This keeps the caller responsive without risking a native use-after-close.
     */
    fun stop() {
        if (!cleanupStarted.compareAndSet(false, true)) return
        running.set(false)

        val activeRecorder = recorder
        recorder = null
        runCatching {
            if (activeRecorder?.recordingState == AudioRecord.RECORDSTATE_RECORDING) activeRecorder.stop()
        }

        val thread = captureThread
        captureThread = null
        if (thread != null) {
            if (thread !== Thread.currentThread()) {
                runCatching { thread.join(CAPTURE_JOIN_TIMEOUT_MS) }
            }
            if (thread.isAlive) {
                Thread({
                    var interrupted = false
                    while (thread.isAlive) {
                        try {
                            thread.join()
                        } catch (_: InterruptedException) {
                            interrupted = true
                        }
                    }
                    releaseAndClose(activeRecorder)
                    if (interrupted) Thread.currentThread().interrupt()
                }, "mimo-audio-deferred-cleanup").apply {
                    isDaemon = true
                    start()
                }
                return
            }
        }
        releaseAndClose(activeRecorder)
    }

    private fun releaseAndClose(activeRecorder: AudioRecord?) {
        runCatching { activeRecorder?.release() }
        runCatching { transcriber?.stop() }
        runCatching { transcriber?.close() }
        transcriber = null

        // Queue model disposal behind any in-flight inference before shutting the worker down.
        runCatching {
            acousticWorker.execute {
                runCatching { yamnet?.close() }
                yamnet = null
            }
        }
        acousticWorker.shutdown()
        runCatching { acousticWorker.awaitTermination(ACOUSTIC_CLOSE_TIMEOUT_MS, TimeUnit.MILLISECONDS) }
        evidenceWindow.reset()
    }

    override fun close() = stop()

    companion object {
        private const val TARGET_RATE = 16_000
        private const val CAPTURE_JOIN_TIMEOUT_MS = 2_000L
        private const val ACOUSTIC_CLOSE_TIMEOUT_MS = 2_000L
        private const val ACOUSTIC_CALLBACK_COOLDOWN_MS = 12_000L
        private val DISTRESS_KEYTERMS = listOf(
            "الحقوني", "الحقني", "حد يلحقني", "ساعدوني", "ساعدني",
            "انقذوني", "انقذني", "استغاثة", "استغاثه", "نجدة", "نجده",
            "انا في خطر", "انا بخطر", "محتاج مساعدة", "مش قادر",
            "مش قادر اتحرك", "اسعفوني", "اسعفني", "الاسعاف",
            "طوارئ", "طارئ", "sos", "help", "emergency"
        )
    }
}
