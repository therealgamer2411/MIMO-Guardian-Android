import java.net.HttpURLConnection
import java.net.URL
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
        versionCode = 6
        versionName = "0.6.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    sourceSets.getByName("main").assets.srcDir(bundledVoiceAssets)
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
    description = "Downloads and validates offline voice models that are packaged inside the APK."
    outputs.dir(bundledVoiceAssets)
    doLast {
        val destination = bundledVoiceAssets.get().dir("voice_models").asFile
        destination.mkdirs()
        data class ModelArchive(val fileName: String, val url: String, val minimumBytes: Long, val requiredEntry: String)
        val archives = listOf(
            ModelArchive("vosk-model-small-ar-tn-0.1-linto.zip", "https://alphacephei.com/vosk/models/vosk-model-small-ar-tn-0.1-linto.zip", 100_000_000L, "am/final.mdl"),
            ModelArchive("vosk-model-spk-0.4.zip", "https://alphacephei.com/vosk/models/vosk-model-spk-0.4.zip", 5_000_000L, "final.ext.raw")
        )
        archives.forEach { model ->
            val target = File(destination, model.fileName)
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
                logger.lifecycle("Using bundled voice model: ${model.fileName}")
            } else {
                target.delete()
                val partial = File(destination, model.fileName + ".part")
                partial.delete()
                val connection = (URL(model.url).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 30_000
                    readTimeout = 180_000
                    instanceFollowRedirects = true
                }
                try {
                    connection.connect()
                    check(connection.responseCode in 200..299) {
                        "Voice model download failed for ${model.fileName}: HTTP ${connection.responseCode}"
                    }
                    connection.inputStream.use { input ->
                        partial.outputStream().buffered().use { output -> input.copyTo(output) }
                    }
                    check(isValid(partial)) { "Downloaded voice model is incomplete: ${model.fileName}" }
                    check(partial.renameTo(target)) { "Could not finalize voice model: ${model.fileName}" }
                    logger.lifecycle("Bundled voice model ready: ${model.fileName} (${target.length()} bytes)")
                } finally {
                    connection.disconnect()
                    partial.delete()
                }
            }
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
    implementation("com.google.android.gms:play-services-code-scanner:16.1.0")
    implementation("androidx.room:room-runtime:2.6.1")
    implementation("androidx.room:room-ktx:2.6.1")
    ksp("androidx.room:room-compiler:2.6.1")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
