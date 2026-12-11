package com.stackcore.mimoguardian.dispatch

import com.stackcore.mimoguardian.mesh.EmergencyPacket
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

data class DispatchResult(
    val accepted: Boolean,
    val message: String,
    val httpCode: Int? = null
)

/** Sends emergency reports through the server-side Make proxy. */
class EmergencyDispatchClient {
    fun send(
        packet: EmergencyPacket,
        profile: GuardianEmergencyProfile,
        language: String,
        summary: String,
        patientAssessment: String? = null
    ): DispatchResult {
        if (profile.displayName.isBlank()) return DispatchResult(false, "أدخل الاسم في ملف الطوارئ")
        if (!EMAIL_PATTERN.matches(profile.email)) return DispatchResult(false, "البريد الإلكتروني في ملف الطوارئ غير صحيح")

        val location = packet.location?.let {
            "https://www.google.com/maps?q=${it.latitude},${it.longitude}"
        } ?: "GPS Unavailable"
        val (eventType, alert) = when (packet.kind) {
            com.stackcore.mimoguardian.mesh.EmergencyKind.POSSIBLE_FALL -> "possible_fall" to "سقوط محتمل"
            com.stackcore.mimoguardian.mesh.EmergencyKind.MANUAL_SOS -> "manual_sos" to "استغاثة يدوية"
            com.stackcore.mimoguardian.mesh.EmergencyKind.VOICE_DISTRESS -> "voice_distress" to "استغاثة صوتية"
            else -> "other" to "حالة طوارئ"
        }
        val body = JSONObject()
            .put("event_type", eventType)
            .put("event_label", alert)
            .put("created_at", packet.createdAtEpochMs)
            .put("alert", alert)
            .put("user", profile.displayName)
            .put("email", profile.email)
            .put("lang", if (language == "en") "en" else "ar")
            .put("location", location)
            .put("ai_summary", summary.take(2_000))
            .put("patient_assessment", patientAssessment?.take(1_800) ?: "")
            .put("update_type", if (patientAssessment.isNullOrBlank()) "initial_alert" else "patient_assessment")
            .put("sos_id", packet.sosId)
            .put("device_id", packet.originId)
            .toString()
            .toByteArray(Charsets.UTF_8)

        val connection = (URL(DISPATCH_URL).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            doInput = true
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
            setRequestProperty("Accept", "application/json")
            setRequestProperty("Cache-Control", "no-store")
        }

        return try {
            connection.outputStream.use { it.write(body) }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val responseText = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            val response = runCatching { JSONObject(responseText) }.getOrNull()
            if (code in 200..299 && response?.optBoolean("ok", true) != false) {
                DispatchResult(true, "قبل الخادم البلاغ للإرسال الآلي", code)
            } else {
                val serverMessage = response?.optString("error")
                    ?.takeIf { !it.isNullOrBlank() && it != "null" }
                DispatchResult(false, serverMessage ?: "رفض الخادم الطلب (HTTP $code)", code)
            }
        } catch (error: Exception) {
            val detail = when (error) {
                is java.net.SocketTimeoutException -> "انتهت مهلة الاتصال بالخادم"
                is java.net.UnknownHostException -> "تعذر الوصول إلى الخادم؛ تحقق من الإنترنت"
                is javax.net.ssl.SSLException -> "تعذر إنشاء اتصال آمن بالخادم"
                else -> error.localizedMessage?.take(120) ?: "خطأ اتصال غير معروف"
            }
            DispatchResult(false, detail)
        } finally {
            connection.disconnect()
        }
    }

    companion object {
        private const val DISPATCH_URL = "https://mimo-guardian-dispatch.vercel.app/api/emergency"
        private const val CONNECT_TIMEOUT_MS = 12_000
        private const val READ_TIMEOUT_MS = 18_000
        private val EMAIL_PATTERN = Regex("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$")
    }
}
