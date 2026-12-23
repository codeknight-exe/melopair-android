package com.melopair.app.taste

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TasteProfileBuilderTest {

    private val now = 1_800_000_000_000L
    private val day = 86_400_000L

    @Test
    fun `artist distribution is normalized`() {
        val vector = TasteProfileBuilder.build(
            listOf(
                TasteSignal("a", "A", "Artist One", TasteWeights.LIKED),
                TasteSignal("b", "B", "Artist Two", TasteWeights.HISTORY)
            ),
            now
        )
        assertEquals(1.0, vector.artists.values.sum(), 1e-9)
        assertTrue((vector.artists["artist one"] ?: 0.0) > (vector.artists["artist two"] ?: 0.0))
    }

    @Test
    fun `liked songs outweigh history plays`() {
        val vector = TasteProfileBuilder.build(
            listOf(
                TasteSignal("liked", "L", "Same Artist", TasteWeights.LIKED),
                TasteSignal("history", "H", "Same Artist", TasteWeights.HISTORY)
            ),
            now
        )
        assertEquals(1.0, vector.artists["same artist"] ?: 0.0, 1e-9)
        assertTrue((vector.tracks["liked"] ?: 0.0) > (vector.tracks["history"] ?: 0.0))
    }

    @Test
    fun `old history fades against recent history`() {
        val vector = TasteProfileBuilder.build(
            listOf(
                TasteSignal("recent", "R", "A", TasteWeights.HISTORY, playedAtMs = now - day),
                TasteSignal("old", "O", "A", TasteWeights.HISTORY, playedAtMs = now - 120 * day)
            ),
            now
        )
        assertTrue((vector.tracks["recent"] ?: 0.0) > (vector.tracks["old"] ?: 0.0))
    }

    @Test
    fun `duplicate signals accumulate`() {
        val vector = TasteProfileBuilder.build(
            listOf(
                TasteSignal("a", "A", "Artist", 1.0),
                TasteSignal("a", "A", "Artist", 1.0)
            ),
            now
        )
        assertEquals(1.0, vector.tracks["a"] ?: 0.0, 1e-9)
        assertEquals(2, vector.itemCount)
    }

    @Test
    fun `blank ids and zero weights are ignored`() {
        val vector = TasteProfileBuilder.build(
            listOf(
                TasteSignal("", "A", "Artist", 1.0),
                TasteSignal("b", "B", "Artist", 0.0)
            ),
            now
        )
        assertTrue(vector.tracks.isEmpty())
        assertTrue(vector.artists.isEmpty())
    }

    @Test
    fun `decay lowers influence but keeps distribution`() {
        val vector = TasteProfileBuilder.build(
            listOf(TasteSignal("a", "A", "Artist", TasteWeights.LIKED)),
            now
        )
        val afterOneWeek = TasteProfileBuilder.decay(vector, 1.0)
        assertEquals(0.9, afterOneWeek.influence, 1e-9)
        assertEquals(vector.artists, afterOneWeek.artists)
        assertEquals(1.0, afterOneWeek.artists.values.sum(), 1e-9)
    }

    @Test
    fun `json round trip preserves the profile`() {
        val vector = TasteProfileBuilder.build(
            listOf(TasteSignal("a", "A", "Artist", 2.0, playedAtMs = now - day)),
            now
        )
        val restored = TasteProfileVector.fromJson(vector.toJson())
        assertNotNull(restored)
        assertEquals(vector.influence, restored?.influence ?: 0.0, 1e-9)
        assertEquals(vector.artists, restored?.artists)
        assertEquals(vector.tracks, restored?.tracks)
    }

    @Test
    fun `unknown or corrupt json is rejected`() {
        assertNull(TasteProfileVector.fromJson("not json"))
        assertNull(TasteProfileVector.fromJson("""{"version":999}"""))
    }
}
