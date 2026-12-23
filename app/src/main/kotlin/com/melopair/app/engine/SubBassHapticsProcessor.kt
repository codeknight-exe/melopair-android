package com.melopair.app.engine

import android.util.Log
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin

/**
 * Sub-bass transient detector for Tactile Haptics.
 *
 * A < 90 Hz biquad low-pass isolates kick drums / 808s. An attack/release envelope
 * follower then reports rising peaks to [onKick], which drives
 * `VibrationEffect.Composition` on the UI thread. The audio itself is copied through
 * bit-exact - this processor is a detector, never a shaper.
 *
 * Peaks are rate limited so a fast drum pattern becomes a groove instead of a buzz.
 */
@UnstableApi
class SubBassHapticsProcessor : BaseAudioProcessor() {

    companion object {
        private const val TAG = "SubBassHaptics"
        private const val MIN_PEAK_INTERVAL_MS = 110L
    }

    /** Called on the audio thread; must be cheap and must not block. */
    @Volatile
    var onKick: ((strength: Float) -> Unit)? = null

    @Volatile
    var enabled: Boolean = false

    @Volatile
    var threshold: Float = 0.16f

    @Volatile
    var sensitivity: Float = 1f

    /** Injectable for tests: real playback is real-time, a unit test is not. */
    @Volatile
    var clockMs: () -> Long = { System.currentTimeMillis() }

    private var sampleRate: Int = 44100

    // 2nd-order low-pass @ 88 Hz
    private var b0 = 1f
    private var b1 = 0f
    private var b2 = 0f
    private var a1 = 0f
    private var a2 = 0f
    private var x1 = 0f
    private var x2 = 0f
    private var y1 = 0f
    private var y2 = 0f

    private var envelope: Float = 0f
    private var attack: Float = 0.05f
    private var release: Float = 0.0006f
    private var lastPeakAtMs: Long = 0L
    private var previousEnvelope: Float = 0f

    override fun onConfigure(inputAudioFormat: AudioFormat): AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT || inputAudioFormat.channelCount != 2) {
            return AudioFormat.NOT_SET
        }
        sampleRate = inputAudioFormat.sampleRate
        configureLowPass(sampleRate)
        attack = (1.0 - exp(-1.0 / (sampleRate * 0.004))).toFloat()
        release = (1.0 - exp(-1.0 / (sampleRate * 0.12))).toFloat()
        return inputAudioFormat
    }

    @android.annotation.SuppressLint("MissingSuperCall")
    override fun isActive(): Boolean = enabled && inputAudioFormat != AudioFormat.NOT_SET

    private fun configureLowPass(rate: Int) {
        val sr = rate.coerceAtLeast(8000).toDouble()
        // 150 Hz: phone speakers barely reproduce the 60 Hz fundamental, but their
        // harmonics live above it - a narrower filter detected almost nothing on-device.
        val f0 = 150.0.coerceIn(20.0, sr * 0.45)
        val w0 = 2.0 * PI * f0 / sr
        val cosW0 = cos(w0)
        val alpha = sin(w0) / (2.0 * 0.7071)
        val a0 = 1.0 + alpha
        b0 = ((1.0 - cosW0) / 2.0 / a0).toFloat()
        b1 = ((1.0 - cosW0) / a0).toFloat()
        b2 = b0
        a1 = (-2.0 * cosW0 / a0).toFloat()
        a2 = ((1.0 - alpha) / a0).toFloat()
        resetState()
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val remaining = inputBuffer.remaining()
        if (remaining == 0) return
        val output = replaceOutputBuffer(remaining).order(ByteOrder.nativeOrder())
        if (!enabled) {
            output.put(inputBuffer)
            output.flip()
            return
        }

        val now = clockMs()
        var peakStrength = 0f
        var fired = false

        try {
            while (inputBuffer.remaining() >= 4) {
                val left = inputBuffer.short / 32768f
                val right = inputBuffer.short / 32768f
                output.putShort((left * 32767f).toInt().toShort())
                output.putShort((right * 32767f).toInt().toShort())

                val mono = 0.5f * (left + right)
                val low = b0 * mono + b1 * x1 + b2 * x2 - a1 * y1 - a2 * y2
                x2 = x1
                x1 = mono
                y2 = y1
                y1 = if (low.isNaN() || low.isInfinite()) 0f else low

                val rectified = abs(y1)
                val coeff = if (rectified > envelope) attack else release
                previousEnvelope = envelope
                envelope += coeff * (rectified - envelope)

                // Transient: either the envelope crosses the threshold (works at any
                // amplitude) or it is already loud and still rising fast (re-triggers
                // back-to-back kicks while the envelope has not decayed yet).
                val level = threshold * sensitivity
                val isTransient = envelope > level &&
                    (previousEnvelope <= level || envelope > previousEnvelope + 0.0005f)
                if (isTransient && !fired && now - lastPeakAtMs >= MIN_PEAK_INTERVAL_MS) {
                    fired = true
                    lastPeakAtMs = now
                    peakStrength = ((envelope - threshold * sensitivity) / (1f - threshold * sensitivity))
                        .coerceIn(0.15f, 1f)
                }
            }
        } catch (e: Throwable) {
            Log.w(TAG, "haptics detector exception: ${e.message}")
            if (inputBuffer.hasRemaining()) output.put(inputBuffer)
        }

        output.flip()
        if (fired) {
            Log.d(TAG, "kick detected strength=$peakStrength")
            val callback = onKick
            if (callback != null) {
                runCatching { callback(peakStrength) }
            }
        }
    }

    override fun onFlush() {
        resetState()
    }

    override fun onReset() {
        resetState()
    }

    private fun resetState() {
        x1 = 0f; x2 = 0f; y1 = 0f; y2 = 0f
        envelope = 0f
        previousEnvelope = 0f
        lastPeakAtMs = 0L
    }
}
