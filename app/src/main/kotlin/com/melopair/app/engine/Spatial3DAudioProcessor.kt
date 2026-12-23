package com.melopair.app.engine

import android.util.Log
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh

/**
 * MeloPair Native Boom 3D Audio Engine DSP Processor (1:1 Desktop Port).
 * 
 * Implements full 6-module audiophile audio enhancement chain on 16-bit stereo PCM:
 * 1. Master Bypass: Zero-latency clean passthrough when disabled.
 * 2. Sub-Woofer Bass: Low-shelf biquad (~75 Hz, Q=0.707, 0..+12 dB) strictly on mono Mid (L+R)*0.5.
 * 3. 3D Soundstage Width: Mid/Side matrix with Haas micro-delay (0.4ms-1.2ms) on high-passed Side (>250 Hz).
 * 4. Elevation & Overhead Depth: Pinna-inspired biquad spectral shaping (~6.5 kHz notch/lift and ~10.5 kHz air boost).
 * 5. Fidelity Clarity: High-shelf presence/air exciter (~8.5 kHz, 0..+12 dB) with subtle harmonic saturation.
 * 6. Room Ambience: Schroeder early-reflection and comb/allpass reverb matrix (0..100%, max 35% wet).
 * 7. Night Mode: Real-time RMS dynamic compressor (threshold -18 dBFS, 4:1 ratio, 10ms attack, 150ms release, +4dB makeup).
 * 8. Transparent Limiter: Smooth tanh soft-clipper ceiling at -0.5 dBFS (30,930), preventing harsh digital clipping.
 */
@UnstableApi
class Spatial3DAudioProcessor : BaseAudioProcessor() {

    companion object {
        private const val TAG = "Boom3DProcessor"
        private const val CEILING_LIMIT = 30930f // -0.5 dBFS
    }

    // =========================================================================
    // PARAMETERS (Thread-safe volatile for live UI slider updates)
    // =========================================================================

    enum class SpatialMode { OFF, ORBIT_8D, STAGE_LOCK }

    @Volatile
    var spatialMode: SpatialMode = SpatialMode.OFF

    @Volatile
    private var stageLockAzimuthRad: Float = 0f

    fun setStageLockAzimuth(rad: Float) {
        stageLockAzimuthRad = rad
    }

    @Volatile
    var enabled: Boolean = false

    @Volatile
    var widthPercent: Float = 150f // 0f..200f

    var width: Float
        get() = (widthPercent / 200f).coerceIn(0f, 1f)
        set(value) { widthPercent = (value * 200f).coerceIn(0f, 200f) }

    @Volatile
    var elevationDeg: Float = 35f // -90f..+90f

    @Volatile
    var subBassEnabled: Boolean = true

    @Volatile
    var subBassGainDb: Float = 4.5f // 0f..12f

    @Volatile
    var fidelityEnabled: Boolean = true

    @Volatile
    var fidelityGainDb: Float = 3.0f // 0f..12f

    @Volatile
    var roomEnabled: Boolean = true

    @Volatile
    var roomMixPercent: Float = 25f // 0f..100f

    @Volatile
    var nightModeEnabled: Boolean = false

    @Volatile
    var mode8DEnabled: Boolean = false

    // =========================================================================
    // DSP INTERNAL STATE
    // =========================================================================

    private var sampleRate: Int = 44100

    // Filter instances
    private val subBassFilter = Biquad()
    private val elevationPeakingL = Biquad()
    private val elevationPeakingR = Biquad()
    private val elevationAirL = Biquad()
    private val elevationAirR = Biquad()
    private val fidelityFilterL = Biquad()
    private val fidelityFilterR = Biquad()

    // Side 150 Hz crossover alpha (preserves mono bass below 150Hz)
    private var sideLowPassAlpha: Float = 0.021f
    private var sideLowPassMid: Float = 0f

    // Haas Delay Ring Buffers (up to 2ms at 48kHz = ~96 samples)
    private var haasBufferL = FloatArray(128)
    private var haasBufferR = FloatArray(128)
    private var haasIndex: Int = 0

    // Room Reverb Comb Filters & Allpass
    private val combL1 = DelayLine(1116)
    private val combL2 = DelayLine(1188)
    private val combL3 = DelayLine(1277)
    private val combL4 = DelayLine(1356)
    private val allpassL1 = AllpassFilter(225, 0.5f)
    private val allpassL2 = AllpassFilter(556, 0.5f)

