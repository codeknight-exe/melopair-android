package com.melopair.app.engine

import kotlin.math.min

/**
 * Lock-free-friendly circular stereo float32 PCM ring buffer for a single deck.
 * Holds up to [capacitySeconds] of stereo audio (44.1 / 48 kHz) so Hot Cues,
 * Auto-Loops, Beat Jumps, and Slip Roll can seek/read with sub-millisecond latency.
 */
class PcmRingBuffer(
    val sampleRate: Int = 44100,
    val channels: Int = 2,
    capacitySeconds: Int = 30
) {
    private val capacitySamples: Int = sampleRate * channels * capacitySeconds
    private val buffer = FloatArray(capacitySamples)

    @Volatile
    private var writePos: Int = 0

    @Volatile
    private var totalWrittenSamples: Long = 0L

    /**
     * Appends interleaved stereo samples into the ring buffer.
     */
    fun write(samples: FloatArray, offset: Int = 0, length: Int = samples.size - offset) {
        if (length <= 0) return
        var srcIdx = offset
        var remaining = length
        while (remaining > 0) {
            val spaceToEnd = capacitySamples - writePos
            val chunk = min(remaining, spaceToEnd)
            System.arraycopy(samples, srcIdx, buffer, writePos, chunk)
            writePos = (writePos + chunk) % capacitySamples
            srcIdx += chunk
            remaining -= chunk
        }
        totalWrittenSamples += length
    }

    /**
     * Reads [length] interleaved samples ending [lookbackSamples] behind the write head.
     * Returns the number of samples actually copied (0 if not enough history).
     */
    fun readLookback(dest: FloatArray, lookbackSamples: Int, length: Int): Int {
        val available = min(totalWrittenSamples, capacitySamples.toLong()).toInt()
        if (lookbackSamples <= 0 || lookbackSamples > available || length <= 0) return 0
        val toCopy = min(length, lookbackSamples)
        var readPos = (writePos - lookbackSamples + capacitySamples) % capacitySamples
        var dstIdx = 0
        var remaining = toCopy
        while (remaining > 0) {
            val spaceToEnd = capacitySamples - readPos
            val chunk = min(remaining, spaceToEnd)
            System.arraycopy(buffer, readPos, dest, dstIdx, chunk)
            readPos = (readPos + chunk) % capacitySamples
            dstIdx += chunk
            remaining -= chunk
        }
        return toCopy
    }

    fun availableFrames(): Int {
        val availableSamples = min(totalWrittenSamples, capacitySamples.toLong()).toInt()
        return availableSamples / channels
    }

    fun clear() {
        buffer.fill(0f)
        writePos = 0
        totalWrittenSamples = 0L
    }
}
