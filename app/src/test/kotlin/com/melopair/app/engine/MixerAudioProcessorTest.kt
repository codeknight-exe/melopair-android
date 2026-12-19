package com.melopair.app.engine

import org.junit.Assert.assertEquals
import org.junit.Test

class MixerAudioProcessorTest {

    @Test
    fun `equal power crossfader maintains constant power at center`() {
        val deckA = MixerAudioProcessor("deckA")
        val deckB = MixerAudioProcessor("deckB")

        deckA.crossfaderPosition = 0.5f
        deckB.crossfaderPosition = 0.5f
        deckA.crossfaderCurve = MixerAudioProcessor.CrossfaderCurve.SMOOTH
        deckB.crossfaderCurve = MixerAudioProcessor.CrossfaderCurve.SMOOTH

        val gainA = deckA.computeCrossfaderGain()
        val gainB = deckB.computeCrossfaderGain()
        val totalPower = gainA * gainA + gainB * gainB

        assertEquals(1.0f, totalPower, 0.001f)
    }

    @Test
    fun `equal power crossfader isolates deck A and deck B at extremes`() {
        val deckA = MixerAudioProcessor("deckA")
        val deckB = MixerAudioProcessor("deckB")

        deckA.crossfaderPosition = 0f
        deckB.crossfaderPosition = 0f
        assertEquals(1.0f, deckA.computeCrossfaderGain(), 0.001f)
        assertEquals(0.0f, deckB.computeCrossfaderGain(), 0.001f)

        deckA.crossfaderPosition = 1f
        deckB.crossfaderPosition = 1f
        assertEquals(0.0f, deckA.computeCrossfaderGain(), 0.001f)
        assertEquals(1.0f, deckB.computeCrossfaderGain(), 0.001f)
    }
}
