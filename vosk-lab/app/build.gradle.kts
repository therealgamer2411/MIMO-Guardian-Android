import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.ZipFile

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val bundledVoskAssets = layout.buildDirectory.dir("generated/vosk-model-assets")

android {
    namespace = "com.mimo.guardian.vosklab"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.mimo.guardian.vosklab"
        minSdk = 23
        targetSdk = 35
        versionCode = 2
        versionName = "1.1.0"
    }

    sourceSets.getByName("main").assets.srcDir(bundledVoskAssets)

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    packaging {
        jniLibs { pickFirsts += setOf("**/libjnidispatch.so") }
    }
}

val prepareBundledVoskModels by tasks.registering {
    group = "build setup"
    description = "Downloads, validates and packages Arabic speech and Vosk speaker models inside the APK."
    outputs.dir(bundledVoskAssets)

    doLast {
        val assetRoot = bundledVoskAssets.get().asFile
        val modelRoot = File(assetRoot, "vosk_models")
        check(modelRoot.mkdirs() || modelRoot.isDirectory)

        fun hasFile(root: File, relative: String): Boolean =
            root.walkTopDown().any { it.isFile && it.relativeTo(root).invariantSeparatorsPath.endsWith(relative) }

        fun downloadAndExtract(address: String, destination: File, requiredFiles: List<String>) {
            if (requiredFiles.all { hasFile(destination, it) }) {
                logger.lifecycle("Using cached bundled Vosk model: ${destination.name}")
                return
            }
            destination.deleteRecursively()
            check(destination.mkdirs() || destination.isDirectory)
            val archive = File(temporaryDir, "${destination.name}.zip")
            archive.delete()
            val connection = (URL(address).openConnection() as HttpURLConnection).apply {
                connectTimeout = 30_000
                readTimeout = 300_000
                instanceFollowRedirects = true
            }
            try {
                connection.connect()
                check(connection.responseCode in 200..299) {
                    "Vosk model download failed for ${destination.name}: HTTP ${connection.responseCode}"
                }
                connection.inputStream.use { input -> archive.outputStream().buffered().use { output -> input.copyTo(output) } }
                check(archive.length() > 1_000_000L) { "Downloaded Vosk archive is unexpectedly small: ${destination.name}" }
            } finally {
                connection.disconnect()
            }
            ZipFile(archive).use { zip ->
                val base = destination.canonicalFile
                val entries = zip.entries()
                while (entries.hasMoreElements()) {
                    val entry = entries.nextElement()
                    val output = File(destination, entry.name)
                    val resolved = output.canonicalFile
                    check(resolved.path == base.path || resolved.path.startsWith(base.path + File.separator)) {
                        "Unsafe path in Vosk model archive: ${entry.name}"
                    }
                    if (entry.isDirectory) output.mkdirs()
                    else {
                        output.parentFile?.mkdirs()
                        zip.getInputStream(entry).use { input -> output.outputStream().buffered().use { it.write(input.readBytes()) } }
                    }
                }
            }
            check(requiredFiles.all { hasFile(destination, it) }) {
                "Vosk model validation failed for ${destination.name}; missing: ${requiredFiles.filterNot { hasFile(destination, it) }}"
            }
            logger.lifecycle("Packaged Vosk model: ${destination.name} (${destination.walkTopDown().filter { it.isFile }.count()} files)")
        }

        downloadAndExtract(
            "https://alphacephei.com/vosk/models/vosk-model-small-ar-tn-0.1-linto.zip",
            File(modelRoot, "arabic"),
            listOf("am/final.mdl", "conf/model.conf")
        )
        downloadAndExtract(
            "https://alphacephei.com/vosk/models/vosk-model-spk-0.4.zip",
            File(modelRoot, "speaker"),
            listOf("final.ext.raw", "mfcc.conf", "mean.vec", "transform.mat")
        )
    }
}

tasks.named("preBuild").configure { dependsOn(prepareBundledVoskModels) }

dependencies {
    implementation("com.alphacephei:vosk-android:0.3.75@aar")
    implementation("net.java.dev.jna:jna:5.18.1@aar")
}
