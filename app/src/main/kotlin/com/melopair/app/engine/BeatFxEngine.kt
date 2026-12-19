package com.melopair.app.engine

import kotlin.math.PI
import kotlin.math.sin

/**
 * Phase 4: Tempo-synced Beat FX Engine (Echo, Reverb, Flanger, Gate) + Split Cue (L/R).
 */
class BeatFxEngine(sampleRate: Int = 44100) {

    enum class FxType { NONE, ECHO, REVERB, FLANGER, GATE }

    @Volatile var activeFx: FxType = FxType.NONE
    @Volatile var wetMix: Float = 0.35f       // 0f..1f
    @Volatile var beatDivision: Float = 0.5f  // 0.125 (1/8) .. 4.0 (4/1)
    @Volatile var bpm: Float = 120f
    @Volatile var splitCueEnabled: Boolean = false

    /** Current processing rate; updated by [retune] from the real audio format. */
    var sampleRate: Int = sampleRate
        private set

    private var maxDelaySamples = this.sampleRate * 2 // 2 seconds stereo
    private var delayL = FloatArray(maxDelaySamples)
    private var delayR = FloatArray(maxDelaySamples)

    /** Re-sizes the delay lines when the decoded stream rate is not 44.1 kHz. */
    fun retune(newSampleRate: Int) {
        if (newSampleRate <= 0 || newSampleRate == sampleRate) return
        sampleRate = newSampleRate
        maxDelaySamples = newSampleRate * 2
        delayL = FloatArray(maxDelaySamples)
        delayR = FloatArray(maxDelaySamples)
        delayWritePos = 0
        gateSampleCounter = 0L
        lfoPhase = 0.0
    }
    private var delayWritePos = 0
    private var lfoPhase = 0.0
    private var gateSampleCounter = 0L

    fun computeDelayFrames(): Int {
        val beatsPerSec = (bpm.coerceIn(60f, 200f)) / 60f
        val seconds = beatDivision / beatsPerSec
        return (seconds * sampleRate).toInt().coerceIn(1, maxDelaySamples - 1)
    }

    fun processStereo(inL: Float, inR: Float, outPair: FloatArray) {
        if (activeFx == FxType.NONE) {
            outPair[0] = inL
            outPair[1] = inR
            return
        }

        val wet = wetMix.coerceIn(0f, 1f)
        val dry = 1f - wet
        val delayFrames = computeDelayFrames()
        val readPos = (delayWritePos - delayFrames + maxDelaySamples) % maxDelaySamples

        var fxL = inL
        var fxR = inR

        when (activeFx) {
            FxType.ECHO -> {
                val dL = delayL[readPos]
                val dR = delayR[readPos]
                delayL[delayWritePos] = inL + dL * 0.45f
                delayR[delayWritePos] = inR + dR * 0.45f
                fxL = dry * inL + wet * dL
                fxR = dry * inR + wet * dR
            }
            FxType.REVERB -> {
                val tap1 = (delayWritePos - (sampleRate * 0.029f).toInt() + maxDelaySamples) % maxDelaySamples
                val tap2 = (delayWritePos - (sampleRate * 0.047f).toInt() + maxDelaySamples) % maxDelaySamples
                val revL = 0.5f * (delayL[tap1] + delayR[tap2])
                val revR = 0.5f * (delayR[tap1] + delayL[tap2])
                delayL[delayWritePos] = inL + revL * 0.55f
                delayR[delayWritePos] = inR + revR * 0.55f
                fxL = dry * inL + wet * revL
                fxR = dry * inR + wet * revR
            }
            FxType.FLANGER -> {
                lfoPhase += 2.0 * PI * 0.5 / sampleRate
                if (lfoPhase > 2.0 * PI) lfoPhase -= 2.0 * PI
                val modFrames = ((0.5 + 0.5 * sin(lfoPhase)) * (sampleRate * 0.005)).toInt().coerceAtLeast(1)
                val flgPos = (delayWritePos - modFrames + maxDelaySamples) % maxDelaySamples
                delayL[delayWritePos] = inL
                delayR[delayWritePos] = inR
                fxL = dry * inL + wet * delayL[flgPos]
                fxR = dry * inR + wet * delayR[flgPos]
            }
            FxType.GATE -> {
                val halfPeriod = (delayFrames / 2).coerceAtLeast(1)
                val open = (gateSampleCounter / halfPeriod) % 2L == 0L
                gateSampleCounter++
                val g = if (open) 1f else (1f - wet)
                fxL = inL * g
                fxR = inR * g
            }
            FxType.NONE -> Unit
        }

        delayWritePos = (delayWritePos + 1) % maxDelaySamples
        outPair[0] = fxL
        outPair[1] = fxR
    }

    fun reset() {
        delayL.fill(0f)
        delayR.fill(0f)
        delayWritePos = 0
        gateSampleCounter = 0L
    }
}
