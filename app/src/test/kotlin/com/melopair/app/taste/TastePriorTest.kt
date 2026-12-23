package com.melopair.app.taste

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TastePriorTest {

    private fun vector(influence: Double = 1.0) = TasteProfileVector(
        influence = influence,
        artists = mapOf("arijit singh" to 0.5, "darshan raval" to 0.25),
        tracks = mapOf("vid1234567a" to 0.4)
    )

    @Test
    fun `known track and artist add points`() {
        // 25 for the track + min(0.5 * 80, 30) for the artist.
        val boost = TastePrior.boost(vector(), "vid1234567a", "Arijit Singh")
        assertEquals(55f, boost, 1e-3f)
    }

    @Test
    fun `artist mass is capped`() {
        val boost = TastePrior.boost(vector(), "unknown-id", "Arijit Singh")
        assertEquals(TastePrior.ARTIST_MAX, boost, 1e-3f)
    }

    @Test
    fun `influence scales the boost`() {
        val full = TastePrior.boost(vector(1.0), "vid1234567a", "Arijit Singh")
        val half = TastePrior.boost(vector(0.5), "vid1234567a", "Arijit Singh")
        assertEquals(full / 2f, half, 1e-3f)
    }

    @Test
    fun `null or zero influence is ignored`() {
        assertEquals(0f, TastePrior.boost(null, "vid1234567a", "Arijit Singh"), 1e-6f)
        assertEquals(0f, TastePrior.boost(vector(0.0), "vid1234567a", "Arijit Singh"), 1e-6f)
    }

    @Test
    fun `artists are ordered by weight and respect the influence floor`() {
        assertEquals(listOf("arijit singh", "darshan raval"), TastePrior.artists(vector()))
        assertTrue(TastePrior.artists(vector(0.01)).isEmpty())
        assertTrue(TastePrior.artists(null).isEmpty())
    }
}
