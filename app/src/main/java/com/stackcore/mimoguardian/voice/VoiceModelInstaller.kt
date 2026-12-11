package com.stackcore.mimoguardian.voice

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipInputStream

/**
 * Installs every offline voice asset from the APK into app-private storage.
 * No network access or model download is performed on the phone.
 */
class VoiceModelInstaller(context: Context) {
    private val appContext = context.applicationContext
    private val root = File(appContext.filesDir, "mimo_voice_models")

    suspend fun ensureInstalled(onProgress: (String) -> Unit = {}): InstalledModels =
        withContext(Dispatchers.IO) {
            check(root.mkdirs() || root.isDirectory) { "تعذر إنشاء مساحة نماذج الصوت" }

            val moonshineRoot = File(root, "moonshine")
            val moonshineDirectory = File(moonshineRoot, "stt-ar-2")
            installMoonshineFiles(moonshineDirectory, onProgress)

            InstalledModels(
                moonshineModelRootPath = moonshineRoot.absolutePath,
                speakerSpeechModelPath = null,
                speakerModelPath = null
            )
        }

    private fun installMoonshineFiles(destination: File, onProgress: (String) -> Unit) {
        val expectedFiles = listOf(
            "adapter.ort" to 1_318_472L,
            "cross_kv.ort" to 1_288_120L,
            "decoder_kv.ort" to 19_717_336L,
            "encoder.ort" to 7_772_792L,
            "frontend.model.ort" to 23_176L,
            "frontend.weights.ort" to 2_093_280L,
            "streaming_config.json" to 509L,
            "tokenizer.bin" to 135_726L
        )

        val isComplete = destination.isDirectory && expectedFiles.all { (name, size) ->
            File(destination, name).isFile && File(destination, name).length() == size
        }
        if (isComplete) return

        onProgress("تهيئة نموذج Moonshine العربي المضمّن...")
        val staging = File(destination.parentFile, destination.name + ".staging")
        staging.deleteRecursively()
        check(staging.mkdirs() || staging.isDirectory) { "تعذر تجهيز ملفات نموذج Moonshine" }
        try {
            expectedFiles.forEach { (name, expectedSize) ->
                val output = File(staging, name)
                appContext.assets.open("voice_models/moonshine-ar/stt-ar-2/$name").use { input ->
                    FileOutputStream(output).buffered().use { sink -> input.copyTo(sink) }
                }
                check(output.length() == expectedSize) {
                    "حجم ملف نموذج Moonshine غير صحيح: $name"
                }
            }
            destination.deleteRecursively()
            check(staging.renameTo(destination)) { "تعذر تثبيت نموذج Moonshine محليًا" }
        } catch (error: Exception) {
            staging.deleteRecursively()
            throw error
        }
    }

    data class InstalledModels(
        val moonshineModelRootPath: String,
        val speakerSpeechModelPath: String?,
        val speakerModelPath: String?
    )
}
