package com.stackcore.mimoguardian.platform

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Looper
import androidx.core.content.ContextCompat
import com.stackcore.mimoguardian.mesh.LocationFix

/**
 * Best-effort location source for an active incident.
 * It never claims a fresh fix when Android only has a cached location.
 */
class GuardianLocationTracker(
    context: Context,
    private val onLocation: (LocationFix) -> Unit,
    private val onUnavailable: () -> Unit = {}
) : LocationListener {
    private val appContext = context.applicationContext
    private val manager = appContext.getSystemService(Context.LOCATION_SERVICE) as LocationManager
    private var running = false
    private var sequence = 0L
    private var lastCapturedAt = 0L

    @Suppress("MissingPermission")
    /**
     * Returns a recent cached fix for the first SOS snapshot. Old cached positions are
     * deliberately rejected; live provider updates continue after the incident starts.
     */
    @Synchronized
    fun bestEffortLastKnownFix(maxAgeMs: Long = MAX_CACHED_LOCATION_AGE_MS): LocationFix? {
        require(maxAgeMs >= 0)
        if (!hasLocationPermission()) return null
        val now = System.currentTimeMillis()
        val candidate = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)
            .mapNotNull { provider ->
                try {
                    manager.getLastKnownLocation(provider)
                } catch (_: SecurityException) {
                    null
                } catch (_: IllegalArgumentException) {
                    null
                }
            }
            .filter { location ->
                val age = now - location.time
                age in -MAX_FUTURE_LOCATION_SKEW_MS..maxAgeMs &&
                    location.latitude.isFinite() && location.longitude.isFinite()
            }
            .minByOrNull { if (it.hasAccuracy()) it.accuracy else Float.MAX_VALUE }
            ?: return null
        if (candidate.time <= lastCapturedAt) return null
        lastCapturedAt = candidate.time
        sequence += 1
        return LocationFix(
            latitude = candidate.latitude,
            longitude = candidate.longitude,
            accuracyMeters = if (candidate.hasAccuracy()) candidate.accuracy else null,
            capturedAtEpochMs = candidate.time,
            sequence = sequence
        )
    }

    @Synchronized
    fun start(): Boolean {
        if (running) return true
        if (!hasLocationPermission()) {
            onUnavailable()
            return false
        }

        var providerStarted = false
        val providers = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)
        for (provider in providers) {
            try {
                if (manager.isProviderEnabled(provider)) {
                    manager.requestLocationUpdates(provider, MIN_INTERVAL_MS, MIN_DISTANCE_METERS, this, Looper.getMainLooper())
                    providerStarted = true
                }
            } catch (_: IllegalArgumentException) {
                // Provider is not available on this device.
            } catch (_: SecurityException) {
                onUnavailable()
                return false
            }
        }
        running = providerStarted
        if (!running) onUnavailable()
        return running
    }

    @Synchronized
    fun stop() {
        if (!running) return
        try {
            manager.removeUpdates(this)
        } catch (_: SecurityException) {
            // Permission may have been revoked while tracking.
        }
        running = false
    }

    override fun onLocationChanged(location: Location) = emit(location)
    override fun onProviderDisabled(provider: String) = Unit
    override fun onProviderEnabled(provider: String) = Unit
    @Deprecated("Deprecated by Android")
    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit

    @Synchronized
    private fun emit(location: Location) {
        if (!location.latitude.isFinite() || !location.longitude.isFinite()) return
        val capturedAt = location.time
        if (capturedAt <= lastCapturedAt) return
        lastCapturedAt = capturedAt
        sequence += 1
        onLocation(
            LocationFix(
                latitude = location.latitude,
                longitude = location.longitude,
                accuracyMeters = if (location.hasAccuracy()) location.accuracy else null,
                capturedAtEpochMs = capturedAt,
                sequence = sequence
            )
        )
    }

    private fun hasLocationPermission(): Boolean =
        ContextCompat.checkSelfPermission(appContext, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(appContext, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    companion object {
        private const val MAX_CACHED_LOCATION_AGE_MS = 120_000L
        private const val MAX_FUTURE_LOCATION_SKEW_MS = 5_000L
        private const val MIN_INTERVAL_MS = 15_000L
        private const val MIN_DISTANCE_METERS = 10f
    }
}
