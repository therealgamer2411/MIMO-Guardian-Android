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

            val speakerSpeechRoot = File(root, "vosk-speaker-ar")
            if (findDirectory(speakerSpeechRoot) {
                    File(it, "am/final.mdl").isFile && File(it, "conf").isDirectory
                } == null
            ) {
                onProgress("تهيئة محرك بصمة المتحدث المحلي...")
                extractBundledArchive(
                    "voice_models/vosk-model-small-ar-tn-0.1-linto.zip",
                    speakerSpeechRoot
                ) { File(it, "am/final.mdl").isFile && File(it, "conf").isDirectory }
            }

            val speakerRoot = File(root, "speaker")
            if (findDirectory(speakerRoot) {
                    File(it, "final.ext.raw").isFile && File(it, "mfcc.conf").isFile
                } == null
            ) {
                onProgress("تهيئة نموذج بصمة صاحب الهاتف...")
                extractBundledArchive(
                    "voice_models/vosk-model-spk-0.4.zip",
                    speakerRoot
                ) { File(it, "final.ext.raw").isFile && File(it, "mfcc.conf").isFile }
            }

            val speakerSpeechDirectory = findDirectory(speakerSpeechRoot) {
                File(it, "am/final.mdl").isFile && File(it, "conf").isDirectory
            } ?: error("ملفات محرك بصمة المتحدث المضمّن غير مكتملة")
            val speakerDirectory = findDirectory(speakerRoot) {
                File(it, "final.ext.raw").isFile && File(it, "mfcc.conf").isFile
            } ?: error("ملفات نموذج بصمة المتحدث المضمّن غير مكتملة")

            InstalledModels(
                moonshineModelRootPath = moonshineRoot.absolutePath,
                speakerSpeechModelPath = speakerSpeechDirectory.absolutePath,
                speakerModelPath = speakerDirectory.absolutePath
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

    private fun extractBundledArchive(
        assetName: String,
        destination: File,
        isComplete: (File) -> Boolean
    ) {
        val staging = File(root, destination.name + ".staging")
        staging.deleteRecursively()
        check(staging.mkdirs() || staging.isDirectory) { "تعذر تجهيز ملفات نموذج الصوت" }
        try {
            appContext.assets.open(assetName).use { input ->
                ZipInputStream(input.buffered()).use { zip ->
                    while (true) {
                        val entry = zip.nextEntry ?: break
                        val output = File(staging, entry.name)
                        val base = staging.canonicalFile
                        val resolved = output.canonicalFile
                        check(resolved.path == base.path || resolved.path.startsWith(base.path + File.separator)) {
                            "ملف نموذج يحتوي على مسار غير آمن"
                        }
                        if (entry.isDirectory) {
                            check(output.mkdirs() || output.isDirectory)
                        } else {
                            output.parentFile?.let { parent ->
                                check(parent.mkdirs() || parent.isDirectory)
                            }
                            FileOutputStream(output).use { zip.copyTo(it) }
                        }
                        zip.closeEntry()
                    }
                }
            }
            check(findDirectory(staging, isComplete) != null) {
                "الأرشيف المضمّن لا يحتوي على ملفات النموذج المطلوبة"
            }
            destination.deleteRecursively()
            check(staging.renameTo(destination)) { "تعذر تثبيت نموذج الصوت محليًا" }
        } catch (error: Exception) {
            staging.deleteRecursively()
            throw error
        }
    }

    private fun findDirectory(root: File, predicate: (File) -> Boolean): File? {
        if (!root.exists()) return null
        if (predicate(root)) return root
        return root.walkTopDown().firstOrNull { it.isDirectory && predicate(it) }
    }

    data class InstalledModels(
        val moonshineModelRootPath: String,
        val speakerSpeechModelPath: String,
        val speakerModelPath: String
    )
}
