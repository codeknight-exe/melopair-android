package com.melopair.app.haptics

import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.util.Log

enum class HapticsIntensity(val label: String, val scale: Float, val threshold: Float) {
    OFF("Off", 0f, 1f),
    SUBTLE("Subtle", 0.45f, 0.28f),
    CLUB("Club", 1f, 0.16f);

    companion object {
        fun fromName(name: String?): HapticsIntensity =
            entries.firstOrNull { it.name.equals(name, ignoreCase = true) } ?: OFF
    }
}

/**
 * Tactile Sub-Bass Haptics.
 *
 * The audio thread only reports a kick transient; this class turns it into a short
 * `VibrationEffect.Composition` burst on the main thread. Everything is guarded so
 * pre-API-30 devices (or phones without an amplitude-controlled vibrator) degrade to
 * nothing instead of crashing.
 */
class TactileHaptics(context: Context) {

    private companion object {
        const val TAG = "TactileHaptics"
        const val MIN_INTERVAL_MS = 110L
    }

    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())

    private val vibrator: Vibrator? = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val manager = appContext.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager
            manager.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            appContext.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
        }
    }.getOrNull()

    @Volatile
    var intensity: HapticsIntensity = HapticsIntensity.OFF
        private set

    @Volatile
    private var lastPulseAtMs: Long = 0L

    private val supportsAmplitude: Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && vibrator?.hasAmplitudeControl() == true

    fun setIntensity(value: HapticsIntensity) {
        intensity = value
    }

    /** Safe to call from the audio thread - hops to the main thread. */
    fun onKickDetected(strength: Float) {
        if (intensity == HapticsIntensity.OFF) return
        mainHandler.post { fire(strength) }
    }

    private fun fire(strength: Float) {
        val mode = intensity
        if (mode == HapticsIntensity.OFF) return
        val device = vibrator ?: return
        if (!device.hasVibrator()) return
        if (strength < mode.threshold) return

        val now = System.currentTimeMillis()
        if (now - lastPulseAtMs < MIN_INTERVAL_MS) return
        lastPulseAtMs = now

        val scale = (strength * mode.scale).coerceIn(0.12f, 1f)
        runCatching {
            when {
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.R -> {
                    val effect = VibrationEffect.startComposition()
                        .addPrimitive(VibrationEffect.Composition.PRIMITIVE_THUD, scale, 0)
                        .addPrimitive(VibrationEffect.Composition.PRIMITIVE_LOW_TICK, scale * 0.55f, 8)
                        .compose()
                    device.vibrate(effect)
                }
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && supportsAmplitude -> {
                    val amplitude = (scale * 255f).toInt().coerceIn(1, 255)
                    device.vibrate(VibrationEffect.createOneShot(18L, amplitude))
                }
                else -> {
                    @Suppress("DEPRECATION")
                    device.vibrate(18L)
                }
            }
        }.onFailure { Log.w(TAG, "vibration rejected: ${it.message}") }
    }

    /**
     * Fires one strong pattern regardless of the music detector, so the Settings
     * test button can tell "motor/system is off" apart from "no bass detected".
     */
    fun testVibrate(): Boolean {
        val device = vibrator ?: return false
        if (!device.hasVibrator()) return false

        // Try the fancy composition first, then fall back to a plain buzz: some
        // devices expose a vibrator but reject specific primitives.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val composed = runCatching {
                device.vibrate(
                    VibrationEffect.startComposition()
                        .addPrimitive(VibrationEffect.Composition.PRIMITIVE_THUD, 1f, 0)
                        .addPrimitive(VibrationEffect.Composition.PRIMITIVE_LOW_TICK, 0.8f, 60)
                        .compose()
                )
            }
            if (composed.isSuccess) return true
            Log.w(TAG, "composition rejected: ${composed.exceptionOrNull()?.message}")
        }

        val plain = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                device.vibrate(VibrationEffect.createOneShot(300L, VibrationEffect.DEFAULT_AMPLITUDE))
            } else {
                @Suppress("DEPRECATION")
                device.vibrate(300L)
            }
        }
        if (plain.isFailure) Log.w(TAG, "one-shot rejected: ${plain.exceptionOrNull()?.message}")
        return plain.isSuccess
    }

    fun cancel() {
        runCatching { vibrator?.cancel() }
    }
}
