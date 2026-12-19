package com.melopair.app.engine

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import kotlin.math.sqrt

/**
 * Dead-Air & Intro/Outro Trimmer DSP Processor.
 *
 * Scans incoming PCM frames for RMS energy below -50 dBFS (0.00316 linear)
 * sustained for > 3.0 seconds, notifying [onSustainedSilence] so the player
 * can skip dead air cleanly. Audio passes through bit-exact.
 */
@UnstableApi
class SilenceTrimProcessor : BaseAudioProcessor() {

    companion object {
        // -50 dBFS = 10^(-50/20) ≈ 0.003162f
        private const val SILENCE_RMS_THRESHOLD = 0.003162f
        private const val SUSTAINED_SILENCE_MS = 3000L
    }

    @Volatile
    var enabled: Boolean = false

    /** Called on the audio thread when sustained silence (> 3.0s) is detected. */
    @Volatile
    var onSustainedSilence: (() -> Unit)? = null

    private var sampleRate = 44100
    private var channelCount = 2
    private var silentSamplesAccumulated = 0L
    private var triggeredForCurrentSilence = false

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
        silentSamplesAccumulated = 0L
        triggeredForCurrentSilence = false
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

        val dup = inputBuffer.duplicate().order(inputBuffer.order())
        out.put(inputBuffer)
        out.flip()

        val isFloat = inputAudioFormat.encoding == C.ENCODING_PCM_FLOAT
        val bytesPerSample = if (isFloat) 4 else 2
        val frameBytes = bytesPerSample * channelCount
        val frameCount = remaining / frameBytes
        if (frameCount == 0) return

        var sqSum = 0.0
        var totalSamples = 0
        for (f in 0 until frameCount) {
            for (ch in 0 until channelCount) {
                val s = if (isFloat) dup.getFloat().toDouble() else (dup.getShort() / 32768.0)
                sqSum += s * s
                totalSamples++
            }
        }

        val rms = if (totalSamples > 0) sqrt(sqSum / totalSamples).toFloat() else 0f
        if (rms < SILENCE_RMS_THRESHOLD) {
            silentSamplesAccumulated += frameCount
            val silentMs = (silentSamplesAccumulated * 1000L) / sampleRate
            if (silentMs >= SUSTAINED_SILENCE_MS && !triggeredForCurrentSilence) {
                triggeredForCurrentSilence = true
                onSustainedSilence?.invoke()
            }
        } else {
            silentSamplesAccumulated = 0L
            triggeredForCurrentSilence = false
        }
    }
}
