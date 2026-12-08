package com.stackcore.mimoguardian.sensor

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager

/** Owns the accelerometer listener while the user explicitly enables fall monitoring. */
class GuardianSensorMonitor(
    context: Context,
    private val onPossibleFall: (PossibleFallCandidate) -> Unit,
    private val onUnavailable: () -> Unit = {}
) : SensorEventListener {
    private val sensorManager =
        context.applicationContext.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val accelerometer = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
    private val engine = FallDetectionEngine()
    private var running = false

    @Synchronized
    fun start(): Boolean {
        if (running) return true
        val sensor = accelerometer ?: run {
            onUnavailable()
            return false
        }
        running = sensorManager.registerListener(this, sensor, SensorManager.SENSOR_DELAY_GAME)
        if (!running) onUnavailable()
        return running
    }

    @Synchronized
    fun stop() {
        if (!running) return
        sensorManager.unregisterListener(this)
        running = false
        engine.reset()
    }

    override fun onSensorChanged(event: SensorEvent) {
        if (event.sensor.type != Sensor.TYPE_ACCELEROMETER || event.values.size < 3) return
        val elapsedMs = event.timestamp / 1_000_000L
        val candidate = engine.onAcceleration(
            event.values[0],
            event.values[1],
            event.values[2],
            elapsedMs
        )
        if (candidate != null) onPossibleFall(candidate)
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
}
