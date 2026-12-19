package com.melopair.app.engine

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlin.math.sqrt

data class KineticStageParams(
    val motionIntensity: Float = 0f,
    val widthOffset: Float = 0f,
    val subBassBoostDb: Float = 0f,
    val airShelfDb: Float = 0f
)

/**
 * Doppler "Motion-Reactive" Ambience (Kinetic Stage).
 *
 * Uses TYPE_LINEAR_ACCELERATION (zero location permission) with slow asymmetrical
 * smoothing (~3s attack, ~5s release) to map motion intensity to runtime DSP offsets.
 */
class KineticStageController(context: Context) : SensorEventListener {

    private val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val accelSensor: Sensor? = sensorManager.getDefaultSensor(Sensor.TYPE_LINEAR_ACCELERATION)

    private val _params = MutableStateFlow(KineticStageParams())
    val params: StateFlow<KineticStageParams> = _params

    private var isListening = false
    private var smoothedIntensity = 0f

    fun start() {
        if (isListening || accelSensor == null) return
        sensorManager.registerListener(this, accelSensor, SensorManager.SENSOR_DELAY_NORMAL)
        isListening = true
    }

    fun stop() {
        if (!isListening) return
        sensorManager.unregisterListener(this)
        isListening = false
        smoothedIntensity = 0f
        _params.value = KineticStageParams()
    }

    override fun onSensorChanged(event: SensorEvent) {
        val x = event.values[0]
        val y = event.values[1]
        val z = event.values[2]
        val mag = sqrt(x * x + y * y + z * z)
        // Deadzone below 0.15 m/s^2
        val raw = ((mag - 0.15f) / 3.5f).coerceIn(0f, 1f)
        val alpha = if (raw > smoothedIntensity) 0.06f else 0.03f
        smoothedIntensity += alpha * (raw - smoothedIntensity)

        _params.value = KineticStageParams(
            motionIntensity = smoothedIntensity,
            widthOffset = smoothedIntensity * 0.45f,
            subBassBoostDb = smoothedIntensity * 4.0f,
            airShelfDb = smoothedIntensity * 1.5f
        )
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
}
