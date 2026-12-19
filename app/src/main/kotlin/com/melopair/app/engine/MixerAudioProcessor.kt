package com.melopair.app.engine

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh

/**
 * Per-deck Media3 BaseAudioProcessor for the MeloPair Mixer Panel.
 *
 * Signal flow per deck (16-bit stereo PCM -> float32 DSP -> 16-bit stereo PCM):
 * 1. Tap into [ringBuffer] for zero-lag Hot Cues, Auto-Loop, Beat Jump, and Slip Roll.
 * 2. Trim / Auto-Gain.
 * 3. 3-Band Full-Kill EQ (Low 250 Hz, Mid 1000 Hz, High 4000 Hz) with -inf dB kill.
 * 4. Bi-polar LPF/HPF Filter (-1.0 = 200 Hz LPF .. 0.0 = bypass .. +1.0 = 8 kHz HPF).
 * 5. Channel Fader + Equal-Power Crossfader gain.
 * 6. Real-time RMS/Peak VU metering + tanh soft-clipping limiter.
 */
@UnstableApi
class MixerAudioProcessor(
    val deckId: String,
    val ringBuffer: PcmRingBuffer = PcmRingBuffer()
) : BaseAudioProcessor() {

    enum class CrossfaderCurve { SMOOTH, CUT }
    enum class TransitionRole { NONE, OUTGOING, INCOMING }

    private companion object {
        /** Sliders bottom out at -48 dB; anything at or below that is a hard band kill. */
        const val KILL_THRESHOLD_DB = -47.5f
        const val HALF_PI = Math.PI / 2.0
    }

    @Volatile var enabled: Boolean = false

    // Per-deck mixer controls (0f..1f or dB)
    @Volatile var trimDb: Float = 0f
    @Volatile var eqLowDb: Float = 0f      // -60f (kill) .. +12f
    @Volatile var eqMidDb: Float = 0f      // -60f (kill) .. +12f
    @Volatile var eqHighDb: Float = 0f     // -60f (kill) .. +12f
    @Volatile var filterAmount: Float = 0f // -1f (LPF) .. 0f (off) .. +1f (HPF)
    @Volatile var channelFader: Float = 1f // 0f..1f

    // Tempo-synced Beat FX (Echo / Reverb / Flanger / Gate)
    @Volatile var fxType: BeatFxEngine.FxType = BeatFxEngine.FxType.NONE
    @Volatile var fxWet: Float = 0.35f
    @Volatile var fxDivision: Float = 0.5f
    @Volatile var fxBpm: Float = 120f

    // Shared crossfader state (0f = full Deck A, 0.5f = center, 1f = full Deck B)
    @Volatile var crossfaderPosition: Float = 0.5f
    @Volatile var crossfaderCurve: CrossfaderCurve = CrossfaderCurve.SMOOTH

    // Lock-free sample-accurate auto-crossfade state (driven on audio thread in queueInput)
    @Volatile var transitionRole: TransitionRole = TransitionRole.NONE
        private set
    @Volatile var transitionTotalFrames: Long = 0L
        private set
    @Volatile var transitionCurrentFrame: Long = 0L
        private set
    @Volatile var transitionDjSweep: Boolean = false
        private set
    @Volatile private var transitionDurationMs: Long = 0L
    @Volatile private var transitionGeneration: Int = 0

    val isTransitionComplete: Boolean
        get() = transitionRole != TransitionRole.NONE &&
            transitionTotalFrames > 0L &&
            transitionCurrentFrame >= transitionTotalFrames

    val transitionProgress: Float
        get() {
            val total = transitionTotalFrames
            if (total <= 0L) return 0f
            return (transitionCurrentFrame.toFloat() / total.toFloat()).coerceIn(0f, 1f)
        }

    // Real-time VU meters (0f..1f)
    @Volatile var vuLeft: Float = 0f
        private set
    @Volatile var vuRight: Float = 0f
        private set

    private val eqLow = BiquadFilter()
    private val eqMid = BiquadFilter()
    private val eqHigh = BiquadFilter()
    private val colorFilter = BiquadFilter()
    private val transitionFilter = BiquadFilter()

    private val beatFx = BeatFxEngine()
    private val fxOut = FloatArray(2)

    private var lastSampleRate = 44100
    private var lastEqLow = Float.NaN
    private var lastEqMid = Float.NaN
    private var lastEqHigh = Float.NaN
    private var lastFilter = Float.NaN
    private var lastTransitionFilterP = Float.NaN
    private var lastTransitionGen = -1

    private var ringScratch = FloatArray(0)

    fun startTransition(role: TransitionRole, durationMs: Long, djSweep: Boolean = false) {
        if (role == TransitionRole.NONE || durationMs <= 0L) {
            clearTransition()
            return
        }
        val clampedMs = durationMs.coerceAtLeast(1L)
        transitionDurationMs = clampedMs
        transitionTotalFrames = ((clampedMs * lastSampleRate.coerceAtLeast(8000)) / 1000L).coerceAtLeast(1L)
        transitionCurrentFrame = 0L
        transitionDjSweep = djSweep
        transitionGeneration += 1
        transitionRole = role
    }

    fun clearTransition() {
        transitionRole = TransitionRole.NONE
        transitionTotalFrames = 0L
        transitionCurrentFrame = 0L
        transitionDjSweep = false
        transitionDurationMs = 0L
        transitionGeneration += 1
    }

    override fun onConfigure(inputAudioFormat: AudioFormat): AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT || inputAudioFormat.channelCount != 2) {
            return AudioFormat.NOT_SET
        }
        lastSampleRate = inputAudioFormat.sampleRate
        beatFx.retune(inputAudioFormat.sampleRate)
        if (transitionRole != TransitionRole.NONE && transitionDurationMs > 0L) {
            val newTotal = ((transitionDurationMs * lastSampleRate) / 1000L).coerceAtLeast(1L)
            val prevTotal = transitionTotalFrames
            if (prevTotal > 0L && transitionCurrentFrame > 0L) {
                val p = (transitionCurrentFrame.toDouble() / prevTotal.toDouble()).coerceIn(0.0, 1.0)
                transitionCurrentFrame = (p * newTotal).toLong()
            }
            transitionTotalFrames = newTotal
        }
        reconfigureFilters(force = true)
        return inputAudioFormat
    }

    override fun onFlush() {
        eqLow.reset()
        eqMid.reset()
        eqHigh.reset()
        colorFilter.reset()
        transitionFilter.reset()
        lastTransitionFilterP = Float.NaN
        beatFx.reset()
    }

    override fun onReset() {
        onFlush()
        ringBuffer.clear()
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val remaining = inputBuffer.remaining()
        if (remaining == 0) return

        val outBuffer = replaceOutputBuffer(remaining)
        inputBuffer.order(ByteOrder.LITTLE_ENDIAN)
        outBuffer.order(ByteOrder.LITTLE_ENDIAN)

        val role = transitionRole
        val totalFrames = transitionTotalFrames
        val applyTransition = role != TransitionRole.NONE && totalFrames > 0L

        if (!enabled && !applyTransition) {
            outBuffer.put(inputBuffer)
            outBuffer.flip()
            return
        }

        val totalShorts = remaining / 2
        val frames = totalShorts / 2
        val djSweep = transitionDjSweep
        val gen = transitionGeneration
        if (gen != lastTransitionGen) {
            lastTransitionGen = gen
            lastTransitionFilterP = Float.NaN
            transitionFilter.reset()
        }

        if (!enabled && applyTransition) {
            var frame = transitionCurrentFrame
            var idx = 0
            while (idx < totalShorts) {
                val p = (frame.toDouble() / totalFrames.toDouble()).coerceIn(0.0, 1.0)
                val pFloat = p.toFloat()
                if (djSweep && (lastTransitionFilterP.isNaN() || abs(pFloat - lastTransitionFilterP) >= 0.01f)) {
                    updateTransitionSweepFilter(role, pFloat)
                }
                val tGain = if (role == TransitionRole.OUTGOING) {
                    cos(p * HALF_PI).toFloat()
                } else {
                    sin(p * HALF_PI).toFloat()
                }

                var l = (inputBuffer.short / 32768f) * tGain
                var r = (inputBuffer.short / 32768f) * tGain
                if (djSweep) {
                    l = transitionFilter.processLeft(l)
                    r = transitionFilter.processRight(r)
                }

                outBuffer.putShort((l * 32767f).toInt().coerceIn(-32768, 32767).toShort())
                outBuffer.putShort((r * 32767f).toInt().coerceIn(-32768, 32767).toShort())
                frame += 1L
                idx += 2
            }
            transitionCurrentFrame = frame
            outBuffer.flip()
            return
        }

        reconfigureFilters(force = false)

        if (ringScratch.size < totalShorts) {
            ringScratch = FloatArray(totalShorts)
        }

        val gain = computeCombinedGain()
        // A band at the bottom of its range (-48 dB) is a full kill, matching the
        // -48..+12 dB sliders in the Mixer Panel.
        val applyEqLow = eqLowDb > KILL_THRESHOLD_DB
        val applyEqMid = eqMidDb > KILL_THRESHOLD_DB
        val applyEqHigh = eqHighDb > KILL_THRESHOLD_DB
        val applyColorFilter = abs(filterAmount) > 0.02f
        val applyFx = fxType != BeatFxEngine.FxType.NONE
        if (applyFx) {
            beatFx.bpm = fxBpm
            beatFx.beatDivision = fxDivision
            beatFx.wetMix = fxWet
            beatFx.activeFx = fxType
        }

        var sumSqL = 0f
        var sumSqR = 0f
        var frame = transitionCurrentFrame

        var idx = 0
        while (idx < totalShorts) {
            val rawL = inputBuffer.short / 32768f
            val rawR = inputBuffer.short / 32768f

            ringScratch[idx] = rawL
            ringScratch[idx + 1] = rawR

            var l = if (applyEqLow) eqLow.processLeft(rawL) else 0f
            var r = if (applyEqLow) eqLow.processRight(rawR) else 0f

            // Full-kill: when a band is at <= -59 dB, zero it out instead of passing through
            l = if (applyEqLow) l else 0f
            r = if (applyEqLow) r else 0f

            if (applyEqMid) {
                l = eqMid.processLeft(l)
                r = eqMid.processRight(r)
            } else {
                l = 0f; r = 0f
            }

            if (applyEqHigh) {
                l = eqHigh.processLeft(l)
                r = eqHigh.processRight(r)
            } else {
                l = 0f; r = 0f
            }

            if (applyColorFilter) {
                l = colorFilter.processLeft(l)
                r = colorFilter.processRight(r)
            }

            if (applyFx) {
                beatFx.processStereo(l, r, fxOut)
                l = fxOut[0]
                r = fxOut[1]
            }

            var sampleGain = gain
            if (applyTransition) {
                val p = (frame.toDouble() / totalFrames.toDouble()).coerceIn(0.0, 1.0)
                val pFloat = p.toFloat()
                if (djSweep && (lastTransitionFilterP.isNaN() || abs(pFloat - lastTransitionFilterP) >= 0.01f)) {
                    updateTransitionSweepFilter(role, pFloat)
                }
                val tGain = if (role == TransitionRole.OUTGOING) {
                    cos(p * HALF_PI).toFloat()
                } else {
                    sin(p * HALF_PI).toFloat()
                }
                sampleGain *= tGain
                if (djSweep) {
                    l = transitionFilter.processLeft(l)
                    r = transitionFilter.processRight(r)
                }
                frame += 1L
            }

            l = tanh(l * sampleGain)
            r = tanh(r * sampleGain)

            sumSqL += l * l
            sumSqR += r * r

            val outL = (l * 32767f).toInt().coerceIn(-32768, 32767).toShort()
            val outR = (r * 32767f).toInt().coerceIn(-32768, 32767).toShort()
            outBuffer.putShort(outL)
            outBuffer.putShort(outR)

            idx += 2
        }

        if (applyTransition) {
            transitionCurrentFrame = frame
        }

        ringBuffer.write(ringScratch, 0, totalShorts)

        if (frames > 0) {
            vuLeft = sqrt(sumSqL / frames).coerceIn(0f, 1f)
            vuRight = sqrt(sumSqR / frames).coerceIn(0f, 1f)
        }

        outBuffer.flip()
    }

    fun computeCrossfaderGain(): Float {
        val x = crossfaderPosition.coerceIn(0f, 1f)
        return when (crossfaderCurve) {
            CrossfaderCurve.SMOOTH -> {
                val angle = x * (Math.PI / 2.0)
                if (deckId == "deckA") cos(angle).toFloat() else sin(angle).toFloat()
            }
            CrossfaderCurve.CUT -> {
                if (deckId == "deckA") {
                    if (x <= 0.95f) 1f else ((1f - x) / 0.05f).coerceIn(0f, 1f)
                } else {
                    if (x >= 0.05f) 1f else (x / 0.05f).coerceIn(0f, 1f)
                }
            }
        }
    }

    private fun computeCombinedGain(): Float {
        val trimLinear = 10f.pow(trimDb / 20f)
        return trimLinear * channelFader.coerceIn(0f, 1f) * computeCrossfaderGain()
    }

    private fun reconfigureFilters(force: Boolean) {
        if (force || eqLowDb != lastEqLow) {
            lastEqLow = eqLowDb
            eqLow.configure(BiquadFilter.Type.LOW_SHELF, lastSampleRate, 250f, 0.707f, eqLowDb.coerceIn(-48f, 12f))
        }
        if (force || eqMidDb != lastEqMid) {
            lastEqMid = eqMidDb
            eqMid.configure(BiquadFilter.Type.PEAKING, lastSampleRate, 1000f, 0.9f, eqMidDb.coerceIn(-48f, 12f))
        }
        if (force || eqHighDb != lastEqHigh) {
            lastEqHigh = eqHighDb
            eqHigh.configure(BiquadFilter.Type.HIGH_SHELF, lastSampleRate, 4000f, 0.707f, eqHighDb.coerceIn(-48f, 12f))
        }
        if (force || filterAmount != lastFilter) {
            lastFilter = filterAmount
            val amt = filterAmount.coerceIn(-1f, 1f)
            if (amt < -0.02f) {
                // LPF sweep: 18 kHz down to 180 Hz
                val t = 1f + amt // 0..0.98
                val freq = 180f * (100f.pow(t))
                colorFilter.configure(BiquadFilter.Type.LOW_PASS, lastSampleRate, freq.coerceIn(180f, 18000f), 1.2f)
            } else if (amt > 0.02f) {
                // HPF sweep: 30 Hz up to 8 kHz
                val freq = 30f * (266f.pow(amt))
                colorFilter.configure(BiquadFilter.Type.HIGH_PASS, lastSampleRate, freq.coerceIn(30f, 8000f), 1.2f)
            }
        }
    }

    private fun updateTransitionSweepFilter(role: TransitionRole, p: Float) {
        lastTransitionFilterP = p
        when (role) {
            TransitionRole.OUTGOING -> {
                // 250 Hz low-shelf bass cut: 0 dB -> -24 dB across transition
                val gainDb = (-24f * p).coerceIn(-24f, 0f)
                transitionFilter.configure(BiquadFilter.Type.LOW_SHELF, lastSampleRate, 250f, 0.707f, gainDb)
            }
            TransitionRole.INCOMING -> {
                // Incoming high-pass sweep: 600 Hz down to 30 Hz as incoming track enters
                val freq = (600f * (30f / 600f).pow(p)).coerceIn(30f, 600f)
                transitionFilter.configure(BiquadFilter.Type.HIGH_PASS, lastSampleRate, freq, 0.9f)
            }
            TransitionRole.NONE -> Unit
        }
    }
}
