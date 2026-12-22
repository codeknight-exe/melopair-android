package com.melopair.app.engine

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * Passive, zero-blocking Media3 AudioProcessor tap for live room audio streaming.
 *
 * - Attached to both deckA and deckB at the end of DefaultAudioSink's processor chain.
 * - When [isStreamingEnabled] is false, passes input buffers straight through with zero
 *   tap copies or allocations.
 * - When [isStreamingEnabled] is true, resamples 16-bit mono/stereo PCM to 48,000 Hz stereo
 *   Int16 and writes into a pre-allocated ~250 ms lock-free SPSC ring buffer.
 */
@UnstableApi
class LiveRoomAudioTap(val deckName: String) : BaseAudioProcessor() {

    companion object {
        const val TARGET_SAMPLE_RATE = 48_000
        const val TARGET_CHANNELS = 2
        private const val RING_FRAMES = 48_000 // 1.0 s at 48 kHz
        private const val RING_SHORTS = RING_FRAMES * TARGET_CHANNELS

        @Volatile
        var isStreamingEnabled: Boolean = false
    }

    private val ring = ShortArray(RING_SHORTS)
    private val writeFramePos = AtomicLong(0L)
    private val readFramePos = AtomicLong(0L)
    val droppedFrames = AtomicInteger(0)

    // Resampler state (owned exclusively by ExoPlayer's audio thread)
    private var inSampleRate = TARGET_SAMPLE_RATE
    private var inChannels = TARGET_CHANNELS
    private var phasePos = 0.0
    private var prevL: Short = 0
    private var prevR: Short = 0
    private var curL: Short = 0
    private var curR: Short = 0
    private var hasPrevSample = false

    override fun onConfigure(inputAudioFormat: AudioFormat): AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT ||
            (inputAudioFormat.channelCount != 1 && inputAudioFormat.channelCount != 2)
        ) {
            return AudioFormat.NOT_SET
        }
        inSampleRate = inputAudioFormat.sampleRate.coerceAtLeast(8_000)
        inChannels = inputAudioFormat.channelCount
        phasePos = 0.0
        hasPrevSample = false
        return inputAudioFormat
    }

    @android.annotation.SuppressLint("MissingSuperCall")
    override fun isActive(): Boolean = inputAudioFormat != AudioFormat.NOT_SET

    override fun queueInput(inputBuffer: ByteBuffer) {
        val remaining = inputBuffer.remaining()
        if (remaining == 0) return

        val output = replaceOutputBuffer(remaining).order(ByteOrder.nativeOrder())
        if (!isStreamingEnabled) {
            output.put(inputBuffer)
            output.flip()
            return
        }

        val tapView = inputBuffer.duplicate().order(ByteOrder.nativeOrder())
        output.put(inputBuffer)
        output.flip()

        tapPcm(tapView)
    }

    private fun tapPcm(buf: ByteBuffer) {
        val bytesPerFrame = inChannels * 2
        val inFrames = buf.remaining() / bytesPerFrame
        if (inFrames <= 0) return

        if (inSampleRate == TARGET_SAMPLE_RATE && inChannels == TARGET_CHANNELS) {
            for (i in 0 until inFrames) {
                val l = buf.short
                val r = buf.short
                pushFrame(l, r)
            }
            return
        }

        val step = inSampleRate.toDouble() / TARGET_SAMPLE_RATE.toDouble()
        var frameIdx = 0

        fun readNextInputFrame(): Boolean {
            if (frameIdx >= inFrames) return false
            curL = buf.short
            curR = if (inChannels == 2) buf.short else curL
            frameIdx++
            return true
        }

        if (!hasPrevSample) {
            if (!readNextInputFrame()) return
            prevL = curL
            prevR = curR
            hasPrevSample = true
        }

        while (true) {
            while (phasePos >= 1.0) {
                prevL = curL
                prevR = curR
                if (!readNextInputFrame()) {
                    return
                }
                phasePos -= 1.0
            }
            val frac = phasePos
            val outL = (prevL + (curL - prevL) * frac).toInt().coerceIn(-32768, 32767).toShort()
            val outR = (prevR + (curR - prevR) * frac).toInt().coerceIn(-32768, 32767).toShort()
            pushFrame(outL, outR)
            phasePos += step
        }
    }

    private fun pushFrame(l: Short, r: Short) {
        val w = writeFramePos.get()
        val rPos = readFramePos.get()
        if (w - rPos >= RING_FRAMES) {
            // Ring full: silently advance read pointer to drop oldest frame (never block audio thread).
            readFramePos.compareAndSet(rPos, w - RING_FRAMES + 1)
            droppedFrames.incrementAndGet()
        }
        val idx = ((w % RING_FRAMES).toInt()) * TARGET_CHANNELS
        ring[idx] = l
        ring[idx + 1] = r
        writeFramePos.lazySet(w + 1)
    }

    fun availableFrames(): Int =
        (writeFramePos.get() - readFramePos.get()).toInt().coerceIn(0, RING_FRAMES)

    /**
     * Consumer-thread read: copies up to [maxFrames] stereo frames into [dest].
     * Returns the number of stereo frames actually read.
     */
    fun readStereoFrames(dest: ShortArray, maxFrames: Int): Int {
        val r = readFramePos.get()
        val w = writeFramePos.get()
        val avail = (w - r).toInt().coerceAtMost(maxFrames).coerceAtMost(RING_FRAMES)
        if (avail <= 0) return 0
        val start = if (w - r > RING_FRAMES) w - RING_FRAMES else r
        for (i in 0 until avail) {
            val idx = (((start + i) % RING_FRAMES).toInt()) * TARGET_CHANNELS
            dest[i * 2] = ring[idx]
            dest[i * 2 + 1] = ring[idx + 1]
        }
        readFramePos.lazySet(start + avail)
        return avail
    }

    fun clearBuffer() {
        readFramePos.set(writeFramePos.get())
        phasePos = 0.0
        hasPrevSample = false
    }

    override fun onFlush() {
        phasePos = 0.0
        hasPrevSample = false
    }

    override fun onReset() {
        clearBuffer()
    }
}
