package com.stackcore.mimoguardian.security

import com.stackcore.mimoguardian.mesh.EmergencyPacket
import org.json.JSONObject
import java.util.Base64

/** Encodes an AES-GCM payload plus its RSA-OAEP-wrapped content key for the opaque packet field. */
object EncryptedPayloadCodec {
    fun encode(payload: GuardianCrypto.EncryptedPayload): ByteArray =
        JSONObject()
            .put("v", 1)
            .put("wrappedKey", Base64.getEncoder().encodeToString(payload.wrappedContentKey))
            .put("iv", Base64.getEncoder().encodeToString(payload.iv))
            .put("ciphertext", Base64.getEncoder().encodeToString(payload.ciphertext))
            .toString()
            .toByteArray(Charsets.UTF_8)

    fun decode(bytes: ByteArray): GuardianCrypto.EncryptedPayload {
        require(bytes.size <= 36 * 1024) { "Encrypted details exceed 36 KiB limit" }
        val json = JSONObject(bytes.toString(Charsets.UTF_8))
        require(json.getInt("v") == 1) { "Unsupported encrypted payload version" }
        val iv = Base64.getDecoder().decode(json.getString("iv"))
        require(iv.size == 12) { "Invalid AES-GCM IV length" }
        return GuardianCrypto.EncryptedPayload(
            wrappedContentKey = Base64.getDecoder().decode(json.getString("wrappedKey")),
            iv = iv,
            ciphertext = Base64.getDecoder().decode(json.getString("ciphertext"))
        )
    }
}

/** Binds private victim details cryptographically to the incident identity. */
class EmergencyDetailsCipher(private val crypto: GuardianCrypto) {
    fun encryptForRecipient(
        packet: EmergencyPacket,
        plaintextDetails: ByteArray,
        recipientRsaPublicKeyX509: ByteArray
    ): EmergencyPacket {
        val encrypted = crypto.encryptForRecipient(
            plaintextDetails,
            recipientRsaPublicKeyX509,
            associatedData(packet)
        )
        return packet.copy(opaqueEncryptedDetails = EncryptedPayloadCodec.encode(encrypted))
    }

    fun decryptForSelf(packet: EmergencyPacket): ByteArray {
        val encoded = requireNotNull(packet.opaqueEncryptedDetails) { "No encrypted details in this packet" }
        return crypto.decryptForSelf(EncryptedPayloadCodec.decode(encoded), associatedData(packet))
    }

    private fun associatedData(packet: EmergencyPacket): ByteArray =
        listOf(packet.sosId, packet.originId, packet.kind.name, packet.createdAtEpochMs.toString())
            .joinToString("|")
            .toByteArray(Charsets.UTF_8)
}
