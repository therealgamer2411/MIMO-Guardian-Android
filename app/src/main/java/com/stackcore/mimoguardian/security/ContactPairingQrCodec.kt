package com.stackcore.mimoguardian.security

import java.security.MessageDigest
import java.util.Base64

data class ContactPairingPayload(
    val displayName: String,
    val fingerprint: String,
    val publicKeyX509: ByteArray
)

/**
 * Compact, versioned QR transport. Parsing never establishes trust:
 * callers must display the fingerprint and require independent comparison.
 */
object ContactPairingQrCodec {
    private const val PREFIX = "MIMO-GUARDIAN-CONTACT:"
    private const val MAX_QR_CHARS = 12_000

    fun create(displayName: String, publicKeyX509: ByteArray): String {
        require(publicKeyX509.isNotEmpty() && publicKeyX509.size <= 4096)
        val safeName = displayName.trim().replace(Regex("[\\r\\n|]"), " ")
            .take(48).ifBlank { "MIMO Guardian contact" }
        val fingerprint = EmergencyEnvelopeAuthenticator.fingerprint(publicKeyX509)
        val payload = listOf(
            "1",
            safeName,
            fingerprint,
            Base64.getEncoder().encodeToString(publicKeyX509)
        ).joinToString("\n")
        return PREFIX + Base64.getUrlEncoder().withoutPadding()
            .encodeToString(payload.toByteArray(Charsets.UTF_8))
    }

    fun parse(raw: String): ContactPairingPayload {
        require(raw.length <= MAX_QR_CHARS) { "Pairing QR is too large" }
        require(raw.startsWith(PREFIX)) { "This is not a MIMO Guardian contact QR" }
        val decoded = Base64.getUrlDecoder().decode(raw.removePrefix(PREFIX))
        val fields = decoded.toString(Charsets.UTF_8).split("\n", limit = 4)
        require(fields.size == 4 && fields[0] == "1") { "Unsupported or malformed contact QR" }
        val name = fields[1].trim().take(48).ifBlank { "MIMO Guardian contact" }
        val key = Base64.getDecoder().decode(fields[3])
        require(key.isNotEmpty() && key.size <= 4096) { "Invalid public key size" }
        val suppliedFingerprint = fields[2].lowercase()
        require(suppliedFingerprint.matches(Regex("[0-9a-f]{64}"))) { "Invalid fingerprint format" }
        val calculated = EmergencyEnvelopeAuthenticator.fingerprint(key)
        require(MessageDigest.isEqual(
            suppliedFingerprint.toByteArray(Charsets.US_ASCII),
            calculated.toByteArray(Charsets.US_ASCII)
        )) { "Pairing QR fingerprint does not match its public key" }
        return ContactPairingPayload(name, suppliedFingerprint, key)
    }
}
