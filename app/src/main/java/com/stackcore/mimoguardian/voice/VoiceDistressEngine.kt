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

/** Offline speech recognition followed by local speaker verification. Fails closed without a speaker vector/match. */
class VoiceDistressEngine(context: Context, private val onStatus: (String) -> Unit, private val onEnrolled: () -> Unit, private val onOwnerDistress: (String, Float) -> Unit) {
    private val store = VoiceBiometricStore(context.applicationContext)
    private var model: Model? = null
    private var speakerModel: SpeakerModel? = null
    private var recognizer: Recognizer? = null
    private var speech: SpeechService? = null
    private val running = AtomicBoolean(false)
    private val enrollmentVectors = mutableListOf<FloatArray>()
    @Volatile private var enrollmentMode = false
    private var lastAlertAt = 0L

    @Synchronized @Throws(IOException::class)
    fun start(speechPath: String, speakerPath: String, enroll: Boolean) {
        stop()
        enrollmentMode = enroll
        enrollmentVectors.clear()
        model = Model(speechPath)
        speakerModel = SpeakerModel(speakerPath)
        recognizer = Recognizer(model, SAMPLE_RATE, speakerModel)
        recognizer?.setWords(true)
        if (!enroll) runCatching {
            recognizer?.setGrammar(JSONArray(listOf(
                "الحقوني", "الحقني", "يا ناس الحقوني", "يا جماعة الحقوني", "حد يلحقني",
                "ساعدوني", "ساعدني", "ساعدوني بسرعة", "انقذوني", "انقذني",
                "انا في خطر", "انا محتاج مساعدة", "استغاثة", "نجدة",
                "اطلبوا الشرطة", "اتصلوا بالشرطة"
            )).toString())
        }
        speech = SpeechService(recognizer, SAMPLE_RATE)
        running.set(true)
        speech?.startListening(listener)
        onStatus(if (enroll) "تحدث الآن بجمل قصيرة؛ نحتاج أربع عينات واضحة لتسجيل صوتك" else "المراقبة الصوتية المحلية نشطة — لا يتم رفع الصوت إلى الإنترنت")
    }

    @Synchronized fun stop() {
        running.set(false)
        runCatching { speech?.stop() }; runCatching { speech?.shutdown() }; speech = null
        runCatching { recognizer?.close() }; recognizer = null
        runCatching { speakerModel?.close() }; speakerModel = null
        runCatching { model?.close() }; model = null
    }

    @Volatile private var lastEnrollmentVectorHash: Int? = null
    @Volatile private var lastEnrollmentVectorAt = 0L

    private val listener = object : RecognitionListener {
        override fun onPartialResult(hypothesis: String?) = Unit

        // Vosk may emit a segment result and then a final result for the same utterance.
        // Both callbacks are consumed; enrollment de-duplicates identical speaker vectors.
        override fun onResult(hypothesis: String?) = consumeRecognizedResult(hypothesis)
        override fun onFinalResult(hypothesis: String?) = consumeRecognizedResult(hypothesis)

        override fun onError(exception: Exception?) {
            if (running.get()) onStatus("تعطلت المراقبة الصوتية: ${exception?.message ?: "خطأ ميكروفون"}")
        }
        override fun onTimeout() = Unit
    }

    private fun consumeRecognizedResult(hypothesis: String?) {
        if (!running.get() || hypothesis.isNullOrBlank()) return
        val parsed = runCatching { JSONObject(hypothesis) }.getOrNull() ?: return
        val phrase = parsed.optString("text", "").normalizeArabic()
        val vector = parseSpeakerVector(parsed) ?: run {
            if (enrollmentMode && phrase.length >= 3) onStatus("تم سماع الكلام، لكن لم تصل عينة بصمة صالحة بعد — اقترب من الهاتف وتحدث بوضوح")
            return
        }

        if (enrollmentMode) {
            if (phrase.length < 3) {
                onStatus("لم تكن العبارة واضحة بما يكفي؛ أعد جملة قصيرة بصوت طبيعي")
                return
            }
            val hash = vector.contentHashCode()
            val now = System.currentTimeMillis()
            synchronized(enrollmentVectors) {
                if (hash == lastEnrollmentVectorHash && now - lastEnrollmentVectorAt < 2_500L) return
                lastEnrollmentVectorHash = hash
                lastEnrollmentVectorAt = now
                if (enrollmentVectors.size < VoiceBiometricStore.MIN_ENROLLMENT_UTTERANCES) {
                    enrollmentVectors.add(vector.copyOf())
                    onStatus("تم تسجيل العينة ${enrollmentVectors.size}/${VoiceBiometricStore.MIN_ENROLLMENT_UTTERANCES}. توقف لحظة ثم قل جملة مختلفة.")
                }
                if (enrollmentVectors.size >= VoiceBiometricStore.MIN_ENROLLMENT_UTTERANCES) {
                    runCatching { store.save(enrollmentVectors.toList()) }
                        .onSuccess {
                            enrollmentMode = false
                            stop()
                            onEnrolled()
                        }
                        .onFailure { onStatus("فشل حفظ بصمة الصوت: ${it.message ?: "خطأ غير معروف"}") }
                }
            }
            return
        }

        if (!isDistressPhrase(phrase)) return
        val score = store.similarity(vector) ?: run {
            onStatus("لا توجد بصمة صوت محفوظة أو تعذر قراءتها؛ أعد تسجيل بصمة صاحب الحساب")
            return
        }
        if (score < OWNER_MATCH_THRESHOLD) {
            onStatus("تم سماع عبارة استغاثة لكن بصمة المتحدث غير مطابقة لصاحب الحساب")
            return
        }
        val now = System.currentTimeMillis()
        if (now - lastAlertAt < ALERT_COOLDOWN_MS) return
        lastAlertAt = now
        onOwnerDistress(phrase, score)
    }

    private fun parseSpeakerVector(json: JSONObject): FloatArray? {
        val a = json.optJSONArray("spk") ?: return null
        if (a.length() < 64) return null
        val vector = FloatArray(a.length()) { a.optDouble(it, Double.NaN).toFloat() }
        return if (vector.any { !it.isFinite() }) null else vector
    }
    private fun String.normalizeArabic() = lowercase(Locale.ROOT)
        .replace(Regex("[\\u064B-\\u065F\\u0670]"), "")
        .replace("أ", "ا").replace("إ", "ا").replace("آ", "ا").replace("ى", "ي").replace("ة", "ه")
        .replace(Regex("[^\\p{L}\\p{N} ]"), " ").replace(Regex("\\s+"), " ").trim()
    private fun isDistressPhrase(text: String): Boolean = listOf(
        "الحقوني", "الحقني", "ساعدوني", "ساعدني", "استغاثه", "نجده",
        "انقذوني", "انقذني", "انا في خطر", "انا محتاج مساعده", "اطلب النجده"
    ).any { text.contains(it) }

    companion object {
        private const val SAMPLE_RATE = 16_000f
        private const val OWNER_MATCH_THRESHOLD = 0.80f
        private const val ALERT_COOLDOWN_MS = 180_000L
    }
}