package com.melopair.app

import com.melopair.app.model.PlayOrigin
import com.melopair.app.model.PlayerUiState
import com.melopair.app.model.Track
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayOriginAndEqualizerTest {

    @Test
    fun testPlayOriginEnumCoversAllContexts() {
        val origins = PlayOrigin.values().map { it.name }.toSet()
        assertTrue(origins.contains("DISCOVERY"))
        assertTrue(origins.contains("PLAYLIST"))
        assertTrue(origins.contains("QUEUE"))
        assertTrue(origins.contains("CONTROL"))
    }

    @Test
    fun testPlayerUiStateEqualizerDefaults() {
        val state = PlayerUiState()
        assertTrue("Equalizer should be enabled by default", state.eqEnabled)
        assertEquals("Flat", state.currentPreset)
        assertEquals(5, state.eqBandsDb.size)
        assertEquals(0f, state.eqBandsDb[0], 0.001f)
        assertFalse("Radio mix shouldn't be building on init", state.isBuildingRadioMix)
    }

    @Test
    fun testPlayerUiStateEqualizerUpdates() {
        val customBands = listOf(4.5f, 2.0f, -1.0f, 3.0f, 5.0f)
        val state = PlayerUiState(
            eqEnabled = true,
            currentPreset = "Custom",
            eqBandsDb = customBands,
            isBuildingRadioMix = true
        )

        assertEquals("Custom", state.currentPreset)
        assertEquals(4.5f, state.eqBandsDb[0], 0.001f)
        assertEquals(-1.0f, state.eqBandsDb[2], 0.001f)
        assertTrue(state.isBuildingRadioMix)
    }

    @Test
    fun testBandGainClampingLogic() {
        fun clampDb(gain: Float): Float = gain.coerceIn(-12f, 12f)
        assertEquals(12f, clampDb(18f), 0.001f)
        assertEquals(-12f, clampDb(-20f), 0.001f)
        assertEquals(3.5f, clampDb(3.5f), 0.001f)
    }
}
