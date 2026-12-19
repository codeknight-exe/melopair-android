package com.melopair.app.engine

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/**
 * Gyro-Anchored "Stage Lock" 3D Audio Sensor Controller.
 *
 * Subscribes to TYPE_GAME_ROTATION_VECTOR (fallback TYPE_ROTATION_VECTOR) only
 * when Stage Lock is enabled and playback is active. Computes shortest signed
 * angular delta from anchorYawRad with EMA smoothing (alpha = 0.15f).
 */
class StageLockSensorController(
    context: Context,
    private val onAzimuthChanged: (azimuthRad: Float) -> Unit
) : SensorEventListener {

    private val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val rotationSensor: Sensor? =
        sensorManager.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR)
            ?: sensorManager.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)

    val isSupported: Boolean
        get() = rotationSensor != null

    private var isListening = false
    private var hasAnchor = false
    private var anchorYawRad = 0f
    private var lastRawYawRad = 0f
    private var smoothedDeltaRad = 0f
    private val alpha = 0.15f

    private val rotationMatrix = FloatArray(9)
    private val orientation = FloatArray(3)

    fun start() {
        if (isListening || rotationSensor == null) return
        sensorManager.registerListener(this, rotationSensor, SensorManager.SENSOR_DELAY_GAME)
        isListening = true
    }

    fun stop() {
        if (!isListening) return
        sensorManager.unregisterListener(this)
        isListening = false
    }

    fun recenterAnchor() {
        anchorYawRad = lastRawYawRad
        hasAnchor = true
        smoothedDeltaRad = 0f
        onAzimuthChanged(0f)
    }

    override fun onSensorChanged(event: SensorEvent) {
        SensorManager.getRotationMatrixFromVector(rotationMatrix, event.values)
        SensorManager.getOrientation(rotationMatrix, orientation)
        val yaw = orientation[0]
        lastRawYawRad = yaw

        if (!hasAnchor) {
            anchorYawRad = yaw
            hasAnchor = true
        }

        val rawDelta = atan2(sin(yaw - anchorYawRad), cos(yaw - anchorYawRad))
        smoothedDeltaRad += alpha * (rawDelta - smoothedDeltaRad)
        onAzimuthChanged(smoothedDeltaRad)
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
}
