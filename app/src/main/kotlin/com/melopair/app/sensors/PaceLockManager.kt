package com.melopair.app.sensors

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.sqrt

/**
 * Pace-Lock Running Mode cadence detector.
 *
 * Primary sensor is `TYPE_STEP_DETECTOR` (hardware step counting, needs the
 * ACTIVITY_RECOGNITION runtime permission on API 29+). When that permission is not
 * granted, or the device has no step detector, an accelerometer peak detector over the
 * magnitude signal produces the same 5-second rolling cadence.
 */
class PaceLockManager(
    private val context: Context,
    private val scope: CoroutineScope
) {

    companion object {
        const val WINDOW_MS = 5_000L
        private const val ACCEL_REFRACTORY_MS = 240L
        private const val STEP_GAP_RESET_MS = 6_000L
        const val BASE_CADENCE_SPM = 170f

        /**
         * Maps a running cadence to a playback speed, allowing a half/double-time match.
         * Returns null when the cadence is outside the +-8% window around the base
         * cadence (walking, standing still, or sprinting far from the groove).
         */
        fun speedForCadence(spm: Int): Float? {
            if (spm <= 0) return null
            val candidates = mutableListOf(spm.toFloat())
            if (spm in 100..125) candidates.add(spm * 2f)
            if (spm in 150..200) candidates.add(spm.toFloat())
            val best = candidates.minByOrNull { kotlin.math.abs(it - BASE_CADENCE_SPM) } ?: return null
            val ratio = best / BASE_CADENCE_SPM
            return if (ratio in 0.92f..1.08f) ratio.coerceIn(0.92f, 1.08f) else null
        }
    }

    private val sensorManager =
        context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager

    private val _cadenceSpm = MutableStateFlow(0)
    val cadenceSpm: StateFlow<Int> = _cadenceSpm.asStateFlow()

    private val stepTimestamps = ArrayDeque<Long>()
    private var listenerJob: Job? = null
    private var running = false

    private var lastStepAtMs = 0L
    private var lastAccelPeakAtMs = 0L
    private var accelBaseline = SensorManager.GRAVITY_EARTH
    private var accelPrevious = 0f
    private var accelRising = false
    private var usingStepDetector = false

    private val sensorListener = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent) {
            when (event.sensor.type) {
                Sensor.TYPE_STEP_DETECTOR -> registerStep(System.currentTimeMillis())
                Sensor.TYPE_ACCELEROMETER -> {
                    val magnitude = sqrt(
                        event.values[0] * event.values[0] +
                            event.values[1] * event.values[1] +
                            event.values[2] * event.values[2]
                    )
                    accelBaseline += (magnitude - accelBaseline) * 0.02f
                    val threshold = accelBaseline + 2.1f
                    val now = System.currentTimeMillis()
                    if (accelRising && magnitude > threshold && now - lastAccelPeakAtMs > ACCEL_REFRACTORY_MS) {
                        lastAccelPeakAtMs = now
                        registerStep(now)
                    }
                    accelRising = magnitude > accelPrevious
                    accelPrevious = magnitude
                }
            }
        }

        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
    }

    private fun registerStep(atMs: Long) {
        stepTimestamps.addLast(atMs)
        lastStepAtMs = atMs
        prune(atMs)
    }

    private fun prune(now: Long) {
        while (stepTimestamps.isNotEmpty() && now - stepTimestamps.first() > WINDOW_MS) {
            stepTimestamps.removeFirst()
        }
    }

    private fun computeCadence(now: Long): Int {
        if (stepTimestamps.size < 3) return 0
        if (now - lastStepAtMs > STEP_GAP_RESET_MS) return 0
        val span = stepTimestamps.last() - stepTimestamps.first()
        if (span <= 0L) return 0
        return (((stepTimestamps.size - 1) * 60_000L) / span).toInt().coerceIn(40, 260)
    }

    fun start() {
        if (running) return
        val manager = sensorManager ?: return
        val stepSensor = manager.getDefaultSensor(Sensor.TYPE_STEP_DETECTOR)
        val canUseSteps = stepSensor != null && hasActivityPermission()
        usingStepDetector = canUseSteps

        if (canUseSteps) {
            manager.registerListener(sensorListener, stepSensor, SensorManager.SENSOR_DELAY_NORMAL)
        } else {
            val accel = manager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) ?: return
            accelBaseline = SensorManager.GRAVITY_EARTH
            accelPrevious = 0f
            accelRising = false
            manager.registerListener(sensorListener, accel, SensorManager.SENSOR_DELAY_GAME)
        }

        running = true
        stepTimestamps.clear()
        lastStepAtMs = 0L

        listenerJob?.cancel()
        listenerJob = scope.launch(Dispatchers.Default) {
            while (isActive && running) {
                val now = System.currentTimeMillis()
                prune(now)
                _cadenceSpm.value = computeCadence(now)
                delay(500L)
            }
        }
    }

    fun stop() {
        running = false
        listenerJob?.cancel()
        listenerJob = null
        runCatching { sensorManager?.unregisterListener(sensorListener) }
        stepTimestamps.clear()
        _cadenceSpm.value = 0
    }

    fun isRunning(): Boolean = running

    fun sensorLabel(): String = if (usingStepDetector) "Step detector" else "Accelerometer peak"

    private fun hasActivityPermission(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return true
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACTIVITY_RECOGNITION
        ) == PackageManager.PERMISSION_GRANTED
    }
}
