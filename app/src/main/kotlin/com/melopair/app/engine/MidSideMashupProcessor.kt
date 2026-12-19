package com.melopair.app.engine

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.tanh

/**
 * "Ghost Duet" Live Mashup Mid-Side Carving Processor.
 *
 * - INSTRUMENTAL_FOCUS: 2nd-order LPF @ 220 Hz on Mid (keeps kick + sub-bass tight),
 *   full-range Side, -1.5 dB headroom.
 * - VOCAL_FOCUS: 280 Hz HPF + 3600 Hz LPF on Mid, Side attenuated to 0.15x.
 */
@UnstableApi
class MidSideMashupProcessor : BaseAudioProcessor() {

    enum class MashupRole { BYPASS, INSTRUMENTAL_FOCUS, VOCAL_FOCUS }

    @Volatile
    var role: MashupRole = MashupRole.BYPASS

    private var sampleRate = 44100
    private var channelCount = 2

    // Biquad coefficients & state for Mid channel
    private var lpf220 = Biquad()
    private var hpf280 = Biquad()
    private var lpf3600 = Biquad()

    override fun onConfigure(inputAudioFormat: AudioFormat): AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT || inputAudioFormat.channelCount != 2) {
            return AudioFormat.NOT_SET
        }
        sampleRate = inputAudioFormat.sampleRate.coerceAtLeast(8000)
        channelCount = inputAudioFormat.channelCount
        lpf220.setLowPass(sampleRate, 220.0, 0.7071)
        hpf280.setHighPass(sampleRate, 280.0, 0.7071)
        lpf3600.setLowPass(sampleRate, 3600.0, 0.7071)
        return inputAudioFormat
    }

    override fun onFlush() {
        lpf220.reset()
        hpf280.reset()
        lpf3600.reset()
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        if (!inputBuffer.hasRemaining()) return
        val remaining = inputBuffer.remaining()
        val out = replaceOutputBuffer(remaining)

        val currentRole = role
        if (currentRole == MashupRole.BYPASS) {
            out.put(inputBuffer)
            out.flip()
            return
        }

        while (inputBuffer.remaining() >= 4) {
            val l = inputBuffer.getShort() / 32768f
            val r = inputBuffer.getShort() / 32768f
            val mid = 0.5f * (l + r)
            val side = 0.5f * (l - r)

            val (outL, outR) = when (currentRole) {
                MashupRole.INSTRUMENTAL_FOCUS -> {
                    val midLow = lpf220.process(mid) * 0.84f // -1.5 dB headroom
                    (midLow + side) to (midLow - side)
                }
                MashupRole.VOCAL_FOCUS -> {
                    val midVoc = lpf3600.process(hpf280.process(mid))
                    val sideAtten = side * 0.15f
                    (midVoc + sideAtten) to (midVoc - sideAtten)
                }
                MashupRole.BYPASS -> l to r
            }

            val softL = tanh(outL.toDouble()).toFloat()
            val softR = tanh(outR.toDouble()).toFloat()
            out.putShort((softL * 32767f).toInt().coerceIn(-32768, 32767).toShort())
            out.putShort((softR * 32767f).toInt().coerceIn(-32768, 32767).toShort())
        }
        out.flip()
    }

    private class Biquad {
        private var b0 = 1f; private var b1 = 0f; private var b2 = 0f
        private var a1 = 0f; private var a2 = 0f
        private var x1 = 0f; private var x2 = 0f; private var y1 = 0f; private var y2 = 0f

        fun reset() { x1 = 0f; x2 = 0f; y1 = 0f; y2 = 0f }

        fun setLowPass(sr: Int, fc: Double, q: Double) {
            val w = 2.0 * PI * fc / sr
            val sn = sin(w); val cs = cos(w)
            val alpha = sn / (2.0 * q)
            val a0 = 1.0 + alpha
            b0 = ((1.0 - cs) / 2.0 / a0).toFloat()
            b1 = ((1.0 - cs) / a0).toFloat()
            b2 = b0
            a1 = (-2.0 * cs / a0).toFloat()
            a2 = ((1.0 - alpha) / a0).toFloat()
        }

        fun setHighPass(sr: Int, fc: Double, q: Double) {
            val w = 2.0 * PI * fc / sr
            val sn = sin(w); val cs = cos(w)
            val alpha = sn / (2.0 * q)
            val a0 = 1.0 + alpha
            b0 = ((1.0 + cs) / 2.0 / a0).toFloat()
            b1 = (-(1.0 + cs) / a0).toFloat()
            b2 = b0
            a1 = (-2.0 * cs / a0).toFloat()
            a2 = ((1.0 - alpha) / a0).toFloat()
        }

        fun process(x: Float): Float {
            val y = b0 * x + b1 * x1 + b2 * x2 - a1 * y1 - a2 * y2
            x2 = x1; x1 = x; y2 = y1; y1 = y
            return y
        }
    }
}
