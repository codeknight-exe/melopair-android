package com.melopair.app.recommendation

import com.melopair.app.taste.TasteProfileVector
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TasteRankerTest {

    private val now = 1_800_000_000_000L
    private val day = 86_400_000L

    @Test
    fun `jitter is stable and bounded`() {
        val a = TasteRanker.jitter("fNnQN8dfJrA")
        val b = TasteRanker.jitter("fNnQN8dfJrA")
        assertEquals(a, b, 0f)
        assertTrue(a in 0f..1f)
        assertTrue(TasteRanker.jitter("jNQXAC9IVRw") != a)
    }

    @Test
    fun `rotation salt varies the order deterministically`() {
        val first = TasteRanker.jitter("track1", salt = 0)
        val same = TasteRanker.jitter("track1", salt = 0)
        val rotated = TasteRanker.jitter("track1", salt = 1)
        assertEquals(first, same, 0f)
        assertTrue("a replay must not repeat the exact order", first != rotated)

        val score0 = TasteRanker.score(TasteRanker.Signals(), "seed", "Artist", "track1", null, now, salt = 0)
        val score1 = TasteRanker.score(TasteRanker.Signals(), "seed", "Artist", "track1", null, now, salt = 1)
        assertTrue(score0 != score1)
    }

    @Test
    fun `same input always ranks the same`() {
        val signals = TasteRanker.Signals(playCount = 3, lastPlayedAtMs = now - 10 * day)
        val first = TasteRanker.score(signals, "seed", "Artist", "track1", null, now)
        val second = TasteRanker.score(signals, "seed", "Artist", "track1", null, now)
        assertEquals(first, second, 0f)
    }

    @Test
    fun `recently played tracks are penalized more than old ones`() {
        val recent = TasteRanker.score(
            TasteRanker.Signals(playCount = 1, lastPlayedAtMs = now - 3_600_000L),
            "seed", "Artist", "track1", null, now
        )
        val old = TasteRanker.score(
            TasteRanker.Signals(playCount = 1, lastPlayedAtMs = now - 30 * day),
            "seed", "Artist", "track1", null, now
        )
        assertTrue(recent < old)
    }

    @Test
    fun `skips fade with time`() {
        val recentSkip = TasteRanker.score(
            TasteRanker.Signals(playCount = 2, lastPlayedAtMs = now - 30 * day, earlySkipCount = 2, lastSkipAtMs = now - day),
            "seed", "Artist", "track1", null, now
        )
        val oldSkip = TasteRanker.score(
            TasteRanker.Signals(playCount = 2, lastPlayedAtMs = now - 30 * day, earlySkipCount = 2, lastSkipAtMs = now - 180 * day),
            "seed", "Artist", "track1", null, now
        )
        assertTrue("recent skips must hurt more", recentSkip < oldSkip)
    }

    @Test
    fun `unplayed tracks get the novelty boost`() {
        val fresh = TasteRanker.score(TasteRanker.Signals(), "seed", "Artist", "fresh", null, now)
        val played = TasteRanker.score(
            TasteRanker.Signals(playCount = 1, lastPlayedAtMs = now - 30 * day),
            "seed", "Artist", "played", null, now
        )
        // Different tracks have different jitter, so compare against the same track id.
        val freshSameId = TasteRanker.score(TasteRanker.Signals(), "seed", "Artist", "played", null, now)
        assertTrue(freshSameId > played)
        assertTrue(fresh > 0f)
    }

    @Test
    fun `liked artists are boosted`() {
        val neutral = TasteRanker.score(TasteRanker.Signals(), "seed", "Artist", "track1", null, now)
        val liked = TasteRanker.score(
            TasteRanker.Signals(artistLikedCount = 2),
            "seed", "Artist", "track1", null, now
        )
        assertEquals(RecommendationWeights.ARTIST_POSITIVE_BOOST, liked - neutral, 1e-3f)
    }

    @Test
    fun `imported prior adds to the score`() {
        val neutral = TasteRanker.score(TasteRanker.Signals(), "seed", "Artist", "track1", null, now)
        val prior = TasteProfileVector(
            influence = 1.0,
            artists = mapOf("artist" to 0.5),
            tracks = mapOf("track1" to 0.5)
        )
        val boosted = TasteRanker.score(TasteRanker.Signals(), "seed", "Artist", "track1", prior, now)
        assertTrue(boosted > neutral)
    }

    @Test
    fun `seed artist is slightly penalized`() {
        val other = TasteRanker.score(TasteRanker.Signals(), "seedartist", "Other", "track1", null, now)
        val seed = TasteRanker.score(TasteRanker.Signals(), "seedartist", "SeedArtist", "track1", null, now)
        assertEquals(RecommendationWeights.SEED_ARTIST_PENALTY, seed - other, 1e-3f)
    }
}
