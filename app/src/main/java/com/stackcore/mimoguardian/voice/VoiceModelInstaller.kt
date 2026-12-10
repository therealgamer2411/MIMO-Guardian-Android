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
            val speakerSpeechRoot = File(root, "vosk-speaker-ar")
            val speakerRoot = File(root, "speaker")

            val moonshineReady = MOONSHINE_FILES.all { (name, size) ->
                File(moonshineDirectory, name).let { it.isFile && it.length() == size }
            }
            val speakerSpeechReady = findDirectory(speakerSpeechRoot) {
                File(it, "am/final.mdl").isFile && File(it, "conf").isDirectory
            } != null
            val speakerReady = findDirectory(speakerRoot) {
                File(it, "final.ext.raw").isFile && File(it, "mfcc.conf").isFile
            } != null

            // Estimate the real uncompressed archive sizes before extracting. This avoids
            // relying on a guessed fixed threshold for devices with different free space.
            val requiredBytes = estimateFirstInstallBytes(
                moonshineReady = moonshineReady,
                speakerSpeechReady = speakerSpeechReady,
                speakerReady = speakerReady
            )
            if (requiredBytes > 0L) {
                val available = appContext.filesDir.usableSpace
                check(VoiceModelStoragePolicy.hasEnoughSpace(available, requiredBytes)) {
                    VoiceModelStoragePolicy.insufficientStorageMessage(available, requiredBytes)
                }
            }

            installMoonshineFiles(moonshineDirectory, onProgress)

            if (!speakerSpeechReady) {
                onProgress("تهيئة محرك بصمة المتحدث المحلي...")
                extractBundledArchive(
                    "voice_models/vosk-model-small-ar-tn-0.1-linto.zip",
                    speakerSpeechRoot
                ) { File(it, "am/final.mdl").isFile && File(it, "conf").isDirectory }
            }

            if (!speakerReady) {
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

    /**
     * Counts the actual bytes that will be written during first-run extraction.
     * Archives are scanned without creating files; extraction happens only after the
     * device has enough free space for all missing models plus a safety reserve.
     */
    private fun estimateFirstInstallBytes(
        moonshineReady: Boolean,
        speakerSpeechReady: Boolean,
        speakerReady: Boolean
    ): Long {
        var required = 0L
        if (!moonshineReady) {
            required = Math.addExact(required, MOONSHINE_FILES.sumOf { it.second })
        }
        if (!speakerSpeechReady) {
            required = Math.addExact(
                required,
                estimateArchiveExpandedBytes("voice_models/vosk-model-small-ar-tn-0.1-linto.zip")
            )
        }
        if (!speakerReady) {
            required = Math.addExact(
                required,
                estimateArchiveExpandedBytes("voice_models/vosk-model-spk-0.4.zip")
            )
        }
        return if (required == 0L) 0L else VoiceModelStoragePolicy.requiredWithReserve(required)
    }

    private fun estimateArchiveExpandedBytes(assetName: String): Long {
        var total = 0L
        appContext.assets.open(assetName).use { input ->
            ZipInputStream(input.buffered()).use { zip ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val entry = zip.nextEntry ?: break
                    if (!entry.isDirectory) {
                        while (true) {
                            val count = zip.read(buffer)
                            if (count < 0) break
                            if (count > 0) total = Math.addExact(total, count.toLong())
                        }
                    }
                    zip.closeEntry()
                }
            }
        }
        return total
    }

    private fun installMoonshineFiles(destination: File, onProgress: (String) -> Unit) {
        val isComplete = destination.isDirectory && MOONSHINE_FILES.all { (name, size) ->
            File(destination, name).let { it.isFile && it.length() == size }
        }
        if (isComplete) return

        onProgress("تهيئة نموذج Moonshine العربي المضمّن...")
        val staging = File(destination.parentFile, destination.name + ".staging")
        staging.deleteRecursively()
        check(staging.mkdirs() || staging.isDirectory) { "تعذر تجهيز ملفات نموذج Moonshine" }
        try {
            MOONSHINE_FILES.forEach { (name, expectedSize) ->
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

    companion object {
        private val MOONSHINE_FILES = listOf(
            "adapter.ort" to 1_318_472L,
            "cross_kv.ort" to 1_288_120L,
            "decoder_kv.ort" to 19_717_336L,
            "encoder.ort" to 7_772_792L,
            "frontend.model.ort" to 23_176L,
            "frontend.weights.ort" to 2_093_280L,
            "streaming_config.json" to 509L,
            "tokenizer.bin" to 135_726L
        )
    }
}

/** Storage policy based on measured uncompressed model size, not a fixed guess. */
internal object VoiceModelStoragePolicy {
    private const val RESERVE_BYTES = 32L * 1024L * 1024L
    private const val RESERVE_PERCENT = 20L

    fun requiredWithReserve(modelBytes: Long): Long {
        require(modelBytes >= 0L)
        val percentageReserve = modelBytes / 100L * RESERVE_PERCENT
        return Math.addExact(Math.addExact(modelBytes, percentageReserve), RESERVE_BYTES)
    }

    fun hasEnoughSpace(availableBytes: Long, requiredBytes: Long): Boolean =
        availableBytes >= requiredBytes

    fun insufficientStorageMessage(availableBytes: Long, requiredBytes: Long): String {
        val availableMb = availableBytes.coerceAtLeast(0L) / (1024L * 1024L)
        val requiredMb = (requiredBytes + 1024L * 1024L - 1L) / (1024L * 1024L)
        return "مساحة التخزين الحرة غير كافية لتجهيز نماذج الصوت دون اتصال. " +
            "المتاح حاليًا ${availableMb}MB، والمطلوب نحو ${requiredMb}MB على الأقل " +
            "شاملًا مساحة أمان. حرّر مساحة ثم أعد المحاولة؛ لن يتم تنزيل أي نموذج من الإنترنت."
    }
}
