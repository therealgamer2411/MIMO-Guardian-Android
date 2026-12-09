package com.stackcore.mimoguardian.voice

import android.content.Context
import android.util.Base64
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import org.json.JSONArray
import org.json.JSONObject
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlin.math.sqrt

class VoiceBiometricStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("mimo_voice_identity", Context.MODE_PRIVATE)
    @Synchronized fun hasProfile(): Boolean = readProfileVector() != null
    @Synchronized fun save(vectors: List<FloatArray>) {
        require(vectors.size >= MIN_ENROLLMENT_UTTERANCES)
        val size = vectors.first().size
        require(size >= 64 && vectors.all { it.size == size })
        val average = FloatArray(size)
        vectors.forEach { vector -> vector.forEachIndexed { i, value -> average[i] += value } }
        average.indices.forEach { average[it] /= vectors.size }
        val normalized = normalize(average) ?: error("تعذر تكوين بصمة مستقرة")
        val json = JSONObject().put("version", 1).put("vector", JSONArray().also { a -> normalized.forEach { a.put(it.toDouble()) } }).toString()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val encrypted = cipher.doFinal(json.toByteArray(Charsets.UTF_8))
        prefs.edit().putString(KEY_PROFILE, Base64.encodeToString(cipher.iv + encrypted, Base64.NO_WRAP)).apply()
    }
    @Synchronized fun similarity(candidate: FloatArray): Float? {
        val enrolled = readProfileVector() ?: return null
        if (candidate.size != enrolled.size) return null
        return cosine(enrolled, candidate)
    }
    private fun readProfileVector(): FloatArray? {
        val encoded = prefs.getString(KEY_PROFILE, null) ?: return null
        return runCatching {
            val all = Base64.decode(encoded, Base64.NO_WRAP)
            require(all.size > 12)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, all.copyOfRange(0, 12)))
            val json = JSONObject(String(cipher.doFinal(all.copyOfRange(12, all.size)), Charsets.UTF_8))
            val values = json.getJSONArray("vector")
            require(values.length() >= 64)
            FloatArray(values.length()) { values.getDouble(it).toFloat().also { value -> require(value.isFinite()) } }
                .also { require(normalize(it) != null) }
        }.getOrNull()
    }
    @Synchronized fun clear() { prefs.edit().remove(KEY_PROFILE).apply() }
    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setKeySize(256).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setRandomizedEncryptionRequired(true).build())
            generateKey()
        }
    }
    private fun normalize(v: FloatArray): FloatArray? {
        val n = sqrt(v.sumOf { (it * it).toDouble() }).toFloat()
        if (!n.isFinite() || n < 1e-6f) return null
        return FloatArray(v.size) { v[it] / n }
    }
    private fun cosine(a: FloatArray, b: FloatArray): Float {
        val x = normalize(a) ?: return -1f
        val y = normalize(b) ?: return -1f
        return x.indices.sumOf { (x[it] * y[it]).toDouble() }.toFloat()
    }
    companion object {
        const val MIN_ENROLLMENT_UTTERANCES = 4
        private const val KEY_PROFILE = "encrypted_owner_xvector_v1"
        private const val KEY_ALIAS = "mimo_guardian_voice_aes_v1"
    }
}