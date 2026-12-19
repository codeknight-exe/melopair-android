package com.melopair.app.engine

import org.junit.Assert.assertEquals
import org.junit.Test

class BeatFxEngineTest {

    @Test
    fun `computeDelayFrames matches 120 BPM half-beat`() {
        val fx = BeatFxEngine(sampleRate = 44100)
        fx.bpm = 120f
        fx.beatDivision = 0.5f // 1/2 beat at 120 BPM = 0.25s = 11025 frames
        assertEquals(11025, fx.computeDelayFrames())
    }

    @Test
    fun `passthrough when activeFx is NONE`() {
        val fx = BeatFxEngine(sampleRate = 44100)
        fx.activeFx = BeatFxEngine.FxType.NONE
        val out = FloatArray(2)
        fx.processStereo(0.75f, -0.25f, out)
        assertEquals(0.75f, out[0], 0.0001f)
        assertEquals(-0.25f, out[1], 0.0001f)
    }
}
