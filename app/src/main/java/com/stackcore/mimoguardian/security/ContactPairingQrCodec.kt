package com.stackcore.mimoguardian.security

import org.json.JSONObject
import java.security.MessageDigest
import java.util.Base64

data class ContactPairingPayload(
    val displayName: String,
    val fingerprint: String,
    val publicKeyX509: ByteArray
)

/**
 * QR payload transport only. Scanning never silently establishes trust:
 * callers must show the fingerprint and ask for an independent comparison.
 */
object ContactPairingQrCodec {
    private const val PREFIX = "MIMO-GUARDIAN-CONTACT:"
    private const val MAX_QR_CHARS = 12_000

    fun create(displayName: String, publicKeyX509: ByteArray): String {
        require(publicKeyX509.isNotEmpty() && publicKeyX509.size <= 4096)
        val safeName = displayName.trim().take(48).ifBlank { "MIMO Guardian contact" }
        val fingerprint = EmergencyEnvelopeAuthenticator.fingerprint(publicKeyX509)
        val json = JSONObject()
            .put("v", 1)
            .put("name", safeName)
            .put("fingerprint", fingerprint)
            .put("publicKey", Base64.getEncoder().encodeToString(publicKeyX509))
            .toString()
        return PREFIX + Base64.getUrlEncoder().withoutPadding()
            .encodeToString(json.toByteArray(Charsets.UTF_8))
    }

    fun parse(raw: String): ContactPairingPayload {
        require(raw.length <= MAX_QR_CHARS) { "Pairing QR is too large" }
        require(raw.startsWith(PREFIX)) { "This is not a MIMO Guardian contact QR" }
        val decoded = Base64.getUrlDecoder().decode(raw.removePrefix(PREFIX))
        val json = JSONObject(decoded.toString(Charsets.UTF_8))
        require(json.getInt("v") == 1) { "Unsupported contact QR version" }
        val name = json.getString("name").trim().take(48).ifBlank { "MIMO Guardian contact" }
        val key = Base64.getDecoder().decode(json.getString("publicKey"))
        require(key.isNotEmpty() && key.size <= 4096) { "Invalid public key size" }
        val suppliedFingerprint = json.getString("fingerprint").lowercase()
        val calculated = EmergencyEnvelopeAuthenticator.fingerprint(key)
        require(MessageDigest.isEqual(
            suppliedFingerprint.toByteArray(Charsets.US_ASCII),
            calculated.toByteArray(Charsets.US_ASCII)
        )) { "Pairing QR fingerprint does not match its public key" }
        return ContactPairingPayload(name, suppliedFingerprint, key)
    }
}
