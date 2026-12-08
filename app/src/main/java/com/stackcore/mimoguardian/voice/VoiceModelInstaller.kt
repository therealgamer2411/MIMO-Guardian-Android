package com.stackcore.mimoguardian.voice

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.ZipInputStream

class VoiceModelInstaller(context: Context) {
    private val root = File(context.filesDir, "mimo_voice_models")
    suspend fun ensureInstalled(onProgress: (String) -> Unit = {}): InstalledModels = withContext(Dispatchers.IO) {
        root.mkdirs()
        val speech = File(root, "arabic-small")
        val speaker = File(root, "speaker")
        if (findDirectory(speech) { File(it, "am/final.mdl").exists() && File(it, "conf").exists() } == null) {
            downloadAndExtract("https://alphacephei.com/vosk/models/vosk-model-small-ar-tn-0.1.zip", File(root, "arabic-small.zip"), speech, "تنزيل نموذج التعرف العربي (حوالي 158 ميجابايت)", onProgress)
        }
        if (findDirectory(speaker) { File(it, "final.ext.raw").exists() && File(it, "mfcc.conf").exists() } == null) {
            downloadAndExtract("https://alphacephei.com/vosk/models/vosk-model-spk-0.4.zip", File(root, "speaker.zip"), speaker, "تنزيل نموذج تمييز المتحدث (حوالي 13 ميجابايت)", onProgress)
        }
        val speechDir = findDirectory(speech) { File(it, "am/final.mdl").exists() && File(it, "conf").exists() } ?: error("ملفات نموذج اللغة غير مكتملة")
        val speakerDir = findDirectory(speaker) { File(it, "final.ext.raw").exists() && File(it, "mfcc.conf").exists() } ?: error("ملفات نموذج بصمة الصوت غير مكتملة")
        InstalledModels(speechDir.absolutePath, speakerDir.absolutePath)
    }
    private fun downloadAndExtract(url: String, archive: File, destination: File, label: String, onProgress: (String) -> Unit) {
        onProgress(label)
        val connection = (URL(url).openConnection() as HttpURLConnection).apply { connectTimeout = 20000; readTimeout = 120000; instanceFollowRedirects = true }
        try {
            connection.connect()
            check(connection.responseCode in 200..299) { "تعذر تنزيل نموذج الصوت: HTTP ${connection.responseCode}" }
            val temp = File(archive.parentFile, archive.name + ".part")
            val expectedBytes = connection.contentLengthLong
            BufferedInputStream(connection.inputStream).use { input ->
                FileOutputStream(temp).use { output ->
                    val buffer = ByteArray(DEFAULT_BUFFER_SIZE * 8)
                    var copied = 0L
                    var lastReported = 0L
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        output.write(buffer, 0, count)
                        copied += count
                        if (copied - lastReported >= 4L * 1024L * 1024L) {
                            lastReported = copied
                            val downloadedMb = copied / (1024 * 1024)
                            val totalLabel = if (expectedBytes > 0) " من ${expectedBytes / (1024 * 1024)} ميجابايت" else " ميجابايت"
                            onProgress("تنزيل نموذج الصوت: ${downloadedMb}${totalLabel}")
                        }
                    }
                    output.fd.sync()
                    if (expectedBytes > 0) check(copied == expectedBytes) { "اكتمل تنزيل النموذج بشكل غير صحيح (${copied}/${expectedBytes} بايت)" }
                }
            }
            check(temp.length() > 1_000_000L) { "ملف نموذج الصوت غير مكتمل" }
            archive.delete()
            check(temp.renameTo(archive)) { "تعذر حفظ ملف النموذج" }
            destination.deleteRecursively()
            destination.mkdirs()
            extractSafely(archive, destination)
        } finally { connection.disconnect() }
    }
    private fun extractSafely(archive: File, destination: File) {
        val rootPath = destination.canonicalPath + File.separator
        ZipInputStream(archive.inputStream().buffered()).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                val output = File(destination, entry.name)
                val canonical = output.canonicalPath
                require(canonical.startsWith(rootPath) || canonical == destination.canonicalPath) { "مسار غير آمن داخل ملف النموذج" }
                if (entry.isDirectory) output.mkdirs() else {
                    output.parentFile?.mkdirs()
                    FileOutputStream(output).use { zip.copyTo(it) }
                }
                zip.closeEntry()
            }
        }
    }
    private fun findDirectory(root: File, predicate: (File) -> Boolean): File? {
        if (!root.exists()) return null
        if (predicate(root)) return root
        return root.walkTopDown().firstOrNull { it.isDirectory && predicate(it) }
    }
    data class InstalledModels(val speechModelPath: String, val speakerModelPath: String)
}