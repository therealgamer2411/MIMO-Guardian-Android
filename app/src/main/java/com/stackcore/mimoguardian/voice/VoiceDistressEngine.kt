package com.stackcore.mimoguardian.voice

import ai.moonshine.voice.JNI
import ai.moonshine.voice.MicTranscriber
import ai.moonshine.voice.TranscriptLine
import android.content.Context
import java.io.File
import java.io.IOException
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

/** Moonshine-only Arabic distress listener. No Vosk, speaker model, or ONNX is loaded. */
class VoiceDistressEngine(
    context: Context,
    private val onStatus: (String) -> Unit,
    @Suppress("unused") private val onEnrolled: () -> Unit,
    private val onOwnerDistress: (String, Float) -> Unit,
    private val onListeningChanged: (Boolean) -> Unit = {},
    private val onPartialSpeech: (String) -> Unit = {}
) {
    private val appContext = context.applicationContext
    private val running = AtomicBoolean(false)
    @Volatile private var transcriber: MicTranscriber? = null
    @Volatile private var lastAlertAt = 0L

    @Synchronized
    @Throws(IOException::class)
    fun start(
        moonshineModelRootPath: String,
        @Suppress("UNUSED_PARAMETER") speakerSpeechModelPath: String?,
        @Suppress("UNUSED_PARAMETER") speakerModelPath: String?,
        @Suppress("UNUSED_PARAMETER") enroll: Boolean
    ) {
        stop()
        try {
            onStatus("تحميل نموذج Moonshine العربي المحلي...")
            val speech = MicTranscriber(appContext)
                .language("ar")
                .modelArch(JNI.MOONSHINE_MODEL_ARCH_TINY_STREAMING)
                .modelsFrom(File(moonshineModelRootPath))
                .onText { text ->
                    if (running.get() && !text.isNullOrBlank()) onPartialSpeech(text)
                }
                .onLine { line ->
                    if (running.get()) handleCompletedLine(line)
                }
                .onError { error ->
                    if (running.compareAndSet(true, false)) {
                        onListeningChanged(false)
                        onStatus("توقفت المراقبة الصوتية بسبب خطأ: ${error.message ?: "تعذر الوصول إلى الميكروفون"}")
                    }
                }

            speech.load()
            speech.setKeyterms(DISTRESS_KEYTERMS)
            transcriber = speech
            running.set(true)
            speech.start()
            onListeningChanged(true)
            onStatus("Moonshine يستمع الآن لعبارات الاستغاثة العربية محليًا. لا توجد بصمة صوت أو تحقق من هوية المتحدث.")
        } catch (error: Exception) {
            running.set(false)
            onListeningChanged(false)
            runCatching { transcriber?.stop() }
            runCatching { transcriber?.close() }
            transcriber = null
            throw IOException("تعذر تشغيل Moonshine: ${error.message ?: error.javaClass.simpleName}", error)
        }
    }

    @Synchronized
    fun stop() {
        running.set(false)
        onListeningChanged(false)
        val active = transcriber
        transcriber = null
        runCatching { active?.stop() }
        runCatching { active?.close() }
    }

    private fun handleCompletedLine(line: TranscriptLine) {
        if (!running.get()) return
        val recognized = (line.text ?: "").normalizeArabic()
        if (recognized.isBlank() || !isDistressPhrase(recognized)) return
        val now = System.currentTimeMillis()
        if (now - lastAlertAt < ALERT_COOLDOWN_MS) return
        lastAlertAt = now
        onStatus("تم التعرف على عبارة استغاثة عبر Moonshine؛ جارٍ إنشاء طلب المساعدة.")
        onOwnerDistress(line.text ?: recognized, NO_BIOMETRIC_SCORE)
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
        private const val NO_BIOMETRIC_SCORE = -1f
        private const val ALERT_COOLDOWN_MS = 180_000L
        private val DISTRESS_KEYTERMS = listOf(
            "الحقوني", "الحقني", "حد يلحقني", "ساعدوني", "ساعدني",
            "انقذوني", "انقذني", "استغاثة", "استغاثه", "نجدة", "نجده",
            "انا في خطر", "انا بخطر", "محتاج مساعدة", "مش قادر",
            "مش قادر اتحرك", "اسعفوني", "اسعفني", "الاسعاف",
            "طوارئ", "طارئ", "sos", "help", "emergency"
        )
        private val DISTRESS_PHRASES = listOf(
            "الحقوني", "الحقني", "حد يلحقني", "ساعدوني", "ساعدني",
            "انقذوني", "انقذني", "استغاثه", "نجده", "انا في خطر",
            "انا بخطر", "محتاج مساعده", "مش قادر", "مش قادر اتحرك",
            "اسعفوني", "اسعفني", "الاسعاف", "طوارئ", "طارئ",
            "sos", "help", "emergency"
        )
    }
}
