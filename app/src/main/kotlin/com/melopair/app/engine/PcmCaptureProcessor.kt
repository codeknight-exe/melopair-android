package com.melopair.app.engine

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Decode tap for on-device audio intelligence.
 *
 * Copies decoded 16-bit stereo PCM into a [PcmRingBuffer] so [BpmAnalyzer] can estimate
 * tempo (and the service can estimate energy) for the Cloudflare `track_audio_meta`
 * table. Audio output is bit-exact; capture is disabled unless the service asks for it.
 */
@UnstableApi
class PcmCaptureProcessor : BaseAudioProcessor() {

    @Volatile
    var ringBuffer: PcmRingBuffer = PcmRingBuffer()

    @Volatile
    var captureEnabled: Boolean = false

    /** Optional second-output mirror (speaker + earpiece); written on the audio thread. */
    @Volatile
    var mirrorBuffer: DualOutputBuffer? = null

    private var scratch = FloatArray(0)

    override fun onConfigure(inputAudioFormat: AudioFormat): AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT || inputAudioFormat.channelCount != 2) {
            return AudioFormat.NOT_SET
        }
        if (ringBuffer.sampleRate != inputAudioFormat.sampleRate) {
            ringBuffer = PcmRingBuffer(inputAudioFormat.sampleRate, 2, 30)
        }
        return inputAudioFormat
    }

    @android.annotation.SuppressLint("MissingSuperCall")
    override fun isActive(): Boolean = captureEnabled && inputAudioFormat != AudioFormat.NOT_SET

    override fun queueInput(inputBuffer: ByteBuffer) {
        val remaining = inputBuffer.remaining()
        if (remaining == 0) return
        val output = replaceOutputBuffer(remaining).order(ByteOrder.nativeOrder())
        if (!captureEnabled) {
            output.put(inputBuffer)
            output.flip()
            return
        }

        val sampleCount = remaining / 2
        if (scratch.size < sampleCount) scratch = FloatArray(sampleCount)
        var index = 0
        while (inputBuffer.remaining() >= 4) {
            val left = inputBuffer.short
            val right = inputBuffer.short
            output.putShort(left)
            output.putShort(right)
            scratch[index++] = left / 32768f
            scratch[index++] = right / 32768f
        }
        output.flip()
        if (index > 0) {
            ringBuffer.write(scratch, 0, index)
            mirrorBuffer?.write(scratch, index)
        }
    }

    override fun onFlush() {
        ringBuffer.clear()
    }

    override fun onReset() {
        ringBuffer.clear()
    }
}
