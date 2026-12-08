package com.stackcore.mimoguardian.sensor

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager

/**
 * Registers accelerometer plus optional gyroscope streams and feeds one synchronized
 * sensor-fusion engine. The accelerometer is required; gyro absence is reported in status.
 */
class GuardianSensorMonitor(
    context: Context,
    private val onPossibleFall: (PossibleFallCandidate) -> Unit,
    private val onUnavailable: () -> Unit = {},
    private val onStatus: (String) -> Unit = {}
) : SensorEventListener {
    private val sensorManager =
        context.applicationContext.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val accelerometer = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
    private val gyroscope = sensorManager.getDefaultSensor(Sensor.TYPE_GYROSCOPE)
    private val engine = FallDetectionEngine()
    private var running = false
    private var gyroRegistered = false

    @Synchronized
    fun start(): Boolean {
        if (running) return true
        val accelerationSensor = accelerometer ?: run {
            onUnavailable()
            return false
        }
        running = sensorManager.registerListener(
            this, accelerationSensor, SensorManager.SENSOR_DELAY_GAME
        )
        if (!running) {
            onUnavailable()
            return false
        }
        gyroRegistered = gyroscope?.let {
            sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME)
        } ?: false
        onStatus(
            if (gyroRegistered) "تحليل التسارع والدوران مفعّل"
            else "تحليل التسارع مفعّل؛ الجيروسكوب غير متاح"
        )
        return true
    }

    @Synchronized
    fun stop() {
        if (!running) return
        sensorManager.unregisterListener(this)
        running = false
        gyroRegistered = false
        engine.reset()
    }

    override fun onSensorChanged(event: SensorEvent) {
        if (event.values.size < 3) return
        val elapsedMs = event.timestamp / 1_000_000L
        when (event.sensor.type) {
            Sensor.TYPE_GYROSCOPE -> engine.onGyroscope(
                event.values[0], event.values[1], event.values[2], elapsedMs
            )
            Sensor.TYPE_ACCELEROMETER -> {
                val candidate = engine.onAcceleration(
                    event.values[0], event.values[1], event.values[2], elapsedMs
                )
                if (candidate != null) onPossibleFall(candidate)
            }
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
}
