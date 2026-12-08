package com.stackcore.mimoguardian.security

import com.stackcore.mimoguardian.mesh.EmergencyPacket
import com.stackcore.mimoguardian.mesh.EmergencyWireCodec
import org.json.JSONObject
import java.security.MessageDigest
import java.util.Base64

data class AuthenticatedEmergencyEnvelope(
    val packetBytes: ByteArray,
    val originPublicKeyX509: ByteArray,
    val signature: ByteArray
)

/**
 * Signs incident content while excluding the mutable relay hop count, and binds originId to the signing-key fingerprint.
 * A valid self-signature proves packet integrity and continuity, not that the key belongs to
 * a real person. Trust must be established separately (for example by a verified contact link).
 */
class EmergencyEnvelopeAuthenticator(private val crypto: GuardianCrypto) {
    fun localOriginId(): String = fingerprint(crypto.signingPublicKey())

    fun seal(packet: EmergencyPacket): AuthenticatedEmergencyEnvelope {
        require(packet.hopCount == 0) { "Origin packets must start at hop zero" }
        val signed = crypto.sign(EmergencyWireCodec.encode(packet.copy(hopCount = 0)))
        require(packet.originId == fingerprint(signed.publicKeyX509)) {
            "Packet originId must be the SHA-256 fingerprint of its signing public key"
        }
        return AuthenticatedEmergencyEnvelope(
            EmergencyWireCodec.encode(packet),
            signed.publicKeyX509,
            signed.signature
        )
    }

    fun open(
        envelope: AuthenticatedEmergencyEnvelope,
        trustedOriginPublicKeyX509: ByteArray? = null
    ): EmergencyPacket {
        require(envelope.packetBytes.size <= 64 * 1024) { "Packet exceeds size limit" }
        require(envelope.originPublicKeyX509.size <= 4096) { "Public key exceeds size limit" }
        require(envelope.signature.size <= 1024) { "Signature exceeds size limit" }

        if (trustedOriginPublicKeyX509 != null) {
            require(trustedOriginPublicKeyX509.contentEquals(envelope.originPublicKeyX509)) {
                "Origin key does not match trusted contact key"
            }
        }
        val packet = EmergencyWireCodec.decode(envelope.packetBytes)
        require(crypto.verify(
            EmergencyWireCodec.encode(packet.copy(hopCount = 0)),
            envelope.originPublicKeyX509,
            envelope.signature
        )) { "Invalid emergency packet signature" }

        require(packet.originId == fingerprint(envelope.originPublicKeyX509)) {
            "Origin identity fingerprint mismatch"
        }
        return packet
    }

    /** Increment mutable routing hops while preserving the origin-signed incident data. */
    fun forward(envelope: AuthenticatedEmergencyEnvelope, nowEpochMs: Long): AuthenticatedEmergencyEnvelope? {
        val packet = open(envelope)
        if (!packet.canRelay(nowEpochMs)) return null
        return envelope.copy(packetBytes = EmergencyWireCodec.encode(packet.forwarded()))
    }

    fun encode(envelope: AuthenticatedEmergencyEnvelope): ByteArray =
        JSONObject()
            .put("v", 1)
            .put("packet", Base64.getEncoder().encodeToString(envelope.packetBytes))
            .put("originKey", Base64.getEncoder().encodeToString(envelope.originPublicKeyX509))
            .put("signature", Base64.getEncoder().encodeToString(envelope.signature))
            .toString()
            .toByteArray(Charsets.UTF_8)
            .also { require(it.size <= 72 * 1024) { "Envelope exceeds 72 KiB limit" } }

    fun decode(bytes: ByteArray): AuthenticatedEmergencyEnvelope {
        require(bytes.size <= 72 * 1024) { "Envelope exceeds 72 KiB limit" }
        val json = JSONObject(bytes.toString(Charsets.UTF_8))
        require(json.getInt("v") == 1) { "Unsupported envelope version" }
        return AuthenticatedEmergencyEnvelope(
            packetBytes = Base64.getDecoder().decode(json.getString("packet")),
            originPublicKeyX509 = Base64.getDecoder().decode(json.getString("originKey")),
            signature = Base64.getDecoder().decode(json.getString("signature"))
        )
    }

    companion object {
        fun fingerprint(publicKeyX509: ByteArray): String =
            MessageDigest.getInstance("SHA-256").digest(publicKeyX509)
                .joinToString("") { "%02x".format(it) }
    }
}
