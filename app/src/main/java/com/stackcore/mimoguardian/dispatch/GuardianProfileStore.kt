package com.stackcore.mimoguardian.dispatch

import android.content.Context
import android.util.Base64
import org.json.JSONObject
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties

data class GuardianEmergencyProfile(
    val displayName: String,
    val email: String
)

/**
 * Stores emergency identity only as AES-256-GCM ciphertext protected by Android Keystore.
 * A legacy plaintext profile is migrated on first read. If the Keystore key becomes
 * unavailable or invalidated, the app fails closed and asks the user to re-enter details.
 */
class GuardianProfileStore(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences(
        PREFS_NAME,
        Context.MODE_PRIVATE
    )

    @Synchronized
    fun read(): GuardianEmergencyProfile {
        val encrypted = preferences.getString(KEY_ENCRYPTED, null)
        if (!encrypted.isNullOrBlank()) {
            return runCatching { decryptProfile(encrypted) }
                .getOrElse { GuardianEmergencyProfile("", "") }
        }

        // One-time migration from the previous plaintext SharedPreferences format.
        val legacyName = preferences.getString(LEGACY_KEY_NAME, "").orEmpty()
        val legacyEmail = preferences.getString(LEGACY_KEY_EMAIL, "").orEmpty()
        if (legacyName.isNotBlank() || legacyEmail.isNotBlank()) {
            val migrated = runCatching { writeEncrypted(GuardianEmergencyProfile(legacyName, legacyEmail)) }.isSuccess
            if (migrated) {
                preferences.edit()
                    .remove(LEGACY_KEY_NAME)
                    .remove(LEGACY_KEY_EMAIL)
                    .apply()
                return GuardianEmergencyProfile(legacyName, legacyEmail)
            }
            // Do not expose or continue using plaintext legacy values if encryption fails.
            return GuardianEmergencyProfile("", "")
        }
        return GuardianEmergencyProfile("", "")
    }

    @Synchronized
    fun save(displayName: String, email: String) {
        writeEncrypted(GuardianEmergencyProfile(displayName.trim(), email.trim()))
        preferences.edit()
            .remove(LEGACY_KEY_NAME)
            .remove(LEGACY_KEY_EMAIL)
            .apply()
    }

    private fun writeEncrypted(profile: GuardianEmergencyProfile) {
        val json = JSONObject()
            .put("name", profile.displayName)
            .put("email", profile.email)
            .toString()
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val ciphertext = cipher.doFinal(json.toByteArray(Charsets.UTF_8))
        val combined = ByteArray(cipher.iv.size + ciphertext.size)
        System.arraycopy(cipher.iv, 0, combined, 0, cipher.iv.size)
        System.arraycopy(ciphertext, 0, combined, cipher.iv.size, ciphertext.size)
        preferences.edit()
            .putString(KEY_ENCRYPTED, Base64.encodeToString(combined, Base64.NO_WRAP))
            .apply()
    }

    private fun decryptProfile(encoded: String): GuardianEmergencyProfile {
        val combined = Base64.decode(encoded, Base64.NO_WRAP)
        require(combined.size > GCM_IV_BYTES) { "Invalid encrypted profile" }
        val iv = combined.copyOfRange(0, GCM_IV_BYTES)
        val ciphertext = combined.copyOfRange(GCM_IV_BYTES, combined.size)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(GCM_TAG_BITS, iv))
        val json = JSONObject(String(cipher.doFinal(ciphertext), Charsets.UTF_8))
        return GuardianEmergencyProfile(
            displayName = json.optString("name", ""),
            email = json.optString("email", "")
        )
    }

    private fun getOrCreateKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        (keyStore.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setKeySize(256)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .build()
        )
        return generator.generateKey()
    }

    companion object {
        private const val PREFS_NAME = "guardian_emergency_profile"
        private const val KEY_ENCRYPTED = "profile_aes_gcm_v1"
        private const val LEGACY_KEY_NAME = "display_name"
        private const val LEGACY_KEY_EMAIL = "email"
        private const val KEY_ALIAS = "mimo_guardian_profile_aes_v1"
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_IV_BYTES = 12
        private const val GCM_TAG_BITS = 128
    }
}