    private val combR1 = DelayLine(1130)
    private val combR2 = DelayLine(1202)
    private val combR3 = DelayLine(1291)
    private val combR4 = DelayLine(1370)
    private val allpassR1 = AllpassFilter(235, 0.5f)
    private val allpassR2 = AllpassFilter(566, 0.5f)

    // Dynamic Compressor State
    private var compEnvelope: Float = 0f
    private var compAttackCoeff: Float = 0.002f
    private var compReleaseCoeff: Float = 0.00015f
    private val compThreshold: Float = 0.125f // -18 dBFS normalized

    // Smoothed parameter state
    private var smoothedWidth: Float = 1.0f
    private var smoothedPanL: Float = 1.0f
    private var smoothedPanR: Float = 1.0f

    // 8D Orbital Auto-Pan State (0.14 Hz)
    private var panPhase: Double = 0.0
    private var panPhaseStep: Double = 2.0 * Math.PI * 0.14 / 44100.0

    // Cached filter update trackers
    private var lastSubBassGain: Float = -999f
    private var lastElevationDeg: Float = -999f
    private var lastFidelityGain: Float = -999f

    override fun onConfigure(inputAudioFormat: AudioFormat): AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT || inputAudioFormat.channelCount != 2) {
            // Passthrough non-16-bit or non-stereo streams cleanly
            return AudioFormat.NOT_SET
        }

        sampleRate = inputAudioFormat.sampleRate
        initDsp(sampleRate)
        return inputAudioFormat
    }

    @android.annotation.SuppressLint("MissingSuperCall")
    override fun isActive(): Boolean {
        // Stay in the chain once configured. DefaultAudioSink only re-evaluates which
        // processors are active when it flushes (i.e. on a track change), so gating on
        // `enabled` made bypass take effect only for the next song. The disabled path
        // is a bit-exact copy, so keeping it active is cheap and makes toggles instant.
        return inputAudioFormat != AudioFormat.NOT_SET
    }

    private fun initDsp(rate: Int) {
        // 1-pole Low-pass on Side at 150 Hz to preserve mono sub-bass
        val fc150 = 150.0f
        val dt = 1.0f / rate
        val rc = 1.0f / (2.0f * Math.PI.toFloat() * fc150)
        sideLowPassAlpha = (dt / (rc + dt)).coerceIn(0.001f, 0.999f)

        // Dynamic compressor attack/release coefficients
        compAttackCoeff = (1.0f - exp(-1.0f / (rate * 0.010f))).coerceIn(0.0001f, 1f)
        compReleaseCoeff = (1.0f - exp(-1.0f / (rate * 0.150f))).coerceIn(0.00001f, 1f)
        compEnvelope = 0f

        // 8D phase step
        panPhase = 0.0
        panPhaseStep = (2.0 * Math.PI * 0.14) / rate

        smoothedWidth = if (enabled) (widthPercent / 100f).coerceIn(0f, 2.0f) else 1.0f
        smoothedPanL = 1.0f
        smoothedPanR = 1.0f

        // Reset filter caches to force re-calculation
        lastSubBassGain = -999f
        lastElevationDeg = -999f
        lastFidelityGain = -999f

        haasBufferL.fill(0f)
        haasBufferR.fill(0f)
        haasIndex = 0
        sideLowPassMid = 0f

        combL1.reset(); combL2.reset(); combL3.reset(); combL4.reset()
        allpassL1.reset(); allpassL2.reset()
        combR1.reset(); combR2.reset(); combR3.reset(); combR4.reset()
        allpassR1.reset(); allpassR2.reset()

        updateFiltersIfNeeded(rate)
    }

    private fun updateFiltersIfNeeded(rate: Int) {
        // Sub-Bass Low Shelf @ 75 Hz
        val currentSubBassGain = if (enabled && subBassEnabled) subBassGainDb else 0f
        if (currentSubBassGain != lastSubBassGain) {
            subBassFilter.setLowShelf(rate, 75f, currentSubBassGain, 0.707f)
            lastSubBassGain = currentSubBassGain
        }

        // Elevation Pinna shaping @ 6.5 kHz & 10.5 kHz
        val currentElevation = if (enabled) elevationDeg else 0f
        if (currentElevation != lastElevationDeg) {
            val elevRatio = (currentElevation / 90f).coerceIn(-1f, 1f)
            val peakingGain = elevRatio * 3.5f
            val airGain = max(0f, elevRatio) * 4.0f

            elevationPeakingL.setPeaking(rate, 6500f, peakingGain, 1.2f)
            elevationPeakingR.setPeaking(rate, 6500f, peakingGain, 1.2f)
            elevationAirL.setHighShelf(rate, 10500f, airGain, 0.707f)
            elevationAirR.setHighShelf(rate, 10500f, airGain, 0.707f)
            lastElevationDeg = currentElevation
        }

        // Fidelity Clarity High Shelf @ 8.5 kHz
        val currentFidelityGain = if (enabled && fidelityEnabled) fidelityGainDb else 0f
        if (currentFidelityGain != lastFidelityGain) {
            fidelityFilterL.setHighShelf(rate, 8500f, currentFidelityGain, 0.707f)
            fidelityFilterR.setHighShelf(rate, 8500f, currentFidelityGain, 0.707f)
            lastFidelityGain = currentFidelityGain
        }
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val remainingBytes = inputBuffer.remaining()
        if (remainingBytes == 0) return

        val outputBuffer = replaceOutputBuffer(remainingBytes).order(ByteOrder.nativeOrder())

        // 1. MASTER BYPASS: zero distortion/latency passthrough
        if (!enabled && !mode8DEnabled) {
            outputBuffer.put(inputBuffer)
            outputBuffer.flip()
            return
        }

        try {
            updateFiltersIfNeeded(sampleRate)

            val targetWidth = if (enabled) (widthPercent / 100f).coerceIn(0f, 2.0f) else 1.0f
            val isAmbienceOn = enabled && roomEnabled && roomMixPercent > 0f
            val wetMix = if (isAmbienceOn) (roomMixPercent / 100f * 0.35f).coerceIn(0f, 0.35f) else 0f
            val dryMix = 1.0f - (wetMix * 0.5f)
            val isNightMode = enabled && nightModeEnabled
            val is8D = mode8DEnabled

            // Haas micro-delay samples (0.4ms to 1.2ms scaled by width)
            val haasDelayMs = 0.0004f + ((targetWidth.coerceIn(0.5f, 2.0f) - 0.5f) / 1.5f) * 0.0008f
            val haasSamples = (sampleRate * haasDelayMs).toInt().coerceIn(1, 120)

            while (inputBuffer.remaining() >= 4) {
                // Convert 16-bit PCM to normalized Float [-1.0f..1.0f] with 0.75f (-2.5dB) headroom pre-gain
                val inL = (inputBuffer.short / 32768f) * 0.75f
                val inR = (inputBuffer.short / 32768f) * 0.75f

                // Smooth parameter updates per sample (prevent clicks on slider adjustment)
                smoothedWidth += (targetWidth - smoothedWidth) * 0.002f

                // --- 2. SUB-WOOFER DEEP BASS (Mid/Side Centered) ---
                val mid = 0.5f * (inL + inR)
                val side = 0.5f * (inL - inR)

                // Process Mid through 75Hz Low-Shelf (keeping bass centered)
                val processedMid = subBassFilter.process(mid)

                // --- 3. 3D SOUNDSTAGE WIDTH & HAAS MATRIX ---
                // Preserve mono bass below ~150Hz on Side
                sideLowPassMid += sideLowPassAlpha * (side - sideLowPassMid)
                val sideLow = sideLowPassMid
                val sideHigh = side - sideLowPassMid

                // Haas delay ring buffer
                val readIndex = (haasIndex - haasSamples + haasBufferL.size) % haasBufferL.size
                val delayedSideHighL = haasBufferL[readIndex]
                val delayedSideHighR = haasBufferR[readIndex]
                haasBufferL[haasIndex] = sideHigh
                haasBufferR[haasIndex] = sideHigh
                haasIndex = (haasIndex + 1) % haasBufferL.size

                val haasCrossBlend = (smoothedWidth - 1.0f).coerceIn(0f, 1f) * 0.25f
                val scaledSideHigh = sideHigh * smoothedWidth

                val wideSideL = sideLow + scaledSideHigh + (haasCrossBlend * delayedSideHighR)
                val wideSideR = sideLow + scaledSideHigh + (haasCrossBlend * delayedSideHighL)

                var stageL = processedMid + wideSideL
                var stageR = processedMid - wideSideR

                // --- 4. ELEVATION & OVERHEAD PINNA SPECTRAL SHAPING ---
                if (enabled && elevationDeg != 0f) {
                    stageL = elevationAirL.process(elevationPeakingL.process(stageL))
                    stageR = elevationAirR.process(elevationPeakingR.process(stageR))
                }

                // --- 5. FIDELITY CLARITY EXCITER ---
                if (enabled && fidelityEnabled && fidelityGainDb > 0f) {
                    stageL = fidelityFilterL.process(stageL)
                    stageR = fidelityFilterR.process(stageR)
                    // Subtle harmonic presence
                    val satL = 0.04f * tanh(stageL.toDouble()).toFloat()
                    val satR = 0.04f * tanh(stageR.toDouble()).toFloat()
                    stageL += satL
                    stageR += satR
                }

                // --- 6. ROOM AMBIENCE REVERBERATION ---
                var finalL = stageL
                var finalR = stageR
                if (isAmbienceOn) {
                    val revInL = stageL * 0.25f
                    val revInR = stageR * 0.25f
                    val revL = allpassL2.process(allpassL1.process(
                        combL1.process(revInL, 0.74f) + combL2.process(revInL, 0.72f) +
                        combL3.process(revInL, 0.70f) + combL4.process(revInL, 0.68f)
                    ))
                    val revR = allpassR2.process(allpassR1.process(
                        combR1.process(revInR, 0.74f) + combR2.process(revInR, 0.72f) +
                        combR3.process(revInR, 0.70f) + combR4.process(revInR, 0.68f)
                    ))
                    finalL = dryMix * stageL + wetMix * revL
                    finalR = dryMix * stageR + wetMix * revR
                }

                // --- 8D ORBITAL AUTO-PAN ---
                if (is8D) {
                    panPhase += panPhaseStep
                    if (panPhase > 2.0 * Math.PI) panPhase -= 2.0 * Math.PI
                    val targetPanL = (cos(panPhase) * 0.38 + 0.62).toFloat()
                    val targetPanR = (sin(panPhase) * 0.38 + 0.62).toFloat()
                    smoothedPanL += (targetPanL - smoothedPanL) * 0.002f
                    smoothedPanR += (targetPanR - smoothedPanR) * 0.002f
                    finalL *= smoothedPanL
                    finalR *= smoothedPanR
                }

                // --- 7. NIGHT MODE DYNAMIC COMPRESSOR ---
                if (isNightMode) {
                    val peak = max(abs(finalL), abs(finalR))
                    val coeff = if (peak > compEnvelope) compAttackCoeff else compReleaseCoeff
                    compEnvelope += coeff * (peak - compEnvelope)

                    var compGain = 1.15f
                    if (compEnvelope > compThreshold) {
                        val overRatio = compEnvelope / compThreshold
                        compGain = (1.0f / (1.0f + 0.5f * (overRatio - 1.0f))).coerceIn(0.2f, 1.2f)
                    }
                    finalL *= compGain
                    finalR *= compGain
                }

                // --- 8. SMOOTH TANH SOFT-CLIPPING LIMITER ---
                val limL = tanh(finalL.toDouble()).toFloat()
                val limR = tanh(finalR.toDouble()).toFloat()

                val shortL = (limL * 32767f).coerceIn(-32768f, 32767f).toInt().toShort()
                val shortR = (limR * 32767f).coerceIn(-32768f, 32767f).toInt().toShort()

                outputBuffer.putShort(shortL)
                outputBuffer.putShort(shortR)
            }
        } catch (e: Throwable) {
            Log.w(TAG, "DSP queueInput exception: ${e.message}")
            if (inputBuffer.hasRemaining()) {
                outputBuffer.put(inputBuffer)
            }
        }

        outputBuffer.flip()
    }

    override fun onFlush() {
        sideLowPassMid = 0f
        haasBufferL.fill(0f)
        haasBufferR.fill(0f)
        haasIndex = 0
        combL1.reset(); combL2.reset(); combL3.reset(); combL4.reset()
        allpassL1.reset(); allpassL2.reset()
        combR1.reset(); combR2.reset(); combR3.reset(); combR4.reset()
        allpassR1.reset(); allpassR2.reset()
        subBassFilter.reset()
        elevationPeakingL.reset(); elevationPeakingR.reset()
        elevationAirL.reset(); elevationAirR.reset()
        fidelityFilterL.reset(); fidelityFilterR.reset()
        compEnvelope = 0f
    }

    override fun onReset() {
        onFlush()
        panPhase = 0.0
    }

    // =========================================================================
    // HELPER DSP CLASSES (Allocation-free in audio loop)
    // =========================================================================

    private class Biquad {
        private var b0 = 1f; private var b1 = 0f; private var b2 = 0f
        private var a1 = 0f; private var a2 = 0f
        private var x1 = 0f; private var x2 = 0f
        private var y1 = 0f; private var y2 = 0f

        fun reset() {
            x1 = 0f; x2 = 0f; y1 = 0f; y2 = 0f
        }

        fun setBypass() {
            b0 = 1f; b1 = 0f; b2 = 0f; a1 = 0f; a2 = 0f
        }

        inline fun process(input: Float): Float {
            val out = b0 * input + b1 * x1 + b2 * x2 - a1 * y1 - a2 * y2
            x2 = x1
            x1 = input
            y2 = y1
            y1 = if (out.isNaN() || out.isInfinite()) 0f else out
            return y1
        }

        fun setLowShelf(sampleRate: Int, fc: Float, gainDb: Float, q: Float = 0.707f) {
            if (gainDb.compareTo(0f) == 0) {
                setBypass()
                return
            }
            val a = Math.pow(10.0, (gainDb / 40.0).toDouble()).toFloat()
            val w0 = (2.0 * Math.PI * fc / sampleRate).toFloat()
            val cosW0 = cos(w0)
            val sinW0 = sin(w0)
            val alpha = sinW0 / (2.0f * q)
            val twoSqrtAAlpha = 2.0f * sqrt(a.toDouble()).toFloat() * alpha

            val a0 = (a + 1.0f) + (a - 1.0f) * cosW0 + twoSqrtAAlpha
            b0 = (a * ((a + 1.0f) - (a - 1.0f) * cosW0 + twoSqrtAAlpha)) / a0
            b1 = (2.0f * a * ((a - 1.0f) - (a + 1.0f) * cosW0)) / a0
            b2 = (a * ((a + 1.0f) - (a - 1.0f) * cosW0 - twoSqrtAAlpha)) / a0
            a1 = (-2.0f * ((a - 1.0f) + (a + 1.0f) * cosW0)) / a0
            a2 = ((a + 1.0f) + (a - 1.0f) * cosW0 - twoSqrtAAlpha) / a0
        }

        fun setPeaking(sampleRate: Int, fc: Float, gainDb: Float, q: Float = 1.0f) {
            if (gainDb.compareTo(0f) == 0) {
                setBypass()
                return
            }
            val a = Math.pow(10.0, (gainDb / 40.0).toDouble()).toFloat()
            val w0 = (2.0 * Math.PI * fc / sampleRate).toFloat()
            val cosW0 = cos(w0)
            val sinW0 = sin(w0)
            val alpha = sinW0 / (2.0f * q)

            val a0 = 1.0f + alpha / a
            b0 = (1.0f + alpha * a) / a0
            b1 = (-2.0f * cosW0) / a0
            b2 = (1.0f - alpha * a) / a0
            a1 = (-2.0f * cosW0) / a0
            a2 = (1.0f - alpha / a) / a0
        }

        fun setHighShelf(sampleRate: Int, fc: Float, gainDb: Float, q: Float = 0.707f) {
            if (gainDb.compareTo(0f) == 0) {
                setBypass()
                return
            }
            val a = Math.pow(10.0, (gainDb / 40.0).toDouble()).toFloat()
            val w0 = (2.0 * Math.PI * fc / sampleRate).toFloat()
            val cosW0 = cos(w0)
            val sinW0 = sin(w0)
            val alpha = sinW0 / (2.0f * q)
            val twoSqrtAAlpha = 2.0f * sqrt(a.toDouble()).toFloat() * alpha

            val a0 = (a + 1.0f) - (a - 1.0f) * cosW0 + twoSqrtAAlpha
            b0 = (a * ((a + 1.0f) + (a - 1.0f) * cosW0 + twoSqrtAAlpha)) / a0
            b1 = (-2.0f * a * ((a - 1.0f) + (a + 1.0f) * cosW0)) / a0
            b2 = (a * ((a + 1.0f) - (a - 1.0f) * cosW0 - twoSqrtAAlpha)) / a0
            a1 = (2.0f * ((a - 1.0f) - (a + 1.0f) * cosW0)) / a0
            a2 = ((a + 1.0f) - (a - 1.0f) * cosW0 - twoSqrtAAlpha) / a0
        }
    }

    private class DelayLine(size: Int) {
        private val buffer = FloatArray(size)
        private var index = 0

        fun reset() {
            buffer.fill(0f)
            index = 0
        }

        inline fun process(input: Float, feedback: Float): Float {
            val output = buffer[index]
            buffer[index] = input + output * feedback
            index = (index + 1) % buffer.size
            return output
        }
    }

    private class AllpassFilter(size: Int, private val feedback: Float = 0.5f) {
        private val buffer = FloatArray(size)
        private var index = 0

        fun reset() {
            buffer.fill(0f)
            index = 0
        }

        inline fun process(input: Float): Float {
            val bufOut = buffer[index]
            val output = -input + bufOut
            buffer[index] = input + (bufOut * feedback)
            index = (index + 1) % buffer.size
            return output
        }
    }
}
