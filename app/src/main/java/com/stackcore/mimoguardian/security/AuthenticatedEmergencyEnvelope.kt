package com.stackcore.mimoguardian.security

import com.stackcore.mimoguardian.mesh.EmergencyPacket
import com.stackcore.mimoguardian.mesh.EmergencyWireCodec
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.util.Base64

data class RelayHop(
    val relayId: String,
    val relayPublicKeyX509: ByteArray,
    val hopCount: Int,
    val forwardedAtEpochMs: Long,
    val previousDigest: ByteArray,
    val signature: ByteArray
)

data class AuthenticatedEmergencyEnvelope(
    val packetBytes: ByteArray,
    val originPublicKeyX509: ByteArray,
    val signature: ByteArray,
    val relayTrace: List<RelayHop> = emptyList(),
    val envelopeVersion: Int = 2
)

/** Origin-signed incident plus a hash-chained signature from every forwarding device. */
class EmergencyEnvelopeAuthenticator(private val crypto: GuardianCrypto) {
    fun localOriginId(): String = fingerprint(crypto.signingPublicKey())

    fun seal(packet: EmergencyPacket): AuthenticatedEmergencyEnvelope {
        require(packet.hopCount == 0) { "Origin packets must start at hop zero" }
        val signed = crypto.sign(EmergencyWireCodec.encode(packet.copy(hopCount = 0)))
        require(packet.originId == fingerprint(signed.publicKeyX509)) {
            "Packet originId must be the SHA-256 fingerprint of its signing public key"
        }
        return AuthenticatedEmergencyEnvelope(EmergencyWireCodec.encode(packet), signed.publicKeyX509, signed.signature)
    }

    fun open(envelope: AuthenticatedEmergencyEnvelope, trustedOriginPublicKeyX509: ByteArray? = null): EmergencyPacket {
        require(envelope.packetBytes.size <= 64 * 1024)
        require(envelope.originPublicKeyX509.size <= 4096 && envelope.signature.size <= 1024)
        require(envelope.relayTrace.size <= 32)
        if (trustedOriginPublicKeyX509 != null) {
            require(trustedOriginPublicKeyX509.contentEquals(envelope.originPublicKeyX509)) {
                "Origin key does not match trusted contact key"
            }
        }
        val packet = EmergencyWireCodec.decode(envelope.packetBytes)
        require(crypto.verify(EmergencyWireCodec.encode(packet.copy(hopCount = 0)),
            envelope.originPublicKeyX509, envelope.signature)) { "Invalid emergency packet signature" }
        require(packet.originId == fingerprint(envelope.originPublicKeyX509)) { "Origin identity fingerprint mismatch" }

        // Accept pre-upgrade frames only when they are still at the origin (hop zero).
        if (envelope.envelopeVersion == 1) {
            require(packet.hopCount == 0 && envelope.relayTrace.isEmpty()) {
                "Legacy relay frame has no verifiable hop history"
            }
            return packet
        }
        require(envelope.envelopeVersion == 2) { "Unsupported envelope version" }
        require(packet.hopCount == envelope.relayTrace.size) { "Hop count does not match authenticated relay trace" }

        var expectedDigest = originDigest(packet, envelope.originPublicKeyX509, envelope.signature)
        var previousTime = packet.createdAtEpochMs
        val seenRelays = mutableSetOf(packet.originId)
        envelope.relayTrace.forEachIndexed { index, hop ->
            require(hop.hopCount == index + 1) { "Relay hop sequence is invalid" }
            require(hop.relayPublicKeyX509.size <= 4096 && hop.signature.size <= 1024)
            require(hop.previousDigest.contentEquals(expectedDigest)) { "Relay hash chain is broken" }
            require(hop.relayId == fingerprint(hop.relayPublicKeyX509)) { "Relay identity fingerprint mismatch" }
            require(seenRelays.add(hop.relayId)) { "Repeated relay detected in route" }
            require(hop.forwardedAtEpochMs >= previousTime && hop.forwardedAtEpochMs < packet.expiresAtEpochMs) {
                "Relay timestamp is invalid"
            }
            val canonical = canonicalHopBytes(hop.previousDigest, hop.relayId, hop.hopCount, hop.forwardedAtEpochMs)
            require(crypto.verify(canonical, hop.relayPublicKeyX509, hop.signature)) { "Invalid relay hop signature" }
            expectedDigest = relayDigest(hop, canonical)
            previousTime = hop.forwardedAtEpochMs
        }
        return packet
    }

