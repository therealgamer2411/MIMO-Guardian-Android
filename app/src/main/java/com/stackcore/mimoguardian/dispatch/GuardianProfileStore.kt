package com.stackcore.mimoguardian.dispatch

import android.content.Context

data class GuardianEmergencyProfile(
    val displayName: String,
    val email: String
)

class GuardianProfileStore(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences(
        "guardian_emergency_profile",
        Context.MODE_PRIVATE
    )

    fun read(): GuardianEmergencyProfile = GuardianEmergencyProfile(
        displayName = preferences.getString(KEY_NAME, "").orEmpty(),
        email = preferences.getString(KEY_EMAIL, "").orEmpty()
    )

    fun save(displayName: String, email: String) {
        preferences.edit()
            .putString(KEY_NAME, displayName.trim())
            .putString(KEY_EMAIL, email.trim())
            .apply()
    }

    companion object {
        private const val KEY_NAME = "display_name"
        private const val KEY_EMAIL = "email"
    }
}
