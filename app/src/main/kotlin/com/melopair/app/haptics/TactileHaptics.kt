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
    SUBTLE("Subtle", 0.45f, 0.10f),
    CLUB("Club", 1f, 0.04f);

    companion object {
        fun fromName(name: String?): HapticsIntensity =
            entries.firstOrNull { it.name.equals(name, ignoreCase = true) } ?: OFF
    }
}

/**
 * Tactile Sub-Bass Haptics.
 *
 * The audio thread only reports a kick transient; this class turns it into a short
 * vibration on the main thread. It adapts to the device: primitive compositions where
 * the vibrator supports them, plain one-shot effects everywhere else, and nothing at
 * all on devices without a vibrator.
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

    // Many phones (e.g. Redmi) report an empty primitive list, so a composition that
    // "succeeds" produces no motion at all. Only use primitives when truly supported.
    private val supportsThud: Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            runCatching {
                vibrator?.areAllPrimitivesSupported(VibrationEffect.Composition.PRIMITIVE_THUD) == true
            }.getOrDefault(false)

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
        if (strength < mode.threshold) return

        val now = System.currentTimeMillis()
        if (now - lastPulseAtMs < MIN_INTERVAL_MS) return
        lastPulseAtMs = now

        val scale = (strength * mode.scale).coerceIn(0.12f, 1f)
        vibrate(durationMs = (18L + (30L * scale)).toLong(), scale = scale)
    }

    private fun buildEffect(durationMs: Long, scale: Float): VibrationEffect? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return null
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && supportsThud) {
            VibrationEffect.startComposition()
                .addPrimitive(VibrationEffect.Composition.PRIMITIVE_THUD, scale, 0)
                .compose()
        } else {
            val amplitude = if (supportsAmplitude) {
                (scale * 255f).toInt().coerceIn(1, 255)
            } else {
                VibrationEffect.DEFAULT_AMPLITUDE
            }
            VibrationEffect.createOneShot(durationMs, amplitude)
        }
    }

    private fun vibrate(durationMs: Long, scale: Float): Boolean {
        val device = vibrator ?: return false
        if (!device.hasVibrator()) return false
        val effect = buildEffect(durationMs, scale)
        val result = runCatching {
            when {
                effect == null -> {
                    @Suppress("DEPRECATION")
                    device.vibrate(durationMs)
                }
                // Music haptics are media feedback, not keyboard-style touch feedback:
                // tagging them TOUCH silently disabled them when touch vibration was off.
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.R ->
                    device.vibrate(
                        effect,
                        android.os.VibrationAttributes.createForUsage(
                            android.os.VibrationAttributes.USAGE_MEDIA
                        )
                    )
                else -> device.vibrate(effect)
            }
        }
        if (result.isFailure) {
            Log.w(TAG, "vibration rejected: ${result.exceptionOrNull()?.message}")
        } else {
            Log.d(TAG, "vibration dispatched: duration=$durationMs scale=$scale primitives=$supportsThud")
        }
        return result.isSuccess
    }

    /**
     * Fires one strong pattern regardless of the music detector, so the Settings
     * test button can tell "motor/system is off" apart from "no bass detected".
     */
    fun testVibrate(): Boolean = vibrate(durationMs = 300L, scale = 1f)

    fun cancel() {
        runCatching { vibrator?.cancel() }
    }
}