    fun forward(envelope: AuthenticatedEmergencyEnvelope, nowEpochMs: Long): AuthenticatedEmergencyEnvelope? {
        val packet = open(envelope)
        if (!packet.canRelay(nowEpochMs)) return null
        val relayPublicKey = crypto.signingPublicKey()
        val relayId = fingerprint(relayPublicKey)
        require(relayId != packet.originId && envelope.relayTrace.none { it.relayId == relayId }) {
            "This device already appears in the relay route"
        }
        val previousDigest = if (envelope.envelopeVersion == 1 || envelope.relayTrace.isEmpty()) {
            originDigest(packet, envelope.originPublicKeyX509, envelope.signature)
        } else {
            val last = envelope.relayTrace.last()
            relayDigest(last, canonicalHopBytes(last.previousDigest, last.relayId, last.hopCount, last.forwardedAtEpochMs))
        }
        val nextHop = packet.hopCount + 1
        val canonical = canonicalHopBytes(previousDigest, relayId, nextHop, nowEpochMs)
        val hop = RelayHop(relayId, relayPublicKey, nextHop, nowEpochMs, previousDigest, crypto.sign(canonical).signature)
        return envelope.copy(
            packetBytes = EmergencyWireCodec.encode(packet.forwarded()),
            relayTrace = envelope.relayTrace + hop,
            envelopeVersion = 2
        )
    }

    fun encode(envelope: AuthenticatedEmergencyEnvelope): ByteArray =
        JSONObject().put("v", 2)
            .put("packet", Base64.getEncoder().encodeToString(envelope.packetBytes))
            .put("originKey", Base64.getEncoder().encodeToString(envelope.originPublicKeyX509))
            .put("signature", Base64.getEncoder().encodeToString(envelope.signature))
            .put("relayTrace", JSONArray().apply {
                envelope.relayTrace.forEach { hop ->
                    put(JSONObject().put("relayId", hop.relayId)
                        .put("relayKey", Base64.getEncoder().encodeToString(hop.relayPublicKeyX509))
                        .put("hopCount", hop.hopCount).put("forwardedAt", hop.forwardedAtEpochMs)
                        .put("previousDigest", Base64.getEncoder().encodeToString(hop.previousDigest))
                        .put("signature", Base64.getEncoder().encodeToString(hop.signature)))
                }
            }).toString().toByteArray(Charsets.UTF_8)
            .also { require(it.size <= 72 * 1024) { "Envelope exceeds 72 KiB limit" } }

    fun decode(bytes: ByteArray): AuthenticatedEmergencyEnvelope {
        require(bytes.size <= 72 * 1024)
        val json = JSONObject(bytes.toString(Charsets.UTF_8))
        val version = json.getInt("v")
        require(version == 1 || version == 2) { "Unsupported envelope version" }
        val trace = if (version == 2) {
            val array = json.optJSONArray("relayTrace") ?: JSONArray()
            require(array.length() <= 32)
            (0 until array.length()).map { i ->
                val hop = array.getJSONObject(i)
                RelayHop(hop.getString("relayId"), Base64.getDecoder().decode(hop.getString("relayKey")),
                    hop.getInt("hopCount"), hop.getLong("forwardedAt"),
                    Base64.getDecoder().decode(hop.getString("previousDigest")),
                    Base64.getDecoder().decode(hop.getString("signature")))
            }
        } else emptyList()
        return AuthenticatedEmergencyEnvelope(Base64.getDecoder().decode(json.getString("packet")),
            Base64.getDecoder().decode(json.getString("originKey")),
            Base64.getDecoder().decode(json.getString("signature")), trace, version)
    }

    private fun canonicalHopBytes(previousDigest: ByteArray, relayId: String, hopCount: Int, forwardedAt: Long): ByteArray =
        JSONObject().put("v", 1).put("previousDigest", Base64.getEncoder().encodeToString(previousDigest))
            .put("relayId", relayId).put("hopCount", hopCount).put("forwardedAt", forwardedAt)
            .toString().toByteArray(Charsets.UTF_8)

    private fun originDigest(packet: EmergencyPacket, publicKey: ByteArray, signature: ByteArray): ByteArray {
        val digest = MessageDigest.getInstance("SHA-256")
        digest.update(EmergencyWireCodec.encode(packet.copy(hopCount = 0)))
        digest.update(publicKey); digest.update(signature)
        return digest.digest()
    }

    private fun relayDigest(hop: RelayHop, canonical: ByteArray): ByteArray {
        val digest = MessageDigest.getInstance("SHA-256")
        digest.update(hop.previousDigest); digest.update(canonical)
        digest.update(hop.relayPublicKeyX509); digest.update(hop.signature)
        return digest.digest()
    }

    companion object {
        fun fingerprint(publicKeyX509: ByteArray): String =
            MessageDigest.getInstance("SHA-256").digest(publicKeyX509).joinToString("") { "%02x".format(it) }
    }
}
