package com.stackcore.mimoguardian.mesh

import org.json.JSONObject
import java.util.Base64

/** Versioned wire codec. Decoding is not authentication: verify the sender signature before accept(). */
object EmergencyWireCodec {
    private const val VERSION = 1
    private const val MAX_PACKET_BYTES = 64 * 1024

    fun encode(packet: EmergencyPacket): ByteArray {
        val root = JSONObject()
            .put("v", VERSION)
            .put("sosId", packet.sosId)
            .put("originId", packet.originId)
            .put("kind", packet.kind.name)
            .put("createdAt", packet.createdAtEpochMs)
            .put("expiresAt", packet.expiresAtEpochMs)
            .put("hopCount", packet.hopCount)
            .put("maxHops", packet.maxHops)
            .put("status", packet.status.name)
            .put("revision", packet.revision)
            .put("updatedAt", packet.updatedAtEpochMs)

        packet.location?.let { fix ->
            root.put("location", JSONObject()
                .put("lat", fix.latitude)
                .put("lon", fix.longitude)
                .put("accuracy", fix.accuracyMeters ?: JSONObject.NULL)
                .put("capturedAt", fix.capturedAtEpochMs)
                .put("sequence", fix.sequence))
        }
        packet.opaqueEncryptedDetails?.let {
            root.put("encryptedDetails", Base64.getEncoder().encodeToString(it))
        }
        return root.toString().toByteArray(Charsets.UTF_8).also {
            require(it.size <= MAX_PACKET_BYTES) { "Emergency packet exceeds 64 KiB limit" }
        }
    }

    fun decode(bytes: ByteArray): EmergencyPacket {
        require(bytes.size <= MAX_PACKET_BYTES) { "Emergency packet exceeds 64 KiB limit" }
        val root = JSONObject(bytes.toString(Charsets.UTF_8))
        require(root.getInt("v") == VERSION) { "Unsupported packet version" }
        val locationJson = root.optJSONObject("location")
        val location = locationJson?.let {
            LocationFix(
                latitude = it.getDouble("lat"),
                longitude = it.getDouble("lon"),
                accuracyMeters = if (it.isNull("accuracy")) null else it.getDouble("accuracy").toFloat(),
                capturedAtEpochMs = it.getLong("capturedAt"),
                sequence = it.getLong("sequence")
            )
        }
        val encrypted = if (root.has("encryptedDetails")) {
            Base64.getDecoder().decode(root.getString("encryptedDetails"))
        } else null

        return EmergencyPacket(
            sosId = root.getString("sosId"),
            originId = root.getString("originId"),
            kind = EmergencyKind.valueOf(root.getString("kind")),
            createdAtEpochMs = root.getLong("createdAt"),
            expiresAtEpochMs = root.getLong("expiresAt"),
            hopCount = root.getInt("hopCount"),
            maxHops = root.getInt("maxHops"),
            location = location,
            status = EmergencyStatus.valueOf(root.getString("status")),
            revision = root.getLong("revision"),
            updatedAtEpochMs = root.getLong("updatedAt"),
            opaqueEncryptedDetails = encrypted
        )
    }
}
