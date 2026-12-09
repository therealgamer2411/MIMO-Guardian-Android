package com.stackcore.mimoguardian.dispatch

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.BackoffPolicy
import com.stackcore.mimoguardian.mesh.EmergencyKind
import com.stackcore.mimoguardian.mesh.EmergencyPacket
import com.stackcore.mimoguardian.mesh.LocationFix
import java.util.concurrent.TimeUnit

/**
 * Durable cloud dispatch. WorkManager persists this request across process death,
 * service shutdown and device reboot, and waits until network connectivity returns.
 */
class EmergencyDispatchWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val packet = packetFromInput() ?: return Result.failure()
        val profile = GuardianProfileStore(applicationContext).read()
        if (profile.displayName.isBlank() || profile.email.isBlank()) {
            // Keep the report queued; the user may complete the emergency profile later.
            return Result.retry()
        }

        val language = applicationContext.resources.configuration.locales[0]?.language ?: "ar"
        val summary = inputData.getString(KEY_SUMMARY).orEmpty()
        val result = EmergencyDispatchClient().send(packet, profile, language, summary)
        if (result.accepted) return Result.success()

        val status = result.httpCode
        // Permanent client errors need a corrected payload/profile or server configuration.
        // Network failures, timeouts, throttling and server errors remain retryable.
        if (status != null && status in 400..499 && status != 408 && status != 429) {
            return Result.failure(
                Data.Builder()
                    .putString(KEY_ERROR, result.message.take(500))
                    .putInt(KEY_HTTP_CODE, status)
                    .build()
            )
        }
        return Result.retry()
    }

    private fun packetFromInput(): EmergencyPacket? = runCatching {
        val sosId = inputData.getString(KEY_SOS_ID) ?: return null
        val originId = inputData.getString(KEY_ORIGIN_ID) ?: return null
        val kind = EmergencyKind.valueOf(inputData.getString(KEY_KIND) ?: return null)
        val createdAt = inputData.getLong(KEY_CREATED_AT, -1L)
        val expiresAt = inputData.getLong(KEY_EXPIRES_AT, -1L)
        if (createdAt < 0L || expiresAt <= createdAt) return null

        val location = if (inputData.getBoolean(KEY_HAS_LOCATION, false)) {
            LocationFix(
                latitude = inputData.getDouble(KEY_LATITUDE, Double.NaN),
                longitude = inputData.getDouble(KEY_LONGITUDE, Double.NaN),
                accuracyMeters = inputData.getFloat(KEY_ACCURACY, -1f).takeIf { it >= 0f },
                capturedAtEpochMs = inputData.getLong(KEY_CAPTURED_AT, -1L),
                sequence = inputData.getLong(KEY_SEQUENCE, -1L)
            )
        } else null

        EmergencyPacket(
            sosId = sosId,
            originId = originId,
            kind = kind,
            createdAtEpochMs = createdAt,
            expiresAtEpochMs = expiresAt,
            location = location
        )
    }.getOrNull()

    companion object {
        private const val KEY_SOS_ID = "sos_id"
        private const val KEY_ORIGIN_ID = "origin_id"
        private const val KEY_KIND = "kind"
        private const val KEY_CREATED_AT = "created_at"
        private const val KEY_EXPIRES_AT = "expires_at"
        private const val KEY_HAS_LOCATION = "has_location"
        private const val KEY_LATITUDE = "latitude"
        private const val KEY_LONGITUDE = "longitude"
        private const val KEY_ACCURACY = "accuracy"
        private const val KEY_CAPTURED_AT = "captured_at"
        private const val KEY_SEQUENCE = "sequence"
        private const val KEY_SUMMARY = "summary"
        private const val KEY_ERROR = "error"
        private const val KEY_HTTP_CODE = "http_code"

        fun enqueue(context: Context, packet: EmergencyPacket, summary: String) {
            val data = Data.Builder()
                .putString(KEY_SOS_ID, packet.sosId)
                .putString(KEY_ORIGIN_ID, packet.originId)
                .putString(KEY_KIND, packet.kind.name)
                .putLong(KEY_CREATED_AT, packet.createdAtEpochMs)
                .putLong(KEY_EXPIRES_AT, packet.expiresAtEpochMs)
                .putBoolean(KEY_HAS_LOCATION, packet.location != null)
                .putString(KEY_SUMMARY, summary.take(2_000))

            packet.location?.let { location ->
                data.putDouble(KEY_LATITUDE, location.latitude)
                    .putDouble(KEY_LONGITUDE, location.longitude)
                    .putFloat(KEY_ACCURACY, location.accuracyMeters ?: -1f)
                    .putLong(KEY_CAPTURED_AT, location.capturedAtEpochMs)
                    .putLong(KEY_SEQUENCE, location.sequence)
            }

            val request = OneTimeWorkRequestBuilder<EmergencyDispatchWorker>()
                .setInputData(data.build())
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(NetworkType.CONNECTED)
                        .build()
                )
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.SECONDS)
                .addTag(TAG)
                .build()

            WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
                "mimo-emergency-cloud-${packet.sosId}",
                ExistingWorkPolicy.KEEP,
                request
            )
        }

        private const val TAG = "mimo-emergency-cloud-dispatch"
    }
}
