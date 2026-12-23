package com.melopair.app.engine

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Pure Kotlin Mid-Side vocal cut for Melo Room Karaoke Duel.
 *
 * Center-panned lead vocals live in the Mid channel, so attenuating Mid while keeping
 * Side intact removes most of the vocal without touching the stereo instruments.
 * A < 120 Hz low-pass on Mid is passed through untouched so kick drums and 808s
 * stay punchy and centered.
 *
 * `vocalGain == 1f` is a bit-exact pass-through, so this processor can stay in the
 * Media3 chain permanently and is only *active* while karaoke is engaged.
 */
@UnstableApi
class KaraokeVocalCutProcessor : BaseAudioProcessor() {

    @Volatile
    var enabled: Boolean = false

    /** 0f = vocal fully removed, 1f = untouched. */
    @Volatile
    var vocalGain: Float = 0.18f

    @Volatile
    var sideGain: Float = 1.12f

    private var sampleRate: Int = 44100
    private var smoothedGain: Float = 1f

    // Mono 2nd-order Butterworth low-pass @ 120 Hz (RBJ cookbook), Direct Form I.
    private var b0 = 1f
    private var b1 = 0f
    private var b2 = 0f
    private var a1 = 0f
    private var a2 = 0f
    private var x1 = 0f
    private var x2 = 0f
    private var y1 = 0f
    private var y2 = 0f

    override fun onConfigure(inputAudioFormat: AudioFormat): AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT || inputAudioFormat.channelCount != 2) {
            return AudioFormat.NOT_SET
        }
        sampleRate = inputAudioFormat.sampleRate
        configureBassPassThrough(sampleRate)
        smoothedGain = if (enabled) vocalGain else 1f
        return inputAudioFormat
    }

    // Deliberate: stays in the chain once configured so toggling karaoke takes effect
    // immediately (the sink only re-evaluates processors on a flush). The disabled
    // path is a bit-exact copy. The base class implementation is not called.
    @android.annotation.SuppressLint("MissingSuperCall")
    override fun isActive(): Boolean = inputAudioFormat != AudioFormat.NOT_SET

    private fun configureBassPassThrough(rate: Int) {
        val sr = rate.coerceAtLeast(8000).toDouble()
        val f0 = 120.0.coerceIn(20.0, sr * 0.45)
        val w0 = 2.0 * PI * f0 / sr
        val cosW0 = cos(w0)
        val alpha = sin(w0) / (2.0 * 0.7071)
        val a0 = 1.0 + alpha
        b0 = ((1.0 - cosW0) / 2.0 / a0).toFloat()
        b1 = ((1.0 - cosW0) / a0).toFloat()
        b2 = b0
        a1 = (-2.0 * cosW0 / a0).toFloat()
        a2 = ((1.0 - alpha) / a0).toFloat()
        resetBassState()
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

        val targetGain = vocalGain.coerceIn(0f, 1f)
        val targetSide = sideGain.coerceIn(0.5f, 1.5f)

        while (inputBuffer.remaining() >= 4) {
            val left = inputBuffer.short / 32768f
            val right = inputBuffer.short / 32768f

            smoothedGain += (targetGain - smoothedGain) * 0.0015f

            val mid = 0.5f * (left + right)
            val side = 0.5f * (left - right)

            val low = b0 * mid + b1 * x1 + b2 * x2 - a1 * y1 - a2 * y2
            x2 = x1
            x1 = mid
            y2 = y1
            y1 = if (low.isNaN() || low.isInfinite()) 0f else low

            val high = mid - y1
            val shapedMid = y1 + high * smoothedGain

            val outL = (shapedMid + side * targetSide).coerceIn(-1f, 1f)
            val outR = (shapedMid - side * targetSide).coerceIn(-1f, 1f)

            output.putShort((outL * 32767f).toInt().toShort())
            output.putShort((outR * 32767f).toInt().toShort())
        }

        output.flip()
    }

    override fun onFlush() {
        resetBassState()
        smoothedGain = if (enabled) vocalGain else 1f
    }

    override fun onReset() {
        onFlush()
    }

    private fun resetBassState() {
        x1 = 0f; x2 = 0f; y1 = 0f; y2 = 0f
    }
}
