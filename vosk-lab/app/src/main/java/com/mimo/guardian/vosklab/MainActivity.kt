package com.mimo.guardian.vosklab

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Bundle
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer
import org.vosk.SpeakerModel
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors
import kotlin.math.sqrt

class MainActivity : Activity() {
    private val worker = Executors.newSingleThreadExecutor()
    private lateinit var status: TextView
    private lateinit var sampleCount: TextView
    private var speechModel: Model? = null
    private var speakerModel: SpeakerModel? = null
    private val preferences by lazy { getSharedPreferences("vosk_lab", MODE_PRIVATE) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildScreen()
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 100)
        }
        updateSampleCount()
        setStatus("مختبر مستقل لاختبار استخراج spk من Vosk. ابدأ بتنزيل النموذجين، ثم سجّل أربع عينات صوتية.")
    }

    private fun buildScreen() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(28, 24, 28, 24)
            setBackgroundColor(0xFFF3F7F4.toInt())
        }
        val title = TextView(this).apply {
            text = "MIMO • Vosk Speaker Lab"
            textSize = 23f
            setTextColor(0xFF173B35.toInt())
            gravity = Gravity.CENTER
        }
        root.addView(title, matchWrap())
        val subtitle = TextView(this).apply {
            text = "اختبار بصمة المتحدث وتشخيص حقول spk و spk_frames"
            textSize = 14f
            setTextColor(0xFF58736A.toInt())
            gravity = Gravity.CENTER
            setPadding(0, 12, 0, 20)
        }
        root.addView(subtitle, matchWrap())
        root.addView(makeButton("1 • تنزيل نماذج Vosk", ::downloadModels), matchWrap())
        root.addView(makeButton("2 • تسجيل عينة بصمة (كرر 4 مرات)", ::enrollSample), matchWrap())
        root.addView(makeButton("3 • اختبار مطابقة الصوت", ::verifySample), matchWrap())
        root.addView(makeButton("مسح عينات البصمة", ::clearSamples), matchWrap())
        sampleCount = TextView(this).apply {
            textSize = 14f
            setTextColor(0xFF168477.toInt())
            setPadding(0, 12, 0, 12)
        }
        root.addView(sampleCount, matchWrap())
        status = TextView(this).apply {
            textSize = 13f
            setTextColor(0xFF173B35.toInt())
            setPadding(14, 14, 14, 14)
            setBackgroundColor(0xFFFFFFFF.toInt())
        }
        val scroll = ScrollView(this).apply { addView(status) }
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
    }

    private fun matchWrap() = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = 10 }
    private fun makeButton(label: String, action: () -> Unit) = Button(this).apply {
        text = label
        isAllCaps = false
        setOnClickListener { action() }
    }

    private fun downloadModels() = runTask("جارٍ تنزيل نماذج Vosk...") {
        ensureModels()
        "اكتمل تنزيل وفك ضغط النموذج العربي ونموذج المتحدث. يمكنك بدء التسجيل."
    }

    private fun enrollSample() {
        if (!hasMicPermission()) return
        runTask("سجّل جملة طبيعية لمدة 5–7 ثوانٍ...") {
            ensureModels()
            val diagnostic = captureAndExtract()
            val vector = diagnostic.vector
                ?: error("لم يُرجع Vosk حقل spk صالحًا. الحقول: ${diagnostic.keys.joinToString()}\nJSON: ${diagnostic.raw}")
            val existing = readVectors().toMutableList()
            if (existing.isNotEmpty() && existing.first().size != vector.size) {
                error("حجم متجه البصمة تغير من ${existing.first().size} إلى ${vector.size}. امسح العينات وابدأ من جديد.")
            }
            existing.add(vector)
            saveVectors(existing)
            updateSampleCount()
            "تم حفظ العينة ${existing.size}/4\nspk length = ${vector.size}\nspk_frames = ${diagnostic.frames}\ntext = ${diagnostic.text}\nJSON = ${diagnostic.raw}"
        }
    }

    private fun verifySample() {
        if (!hasMicPermission()) return
        runTask("سجّل عينة جديدة للتحقق...") {
            ensureModels()
            val enrolled = readVectors()
            require(enrolled.size >= 2) { "سجّل عينتين على الأقل قبل اختبار المطابقة." }
            val diagnostic = captureAndExtract()
            val candidate = diagnostic.vector
                ?: error("لم يظهر حقل spk في عينة التحقق. الحقول: ${diagnostic.keys.joinToString()}\nJSON: ${diagnostic.raw}")
            val reference = averageNormalized(enrolled)
            require(reference.size == candidate.size) {
                "اختلاف أبعاد المتجهات: التسجيل ${reference.size} والتحقق ${candidate.size}"
            }
            val score = cosine(reference, normalize(candidate))
            "نتيجة اختبار Vosk\nCosine similarity = %.4f\nspk length = ${candidate.size}\nspk_frames = ${diagnostic.frames}\ntext = ${diagnostic.text}\nJSON = ${diagnostic.raw}\n\nهذه نتيجة تشخيصية فقط؛ لا توجد عتبة قبول معتمدة حتى نختبر متحدثين مختلفين وظروف تسجيل متعددة.".format(score)
        }
    }

    private fun clearSamples() {
        preferences.edit().remove("vectors").apply()
        updateSampleCount()
        setStatus("تم مسح عينات المختبر المحلية.")
    }

    private fun hasMicPermission(): Boolean {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) return true
        requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 100)
        setStatus("امنح إذن الميكروفون ثم أعد المحاولة.")
        return false
    }

    private fun runTask(startMessage: String, task: () -> String) {
        setStatus(startMessage)
        worker.execute {
            val result = runCatching(task).fold(
                onSuccess = { "نجاح\n\n$it" },
                onFailure = { "فشل\n\n${it.message ?: it.javaClass.simpleName}" }
            )
            runOnUiThread { setStatus(result); updateSampleCount() }
        }
    }

    private fun ensureModels() {
        if (speechModel != null && speakerModel != null) return
        val root = File(filesDir, "vosk_models").apply { mkdirs() }
        val speechZip = File(root, "arabic.zip")
        val speakerZip = File(root, "speaker.zip")
        val speechDir = File(root, "arabic")
        val speakerDir = File(root, "speaker")

        if (findModelDirectory(speechDir) == null) {
            download("https://alphacephei.com/vosk/models/vosk-model-small-ar-tn-0.1-linto.zip", speechZip)
            extractZip(speechZip, speechDir)
        }
        if (findSpeakerDirectory(speakerDir) == null) {
            download("https://alphacephei.com/vosk/models/vosk-model-spk-0.4.zip", speakerZip)
            extractZip(speakerZip, speakerDir)
        }

        val actualSpeech = findModelDirectory(speechDir) ?: error("لم نعثر على am/final.mdl داخل النموذج العربي.")
        val actualSpeaker = findSpeakerDirectory(speakerDir) ?: error("نموذج المتحدث غير مكتمل: يلزم final.ext.raw و mfcc.conf و mean.vec و transform.mat.")
        speechModel = Model(actualSpeech.absolutePath)
        speakerModel = SpeakerModel(actualSpeaker.absolutePath)
    }

    private fun download(address: String, destination: File) {
        if (destination.isFile && destination.length() > 1_000_000L) return
        destination.parentFile?.mkdirs()
        val connection = (URL(address).openConnection() as HttpURLConnection).apply {
            connectTimeout = 30_000
            readTimeout = 240_000
            instanceFollowRedirects = true
        }
        try {
            connection.connect()
            check(connection.responseCode in 200..299) { "فشل تنزيل النموذج: HTTP ${connection.responseCode}" }
            connection.inputStream.use { input ->
                FileOutputStream(destination).buffered().use { output -> input.copyTo(output) }
            }
            check(destination.length() > 1_000_000L) { "ملف النموذج الذي تم تنزيله أصغر من المتوقع." }
        } finally {
            connection.disconnect()
        }
    }

    private fun extractZip(archive: File, destination: File) {
        destination.deleteRecursively()
        check(destination.mkdirs() || destination.isDirectory)
        java.util.zip.ZipInputStream(archive.inputStream().buffered()).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                val out = File(destination, entry.name)
                val base = destination.canonicalFile
                val resolved = out.canonicalFile
                check(resolved.path == base.path || resolved.path.startsWith(base.path + File.separator)) {
                    "مسار غير آمن داخل أرشيف النموذج."
                }
                if (entry.isDirectory) out.mkdirs()
                else {
                    out.parentFile?.mkdirs()
                    FileOutputStream(out).use { zip.copyTo(it) }
                }
                zip.closeEntry()
            }
        }
    }

    private fun findModelDirectory(root: File): File? =
        if (!root.exists()) null else root.walkTopDown().firstOrNull {
            it.isDirectory && File(it, "am/final.mdl").isFile && File(it, "conf").isDirectory
        }

    private fun findSpeakerDirectory(root: File): File? =
        if (!root.exists()) null else root.walkTopDown().firstOrNull {
            it.isDirectory && File(it, "final.ext.raw").isFile && File(it, "mfcc.conf").isFile && File(it, "mean.vec").isFile && File(it, "transform.mat").isFile
        }

    private data class Diagnostic(
        val vector: FloatArray?,
        val frames: Int,
        val text: String,
        val keys: List<String>,
        val raw: String
    )

    private fun captureAndExtract(): Diagnostic {
        val rate = 16_000
        val minBuffer = AudioRecord.getMinBufferSize(
            rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
        )
        check(minBuffer > 0) { "الهاتف لا يدعم تهيئة تسجيل 16kHz mono." }
        val recorder = AudioRecord.Builder()
            .setAudioSource(MediaRecorder.AudioSource.MIC)
            .setAudioFormat(
                AudioFormat.Builder()
                    .setSampleRate(rate)
                    .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .build()
            )
            .setBufferSizeInBytes(maxOf(minBuffer * 2, rate * 2))
            .build()
        check(recorder.state == AudioRecord.STATE_INITIALIZED) { "تعذر تهيئة الميكروفون." }

        val pcm = ShortArray(rate * 7)
        try {
            recorder.startRecording()
            var offset = 0
            while (offset < pcm.size) {
                val count = recorder.read(pcm, offset, minOf(3_200, pcm.size - offset))
                check(count > 0) { "فشل التقاط الصوت: $count" }
                offset += count
            }
        } finally {
            runCatching { recorder.stop() }
            recorder.release()
        }

        // Vosk float input expects int16-scale PCM, not normalized [-1, 1] floats.
        // Pass ShortArray directly so the signal is not attenuated by 32768x.
        val rms = sqrt(pcm.sumOf {
            val normalized = it / 32768.0
            normalized * normalized
        } / pcm.size).toFloat()
        check(rms > 0.003f) { "الصوت المسجل منخفض جدًا أو صامت (RMS=%.5f).".format(rms) }

        val recognizer = Recognizer(
            speechModel ?: error("النموذج العربي غير محمّل."),
            rate.toFloat(),
            speakerModel ?: error("نموذج المتحدث غير محمّل.")
        )
        return try {
            recognizer.acceptWaveForm(pcm, pcm.size)
            val raw = recognizer.finalResult
            val json = JSONObject(raw)
            val keys = mutableListOf<String>()
            val iterator = json.keys()
            while (iterator.hasNext()) keys.add(iterator.next())
            val frames = json.optInt("spk_frames", 0)
            val values = json.optJSONArray("spk")
            val vector = if (values != null && values.length() >= 64) {
                FloatArray(values.length()) { values.getDouble(it).toFloat() }
                    .takeIf { candidate -> candidate.all { it.isFinite() } && frames > 0 }
            } else null
            Diagnostic(vector, frames, json.optString("text", ""), keys, raw.take(1400))
        } finally {
            recognizer.close()
        }
    }

    private fun readVectors(): List<FloatArray> {
        val raw = preferences.getString("vectors", null) ?: return emptyList()
        val array = JSONArray(raw)
        return List(array.length()) { index ->
            val vector = array.getJSONArray(index)
            FloatArray(vector.length()) { vector.getDouble(it).toFloat() }
        }
    }

    private fun saveVectors(vectors: List<FloatArray>) {
        val json = JSONArray()
        vectors.forEach { vector ->
            json.put(JSONArray().also { row -> vector.forEach { row.put(it.toDouble()) } })
        }
        preferences.edit().putString("vectors", json.toString()).apply()
    }

    private fun averageNormalized(vectors: List<FloatArray>): FloatArray {
        val size = vectors.first().size
        require(vectors.all { it.size == size }) { "أبعاد عينات البصمة غير متطابقة." }
        val mean = FloatArray(size)
        vectors.forEach { vector ->
            val normalized = normalize(vector)
            normalized.forEachIndexed { i, value -> mean[i] += value }
        }
        return normalize(FloatArray(size) { mean[it] / vectors.size })
    }

    private fun normalize(vector: FloatArray): FloatArray {
        val norm = sqrt(vector.sumOf { (it * it).toDouble() }).toFloat()
        require(norm.isFinite() && norm > 1e-8f) { "متجه بصمة غير صالح." }
        return FloatArray(vector.size) { vector[it] / norm }
    }

    private fun cosine(a: FloatArray, b: FloatArray): Float =
        a.indices.sumOf { (a[it] * b[it]).toDouble() }.toFloat()

    private fun updateSampleCount() {
        if (!::sampleCount.isInitialized) return
        sampleCount.text = "العينات المحفوظة: ${readVectors().size}/4"
    }

    private fun setStatus(message: String) {
        if (!::status.isInitialized) return
        runOnUiThread { status.text = message }
    }

    override fun onDestroy() {
        runCatching { speechModel?.close() }
        runCatching { speakerModel?.close() }
        worker.shutdownNow()
        super.onDestroy()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 100 && grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) {
            Toast.makeText(this, "تم منح إذن الميكروفون", Toast.LENGTH_SHORT).show()
        }
    }
}
