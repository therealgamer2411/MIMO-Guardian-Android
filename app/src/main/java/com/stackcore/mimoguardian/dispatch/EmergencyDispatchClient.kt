package com.stackcore.mimoguardian.dispatch

import com.stackcore.mimoguardian.mesh.EmergencyPacket
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** Sends the same emergency-report fields as the MIMO Guardian web flow through a server proxy. */
class EmergencyDispatchClient {
    fun send(
        packet: EmergencyPacket,
        profile: GuardianEmergencyProfile,
        language: String,
        summary: String
    ): Boolean {
        if (profile.displayName.isBlank() || !EMAIL_PATTERN.matches(profile.email)) return false
        val location = packet.location?.let {
            "https://www.google.com/maps?q=${it.latitude},${it.longitude}"
        } ?: "GPS Unavailable"
        val alert = when (packet.kind.name) {
            "POSSIBLE_FALL" -> "سقوط محتمل"
            "MANUAL_SOS" -> "استغاثة يدوية"
            "VOICE_DISTRESS" -> "استغاثة صوتية"
            else -> "حالة طوارئ"
        }
        val body = JSONObject()
            .put("alert", alert)
            .put("user", profile.displayName)
            .put("email", profile.email)
            .put("lang", if (language == "en") "en" else "ar")
            .put("location", location)
            .put("ai_summary", summary.take(2_000))
            .put("sos_id", packet.sosId)
            .put("device_id", packet.originId)
            .toString()
            .toByteArray(Charsets.UTF_8)

        val connection = (URL(DISPATCH_URL).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
            setRequestProperty("Accept", "application/json")
        }
        return try {
            connection.outputStream.use { it.write(body) }
            connection.responseCode == HttpURLConnection.HTTP_ACCEPTED
        } finally {
            connection.disconnect()
        }
    }

    companion object {
        private const val DISPATCH_URL = "https://mimo-guardian-dispatch.vercel.app/api/emergency"
        private const val CONNECT_TIMEOUT_MS = 8_000
        private const val READ_TIMEOUT_MS = 12_000
        private val EMAIL_PATTERN = Regex("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$")
    }
}
