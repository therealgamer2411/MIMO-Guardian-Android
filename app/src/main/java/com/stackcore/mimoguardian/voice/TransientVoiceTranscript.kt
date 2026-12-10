package com.stackcore.mimoguardian.voice

data class VoiceTranscriptSnapshot(
    val text: String = "",
    val updatedAtEpochMs: Long = 0L
)

/**
 * Short-lived in-process speech preview shared by the service and UI.
 * Recognized ambient speech is never written to SharedPreferences or disk.
 */
object TransientVoiceTranscript {
    private const val MAX_PREVIEW_CHARS = 90
    private const val DEFAULT_TTL_MS = 15_000L

    @Volatile
    private var latest = VoiceTranscriptSnapshot()

    fun publish(text: String) {
        val clean = text.trim().take(MAX_PREVIEW_CHARS)
        latest = if (clean.isBlank()) {
            VoiceTranscriptSnapshot()
        } else {
            VoiceTranscriptSnapshot(clean, System.currentTimeMillis())
        }
    }

    fun snapshot(maxAgeMs: Long = DEFAULT_TTL_MS): VoiceTranscriptSnapshot {
        val current = latest
        val age = System.currentTimeMillis() - current.updatedAtEpochMs
        return if (
            current.updatedAtEpochMs <= 0L ||
            age < 0L ||
            age > maxAgeMs.coerceAtLeast(0L)
        ) VoiceTranscriptSnapshot() else current
    }

    fun clear() {
        latest = VoiceTranscriptSnapshot()
    }
}
