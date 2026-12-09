package com.stackcore.mimoguardian.voice

import android.content.Context
import org.json.JSONObject
import org.json.JSONArray
import org.vosk.Model
import org.vosk.Recognizer
import org.vosk.SpeakerModel
import org.vosk.android.RecognitionListener
import org.vosk.android.SpeechService
import java.io.IOException
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

/** Offline Arabic distress recognition followed by local owner-speaker verification. */
class VoiceDistressEngine(
    context: Context,
    private val onStatus: (String) -> Unit,
    private val onEnrolled: () -> Unit,
    private val onOwnerDistress: (String, Float) -> Unit,
    private val onListeningChanged: (Boolean) -> Unit = {},
    private val onPartialSpeech: (String) -> Unit = {}
) {
    private val store = VoiceBiometricStore(context.applicationContext)
    private var model: Model? = null
    private var speakerModel: SpeakerModel? = null
    private var recognizer: Recognizer? = null
    private var speech: SpeechService? = null
    private val running = AtomicBoolean(false)
    private val enrollmentVectors = mutableListOf<FloatArray>()
    @Volatile private var enrollmentMode = false
    private var lastAlertAt = 0L
    private var lastEnrollmentHintAt = 0L
    private var lastMissingSpeakerHintAt = 0L

    @Synchronized @Throws(IOException::class)
    fun start(speechPath: String, speakerPath: String, enroll: Boolean) {
        stop()
        enrollmentMode = enroll
        enrollmentVectors.clear()
        model = Model(speechPath)
        speakerModel = SpeakerModel(speakerPath)
        recognizer = Recognizer(model, SAMPLE_RATE, speakerModel)
        recognizer?.setWords(true)

        if (!enroll) {
            val distressGrammar = JSONArray(listOf(
                "الحقوني", "الحقني", "الحق", "حد يلحقني", "حد يلحق",
                "يا ناس الحقوني", "يا جماعة الحقوني", "يا جماعه الحقوني",
                "ساعدوني", "ساعدني", "ساعدوني بسرعة", "ساعدني بسرعة",
                "محتاج مساعدة", "محتاج مساعده", "مش قادر", "مش قادر اتحرك",
                "انقذ", "انقذوني", "انقذني", "نجدة", "نجده", "النجدة", "النجده",
                "استغاثة", "استغاثه", "استغيث", "انا في خطر", "أنا في خطر", "انا بخطر",
                "انا محتاج مساعدة", "انا محتاج مساعده", "اطلبوا الشرطة",
                "اطلبوا الشرطه", "اتصلوا بالشرطة", "اتصلوا بالشرطه",
                "اتصلوا بالاسعاف", "الاسعاف", "اسعفوني", "اسعفني", "طوارئ", "طارئ",
                "sos", "help", "help me", "emergency", "[unk]"
            ))
            runCatching { recognizer?.setGrammar(distressGrammar.toString()) }
                .onFailure { onStatus("تعذر تحميل قاموس الاستغاثة؛ سيستخدم محرك التعرف القاموس العام.") }
        }

        speech = SpeechService(recognizer, SAMPLE_RATE)
        running.set(true)
        val started = speech?.startListening(listener) == true
        onListeningChanged(started)
        onStatus(
            if (!started) "تعذر بدء الميكروفون؛ تحقق من إذن التسجيل وعدم استخدام تطبيق آخر له."
            else if (enroll) "الميكروفون يعمل. تحدث بجمل طبيعية وواضحة لتسجيل أربع عينات من صوتك."
            else "الميكروفون يستمع الآن محليًا لعبارات الاستغاثة؛ لا يتم رفع الصوت إلى الإنترنت."
        )
        if (!started) throw IOException("تعذر بدء التسجيل من الميكروفون")
    }

    @Synchronized fun stop() {
        running.set(false)
        onListeningChanged(false)
        runCatching { speech?.stop() }
        runCatching { speech?.shutdown() }
        speech = null
        runCatching { recognizer?.close() }
        recognizer = null
        runCatching { speakerModel?.close() }
        speakerModel = null
        runCatching { model?.close() }
        model = null
    }

    private val listener = object : RecognitionListener {
        override fun onPartialResult(hypothesis: String?) {
            if (!running.get() || hypothesis.isNullOrBlank()) return
            val partial = runCatching { JSONObject(hypothesis).optString("partial", "") }.getOrDefault("")
            if (partial.isNotBlank()) onPartialSpeech(partial)
        }

        override fun onResult(hypothesis: String?) {
            handleRecognizedResult(hypothesis)
        }

        override fun onFinalResult(hypothesis: String?) {
            handleRecognizedResult(hypothesis)
        }

        override fun onError(exception: Exception?) {
            if (running.get()) {
                running.set(false)
                onListeningChanged(false)
                onStatus("توقفت المراقبة الصوتية بسبب خطأ: " + (exception?.message ?: "تعذر الوصول إلى الميكروفون"))
            }
        }

        override fun onTimeout() {
            // The continuous SpeechService overload used here has no timeout.
            if (running.get()) onListeningChanged(true)
        }
    }

    private fun handleRecognizedResult(hypothesis: String?) {
        if (!running.get() || hypothesis.isNullOrBlank()) return
        val parsed = runCatching { JSONObject(hypothesis) }.getOrNull() ?: return
        val phrase = parsed.optString("text", "").normalizeArabic()
        if (phrase.isBlank()) return

        val vector = parseSpeakerVector(parsed, if (enrollmentMode) MIN_ENROLLMENT_SPEAKER_FRAMES else MIN_DISTRESS_SPEAKER_FRAMES)
        if (enrollmentMode) {
            if (vector == null) {
                val now = System.currentTimeMillis()
                if (now - lastEnrollmentHintAt >= 3_000L) {
                    lastEnrollmentHintAt = now
                    onStatus("العينة قصيرة أو غير واضحة للبصمة. اقترب من الهاتف وقل جملة واضحة لمدة 4-5 ثوانٍ.")
                }
                return
            }
            synchronized(enrollmentVectors) {
                if (enrollmentVectors.size < VoiceBiometricStore.MIN_ENROLLMENT_UTTERANCES) {
                    enrollmentVectors.add(vector)
                    onStatus("تم تسجيل العينة " + enrollmentVectors.size + "/" +
                        VoiceBiometricStore.MIN_ENROLLMENT_UTTERANCES + " — خذ نفسًا ثم قل جملة جديدة لمدة 4-5 ثوانٍ.")
                }
                if (enrollmentVectors.size >= VoiceBiometricStore.MIN_ENROLLMENT_UTTERANCES) {
                    runCatching { store.save(enrollmentVectors.toList()) }
                        .onSuccess {
                            enrollmentMode = false
                            stop()
                            onEnrolled()
                        }
                        .onFailure { onStatus("فشل حفظ بصمة الصوت: " + (it.message ?: "خطأ")) }
                }
            }
            return
        }

        if (!isDistressPhrase(phrase)) return
        onPartialSpeech(phrase)
        if (vector == null) {
            val now = System.currentTimeMillis()
            if (now - lastMissingSpeakerHintAt >= 5_000L) {
                lastMissingSpeakerHintAt = now
                onStatus("تم التقاط عبارة استغاثة، لكن المقطع قصير جدًا للتحقق من المتحدث. أعد العبارة بوضوح أو استخدم زر الاستغاثة اليدوي.")
            }
            return
        }

        val score = store.similarity(vector) ?: run {
            onStatus("لا توجد بصمة صوت صالحة لصاحب الحساب. أعد تسجيل بصمة الصوت.")
            return
        }
        if (score < OWNER_MATCH_THRESHOLD) {
            onStatus("تم سماع عبارة استغاثة لكن بصمة المتحدث لم تطابق صاحب الحساب؛ لم يُنشأ بلاغ.")
            return
        }

        val now = System.currentTimeMillis()
        if (now - lastAlertAt < ALERT_COOLDOWN_MS) return
        lastAlertAt = now
        onOwnerDistress(phrase, score)
    }

    private fun parseSpeakerVector(json: JSONObject, minimumFrames: Int): FloatArray? {
        val frames = json.optInt("spk_frames", 0)
        if (frames < minimumFrames) return null
        val values = json.optJSONArray("spk") ?: return null
        if (values.length() < 64) return null
        val vector = FloatArray(values.length()) { values.optDouble(it, Double.NaN).toFloat() }
        if (vector.any { !it.isFinite() }) return null
        val energy = vector.sumOf { (it * it).toDouble() }
        return if (!energy.isFinite() || energy < 1e-10) null else vector
    }

    private fun String.normalizeArabic(): String = lowercase(Locale.ROOT)
        .replace(Regex("[\\u064B-\\u065F\\u0670]"), "")
        .replace("أ", "ا").replace("إ", "ا").replace("آ", "ا")
        .replace("ى", "ي").replace("ة", "ه")
        .replace(Regex("[^\\p{L}\\p{N} ]"), " ")
        .replace(Regex("\\s+"), " ").trim()

    private fun isDistressPhrase(text: String): Boolean {
        val phrases = listOf(
            "الحقوني", "الحقني", "حد يلحقني", "حد يلحق", "يا ناس الحقوني",
            "ساعدوني", "ساعدني", "انقذوني", "انقذني", "انقذ", "نجده",
            "النجده", "استغاثه", "استغيث", "انا في خطر", "انا بخطر",
            "انا محتاج مساعده", "محتاج مساعده", "مش قادر", "مش قادر اتحرك",
            "اطلبوا الشرطه", "اتصلوا بالشرطه", "اتصلوا بالاسعاف",
            "الاسعاف", "اسعفوني", "اسعفني", "طوارئ", "طارئ",
            "sos", "help", "help me", "emergency"
        )
        val padded = " " + text + " "
        return phrases.any { phrase ->
            if (phrase.contains(" ")) padded.contains(" " + phrase + " ")
            else text.split(" ").contains(phrase)
        }
    }

    companion object {
        private const val SAMPLE_RATE = 16_000f
        // Not a certified biometric threshold; requires owner-specific device testing.
        private const val OWNER_MATCH_THRESHOLD = 0.55f
        private const val ALERT_COOLDOWN_MS = 180_000L
        // Vosk emits roughly 100 speaker frames per second. Enrollment uses longer clips;
        // an emergency phrase can be shorter, so its minimum is deliberately lower.
        private const val MIN_ENROLLMENT_SPEAKER_FRAMES = 400
        private const val MIN_DISTRESS_SPEAKER_FRAMES = 50
    }
}
