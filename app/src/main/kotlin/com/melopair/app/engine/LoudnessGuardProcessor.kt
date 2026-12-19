package com.melopair.app.engine

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * Two-stage LUFS Loudness Guard.
 *
 * 1. Applies metadata ReplayGain / YouTube loudnessDb offset immediately when a track loads.
 * 2. Runs a lightweight short-term RMS envelope follower + soft-knee peak limiter
 *    targeting -14 LUFS so sudden volume jumps between tracks are smoothed without pumping.
 */
@UnstableApi
class LoudnessGuardProcessor : BaseAudioProcessor() {

    @Volatile
    var enabled: Boolean = true

    /** Track-level metadata gain in dB (e.g., from YouTube loudnessDb or ReplayGain). */
    @Volatile
    var metadataGainDb: Float = 0f
        set(value) {
            field = value.coerceIn(-18f, 12f)
            metadataLinear = 10f.pow(field / 20f)
        }

    @Volatile
    private var metadataLinear: Float = 1f

    private var sampleRate = 44100
    private var channelCount = 2

    // Target -14 LUFS ≈ 0.20 RMS linear
    private val targetRms = 0.20f
    private var rmsEnvelope = 0.20f
    private var limiterGain = 1f

    override fun onConfigure(inputAudioFormat: AudioFormat): AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT &&
            inputAudioFormat.encoding != C.ENCODING_PCM_FLOAT
        ) {
            return AudioFormat.NOT_SET
        }
        sampleRate = inputAudioFormat.sampleRate.coerceAtLeast(8000)
        channelCount = inputAudioFormat.channelCount.coerceIn(1, 8)
        return inputAudioFormat
    }

    override fun onFlush() {
        rmsEnvelope = targetRms
        limiterGain = 1f
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        if (!inputBuffer.hasRemaining()) return
        val remaining = inputBuffer.remaining()
        val out = replaceOutputBuffer(remaining)

        if (!enabled) {
            out.put(inputBuffer)
            out.flip()
            return
        }

        val isFloat = inputAudioFormat.encoding == C.ENCODING_PCM_FLOAT
        val bytesPerSample = if (isFloat) 4 else 2
        val frameBytes = bytesPerSample * channelCount
        val frameCount = remaining / frameBytes
        if (frameCount == 0) {
            out.put(inputBuffer)
            out.flip()
            return
        }

        // Smooth AGC & limiter coefficients
        val rmsAlpha = (1.0 - exp(-1.0 / (sampleRate * 0.4))).toFloat() // 400ms window
        val attackCoeff = (1.0 - exp(-1.0 / (sampleRate * 0.005))).toFloat() // 5ms attack
        val releaseCoeff = (1.0 - exp(-1.0 / (sampleRate * 0.120))).toFloat() // 120ms release

        val metaGain = metadataLinear

        for (f in 0 until frameCount) {
            var frameSqSum = 0f
            var framePeak = 0f
            val samples = FloatArray(channelCount)

            for (ch in 0 until channelCount) {
                val s = if (isFloat) {
                    inputBuffer.getFloat() * metaGain
                } else {
                    (inputBuffer.getShort() / 32768f) * metaGain
                }
                samples[ch] = s
                frameSqSum += s * s
                framePeak = max(framePeak, abs(s))
            }

            val instRms = sqrt(frameSqSum / channelCount)
            rmsEnvelope += rmsAlpha * (instRms - rmsEnvelope)

            // Gentle AGC toward -14 LUFS (clamped to +/- 6 dB to avoid noise-floor pumping)
            val agcGain = if (rmsEnvelope > 0.005f) {
                (targetRms / rmsEnvelope).coerceIn(0.5f, 2.0f)
            } else {
                1f
            }

            val projectedPeak = framePeak * agcGain
            val desiredLimiter = if (projectedPeak > 0.95f) 0.95f / projectedPeak else 1f
            val coeff = if (desiredLimiter < limiterGain) attackCoeff else releaseCoeff
            limiterGain += coeff * (desiredLimiter - limiterGain)

            val totalGain = agcGain * limiterGain

            for (ch in 0 until channelCount) {
                val y = (samples[ch] * totalGain).coerceIn(-1f, 1f)
                if (isFloat) {
                    out.putFloat(y)
                } else {
                    out.putShort((y * 32767f).toInt().coerceIn(-32768, 32767).toShort())
                }
            }
        }

        // Copy any trailing partial bytes
        while (inputBuffer.hasRemaining()) {
            out.put(inputBuffer.get())
        }
        out.flip()
    }
}
