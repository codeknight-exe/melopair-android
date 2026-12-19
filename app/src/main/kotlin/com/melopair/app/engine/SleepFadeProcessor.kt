package com.melopair.app.engine

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin

/**
 * Warm Sleep Fade DSP Processor.
 *
 * Combines a smooth gain ramp (1.0 -> 0.0) with a dynamic 2nd-order RBJ Low-Pass Filter
 * sweeping cutoff frequency from 20,000 Hz down to 400 Hz over the sleep timer duration,
 * preventing jarring transitions on headphones.
 */
@UnstableApi
class SleepFadeProcessor : BaseAudioProcessor() {

    @Volatile
    var fadeProgress: Float = 0f // 0.0 = full volume/open filter, 1.0 = silent/400 Hz
        set(value) {
            field = value.coerceIn(0f, 1f)
            coeffsDirty = true
        }

    @Volatile
    var enabled: Boolean = false
        set(value) {
            field = value
            if (!value) {
                fadeProgress = 0f
            }
            coeffsDirty = true
        }

    @Volatile
    private var coeffsDirty = true

    private var sampleRate = 44100
    private var channelCount = 2

    // Per-channel biquad state (up to 8 channels)
    private val x1 = FloatArray(8)
    private val x2 = FloatArray(8)
    private val y1 = FloatArray(8)
    private val y2 = FloatArray(8)

    private var b0 = 1f
    private var b1 = 0f
    private var b2 = 0f
    private var a1 = 0f
    private var a2 = 0f

    override fun onConfigure(inputAudioFormat: AudioFormat): AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT &&
            inputAudioFormat.encoding != C.ENCODING_PCM_FLOAT
        ) {
            return AudioFormat.NOT_SET
        }
        sampleRate = inputAudioFormat.sampleRate.coerceAtLeast(8000)
        channelCount = inputAudioFormat.channelCount.coerceIn(1, 8)
        coeffsDirty = true
        return inputAudioFormat
    }

    override fun onFlush() {
        x1.fill(0f)
        x2.fill(0f)
        y1.fill(0f)
        y2.fill(0f)
        coeffsDirty = true
    }

    private fun updateFilterCoefficients(progress: Float) {
        // Exponential sweep from 20000 Hz down to 400 Hz
        val cutoffHz = (20000.0 * (400.0 / 20000.0).pow(progress.toDouble()))
            .coerceIn(400.0, (sampleRate * 0.45).coerceAtLeast(400.0))
        val omega = 2.0 * PI * cutoffHz / sampleRate
        val sn = sin(omega)
        val cs = cos(omega)
        val q = 0.70710678 // Butterworth Q
        val alpha = sn / (2.0 * q)

        val a0 = 1.0 + alpha
        b0 = ((1.0 - cs) / 2.0 / a0).toFloat()
        b1 = ((1.0 - cs) / a0).toFloat()
        b2 = b0
        a1 = (-2.0 * cs / a0).toFloat()
        a2 = ((1.0 - alpha) / a0).toFloat()
        coeffsDirty = false
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        if (!inputBuffer.hasRemaining()) return
        val remaining = inputBuffer.remaining()
        val out = replaceOutputBuffer(remaining)

        if (!enabled || fadeProgress <= 0.0001f) {
            out.put(inputBuffer)
            out.flip()
            return
        }

        val progress = fadeProgress
        if (coeffsDirty) {
            updateFilterCoefficients(progress)
        }

        // Smooth perceptual gain curve: (1 - progress)^1.8
        val gain = (1f - progress).coerceIn(0f, 1f).pow(1.8f)

        val isFloat = inputAudioFormat.encoding == C.ENCODING_PCM_FLOAT
        if (isFloat) {
            var ch = 0
            while (inputBuffer.remaining() >= 4) {
                val x = inputBuffer.getFloat()
                val y = b0 * x + b1 * x1[ch] + b2 * x2[ch] - a1 * y1[ch] - a2 * y2[ch]
                x2[ch] = x1[ch]
                x1[ch] = x
                y2[ch] = y1[ch]
                y1[ch] = y
                out.putFloat((y * gain).coerceIn(-1f, 1f))
                ch = (ch + 1) % channelCount
            }
        } else {
            var ch = 0
            while (inputBuffer.remaining() >= 2) {
                val x = inputBuffer.getShort() / 32768f
                val y = b0 * x + b1 * x1[ch] + b2 * x2[ch] - a1 * y1[ch] - a2 * y2[ch]
                x2[ch] = x1[ch]
                x1[ch] = x
                y2[ch] = y1[ch]
                y1[ch] = y
                val sample = (y * gain * 32767f).toInt().coerceIn(-32768, 32767).toShort()
                out.putShort(sample)
                ch = (ch + 1) % channelCount
            }
        }
        out.flip()
    }
}
