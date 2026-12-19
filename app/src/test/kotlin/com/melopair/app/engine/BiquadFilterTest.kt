package com.melopair.app.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class BiquadFilterTest {

    @Test
    fun `low pass filter attenuates high frequencies`() {
        val filter = BiquadFilter()
        val sampleRate = 44100
        filter.configure(BiquadFilter.Type.LOW_PASS, sampleRate, freqHz = 500f, q = 0.707f)

        // Feed alternating +1 / -1 (Nyquist = 22.05 kHz) and verify strong attenuation
        var maxOut = 0f
        for (i in 0 until 200) {
            val x = if (i % 2 == 0) 1f else -1f
            val y = abs(filter.processLeft(x))
            if (i > 50 && y > maxOut) maxOut = y
        }
        assertTrue("Expected Nyquist to be attenuated below 0.05, was $maxOut", maxOut < 0.05f)
    }

    @Test
    fun `ring buffer writes and reads lookback accurately`() {
        val ring = PcmRingBuffer(sampleRate = 100, channels = 2, capacitySeconds = 1)
        val input = FloatArray(20) { it.toFloat() }
        ring.write(input)

        val out = FloatArray(10)
        val copied = ring.readLookback(out, lookbackSamples = 10, length = 10)
        assertEquals(10, copied)
        assertEquals(10f, out[0], 0.001f)
        assertEquals(19f, out[9], 0.001f)
    }
}
