package com.melopair.app.engine

import kotlin.math.min

/**
 * Single-producer/single-consumer PCM buffer used to mirror playback to a second
 * output (the earpiece). The audio thread writes, a dedicated thread drains.
 * Overwrites the oldest audio instead of blocking, so the audio thread never waits.
 */
class DualOutputBuffer(
    val sampleRate: Int = 44100,
    val channels: Int = 2,
    capacitySeconds: Int = 1
) {
    private val capacity = sampleRate * channels * capacitySeconds
    private val data = FloatArray(capacity)

    @Volatile
    private var writePos: Long = 0L

    @Volatile
    private var readPos: Long = 0L

    /** Called from the audio thread. Never blocks. */
    fun write(samples: FloatArray, length: Int) {
        if (length <= 0) return
        val writable = min(length, capacity)
        for (i in 0 until writable) {
            data[((writePos + i) % capacity).toInt()] = samples[i]
        }
        writePos += writable
        val overflow = writePos - readPos - capacity
        if (overflow > 0) readPos += overflow
    }

    /** Fills [dest] with the oldest pending samples; returns how many were copied. */
    fun read(dest: FloatArray, maxSamples: Int): Int {
        val available = (writePos - readPos).coerceIn(0L, capacity.toLong()).toInt()
        val count = min(available, min(maxSamples, dest.size))
        for (i in 0 until count) {
            dest[i] = data[((readPos + i) % capacity).toInt()]
        }
        readPos += count
        return count
    }

    fun reset() {
        writePos = 0L
        readPos = 0L
        data.fill(0f)
    }
}
