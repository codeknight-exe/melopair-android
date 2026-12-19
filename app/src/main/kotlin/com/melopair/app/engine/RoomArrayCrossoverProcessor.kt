package com.melopair.app.engine

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Multi-Device "Room Array" Surround Crossover Processor.
 *
 * - BYPASS: Normal standalone playback.
 * - CENTER_VOCAL: 380 Hz HPF on Mid, Side attenuated to 0.35x (Phone satellite).
 * - LEFT_CH / RIGHT_CH: Stereo satellite solo.
 */
@UnstableApi
class RoomArrayCrossoverProcessor : BaseAudioProcessor() {

    enum class ArrayRole { BYPASS, CENTER_VOCAL, LEFT_CH, RIGHT_CH }

    @Volatile
    var role: ArrayRole = ArrayRole.BYPASS

    private var sampleRate = 44100
    private var b0 = 1f; private var b1 = 0f; private var b2 = 0f
    private var a1 = 0f; private var a2 = 0f
    private var x1 = 0f; private var x2 = 0f; private var y1 = 0f; private var y2 = 0f

    override fun onConfigure(inputAudioFormat: AudioFormat): AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT || inputAudioFormat.channelCount != 2) {
            return AudioFormat.NOT_SET
        }
        sampleRate = inputAudioFormat.sampleRate.coerceAtLeast(8000)
        val w = 2.0 * PI * 380.0 / sampleRate
        val sn = sin(w); val cs = cos(w)
        val alpha = sn / (2.0 * 0.7071)
        val a0 = 1.0 + alpha
        b0 = ((1.0 + cs) / 2.0 / a0).toFloat()
        b1 = (-(1.0 + cs) / a0).toFloat()
        b2 = b0
        a1 = (-2.0 * cs / a0).toFloat()
        a2 = ((1.0 - alpha) / a0).toFloat()
        return inputAudioFormat
    }

    override fun onFlush() {
        x1 = 0f; x2 = 0f; y1 = 0f; y2 = 0f
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        if (!inputBuffer.hasRemaining()) return
        val remaining = inputBuffer.remaining()
        val out = replaceOutputBuffer(remaining)
        val r = role
        if (r == ArrayRole.BYPASS) {
            out.put(inputBuffer)
            out.flip()
            return
        }

        while (inputBuffer.remaining() >= 4) {
            val left = inputBuffer.getShort() / 32768f
            val right = inputBuffer.getShort() / 32768f
            val (oL, oR) = when (r) {
                ArrayRole.CENTER_VOCAL -> {
                    val mid = 0.5f * (left + right)
                    val side = 0.5f * (left - right) * 0.35f
                    val midHpf = b0 * mid + b1 * x1 + b2 * x2 - a1 * y1 - a2 * y2
                    x2 = x1; x1 = mid; y2 = y1; y1 = midHpf
                    (midHpf + side) to (midHpf - side)
                }
                ArrayRole.LEFT_CH -> left to left
                ArrayRole.RIGHT_CH -> right to right
                ArrayRole.BYPASS -> left to right
            }
            out.putShort((oL.coerceIn(-1f, 1f) * 32767f).toInt().toShort())
            out.putShort((oR.coerceIn(-1f, 1f) * 32767f).toInt().toShort())
        }
        out.flip()
    }
}
