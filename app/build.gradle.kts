import java.net.HttpURLConnection
import java.security.MessageDigest
import java.net.URL
import java.util.Base64
import java.util.zip.CRC32C
import java.util.zip.ZipFile

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
}

val bundledVoiceAssets = layout.buildDirectory.dir("generated/voice-model-assets")

android {
    namespace = "com.stackcore.mimoguardian"
    compileSdk = 35
    defaultConfig {
        applicationId = "com.stackcore.mimoguardian"
        minSdk = 26
        targetSdk = 35
        versionCode = 9
        versionName = "0.6.3"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    sourceSets.getByName("main").assets.srcDir(bundledVoiceAssets)
    packaging {
        jniLibs {
            // Moonshine and the direct ONNX Runtime dependency both ship this same JNI library.
            // Package one copy per ABI instead of failing native-library merge.
            pickFirsts += setOf("**/libonnxruntime.so")
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

val prepareBundledVoiceModels by tasks.registering {
    group = "build setup"
    description = "Downloads and validates offline Arabic voice models that are packaged inside the APK."
    outputs.dir(bundledVoiceAssets)

    doLast {
        val voiceRoot = bundledVoiceAssets.get().dir("voice_models").asFile
        check(voiceRoot.mkdirs() || voiceRoot.isDirectory)

        // ECAPA-TDNN 3D-Speaker ONNX model. Pinned by byte length and SHA-256.
        val ecapa = File(voiceRoot, "ecapa-tdnn.onnx")
        val ecapaBytes = 83_303_532L
        val ecapaSha256 = "38fdfc7d2bc9e2925349baab9639fcaf4b4c755be83ee7d616b6e3fbc9d5eab3"
        fun ecapaHash(file: File): String {
            val digest = MessageDigest.getInstance("SHA-256")
            file.inputStream().buffered().use { input ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    digest.update(buffer, 0, count)
                }
            }
            return digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
        }
        if (!ecapa.isFile || ecapa.length() != ecapaBytes || runCatching { ecapaHash(ecapa) != ecapaSha256 }.getOrDefault(true)) {
            ecapa.delete()
            val partial = File(voiceRoot, "ecapa-tdnn.onnx.part")
            partial.delete()
            val connection = (URL("https://huggingface.co/mpai-community/ecapa-tdnn-3dspeaker-onnx/resolve/main/ecapa-tdnn.onnx").openConnection() as HttpURLConnection).apply {
                connectTimeout = 30_000
                readTimeout = 300_000
                instanceFollowRedirects = true
            }
            try {
                connection.connect()
                check(connection.responseCode in 200..299) { "ECAPA model download failed: HTTP ${connection.responseCode}" }
                connection.inputStream.use { input ->
                    partial.outputStream().buffered().use { output -> input.copyTo(output) }
                }
                check(partial.length() == ecapaBytes && ecapaHash(partial) == ecapaSha256) {
                    "ECAPA model integrity check failed; refusing to package an unverified model."
                }
                check(partial.renameTo(ecapa)) { "Could not finalize ECAPA model." }
                logger.lifecycle("Bundled verified ECAPA-TDNN speaker model (${ecapa.length()} bytes)")
            } finally {
                connection.disconnect()
                partial.delete()
            }
        } else {
            logger.lifecycle("Using cached verified ECAPA-TDNN model")
        }

        // Moonshine's Arabic Tiny Streaming model (all eight files are pinned by size + CRC32C).
        val moonshineDirectory = File(voiceRoot, "moonshine-ar/stt-ar-2")
        check(moonshineDirectory.mkdirs() || moonshineDirectory.isDirectory)
        val moonshineBase = "https://download.moonshine.ai/model/tiny-streaming-ar/quantized_26_08_24"
        data class ModelFile(val name: String, val bytes: Long, val crc32cBase64: String)
        val moonshineFiles = listOf(
            ModelFile("adapter.ort", 1_318_472L, "Ba/M3A=="),
            ModelFile("cross_kv.ort", 1_288_120L, "BXUe/w=="),
            ModelFile("decoder_kv.ort", 19_717_336L, "s5bwZA=="),
            ModelFile("encoder.ort", 7_772_792L, "6tp7Mg=="),
            ModelFile("frontend.model.ort", 23_176L, "lLmrsA=="),
            ModelFile("frontend.weights.ort", 2_093_280L, "exI8jg=="),
            ModelFile("streaming_config.json", 509L, "wH/VeA=="),
            ModelFile("tokenizer.bin", 135_726L, "y80toQ==")
        )

        fun crc32cBase64(file: File): String {
            val crc = CRC32C()
            file.inputStream().buffered().use { input ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    crc.update(buffer, 0, count)
                }
            }
            val value = crc.value
            val bytes = byteArrayOf(
                (value ushr 24).toByte(),
                (value ushr 16).toByte(),
                (value ushr 8).toByte(),
                value.toByte()
            )
            return Base64.getEncoder().encodeToString(bytes)
        }

        moonshineFiles.forEach { model ->
            val target = File(moonshineDirectory, model.name)
            fun valid(file: File): Boolean =
                file.isFile && file.length() == model.bytes &&
                    runCatching { crc32cBase64(file) == model.crc32cBase64 }.getOrDefault(false)

            if (!valid(target)) {
                target.delete()
                val partial = File(moonshineDirectory, model.name + ".part")
                partial.delete()
                val connection = (URL("$moonshineBase/${model.name}").openConnection() as HttpURLConnection).apply {
                    connectTimeout = 30_000
                    readTimeout = 180_000
                    instanceFollowRedirects = true
                }
                try {
                    connection.connect()
                    check(connection.responseCode in 200..299) {
                        "Moonshine model download failed for ${model.name}: HTTP ${connection.responseCode}"
                    }
                    connection.inputStream.use { input ->
                        partial.outputStream().buffered().use { output -> input.copyTo(output) }
                    }
                    check(valid(partial)) {
                        "Moonshine model integrity check failed for ${model.name}"
                    }
                    check(partial.renameTo(target)) {
                        "Could not finalize Moonshine model file ${model.name}"
                    }
                    logger.lifecycle("Bundled Moonshine Arabic model file: ${model.name} (${target.length()} bytes)")
                } finally {
                    connection.disconnect()
                    partial.delete()
                }
            } else {
                logger.lifecycle("Using cached Moonshine Arabic model file: ${model.name}")
            }
        }

        // Legacy Vosk archives remain packaged for backward compatibility; ECAPA handles speaker embeddings and Moonshine performs ASR.
        data class ModelArchive(val fileName: String, val url: String, val minimumBytes: Long, val requiredEntry: String)
        val archives = listOf(
            ModelArchive(
                "vosk-model-small-ar-tn-0.1-linto.zip",
                "https://alphacephei.com/vosk/models/vosk-model-small-ar-tn-0.1-linto.zip",
                100_000_000L,
                "am/final.mdl"
            ),
            ModelArchive(
                "vosk-model-spk-0.4.zip",
                "https://alphacephei.com/vosk/models/vosk-model-spk-0.4.zip",
                5_000_000L,
                "final.ext.raw"
            )
        )
        archives.forEach { model ->
            val target = File(voiceRoot, model.fileName)
            fun isValid(file: File): Boolean {
                if (!file.isFile || file.length() < model.minimumBytes) return false
                return runCatching {
                    ZipFile(file).use { zip ->
                        val entries = zip.entries()
                        var found = false
                        while (entries.hasMoreElements()) {
                            if (entries.nextElement().name.endsWith(model.requiredEntry)) found = true
                        }
                        found
                    }
                }.getOrDefault(false)
            }
            if (isValid(target)) {
                logger.lifecycle("Using bundled speaker model archive: ${model.fileName}")
            } else {
                target.delete()
                val partial = File(voiceRoot, model.fileName + ".part")
                partial.delete()
                val connection = (URL(model.url).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 30_000
                    readTimeout = 180_000
                    instanceFollowRedirects = true
                }
                try {
                    connection.connect()
                    check(connection.responseCode in 200..299) {
                        "Vosk speaker model download failed for ${model.fileName}: HTTP ${connection.responseCode}"
                    }
                    connection.inputStream.use { input ->
                        partial.outputStream().buffered().use { output -> input.copyTo(output) }
                    }
                    check(isValid(partial)) { "Downloaded Vosk speaker model is incomplete: ${model.fileName}" }
                    check(partial.renameTo(target)) { "Could not finalize Vosk speaker model: ${model.fileName}" }
                    logger.lifecycle("Bundled speaker model archive: ${model.fileName} (${target.length()} bytes)")
                } finally {
                    connection.disconnect()
                    partial.delete()
                }
            }
        }

        // Google YAMNet: general sound-event classifier. Pinned by exact SHA-256.
        val yamnet = File(voiceRoot, "yamnet.tflite")
        val yamnetSha256 = "4d8b4a53282dc83ef04e3e7dbc4fbc98082e34e44ed798e16c3a0cdd4c584faf"
        fun sha256(file: File): String {
            val digest = MessageDigest.getInstance("SHA-256")
            file.inputStream().buffered().use { input ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    digest.update(buffer, 0, count)
                }
            }
            return digest.digest().joinToString("") { byte -> "%02x".format(byte.toInt() and 0xff) }
        }
        if (!yamnet.isFile || yamnet.length() != 4_126_810L ||
            runCatching { sha256(yamnet) != yamnetSha256 }.getOrDefault(true)
        ) {
            yamnet.delete()
            val partial = File(voiceRoot, "yamnet.tflite.part")
            partial.delete()
            val connection = (URL("https://storage.googleapis.com/mediapipe-models/audio_classifier/yamnet/float32/1/yamnet.tflite").openConnection() as HttpURLConnection).apply {
                connectTimeout = 30_000
                readTimeout = 180_000
                instanceFollowRedirects = true
            }
            try {
                connection.connect()
                check(connection.responseCode in 200..299) { "YAMNet download failed: HTTP ${connection.responseCode}" }
                connection.inputStream.use { input ->
                    partial.outputStream().buffered().use { output -> input.copyTo(output) }
                }
                check(partial.length() == 4_126_810L && sha256(partial) == yamnetSha256) {
                    "YAMNet model integrity check failed"
                }
                check(partial.renameTo(yamnet)) { "Could not finalize YAMNet model" }
                logger.lifecycle("Bundled YAMNet audio model (${yamnet.length()} bytes)")
            } finally {
                connection.disconnect()
                partial.delete()
            }
        } else {
            logger.lifecycle("Using cached YAMNet audio model")
        }
    }
}
tasks.named("preBuild").configure { dependsOn(prepareBundledVoiceModels) }

dependencies {
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.10.0")
    implementation(platform("androidx.compose:compose-bom:2025.01.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("com.google.android.gms:play-services-nearby:19.3.0")
    implementation("com.google.zxing:core:3.5.3")
    implementation("net.java.dev.jna:jna:5.18.1@aar")
    implementation("com.alphacephei:vosk-android:0.3.75@aar")
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.20.0")
    implementation("ai.moonshine:moonshine-voice:0.1.6")
    implementation("com.google.mediapipe:tasks-audio:0.10.35")
    implementation("com.google.android.gms:play-services-code-scanner:16.1.0")
    implementation("androidx.room:room-runtime:2.6.1")
    implementation("androidx.room:room-ktx:2.6.1")
    implementation("androidx.work:work-runtime-ktx:2.10.0")
    ksp("androidx.room:room-compiler:2.6.1")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
