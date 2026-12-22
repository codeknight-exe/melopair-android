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
import kotlin.math.sin
import kotlin.math.tanh

/**
 * Tier 1: Zero-Latency Live DSP 4-Stem Processor (`Vocals`, `Drums`, `Bass`, `Guitar / Other`).
 *
 * When all 4 gains equal `1.0f`, [queueInput] is a zero-CPU bit-exact pass-through.
 * Otherwise, incoming 16-bit stereo PCM frames are decomposed using strictly linear
 * Mid-Side and 2nd-order Butterworth biquad filtering with subtractive cancellation:
 * - **Vocals (260 Hz – 4200 Hz center):** Band-passed `mid = (L + R) * 0.5f`.
 * - **Bass (< 220 Hz center):** Low-passed `mid`.
 * - **Drums / Highs (> 5500 Hz):** High-passed stereo audio (`highMid ± highSide`).
 * - **Guitar / Keys / Other:** Residual stereo difference `(side - highSide)`.
 *
 * Gains are smoothed per sample (`current += (target - current) * 0.004f`) with
 * zero heap allocations inside [queueInput] and soft-knee limiting before PCM16 output.
 */
@UnstableApi
class StemMixerAudioProcessor : BaseAudioProcessor() {

    @Volatile
    var vocalGain: Float = 1.0f
        set(value) {
            field = value.coerceIn(0f, 1f)
        }

    @Volatile
    var drumGain: Float = 1.0f
        set(value) {
            field = value.coerceIn(0f, 1f)
        }

    @Volatile
    var bassGain: Float = 1.0f
        set(value) {
            field = value.coerceIn(0f, 1f)
        }

    @Volatile
    var otherGain: Float = 1.0f
        set(value) {
            field = value.coerceIn(0f, 1f)
        }

    fun setStemGains(vocals: Float, drums: Float, bass: Float, other: Float) {
        vocalGain = vocals
        drumGain = drums
        bassGain = bass
        otherGain = other
    }

    fun resetGains() {
        vocalGain = 1.0f
        drumGain = 1.0f
        bassGain = 1.0f
        otherGain = 1.0f
    }

    fun isBypassed(): Boolean {
        return vocalGain >= 0.999f &&
            drumGain >= 0.999f &&
            bassGain >= 0.999f &&
            otherGain >= 0.999f
    }

    private var sampleRate: Int = 44100

    // Smoothed gains to avoid zipper noise on slider drags
    private var smoothVocal = 1.0f
    private var smoothDrum = 1.0f
    private var smoothBass = 1.0f
    private var smoothOther = 1.0f

    // Bass: 220 Hz 2nd-order Butterworth LP on mono center
    private val bassLp220 = MonoBiquad()

    // Vocals: 260 Hz HP + 4200 Hz LP (2nd-order Butterworth) on mono center
    private val vocalHp260 = MonoBiquad()
    private val vocalLp4200 = MonoBiquad()

    // Drums / Highs: > 5500 Hz HP on mid and side
    private val drumHpMid5500 = MonoBiquad()
    private val drumHpSide5500 = MonoBiquad()

