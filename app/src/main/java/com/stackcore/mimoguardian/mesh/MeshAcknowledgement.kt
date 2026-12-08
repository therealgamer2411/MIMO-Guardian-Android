package com.stackcore.mimoguardian.mesh

import com.stackcore.mimoguardian.security.GuardianCrypto
import org.json.JSONObject
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.Signature
import java.security.spec.X509EncodedKeySpec
import java.util.Base64

/**
 * A hop-by-hop durable-receipt acknowledgement. It is intentionally not relayed:
 * it confirms that one nearby peer authenticated and stored a specific SOS revision.
 * The key fingerprint identifies the acknowledging installation, not a verified person.
 */
data class MeshAcknowledgement(
    val sosId: String,
    val revision: Long,
    val acknowledgedAtEpochMs: Long,
    val receiverId: String
)

object MeshAcknowledgementCodec {
    private const val VERSION = 1
    private const val TYPE = "ack"
    private const val MAX_BYTES = 8 * 1024

    fun canonicalBytes(sosId: String, revision: Long, acknowledgedAtEpochMs: Long, receiverId: String): ByteArray =
        JSONObject()
            .put("v", VERSION)
            .put("type", TYPE)
            .put("sosId", sosId)
            .put("revision", revision)
            .put("acknowledgedAt", acknowledgedAtEpochMs)
            .put("receiverId", receiverId)
            .toString()
            .toByteArray(Charsets.UTF_8)

    fun create(
        sosId: String,
        revision: Long,
        acknowledgedAtEpochMs: Long,
        crypto: GuardianCrypto
    ): ByteArray {
        require(sosId.isNotBlank())
        require(revision >= 0)
        require(acknowledgedAtEpochMs >= 0)
        val publicKey = crypto.signingPublicKey()
        val receiverId = fingerprint(publicKey)
        val signature = crypto.sign(canonicalBytes(sosId, revision, acknowledgedAtEpochMs, receiverId)).signature
        return JSONObject()
            .put("v", VERSION)
            .put("type", TYPE)
            .put("sosId", sosId)
            .put("revision", revision)
            .put("acknowledgedAt", acknowledgedAtEpochMs)
            .put("receiverId", receiverId)
            .put("publicKey", Base64.getEncoder().encodeToString(publicKey))
            .put("signature", Base64.getEncoder().encodeToString(signature))
            .toString()
            .toByteArray(Charsets.UTF_8)
            .also { require(it.size <= MAX_BYTES) { "Acknowledgement exceeds size limit" } }
    }

    fun isAcknowledgement(bytes: ByteArray): Boolean {
        if (bytes.isEmpty() || bytes.size > MAX_BYTES) return false
        return runCatching { JSONObject(bytes.toString(Charsets.UTF_8)).optString("type") == TYPE }.getOrDefault(false)
    }

    fun decodeAndVerify(bytes: ByteArray): MeshAcknowledgement {
        require(bytes.size in 1..MAX_BYTES) { "Invalid acknowledgement size" }
        val json = JSONObject(bytes.toString(Charsets.UTF_8))
        require(json.getInt("v") == VERSION && json.getString("type") == TYPE) {
            "Unsupported acknowledgement"
        }
        val sosId = json.getString("sosId")
        val revision = json.getLong("revision")
        val acknowledgedAt = json.getLong("acknowledgedAt")
        val receiverId = json.getString("receiverId")
        require(sosId.isNotBlank() && revision >= 0 && acknowledgedAt >= 0)
        val publicKeyBytes = Base64.getDecoder().decode(json.getString("publicKey"))
        val signatureBytes = Base64.getDecoder().decode(json.getString("signature"))
        require(publicKeyBytes.size <= 4096 && signatureBytes.size <= 1024)
        require(receiverId == fingerprint(publicKeyBytes)) { "Acknowledgement identity mismatch" }
        val publicKey = KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(publicKeyBytes))
        val verifier = Signature.getInstance("SHA256withECDSA")
        verifier.initVerify(publicKey)
        verifier.update(canonicalBytes(sosId, revision, acknowledgedAt, receiverId))
        require(verifier.verify(signatureBytes)) { "Invalid acknowledgement signature" }
        return MeshAcknowledgement(sosId, revision, acknowledgedAt, receiverId)
    }

    private fun fingerprint(publicKeyX509: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(publicKeyX509)
            .joinToString("") { "%02x".format(it) }
}
