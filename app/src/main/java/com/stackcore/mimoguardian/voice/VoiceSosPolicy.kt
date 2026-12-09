package com.stackcore.mimoguardian.voice

/**
 * Keeps voice identity as supporting evidence, never as an authorization gate for SOS.
 */
internal data class VoiceSosAssessment(
    val shouldPublish: Boolean,
    val ownerMatched: Boolean
)

internal object VoiceSosPolicy {
    fun assess(distressPhraseRecognized: Boolean, speakerScore: Float?): VoiceSosAssessment {
        val ownerMatched = speakerScore != null &&
            speakerScore.isFinite() &&
            speakerScore >= OWNER_MATCH_THRESHOLD
        return VoiceSosAssessment(
            shouldPublish = distressPhraseRecognized,
            ownerMatched = ownerMatched
        )
    }

    private const val OWNER_MATCH_THRESHOLD = 0.55f
}
