package com.stackcore.mimoguardian.voice

import ai.moonshine.voice.JNI
import ai.moonshine.voice.TranscriptLine
import android.content.Context
import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer
import org.vosk.SpeakerModel
import java.io.File
import java.io.IOException
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.sqrt

/**
 * Live Arabic ASR is performed by Moonshine Tiny Streaming on-device.
 * Vosk is used only to derive a local speaker vector from completed audio segments.
 */
class VoiceDistressEngine(
    context: Context,
    private val onStatus: (String) -> Unit,
    private val onEnrolled: () -> Unit,
    private val onOwnerDistress: (String, Float) -> Unit,
    private val onListeningChanged: (Boolean) -> Unit = {},
    private val onPartialSpeech: (String) -> Unit = {},
    private val onAcousticEvidence: (String, Float) -> Unit = { _, _ -> }
) {
    private val appContext = context.applicationContext
    private val store = VoiceBiometricStore(appContext)
    private val running = AtomicBoolean(false)
    private val enrollmentVectors = mutableListOf<FloatArray>()
    // Enrollment consumes the microphone PCM stream directly; it never depends on ASR transcripts.
    private val enrollmentAudioBuffer = ArrayList<Float>()
    private var enrollmentVoicedSamples = 0
    private var enrollmentVoicedFrames = 0
    private val enrollmentBufferLock = Any()
    @Volatile private var enrollmentExtractionPending = false
    private val enrollmentCaptureFinished = AtomicBoolean(false)
    private val enrollmentFinishStarted = AtomicBoolean(false)
    @Volatile private var enrollmentRecorder: VoiceEnrollmentRecorder? = null
    @Volatile private var lastEnrollmentProgressAt = 0L
    private var sharedAudio: SharedAudioTranscriber? = null
    private var speakerSpeechModel: Model? = null
    private var speakerModel: SpeakerModel? = null
    private var worker: ExecutorService? = null
    @Volatile private var enrollmentMode = false
    @Volatile private var lastAlertAt = 0L
    @Volatile private var lastHintAt = 0L
    @Volatile private var lastSpeakerExtractionFailure = "لم يُحدد سبب الفشل بعد."

    @Synchronized
    @Throws(IOException::class)
    fun start(
        moonshineModelRootPath: String,
        speakerSpeechModelPath: String,
        speakerModelPath: String,
        enroll: Boolean
    ) {
        stop()
        enrollmentMode = enroll
        enrollmentCaptureFinished.set(false)
        enrollmentFinishStarted.set(false)
        enrollmentRecorder = null
        enrollmentVectors.clear()
        synchronized(enrollmentBufferLock) {
            enrollmentAudioBuffer.clear()
            enrollmentVoicedSamples = 0
            enrollmentVoicedFrames = 0
            enrollmentExtractionPending = false
        }

        try {
            val executor = Executors.newSingleThreadExecutor { runnable ->
                Thread(runnable, "mimo-speaker-verify").apply { isDaemon = true }
            }
            worker = executor
            // During enrollment, open the microphone first. Loading the native Vosk
            // models can take several seconds on mid-range phones, so do it on the
            // speaker worker while PCM capture is already running.
            if (!enroll) {
                speakerSpeechModel = Model(speakerSpeechModelPath)
                speakerModel = SpeakerModel(speakerModelPath)
            }

            if (enroll) {
                running.set(true)
                onStatus("جارٍ تجهيز مسجل الصوت ونموذج بصمة المتحدث...")
                executor.execute {
                    try {
                        speakerSpeechModel = Model(speakerSpeechModelPath)
                        speakerModel = SpeakerModel(speakerModelPath)
                        if (!running.get() || !enrollmentMode) return@execute
                        val recorder = VoiceEnrollmentRecorder(
                            appContext,
                            onLevel = { level, elapsed ->
                                if (running.get() && enrollmentMode && elapsed - lastEnrollmentProgressAt >= 500L) {
                                    lastEnrollmentProgressAt = elapsed
                                    val seconds = (elapsed / 1000L).coerceAtMost(30L)
                                    val levelPercent = (level * 500f).toInt().coerceIn(0, 100)
                                    onStatus("تسجيل صوتك جارٍ • ${seconds} ثانية • مستوى الصوت ${levelPercent}٪")
                                }
                            },
                            onMaximumDuration = { finishEnrollmentRecording() }
                        )
                        enrollmentRecorder = recorder
                        recorder.start()
                        onListeningChanged(true)
                        onStatus("التسجيل جاهز. تحدث بحرية ثم اضغط إيقاف التسجيل وتحليل البصمة.")
                    } catch (error: Exception) {
                        running.set(false)
                        enrollmentMode = false
                        onListeningChanged(false)
                        onStatus("تعذر بدء مسجل الصوت: ${error.message ?: "خطأ غير معروف"}")
                        releaseSpeakerModels()
                    }
                }
                return
            }

            onStatus(
                if (enroll) "يتم تحميل نموذج الصوت العربي المحلي..."
                else "يتم تجهيز محركي الكلام وتحليل الأصوات..."
            )
            val pipeline = SharedAudioTranscriber(
                context = appContext,
                modelRootPath = moonshineModelRootPath,
                useDistressKeyterms = !enroll,
                enableAcousticEvents = !enroll,
                enableSpeechRecognition = !enroll,
                onAudioFrame = { frame ->
                    if (enroll && running.get()) collectEnrollmentAudioFrame(frame, executor)
                },
                onPartialText = { text ->
                    if (running.get() && text.isNotBlank()) onPartialSpeech(text)
                },
                onCompletedLine = { line ->
                    if (running.get()) {
                        runCatching { executor.execute { handleCompletedLine(line) } }
                            .onFailure { onStatus("تعذر معالجة مقطع الصوت: ${it.message ?: "خطأ"}") }
                    }
                },
                onAcousticEvidence = { label, score ->
                    if (running.get() && !enroll) onAcousticEvidence(label, score)
                },
                onStatus = onStatus,
                onError = { error ->
                    if (running.get()) {
                        running.set(false)
                        onListeningChanged(false)
                        onStatus("توقفت المراقبة الصوتية بسبب خطأ: ${error.message ?: "تعذر الوصول إلى الميكروفون"}")
                        runCatching { executor.execute { stop() } }
                    }
                }
            )
            sharedAudio = pipeline
            running.set(true)
            pipeline.start()
            onListeningChanged(true)
            if (enroll) {
                executor.execute {
                    try {
                        speakerSpeechModel = Model(speakerSpeechModelPath)
                        speakerModel = SpeakerModel(speakerModelPath)
                        if (running.get() && enrollmentMode) {
                            onStatus("الميكروفون جاهز. تحدث بشكل طبيعي، ثم أوقف التسجيل عندما تنتهي. سيحلل Vosk العينة كاملة.")
                        }
                    } catch (error: Exception) {
                        if (running.get() && enrollmentMode) {
                            onStatus("تعذر تحميل نموذج بصمة الصوت: ${error.message ?: "خطأ غير معروف"}")
                            stop()
                        }
                    }
                }
            }
            onStatus(
                when {
                    enroll -> "الميكروفون يعمل. سجّل صوتك بشكل طبيعي ثم أوقف التسجيل؛ لن نحذف أجزاء من العينة."
                    pipeline.acousticAvailable -> "المراقبة تعمل محليًا: فهم الكلام وتحليل الأصوات من ميكروفون واحد."
                    else -> "المراقبة تعمل محليًا عبر فهم الكلام؛ مصنف الأصوات غير متاح حاليًا."
                }
            )
        } catch (error: Exception) {
            running.set(false)
            onListeningChanged(false)
            runCatching { sharedAudio?.stop() }
            sharedAudio = null
            releaseSpeakerModels()
            worker?.shutdownNow()
            worker = null
            throw IOException("تعذر تشغيل نموذج الصوت المحلي: ${error.message ?: error.javaClass.simpleName}", error)
        }
    }

    @Synchronized
    fun stop() {
        running.set(false)
        onListeningChanged(false)
        runCatching { enrollmentRecorder?.cancel() }
        enrollmentRecorder = null
        runCatching { sharedAudio?.stop() }
        sharedAudio = null
        val executor = worker
        worker = null
        if (executor != null) {
            // Let any in-flight speaker extraction finish before releasing native Vosk handles.
            runCatching { executor.execute { releaseSpeakerModels() } }
            executor.shutdown()
        } else {
            releaseSpeakerModels()
        }
    }

    /**
     * Called only by the explicit Stop button (or the 30-second safety limit).
     * The complete WAV is finalized first; Vosk receives the whole finished take.
     */
    fun finishEnrollmentRecording() {
        if (!enrollmentMode || !running.get()) return
        if (!enrollmentFinishStarted.compareAndSet(false, true)) return
        val executor = worker ?: return
        onStatus("تم إيقاف التسجيل • جارٍ حفظ المقطع الصوتي...")
        onListeningChanged(false)
        runCatching {
            executor.execute {
                var temporaryWav: File? = null
                try {
                    val recorder = enrollmentRecorder
                        ?: error("مسجل الصوت غير جاهز أو انتهى التسجيل بالفعل.")
                    val (wav, samples) = recorder.finish()
                    temporaryWav = wav
                    enrollmentRecorder = null
                    onStatus("تم حفظ المقطع الكامل • جارٍ تحليل بصمة المتحدث...")
                    processEnrollmentSample(samples)
                } catch (error: Exception) {
                    enrollmentMode = false
                    running.set(false)
                    enrollmentRecorder = null
                    onListeningChanged(false)
                    onStatus("تعذر تحليل التسجيل الصوتي: ${error.message ?: "خطأ غير معروف"}")
                    stop()
                } finally {
                    runCatching { temporaryWav?.delete() }
                }
            }
        }.onFailure {
            enrollmentMode = false
            running.set(false)
            onListeningChanged(false)
            onStatus("تعذر بدء تحليل التسجيل: ${it.message ?: "خطأ"}")
            stop()
        }
    }

    private fun releaseSpeakerModels() {
        runCatching { speakerModel?.close() }
        speakerModel = null
        runCatching { speakerSpeechModel?.close() }
        speakerSpeechModel = null
    }

    private fun handleCompletedLine(line: TranscriptLine) {
        if (!running.get()) return
        val text = (line.text ?: "").normalizeArabic()
        val audio = line.audioData
        if (audio == null || audio.isEmpty()) return

        // Enrollment is handled from raw PCM frames, not transcript completion events.
        if (enrollmentMode) return

        // Do not run the speaker model over ordinary conversation; only examine a completed
        // utterance after Moonshine has recognized a possible distress phrase.
        if (text.isBlank() || !isDistressPhrase(text)) return
        onPartialSpeech(text)

        val speakerVector = extractSpeakerVector(
            audio,
            MIN_DISTRESS_SPEAKER_FRAMES,
            MIN_DISTRESS_AUDIO_SAMPLES
        ) ?: run {
            showHint("تم التقاط عبارة استغاثة، لكن مقطعها قصير للتحقق من صاحب الحساب. أعد العبارة بوضوح أو استخدم زر الاستغاثة اليدوي.")
            return
        }
        if (!running.get()) return

        val score = store.similarity(speakerVector) ?: run {
            onStatus("لا توجد بصمة صوت صالحة لصاحب الحساب. أعد تسجيل بصمتك.")
            return
        }
        if (score < OWNER_MATCH_THRESHOLD) {
            onStatus("تم سماع عبارة استغاثة، لكن الصوت لم يطابق بصمة صاحب الحساب؛ لم يُنشأ بلاغ.")
            return
        }

        val now = System.currentTimeMillis()
        if (now - lastAlertAt < ALERT_COOLDOWN_MS) return
        lastAlertAt = now
        onOwnerDistress(text, score)
    }

    /**
     * Collect microphone PCM on the capture callback, but schedule expensive Vosk
     * inference only once a complete window is available. This avoids queuing hundreds
     * of tiny frame tasks behind a multi-second native inference call.
     */
    private fun collectEnrollmentAudioFrame(frame: FloatArray, executor: ExecutorService) {
        if (!running.get() || !enrollmentMode || enrollmentCaptureFinished.get() || frame.isEmpty()) return

        // A fixed-duration PCM window is not proof that the user spoke. Ignore
        // near-silence/noise and require a minimum amount of voiced audio before
        // scheduling speaker-vector extraction.
        var sumSquares = 0.0
        var peak = 0f
        frame.forEach { value ->
            sumSquares += value.toDouble() * value.toDouble()
            peak = maxOf(peak, kotlin.math.abs(value))
        }
        val rms = sqrt((sumSquares / frame.size).toFloat())
        val voiced = rms >= MIN_ENROLLMENT_VOICE_RMS && peak >= MIN_ENROLLMENT_VOICE_PEAK

        var sample: FloatArray? = null
        var progress: Int? = null
        var rejectedSilentWindow = false
        synchronized(enrollmentBufferLock) {
            // Do not accumulate stale PCM while native speaker extraction is running.
            if (enrollmentExtractionPending) return

            enrollmentAudioBuffer.ensureCapacity(enrollmentAudioBuffer.size + frame.size)
            frame.forEach { enrollmentAudioBuffer.add(it) }
            if (voiced) {
                enrollmentVoicedSamples += frame.size
                enrollmentVoicedFrames++
            }

            if (enrollmentAudioBuffer.size >= MIN_ENROLLMENT_AUDIO_SAMPLES) {
                // This is the complete user-controlled recording, not an endless sequence of samples.
                // The full take is retained until the user stops recording and process it off the capture thread.
                enrollmentCaptureFinished.set(true)
                if (enrollmentVoicedSamples >= MIN_ENROLLMENT_VOICED_SAMPLES &&
                    enrollmentVoicedFrames >= MIN_ENROLLMENT_VOICED_FRAMES
                ) {
                    sample = enrollmentAudioBuffer.toFloatArray()
                    enrollmentExtractionPending = true
                } else {
                    rejectedSilentWindow = true
                }
            } else {
                progress = (enrollmentAudioBuffer.size * 100f / MIN_ENROLLMENT_AUDIO_SAMPLES)
                    .toInt().coerceIn(0, 99)
            }
        }

        if (rejectedSilentWindow) {
            onStatus("لم يلتقط التسجيل كلامًا كافيًا. تحدث بوضوح ثم أعد المحاولة؛ لن نحذف أي جزء من التسجيل.")
            runCatching { executor.execute {
                runCatching { sharedAudio?.stop() }
                onListeningChanged(false)
                stop()
            } }
            return
        }

        val now = System.currentTimeMillis()
        if (progress != null && now - lastEnrollmentProgressAt >= 250L) {
            lastEnrollmentProgressAt = now
            onStatus("الميكروفون يلتقط صوتك — تجميع العينة $progress٪. استمر في الكلام بشكل طبيعي.")
        }
        val readySample = sample ?: return
        onStatus("تم حفظ التسجيل كاملًا — جارٍ فحص إطارات المتحدث ثم استخراج البصمة.")
        try {
            executor.execute {
                try {
                    // Close microphone capture before expensive speaker-model inference.
                    runCatching { sharedAudio?.stop() }
                    onListeningChanged(false)
                    onStatus("انتهى التسجيل. جارٍ تحليل بصمتك في الخلفية…")
                    processEnrollmentSample(readySample)
                } finally {
                    synchronized(enrollmentBufferLock) {
                        enrollmentExtractionPending = false
                        enrollmentAudioBuffer.clear()
                        enrollmentVoicedSamples = 0
                        enrollmentVoicedFrames = 0
                    }
                }
            }
        } catch (error: Exception) {
            synchronized(enrollmentBufferLock) {
                enrollmentExtractionPending = false
                enrollmentAudioBuffer.clear()
                enrollmentVoicedSamples = 0
                enrollmentVoicedFrames = 0
            }
            onStatus("تعذر بدء تحليل عينة الصوت: ${error.message ?: "خطأ"}")
        }
    }

    private fun processEnrollmentSample(sample: FloatArray) {
        if (!running.get() || !enrollmentMode) return
        val vector = extractSpeakerVector(
            sample,
            MIN_ENROLLMENT_SPEAKER_FRAMES,
            MIN_ENROLLMENT_AUDIO_SAMPLES
        )
        if (!running.get() || !enrollmentMode) return

        if (vector == null) {
            enrollmentMode = false
            stop()
            onStatus("تعذر استخراج بصمة المتحدث: " + lastSpeakerExtractionFailure + ". انتهى التسجيل؛ أعد المحاولة بعد مراجعة السبب.")
            return
        }

        if (enrollmentVectors.isEmpty()) enrollmentVectors.add(vector)
        if (enrollmentVectors.size >= VoiceBiometricStore.MIN_ENROLLMENT_UTTERANCES) {
            runCatching { store.save(enrollmentVectors.toList()) }
                .onSuccess {
                    enrollmentMode = false
                    onStatus("اكتمل تسجيل بصمة صاحب الحساب محليًا.")
                    stop()
                    onEnrolled()
                }
                .onFailure {
                    onStatus("فشل حفظ بصمة الصوت: ${it.message ?: "خطأ"}")
                }
        }
    }

    private fun extractSpeakerVector(
        audio: FloatArray,
        minimumFrames: Int,
        minimumAudioSamples: Int
    ): FloatArray? {
        if (audio.size < minimumAudioSamples) {
            lastSpeakerExtractionFailure = "المقطع أقصر من الحد المطلوب (" + audio.size + " عينة)"
            return null
        }
        val speechModel = speakerSpeechModel ?: run {
            lastSpeakerExtractionFailure = "نموذج Vosk الصوتي غير محمّل"
            return null
        }
        val speaker = speakerModel ?: run {
            lastSpeakerExtractionFailure = "نموذج المتحدث vosk-model-spk-0.4 غير محمّل"
            return null
        }
        val recognizer = runCatching { Recognizer(speechModel, SAMPLE_RATE, speaker) }.getOrElse { error ->
            lastSpeakerExtractionFailure = "تعذر تهيئة Recognizer: " + error.javaClass.simpleName + ": " + (error.message ?: "بلا تفاصيل")
            return null
        }
        return try {
            // Enrollment is one continuous six-second sample. Vosk normally finalizes
            // every short pause as a separate utterance; those fragments often contain
            // fewer than its 50 non-silence speaker frames and therefore have no "spk".
            // Extend endpoint delays so the complete enrollment take is evaluated once.
            recognizer.setEndpointerDelays(10f, 10f, 30f)
            val chunkSize = 4_000 // 250 ms at 16 kHz
            val resultJson = mutableListOf<String>()
            var offset = 0
            while (offset < audio.size) {
                val count = minOf(chunkSize, audio.size - offset)
                val chunk = audio.copyOfRange(offset, offset + count)
                // Vosk may finalize an utterance during acceptWaveForm(). Its getResult()
                // can contain the speaker vector; discarding it and reading only the
                // final flush loses valid spk/spk_frames fields.
                if (recognizer.acceptWaveForm(chunk, count)) {
                    runCatching { recognizer.getResult() }
                        .getOrNull()
                        ?.takeIf { it.isNotBlank() }
                        ?.let(resultJson::add)
                }
                offset += count
            }

            // Always flush the remaining audio and inspect this result too.
            runCatching { recognizer.getFinalResult() }
                .getOrNull()
                ?.takeIf { it.isNotBlank() }
                ?.let(resultJson::add)

            var sawSpeakerField = false
            var rejection = "لم يُرجع Vosk حقل spk في نتيجة المقطع"
            for (json in resultJson) {
                val parsed = runCatching { JSONObject(json) }.getOrNull() ?: continue
                // Vosk only emits spk + spk_frames when its internal speaker
                // extractor has enough non-silence frames (MIN_SPK_FEATS = 50).
                // Check that evidence first; never infer frame count from recording duration.
                val frames = parsed.optInt("spk_frames", -1)
                if (frames < minimumFrames) {
                    rejection = if (frames < 0) {
                        "Vosk لم يصدر spk_frames؛ لم تتوفر أدلة كافية لاستخراج بصمة أو تعذر حسابها"
                    } else {
                        "spk_frames=" + frames + "، والحد الأدنى " + minimumFrames
                    }
                    continue
                }
                val values = parsed.optJSONArray("spk") ?: continue
                sawSpeakerField = true
                if (values.length() < MIN_VECTOR_SIZE) {
                    rejection = "طول متجه Vosk هو " + values.length() + " قيمة فقط"
                    continue
                }
                val vector = FloatArray(values.length()) { values.optDouble(it, Double.NaN).toFloat() }
                if (vector.any { !it.isFinite() }) {
                    rejection = "متجه المتحدث يحتوي على قيم غير صالحة"
                    continue
                }
                val energy = vector.sumOf { (it * it).toDouble() }
                if (!energy.isFinite() || energy < MIN_VECTOR_ENERGY) {
                    rejection = "متجه المتحدث فارغ أو طاقته منخفضة جدًا"
                    continue
                }
                lastSpeakerExtractionFailure = ""
                return vector
            }
            if (!sawSpeakerField && resultJson.isEmpty()) {
                rejection = "لم يُرجع Vosk أي نتيجة نهائية للمقطع"
            } else if (!sawSpeakerField) {
                val keys = resultJson.takeLast(2).mapNotNull {
                    runCatching { JSONObject(it).keys().asSequence().toList().joinToString(",") }.getOrNull()
                }.joinToString(" | ")
                rejection = "Vosk لم يُصدر spk أو spk_frames؛ قد يكون عدد إطارات الكلام غير الصامت أقل من 50، أو تعذر على نموذج المتحدث حساب المتجه. الحقول المستلمة: " + keys.ifBlank { "غير معروفة" }
            }
            lastSpeakerExtractionFailure = rejection
            null
        } catch (error: Exception) {
            lastSpeakerExtractionFailure = "خطأ Vosk: " + error.javaClass.simpleName + ": " + (error.message ?: "بلا تفاصيل")
            null
        } finally {
            runCatching { recognizer.close() }
        }
    }

    private fun showHint(message: String) {
        val now = System.currentTimeMillis()
        if (now - lastHintAt >= HINT_COOLDOWN_MS) {
            lastHintAt = now
            onStatus(message)
        }
    }

    private fun String.normalizeArabic(): String = lowercase(Locale.ROOT)
        .replace(Regex("[\\u064B-\\u065F\\u0670]"), "")
        .replace("أ", "ا").replace("إ", "ا").replace("آ", "ا")
        .replace("ى", "ي").replace("ة", "ه")
        .replace(Regex("[^\\p{L}\\p{N} ]"), " ")
        .replace(Regex("\\s+"), " ").trim()

    private fun isDistressPhrase(text: String): Boolean {
        val padded = " " + text + " "
        return DISTRESS_PHRASES.any { phrase ->
            if (phrase.contains(" ")) padded.contains(" " + phrase + " ")
            else text.split(" ").contains(phrase)
        }
    }

    companion object {
        private const val SAMPLE_RATE = 16_000f
        private const val MIN_DISTRESS_AUDIO_SAMPLES = 8_000
        // Keep the full user recording. Only the Vosk speaker-frame threshold determines whether the embedding can be accepted.
        private const val MIN_ENROLLMENT_AUDIO_SAMPLES = 48_000 // minimum safety length: 3 seconds at 16 kHz; the full take is analyzed
        private const val MIN_ENROLLMENT_VOICED_SAMPLES = 0 // Vosk speaker frames, not an app-side duration estimate, decide voice sufficiency
        private const val MIN_ENROLLMENT_VOICED_FRAMES = 0
        private const val MIN_ENROLLMENT_VOICE_RMS = 0.010f
        private const val MIN_ENROLLMENT_VOICE_PEAK = 0.025f
        private const val MIN_VECTOR_SIZE = 64
        private const val MIN_VECTOR_ENERGY = 1e-10
        private const val MIN_DISTRESS_SPEAKER_FRAMES = 50
        private const val MIN_ENROLLMENT_SPEAKER_FRAMES = 50
        // This cosine threshold is provisional and must be calibrated on this app's field data.
        private const val OWNER_MATCH_THRESHOLD = 0.55f
        private const val ALERT_COOLDOWN_MS = 180_000L
        private const val HINT_COOLDOWN_MS = 5_000L

        private val DISTRESS_KEYTERMS = listOf(
            "الحقوني", "الحقني", "حد يلحقني", "ساعدوني", "ساعدني",
            "انقذوني", "انقذني", "استغاثة", "استغاثه", "نجدة", "نجده",
            "انا في خطر", "انا بخطر", "محتاج مساعدة", "مش قادر",
            "مش قادر اتحرك", "اسعفوني", "اسعفني", "الاسعاف",
            "طوارئ", "طارئ", "sos", "help", "emergency"
        )

        private val DISTRESS_PHRASES = listOf(
            "الحقوني", "الحقني", "حد يلحقني", "حد يلحق",
            "يا ناس الحقوني", "ساعدوني", "ساعدني", "انقذوني",
            "انقذني", "انقذ", "نجده", "النجده", "استغاثه",
            "استغيث", "انا في خطر", "انا بخطر", "انا محتاج مساعده",
            "محتاج مساعده", "مش قادر", "مش قادر اتحرك",
            "اطلبوا الشرطه", "اتصلوا بالشرطه", "اتصلوا بالاسعاف",
            "الاسعاف", "اسعفوني", "اسعفني", "طوارئ", "طارئ",
            "sos", "help", "help me", "emergency"
        )
    }
}