    override fun onConfigure(inputAudioFormat: AudioFormat): AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT || inputAudioFormat.channelCount != 2) {
            return AudioFormat.NOT_SET
        }
        sampleRate = inputAudioFormat.sampleRate
        configureFilters(sampleRate)
        syncSmoothedGains()
        return inputAudioFormat
    }

    @android.annotation.SuppressLint("MissingSuperCall")
    override fun isActive(): Boolean = inputAudioFormat != AudioFormat.NOT_SET

    private fun configureFilters(rate: Int) {
        val butterworthQ = 0.70710678
        bassLp220.configureLowPass(rate, 220.0, q = butterworthQ)

        vocalHp260.configureHighPass(rate, 260.0, q = butterworthQ)
        vocalLp4200.configureLowPass(rate, 4200.0, q = butterworthQ)

        drumHpMid5500.configureHighPass(rate, 5500.0, q = butterworthQ)
        drumHpSide5500.configureHighPass(rate, 5500.0, q = butterworthQ)

        resetFilterStates()
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val remaining = inputBuffer.remaining()
        if (remaining <= 0) return

        // Stereo 16-bit PCM requires at least 4 bytes per frame; pass through unaligned fragments cleanly.
        if (remaining < 4) {
            val output = replaceOutputBuffer(remaining).order(ByteOrder.LITTLE_ENDIAN)
            output.put(inputBuffer)
            output.flip()
            return
        }

        val startPos = inputBuffer.position()
        try {
            val output = replaceOutputBuffer(remaining).order(ByteOrder.LITTLE_ENDIAN)

            // Zero-CPU bit-exact bypass when all 4 stems are at 1.0f and smoothing has settled
            if (isBypassed() &&
                smoothVocal >= 0.999f &&
                smoothDrum >= 0.999f &&
                smoothBass >= 0.999f &&
                smoothOther >= 0.999f
            ) {
                output.put(inputBuffer)
                output.flip()
                return
            }

            val targetV = vocalGain
            val targetD = drumGain
            val targetB = bassGain
            val targetO = otherGain

            while (inputBuffer.remaining() >= 4) {
                val left = inputBuffer.short / 32768f
                val right = inputBuffer.short / 32768f

                smoothVocal += (targetV - smoothVocal) * 0.004f
                smoothDrum += (targetD - smoothDrum) * 0.004f
                smoothBass += (targetB - smoothBass) * 0.004f
                smoothOther += (targetO - smoothOther) * 0.004f

                val mid = (left + right) * 0.5f
                val side = (left - right) * 0.5f

                val vocalBand = vocalLp4200.process(vocalHp260.process(mid))
                val bassBand = bassLp220.process(mid)
                val highMid = drumHpMid5500.process(mid)
                val highSide = drumHpSide5500.process(side)
                val highBandL = highMid + highSide
                val highBandR = highMid - highSide
                val otherSide = side - highSide

                val vCut = (1.0f - smoothVocal) * vocalBand
                val bCut = (1.0f - smoothBass) * bassBand
                val dCutL = (1.0f - smoothDrum) * highBandL
                val dCutR = (1.0f - smoothDrum) * highBandR
                val oCut = (1.0f - smoothOther) * otherSide

                val maxSmooth = maxOf(smoothVocal, smoothDrum, smoothBass, smoothOther)
                val muteScale = if (maxSmooth <= 0.001f) 0f else (maxSmooth / 0.02f).coerceIn(0f, 1f)
                val outL = softClipToPcm16((left - vCut - bCut - dCutL - oCut) * muteScale)
                val outR = softClipToPcm16((right - vCut - bCut - dCutR + oCut) * muteScale)

                output.putShort(outL)
                output.putShort(outR)
            }

            if (inputBuffer.hasRemaining()) {
                output.put(inputBuffer)
            }

            output.flip()
        } catch (t: Throwable) {
            Log.w("StemMixerAudioProcessor", "Buffer error in queueInput, falling back to pass-through", t)
            runCatching {
                inputBuffer.position(startPos)
                val fallback = replaceOutputBuffer(remaining).order(ByteOrder.LITTLE_ENDIAN)
                fallback.put(inputBuffer)
                fallback.flip()
            }
        }
    }

    override fun onFlush() {
        resetFilterStates()
        syncSmoothedGains()
    }

    override fun onReset() {
        onFlush()
    }

    private fun syncSmoothedGains() {
        smoothVocal = vocalGain
        smoothDrum = drumGain
        smoothBass = bassGain
        smoothOther = otherGain
    }

    private fun resetFilterStates() {
        bassLp220.reset()
        vocalHp260.reset()
        vocalLp4200.reset()
        drumHpMid5500.reset()
        drumHpSide5500.reset()
    }

    private fun softClipToPcm16(sample: Float): Short {
        val shaped = if (abs(sample) > 0.9f) {
            tanh(sample.toDouble()).toFloat()
        } else {
            sample
        }
        return (shaped * 32767f).coerceIn(-32767f, 32767f).toInt().toShort()
    }

    private class MonoBiquad {
        private var b0 = 1f
        private var b1 = 0f
        private var b2 = 0f
        private var a1 = 0f
        private var a2 = 0f
        private var z1 = 0f
        private var z2 = 0f

        fun configureLowPass(sampleRate: Int, freqHz: Double, q: Double) {
            val sr = sampleRate.coerceAtLeast(8000).toDouble()
            val f0 = freqHz.coerceIn(20.0, sr * 0.45)
            val w0 = 2.0 * PI * f0 / sr
            val cosW0 = cos(w0)
            val alpha = sin(w0) / (2.0 * q.coerceAtLeast(0.1))
            val invA0 = 1.0 / (1.0 + alpha)

            b0 = (((1.0 - cosW0) * 0.5) * invA0).toFloat()
            b1 = ((1.0 - cosW0) * invA0).toFloat()
            b2 = b0
            a1 = ((-2.0 * cosW0) * invA0).toFloat()
            a2 = ((1.0 - alpha) * invA0).toFloat()
        }

        fun configureHighPass(sampleRate: Int, freqHz: Double, q: Double) {
            val sr = sampleRate.coerceAtLeast(8000).toDouble()
            val f0 = freqHz.coerceIn(20.0, sr * 0.45)
            val w0 = 2.0 * PI * f0 / sr
            val cosW0 = cos(w0)
            val alpha = sin(w0) / (2.0 * q.coerceAtLeast(0.1))
            val invA0 = 1.0 / (1.0 + alpha)

            b0 = (((1.0 + cosW0) * 0.5) * invA0).toFloat()
            b1 = (-(1.0 + cosW0) * invA0).toFloat()
            b2 = b0
            a1 = ((-2.0 * cosW0) * invA0).toFloat()
            a2 = ((1.0 - alpha) * invA0).toFloat()
        }

        fun process(x: Float): Float {
            val y = b0 * x + z1
            val safeY = if (y.isNaN() || y.isInfinite()) 0f else y
            z1 = b1 * x - a1 * safeY + z2
            z2 = b2 * x - a2 * safeY
            return safeY
        }

        fun reset() {
            z1 = 0f
            z2 = 0f
        }
    }
}
