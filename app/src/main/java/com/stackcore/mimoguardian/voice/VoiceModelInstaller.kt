package com.stackcore.mimoguardian.voice

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipInputStream

/** Installs voice model archives packaged in APK assets; never downloads models on the device. */
class VoiceModelInstaller(context: Context) {
    private val appContext = context.applicationContext
    private val root = File(appContext.filesDir, "mimo_voice_models")

    suspend fun ensureInstalled(onProgress: (String) -> Unit = {}): InstalledModels =
        withContext(Dispatchers.IO) {
            check(root.mkdirs() || root.isDirectory) { "تعذر إنشاء مساحة نماذج الصوت" }
            val speech = File(root, "arabic-small")
            val speaker = File(root, "speaker")

            if (findDirectory(speech) { File(it, "am/final.mdl").isFile && File(it, "conf").isDirectory } == null) {
                onProgress("تهيئة نموذج فهم الاستغاثة الصوتية المدمج...")
                extractBundledAsset(
                    "voice_models/vosk-model-small-ar-tn-0.1-linto.zip",
                    speech
                ) { File(it, "am/final.mdl").isFile && File(it, "conf").isDirectory }
            }

            if (findDirectory(speaker) { File(it, "final.ext.raw").isFile && File(it, "mfcc.conf").isFile } == null) {
                onProgress("تهيئة نموذج بصمة المتحدث المدمج...")
                extractBundledAsset(
                    "voice_models/vosk-model-spk-0.4.zip",
                    speaker
                ) { File(it, "final.ext.raw").isFile && File(it, "mfcc.conf").isFile }
            }

            val speechDir = findDirectory(speech) {
                File(it, "am/final.mdl").isFile && File(it, "conf").isDirectory
            } ?: error("ملفات نموذج التعرف الصوتي المدمج غير مكتملة")
            val speakerDir = findDirectory(speaker) {
                File(it, "final.ext.raw").isFile && File(it, "mfcc.conf").isFile
            } ?: error("ملفات نموذج بصمة المتحدث المدمج غير مكتملة")
            InstalledModels(speechDir.absolutePath, speakerDir.absolutePath)
        }

    private fun extractBundledAsset(assetName: String, destination: File, isComplete: (File) -> Boolean) {
        val staging = File(root, destination.name + ".staging")
        staging.deleteRecursively()
        check(staging.mkdirs() || staging.isDirectory) { "تعذر تجهيز ملفات النموذج" }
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
                            output.parentFile?.let { parent -> check(parent.mkdirs() || parent.isDirectory) }
                            FileOutputStream(output).use { zip.copyTo(it) }
                        }
                        zip.closeEntry()
                    }
                }
            }
            check(findDirectory(staging, isComplete) != null) { "الأرشيف المضمن لا يحتوي على ملفات النموذج المطلوبة" }
            destination.deleteRecursively()
            check(staging.renameTo(destination)) { "تعذر تثبيت ملفات النموذج محليًا" }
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

    data class InstalledModels(val speechModelPath: String, val speakerModelPath: String)
}
