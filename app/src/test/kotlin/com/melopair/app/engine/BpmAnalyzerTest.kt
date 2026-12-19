package com.melopair.app.engine

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertTrue
import org.junit.Test

class BpmAnalyzerTest {

    @Test
    fun `detects 120 BPM from synthetic 2 Hz click track`() = runTest {
        val sampleRate = 44100
        val ring = PcmRingBuffer(sampleRate = sampleRate, channels = 2, capacitySeconds = 10)
        val totalFrames = sampleRate * 8
        val samples = FloatArray(totalFrames * 2)

        // 120 BPM = 2 beats/sec = every 22050 frames
        val beatIntervalFrames = sampleRate / 2
        for (f in 0 until totalFrames) {
            val posInBeat = f % beatIntervalFrames
            val amp = if (posInBeat < 400) 0.8f else 0f
            samples[f * 2] = amp
            samples[f * 2 + 1] = amp
        }
        ring.write(samples)

        val result = BpmAnalyzer.analyze(ring, maxSeconds = 8)
        assertTrue("Expected BPM near 120, was ${result.bpm}", result.bpm in 115f..125f)
    }
}
