package com.melopair.app.recommendation

import com.melopair.app.model.Track
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchRankerTest {

    private fun track(id: String, title: String, artist: String) = Track(
        id = id,
        videoId = id,
        title = title,
        artist = artist
    )

    @Test
    fun `hoor ranks SAMA Starboy X in top 3 when Starboy X has positive affinity`() {
        val candidates = (0 until 20).map { i ->
            when (i) {
                0 -> track("atif_hoor", "Hoor (From 'Hindi Medium')", "Atif Aslam")
                1 -> track("samar_hoor", "Hoor", "Samar Jafri")
                2 -> track("coke_hoor", "Hoor", "Coke Studio")
                else -> track("other_$i", "Hoor Remix $i", "Other Artist $i")
            }
        } + listOf(
            track("starboy_hoor", "HOOR", "SAMA, Starboy X")
        )

        val rankedForStarboyFan = SearchRanker.rank(
            query = "hoor",
            candidates = candidates,
            affinityArtists = setOf("starboy x")
        )

        val top3Ids = rankedForStarboyFan.take(3).map { it.effectiveId }
        assertTrue("Expected starboy_hoor in top 3, got $top3Ids", "starboy_hoor" in top3Ids)
        assertEquals("starboy_hoor", rankedForStarboyFan.first().effectiveId)
    }

    @Test
    fun `unfamiliar single word query preserves global top hits at 1 to 3`() {
        val candidates = listOf(
            track("global_1", "Hoor (From 'Hindi Medium')", "Atif Aslam"),
            track("global_2", "Hoor", "Samar Jafri"),
            track("global_3", "Hoor", "Coke Studio"),
            track("indie_20", "HOOR", "SAMA, Starboy X")
        )

        val rankedGlobal = SearchRanker.rank(
            query = "hoor",
            candidates = candidates,
            affinityArtists = emptySet()
        )

        assertEquals(listOf("global_1", "global_2", "global_3"), rankedGlobal.take(3).map { it.effectiveId })
    }

    @Test
    fun `splitArtistTokens preserves multi-word names like Starboy X`() {
        val tokens = SearchRanker.splitArtistTokens("SAMA, Starboy X & Kabir feat. XYZ")
        assertEquals(listOf("sama", "starboy x", "kabir", "xyz"), tokens)
    }
}
