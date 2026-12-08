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
    private var lastEnrollmentHintAt = 0L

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

    private val listener = object : RecognitionListener {
        override fun onPartialResult(hypothesis: String?) = Unit
        override fun onResult(hypothesis: String?) {
            if (!running.get() || hypothesis.isNullOrBlank()) return
            val parsed = runCatching { JSONObject(hypothesis) }.getOrNull() ?: return
            val vector = parseSpeakerVector(parsed)
            if (enrollmentMode && vector == null) {
                val now = System.currentTimeMillis()
                if (now - lastEnrollmentHintAt >= 3000L) {
                    lastEnrollmentHintAt = now
                    onStatus("لم نلتقط عينة صوتية صالحة بعد. اقترب من الهاتف وتحدث بجملة كاملة بصوتك الطبيعي.")
                }
                return
            }
            if (vector == null) return
            if (enrollmentMode) {
                synchronized(enrollmentVectors) {
                    if (enrollmentVectors.size < VoiceBiometricStore.MIN_ENROLLMENT_UTTERANCES) {
                        enrollmentVectors.add(vector)
                        onStatus("تم التقاط عينة ${enrollmentVectors.size}/${VoiceBiometricStore.MIN_ENROLLMENT_UTTERANCES} — واصل التحدث")
                    }
                    if (enrollmentVectors.size >= VoiceBiometricStore.MIN_ENROLLMENT_UTTERANCES) {
                        runCatching { store.save(enrollmentVectors.toList()) }
                            .onSuccess { enrollmentMode = false; stop(); onEnrolled() }
                            .onFailure { onStatus("فشل حفظ بصمة الصوت: ${it.message ?: "خطأ"}") }
                    }
                }
                return
            }
            val phrase = parsed.optString("text", "").normalizeArabic()
            if (!isDistressPhrase(phrase)) return
            val score = store.similarity(vector) ?: return
            if (score < OWNER_MATCH_THRESHOLD) {
                onStatus("تم تجاهل العبارة: بصمة المتحدث لا تطابق صاحب الحساب (درجة ${"%.2f".format(Locale.US, score)})")
                return
            }
            val now = System.currentTimeMillis()
            if (now - lastAlertAt < ALERT_COOLDOWN_MS) return
            lastAlertAt = now
            onOwnerDistress(phrase, score)
        }
        override fun onFinalResult(hypothesis: String?) = Unit
        override fun onError(exception: Exception?) { if (running.get()) onStatus("تعطلت المراقبة الصوتية: ${exception?.message ?: "خطأ ميكروفون"}") }
        override fun onTimeout() = Unit
    }

    private fun parseSpeakerVector(json: JSONObject): FloatArray? {
        val a = json.optJSONArray("spk") ?: return null
        if (a.length() < 64) return null
        val vector = FloatArray(a.length()) { a.optDouble(it, Double.NaN).toFloat() }
        if (vector.any { !it.isFinite() }) return null
        val energy = vector.sumOf { (it * it).toDouble() }
        return if (!energy.isFinite() || energy < 1e-10) null else vector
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