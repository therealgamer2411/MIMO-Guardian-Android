package com.stackcore.mimoguardian.voice

import ai.moonshine.voice.JNI
import ai.moonshine.voice.MicTranscriber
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
    private val onPartialSpeech: (String) -> Unit = {}
) {
    private val appContext = context.applicationContext
    private val store = VoiceBiometricStore(appContext)
    private val running = AtomicBoolean(false)
    private val enrollmentVectors = mutableListOf<FloatArray>()
    private var moonshine: MicTranscriber? = null
    private var speakerSpeechModel: Model? = null
    private var speakerModel: SpeakerModel? = null
    private var worker: ExecutorService? = null
    @Volatile private var enrollmentMode = false
    @Volatile private var lastAlertAt = 0L
    @Volatile private var lastHintAt = 0L

    @Synchronized
    @Throws(IOException::class)
    fun start(
        moonshineModelRootPath: String,
        speakerSpeechModelPath: String?,
        speakerModelPath: String?,
        enroll: Boolean
    ) {
        stop()
        enrollmentMode = enroll
        enrollmentVectors.clear()

        try {
            // Speaker verification is an optional aid, never a prerequisite for SOS.
            // If a device cannot load the Vosk speaker assets, Arabic phrase recognition
            // must still start and remain capable of raising an emergency.
            if (!speakerSpeechModelPath.isNullOrBlank() && !speakerModelPath.isNullOrBlank()) {
                runCatching {
                    speakerSpeechModel = Model(speakerSpeechModelPath)
                    speakerModel = SpeakerModel(speakerModelPath)
                }.onFailure {
                    releaseSpeakerModels()
                    onStatus("بصمة الصوت غير متاحة حاليًا؛ ستظل الاستغاثة الصوتية تعمل دونها.")
                }
            } else {
                onStatus("بصمة الصوت اختيارية وغير متاحة؛ ستظل الاستغاثة الصوتية تعمل.")
            }
            val executor = Executors.newSingleThreadExecutor { runnable ->
                Thread(runnable, "mimo-speaker-verify").apply { isDaemon = true }
            }
            worker = executor

            val transcriber = MicTranscriber(appContext)
                .language("ar")
                .modelArch(JNI.MOONSHINE_MODEL_ARCH_TINY_STREAMING)
                .modelsFrom(File(moonshineModelRootPath))
                .onText { text ->
                    if (running.get() && !text.isNullOrBlank()) {
                        onPartialSpeech(text)
                    }
                }
                .onLine { line ->
                    if (running.get()) {
                        runCatching { executor.execute { handleCompletedLine(line) } }
                            .onFailure { onStatus("تعذر معالجة مقطع الصوت: ${it.message ?: "خطأ"}") }
                    }
                }
                .onError { error ->
                    if (running.get()) {
                        running.set(false)
                        onListeningChanged(false)
                        onStatus("توقفت المراقبة الصوتية بسبب خطأ: ${error.message ?: "تعذر الوصول إلى الميكروفون"}")
                        runCatching { executor.execute { stop() } }
                    }
                }

            moonshine = transcriber
            onStatus(
                if (enroll) "يتم تحميل نموذج الصوت العربي المحلي..."
                else "يتم تجهيز الاستماع العربي المحلي..."
            )
            transcriber.load()

            // Bias the streaming Arabic decoder towards safety phrases without constraining
            // the vocabulary to a closed grammar. Enrollment uses ordinary speech instead.
            if (!enroll) transcriber.setKeyterms(DISTRESS_KEYTERMS)
            running.set(true)
            transcriber.start()
            onListeningChanged(true)
            onStatus(
                if (enroll) "الميكروفون يعمل. قل أربع جمل مختلفة، كل جملة لمدة 4-5 ثوانٍ."
                else "الميكروفون يستمع الآن عبر نموذج عربي محلي؛ لا يتم رفع التسجيل إلى الإنترنت."
            )
        } catch (error: Exception) {
            running.set(false)
            onListeningChanged(false)
            runCatching { moonshine?.close() }
            moonshine = null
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
        runCatching { moonshine?.stop() }
        runCatching { moonshine?.close() }
        moonshine = null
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

        if (enrollmentMode) {
            val vector = extractSpeakerVector(
                audio,
                MIN_ENROLLMENT_SPEAKER_FRAMES,
                MIN_ENROLLMENT_AUDIO_SAMPLES
            )
            if (!running.get()) return
            if (vector == null) {
                showHint("لم نلتقط عينة صوت كافية للبصمة. قل جملة طبيعية لمدة 4-5 ثوانٍ.")
                return
            }
            synchronized(enrollmentVectors) {
                if (!running.get() || !enrollmentMode) return
                if (enrollmentVectors.size < VoiceBiometricStore.MIN_ENROLLMENT_UTTERANCES) {
                    enrollmentVectors.add(vector)
                    onStatus(
                        "تم تسجيل العينة ${enrollmentVectors.size}/" +
                            "${VoiceBiometricStore.MIN_ENROLLMENT_UTTERANCES}. خذ نفسًا ثم قل جملة جديدة."
                    )
                }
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
            return
        }

        // Do not run the speaker model over ordinary conversation; only examine a completed
        // utterance after Moonshine has recognized a possible distress phrase.
        if (text.isBlank() || !isDistressPhrase(text)) return
        onPartialSpeech(text)

        // A recognized distress phrase is itself a valid SOS signal. Speaker identity is
        // supplemental context only: an injured, unconscious, or unfamiliar speaker must
        // never be blocked from requesting help by a missing/failed biometric match.
        val speakerVector = extractSpeakerVector(
            audio,
            MIN_DISTRESS_SPEAKER_FRAMES,
            MIN_DISTRESS_AUDIO_SAMPLES
        )
        if (!running.get()) return

        val score = speakerVector?.let { store.similarity(it) } ?: NO_BIOMETRIC_SCORE
        val decision = VoiceSosPolicy.assess(distressPhraseRecognized = true, speakerScore = score.takeIf { it >= 0f })
        if (!decision.shouldPublish) return
        when {
            decision.ownerMatched ->
                onStatus("تم التعرف على عبارة الاستغاثة وتطابق الصوت مع بصمة صاحب الحساب.")
            score >= 0f ->
                onStatus("تم التعرف على عبارة الاستغاثة؛ الصوت غير مطابق للبصمة، لكن طلب المساعدة لن يُمنع.")
            else ->
                onStatus("تم التعرف على عبارة الاستغاثة؛ تعذر التحقق من البصمة، وسيتم إرسال طلب المساعدة.")
        }

        val now = System.currentTimeMillis()
        if (now - lastAlertAt < ALERT_COOLDOWN_MS) return
        lastAlertAt = now
        onOwnerDistress(text, score)
    }

    private fun extractSpeakerVector(
        audio: FloatArray,
        minimumFrames: Int,
        minimumAudioSamples: Int
    ): FloatArray? {
        if (audio.size < minimumAudioSamples) return null
        val speechModel = speakerSpeechModel ?: return null
        val speaker = speakerModel ?: return null
        val recognizer = runCatching { Recognizer(speechModel, SAMPLE_RATE, speaker) }.getOrNull() ?: return null
        return try {
            recognizer.acceptWaveForm(audio, audio.size)
            val finalJson = recognizer.getFinalResult()
            val result = JSONObject(finalJson)
            val frameCount = result.optInt("spk_frames", 0)
            if (frameCount < minimumFrames) return null
            val values = result.optJSONArray("spk") ?: return null
            if (values.length() < MIN_VECTOR_SIZE) return null
            val vector = FloatArray(values.length()) {
                values.optDouble(it, Double.NaN).toFloat()
            }
            if (vector.any { !it.isFinite() }) return null
            val energy = vector.sumOf { (it * it).toDouble() }
            if (!energy.isFinite() || energy < MIN_VECTOR_ENERGY) return null
            vector
        } catch (error: Exception) {
            showHint("تعذر استخراج بصمة الصوت من المقطع: ${error.message ?: "خطأ"}")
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
        private const val MIN_ENROLLMENT_AUDIO_SAMPLES = 64_000
        private const val MIN_VECTOR_SIZE = 64
        private const val MIN_VECTOR_ENERGY = 1e-10
        private const val MIN_DISTRESS_SPEAKER_FRAMES = 50
        private const val MIN_ENROLLMENT_SPEAKER_FRAMES = 350
        // This cosine threshold is provisional and must be calibrated on this app's field data.
        private const val OWNER_MATCH_THRESHOLD = 0.55f
        // Negative value means biometric verification was unavailable; it is not a rejection.
        private const val NO_BIOMETRIC_SCORE = -1f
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
