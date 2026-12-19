package com.melopair.app.engine

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * "Breath & Cadence" Lyric Flow Visualizer DSP Tap.
 *
 * Read-only passthrough processor: isolates 350 Hz - 2800 Hz vocal energy on a
 * mono copy and aggregates 30 ms RMS buckets into a lock-free 64-slot ring buffer.
 */
@UnstableApi
class VocalEnvelopeProcessor : BaseAudioProcessor() {

    private var sampleRate = 44100
    private var channelCount = 2

    private val ringSize = 64
    private val rmsRing = FloatArray(ringSize)
    private val breathFlags = BooleanArray(ringSize)
    @Volatile
    private var writeIdx = 0

    private var bucketSqSum = 0.0
    private var bucketSamples = 0
    private var samplesPerBucket = 1323 // ~30 ms @ 44.1kHz

    // 2nd-order band-pass state
    private var b0 = 0.1f; private var b1 = 0f; private var b2 = -0.1f
    private var a1 = 0f; private var a2 = 0f
    private var x1 = 0f; private var x2 = 0f; private var y1 = 0f; private var y2 = 0f

    override fun onConfigure(inputAudioFormat: AudioFormat): AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT) return AudioFormat.NOT_SET
        sampleRate = inputAudioFormat.sampleRate.coerceAtLeast(8000)
        channelCount = inputAudioFormat.channelCount.coerceIn(1, 2)
        samplesPerBucket = (sampleRate * 30) / 1000
        configureBandPass(sampleRate, 1100.0, 0.7)
        return inputAudioFormat
    }

    private fun configureBandPass(sr: Int, fc: Double, q: Double) {
        val w = 2.0 * PI * fc / sr
        val sn = sin(w); val cs = cos(w)
        val alpha = sn / (2.0 * q)
        val a0 = 1.0 + alpha
        b0 = (alpha / a0).toFloat()
        b1 = 0f
        b2 = (-alpha / a0).toFloat()
        a1 = (-2.0 * cs / a0).toFloat()
        a2 = ((1.0 - alpha) / a0).toFloat()
    }

    override fun onFlush() {
        rmsRing.fill(0f)
        breathFlags.fill(false)
        bucketSqSum = 0.0
        bucketSamples = 0
        x1 = 0f; x2 = 0f; y1 = 0f; y2 = 0f
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        if (!inputBuffer.hasRemaining()) return
        val remaining = inputBuffer.remaining()
        val out = replaceOutputBuffer(remaining)
        val dup = inputBuffer.duplicate().order(inputBuffer.order())
        out.put(inputBuffer)
        out.flip()

        while (dup.remaining() >= 2 * channelCount) {
            val l = dup.getShort() / 32768f
            val r = if (channelCount == 2) dup.getShort() / 32768f else l
            val mono = 0.5f * (l + r)
            val y = b0 * mono + b1 * x1 + b2 * x2 - a1 * y1 - a2 * y2
            x2 = x1; x1 = mono; y2 = y1; y1 = y

            bucketSqSum += (y * y).toDouble()
            bucketSamples++
            if (bucketSamples >= samplesPerBucket) {
                val rms = sqrt(bucketSqSum / bucketSamples).toFloat()
                val idx = writeIdx % ringSize
                rmsRing[idx] = rms
                val prev = rmsRing[(idx - 1 + ringSize) % ringSize]
                breathFlags[idx] = rms < 0.02f && prev > 0.05f
                writeIdx = (writeIdx + 1) % ringSize
                bucketSqSum = 0.0
                bucketSamples = 0
            }
        }
    }

    fun copyEnvelopeSnapshot(outRms: FloatArray, outBreaths: BooleanArray) {
        val len = minOf(ringSize, outRms.size, outBreaths.size)
        val start = writeIdx
        for (i in 0 until len) {
            val src = (start + i) % ringSize
            outRms[i] = rmsRing[src]
            outBreaths[i] = breathFlags[src]
        }
    }
}
