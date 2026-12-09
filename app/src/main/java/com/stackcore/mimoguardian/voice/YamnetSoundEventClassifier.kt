package com.stackcore.mimoguardian.voice

import android.content.Context
import com.google.mediapipe.tasks.audio.audioclassifier.AudioClassifier
import com.google.mediapipe.tasks.components.containers.AudioData
import com.google.mediapipe.tasks.components.containers.AudioData.AudioDataFormat
import com.google.mediapipe.tasks.audio.core.RunningMode
import com.google.mediapipe.tasks.core.BaseOptions
import java.io.Closeable

/**
 * Experimental on-device acoustic-event classifier.
 *
 * Feed this classifier mono 16 kHz float PCM from the app's shared microphone pipeline.
 * YAMNet recognizes general AudioSet events; its output is evidence only and MUST NOT
 * create or dispatch an emergency alert without independent confirmation.
 */
class YamnetSoundEventClassifier(context: Context) : Closeable {
    private val classifier = AudioClassifier.createFromOptions(
        context.applicationContext,
        AudioClassifier.AudioClassifierOptions.builder()
            .setBaseOptions(BaseOptions.builder().setModelAssetPath(MODEL_ASSET_PATH).build())
            .setRunningMode(RunningMode.AUDIO_CLIPS)
            // Keep all classes so scream/cry labels are not hidden by a top-5 cutoff.
            .setMaxResults(521)
            .build()
    )
    private val format = AudioDataFormat.builder()
        .setNumOfChannels(1)
        .setSampleRate(SAMPLE_RATE_HZ)
        .build()

    /**
     * Classifies one 0.975-second mono PCM window.
     * Samples must be normalized to [-1, 1] and sampled at 16 kHz.
     */
    @Synchronized
    fun classify(samples: FloatArray): List<SoundEventScore> {
        require(samples.size == WINDOW_SAMPLES) {
            "YAMNet expects exactly $WINDOW_SAMPLES samples (0.975 seconds at 16 kHz)."
        }
        require(samples.all { it.isFinite() && it in -1.0f..1.0f }) {
            "PCM samples must be finite and normalized to [-1, 1]."
        }

        val audio = AudioData.create(format, samples.size)
        audio.load(samples)
        val result = classifier.classify(audio)
        return result.classificationResults()
            .flatMap { it.classifications() }
            .flatMap { it.categories() }
            .map { SoundEventScore(it.categoryName(), it.score()) }
            .sortedByDescending { it.score }
    }

    override fun close() {
        classifier.close()
    }

    companion object {
        const val MODEL_ASSET_PATH = "voice_models/yamnet.tflite"
        const val SAMPLE_RATE_HZ = 16_000f
        const val WINDOW_SAMPLES = 15_600
        const val HOP_SAMPLES = 8_000
    }
}

data class SoundEventScore(
    val label: String,
    val score: Float
)

/**
 * Conservative acoustic evidence policy. A cue must persist across at least two of
 * the last three windows. This reduces one-window spikes but is not a validated
 * emergency detector and is not allowed to send an SOS by itself.
 */
class AcousticEvidenceWindow(
    private val threshold: Float = DEFAULT_THRESHOLD,
    private val requiredHits: Int = REQUIRED_HITS,
    private val historySize: Int = HISTORY_SIZE
) {
    private val recent = ArrayDeque<Boolean>()

    init {
        require(threshold in 0f..1f)
        require(requiredHits in 1..historySize)
    }

    @Synchronized
    fun observe(scores: List<SoundEventScore>): Boolean {
        val detected = scores.any {
            it.label.trim().lowercase() in TARGET_LABELS && it.score >= threshold
        }
        recent.addLast(detected)
        while (recent.size > historySize) recent.removeFirst()
        return recent.count { it } >= requiredHits
    }

    @Synchronized
    fun reset() {
        recent.clear()
    }

    companion object {
        const val DEFAULT_THRESHOLD = 0.30f
        const val REQUIRED_HITS = 2
        const val HISTORY_SIZE = 3

        // AudioSet/YAMNet labels. These are candidate cues, not a complete distress taxonomy.
        val TARGET_LABELS = setOf(
            "screaming",
            "shout",
            "yell",
            "crying, sobbing",
            "sobbing"
        )
    }
}
