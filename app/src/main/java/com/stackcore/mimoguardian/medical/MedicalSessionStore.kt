package com.stackcore.mimoguardian.medical

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.security.KeyStore
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

data class MedicalTranscriptEntry(
    val timestampEpochMs: Long,
    val speaker: String,
    val text: String,
    val eventType: String
)

data class MedicalSessionSnapshot(
    val id: String,
    val linkedSosId: String?,
    val startedAtEpochMs: Long,
    val endedAtEpochMs: Long?,
    val entries: List<MedicalTranscriptEntry>
)

/**
 * Encrypted, app-private, offline-only medical conversation journal.
 * This store has no networking code and is intentionally not connected to Make.
 */
class MedicalSessionStore(context: Context) {
    private val root = File(context.applicationContext.noBackupFilesDir, "medical_sessions")
    private val keyAlias = "mimo_medical_session_aes_v1"

    @Synchronized
    fun start(linkedSosId: String?): MedicalSessionSnapshot {
        check(root.mkdirs() || root.isDirectory) { "تعذر إنشاء سجل الطوارئ المحلي" }
        val snapshot = MedicalSessionSnapshot(
            id = UUID.randomUUID().toString(),
            linkedSosId = linkedSosId?.takeIf { it.isNotBlank() },
            startedAtEpochMs = System.currentTimeMillis(),
            endedAtEpochMs = null,
            entries = emptyList()
        )
        write(snapshot)
        return snapshot
    }

    @Synchronized
    fun append(
        sessionId: String,
        speaker: String,
        text: String,
        eventType: String = "MESSAGE"
    ): MedicalTranscriptEntry {
        requireValidId(sessionId)
        val cleanText = text.trim().take(MAX_ENTRY_CHARS)
        require(cleanText.isNotBlank()) { "لا يمكن حفظ رسالة فارغة" }
        val current = read(sessionId) ?: error("جلسة الطوارئ غير موجودة")
        val entry = MedicalTranscriptEntry(
            timestampEpochMs = System.currentTimeMillis(),
            speaker = speaker.take(24),
            text = cleanText,
            eventType = eventType.take(32)
        )
        write(current.copy(entries = current.entries + entry))
        return entry
    }

    @Synchronized
    fun finish(sessionId: String): MedicalSessionSnapshot? {
        requireValidId(sessionId)
        val current = read(sessionId) ?: return null
        val updated = current.copy(endedAtEpochMs = current.endedAtEpochMs ?: System.currentTimeMillis())
        write(updated)
        return updated
    }

    @Synchronized
    fun read(sessionId: String): MedicalSessionSnapshot? {
        requireValidId(sessionId)
        val file = sessionFile(sessionId)
        if (!file.isFile) return null
        val payload = decrypt(file.readBytes())
        val rootJson = JSONObject(String(payload, Charsets.UTF_8))
        val entriesJson = rootJson.optJSONArray("entries") ?: JSONArray()
        val entries = buildList {
            for (index in 0 until entriesJson.length()) {
                val item = entriesJson.getJSONObject(index)
                add(
                    MedicalTranscriptEntry(
                        timestampEpochMs = item.optLong("at"),
                        speaker = item.optString("speaker", "SYSTEM"),
                        text = item.optString("text"),
                        eventType = item.optString("event", "MESSAGE")
                    )
                )
            }
        }
        return MedicalSessionSnapshot(
            id = rootJson.getString("id"),
            linkedSosId = rootJson.optString("linkedSosId").takeIf { it.isNotBlank() && it != "null" },
            startedAtEpochMs = rootJson.getLong("startedAt"),
            endedAtEpochMs = rootJson.optLong("endedAt").takeIf { it > 0L },
            entries = entries
        )
    }

    @Synchronized
    fun latestForSos(sosId: String): MedicalSessionSnapshot? {
        if (sosId.isBlank() || !root.isDirectory) return null
        return root.listFiles { file -> file.isFile && file.extension == "mmed" }
            .orEmpty()
            .sortedByDescending { it.lastModified() }
            .asSequence()
            .mapNotNull { file -> runCatching { read(file.nameWithoutExtension) }.getOrNull() }
            .firstOrNull { it.linkedSosId == sosId }
    }

    @Synchronized
    fun recentSessions(limit: Int = 20): List<MedicalSessionSnapshot> {
        if (!root.isDirectory) return emptyList()
        return root.listFiles { file -> file.isFile && file.extension == "mmed" }
            .orEmpty()
            .sortedByDescending { it.lastModified() }
            .take(limit.coerceIn(1, 100))
            .mapNotNull { file -> runCatching { read(file.nameWithoutExtension) }.getOrNull() }
    }

    private fun write(snapshot: MedicalSessionSnapshot) {
        check(root.mkdirs() || root.isDirectory) { "تعذر إنشاء سجل الطوارئ المحلي" }
        val entries = JSONArray()
        snapshot.entries.forEach { entry ->
            entries.put(
                JSONObject()
                    .put("at", entry.timestampEpochMs)
                    .put("speaker", entry.speaker)
                    .put("text", entry.text)
                    .put("event", entry.eventType)
            )
        }
        val json = JSONObject()
            .put("id", snapshot.id)
            .put("linkedSosId", snapshot.linkedSosId)
            .put("startedAt", snapshot.startedAtEpochMs)
            .put("endedAt", snapshot.endedAtEpochMs ?: 0L)
            .put("entries", entries)
            .toString()
            .toByteArray(Charsets.UTF_8)
        val encrypted = encrypt(json)
        val destination = sessionFile(snapshot.id)
        val temporary = File(root, snapshot.id + ".tmp")
        FileOutputStream(temporary).use { output ->
            output.write(encrypted)
            output.fd.sync()
        }
        val backup = File(root, snapshot.id + ".bak")
        if (destination.exists()) {
            backup.delete()
            check(destination.renameTo(backup)) { "تعذر تحديث سجل الطوارئ" }
        }
        if (!temporary.renameTo(destination)) {
            if (backup.exists()) backup.renameTo(destination)
            temporary.delete()
            error("تعذر حفظ سجل الطوارئ محليًا")
        }
        backup.delete()
    }

    private fun encrypt(plainText: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, encryptionKey())
        return cipher.iv + cipher.doFinal(plainText)
    }

    private fun decrypt(payload: ByteArray): ByteArray {
        require(payload.size > GCM_IV_BYTES + GCM_TAG_BYTES) { "سجل الطوارئ المشفر غير مكتمل" }
        val iv = payload.copyOfRange(0, GCM_IV_BYTES)
        val encrypted = payload.copyOfRange(GCM_IV_BYTES, payload.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, encryptionKey(), GCMParameterSpec(GCM_TAG_BITS, iv))
        return cipher.doFinal(encrypted)
    }

    private fun encryptionKey(): SecretKey {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (keyStore.getKey(keyAlias, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(
                keyAlias,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .build()
        )
        return generator.generateKey()
    }

    private fun sessionFile(id: String) = File(root, "$id.mmed")

    private fun requireValidId(id: String) {
        require(SESSION_ID_PATTERN.matches(id)) { "معرّف جلسة غير صالح" }
    }

    companion object {
        private const val MAX_ENTRY_CHARS = 4_000
        private const val GCM_IV_BYTES = 12
        private const val GCM_TAG_BYTES = 16
        private const val GCM_TAG_BITS = 128
        private val SESSION_ID_PATTERN = Regex("^[0-9a-fA-F-]{36}$")
    }
}
