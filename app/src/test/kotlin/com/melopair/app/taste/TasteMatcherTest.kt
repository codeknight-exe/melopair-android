package com.melopair.app.taste

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TasteMatcherTest {

    private fun item(
        sourceId: String = "lastfm:kesariya",
        title: String,
        artist: String,
        durationMs: Long = 0L
    ) = RawTasteItem(
        source = TasteSourceId.LASTFM,
        sourceId = sourceId,
        title = title,
        artist = artist,
        durationMs = durationMs
    )

    @Test
    fun `source video id is an exact match`() {
        val match = TasteMatcher.match(
            item(sourceId = "fNnQN8dfJrA", title = "anything", artist = "anyone"),
            candidates = emptyList()
        )
        assertEquals("fNnQN8dfJrA", match?.trackId)
        assertEquals(TasteMatcher.VIDEO_ID_CONFIDENCE, match?.confidence ?: 0.0, 1e-9)
        assertEquals(TasteMatchStatus.AUTO, match?.status)
    }

    @Test
    fun `normalized title and primary artist match exactly`() {
        val match = TasteMatcher.match(
            item(title = "Kesariya (From \"Brahmastra\")", artist = "Arijit Singh"),
            candidates = listOf(
                MatchCandidate("vid12345678", "Kesariya", "Arijit Singh", 258_000)
            )
        )
        assertEquals("vid12345678", match?.trackId)
        assertEquals(TasteMatcher.EXACT_CONFIDENCE, match?.confidence ?: 0.0, 1e-9)
        assertEquals(TasteMatchStatus.AUTO, match?.status)
    }

    @Test
    fun `close miss with matching duration is auto matched`() {
        val match = TasteMatcher.match(
            item(title = "Kesariyaa", artist = "Arijit Singh", durationMs = 258_000),
            candidates = listOf(
                MatchCandidate("vid12345678", "Kesariya", "Arijit Singh", 259_000)
            )
        )
        assertEquals("vid12345678", match?.trackId)
        assertTrue("confidence should be high: ${match?.confidence}", (match?.confidence ?: 0.0) >= TasteMatcher.AUTO_THRESHOLD)
        assertEquals(TasteMatchStatus.AUTO, match?.status)
    }

    @Test
    fun `weak artist and duration goes to review instead of auto`() {
        val match = TasteMatcher.match(
            item(title = "Kesariyaa", artist = "Arijit Sing", durationMs = 100_000),
            candidates = listOf(
                MatchCandidate("vid12345678", "Kesariya", "Arijit Singh", 259_000)
            )
        )
        assertEquals(TasteMatchStatus.REVIEW, match?.status)
        assertTrue((match?.confidence ?: 1.0) < TasteMatcher.AUTO_THRESHOLD)
    }

    @Test
    fun `unrelated candidate is rejected`() {
        val match = TasteMatcher.match(
            item(title = "Shape of You", artist = "Ed Sheeran"),
            candidates = listOf(
                MatchCandidate("vid12345678", "Kesariya", "Arijit Singh", 258_000)
            )
        )
        assertNull(match)
    }

    @Test
    fun `normalizer strips release noise and keeps unicode`() {
        assertEquals("kesariya", TasteMatcher.normalizeTitle("Kesariya (Official Video) [Lyrics]"))
        assertEquals("kesariya", TasteMatcher.normalizeTitle("Kesariya feat. Somebody"))
        assertEquals("मेरी जान", TasteMatcher.normalizeTitle("मेरी जान (Official Audio)"))
    }

    @Test
    fun `primary artist keeps only the first credit`() {
        assertEquals("arijit singh", TasteMatcher.primaryArtist("Arijit Singh, Pritam & Amitabh"))
        assertEquals("darshan raval", TasteMatcher.primaryArtist("Darshan Raval feat. Prakriti Giri"))
    }

    @Test
    fun `trigram similarity is bounded and ordered`() {
        assertEquals(1.0, TasteMatcher.trigramSimilarity("kesariya", "kesariya"), 1e-9)
        val close = TasteMatcher.trigramSimilarity("kesariya", "kesaria")
        val far = TasteMatcher.trigramSimilarity("kesariya", "shape of you")
        assertTrue(close > far)
        assertTrue(close in 0.0..1.0)
        assertEquals(0.0, TasteMatcher.trigramSimilarity("", "kesariya"), 1e-9)
    }

    @Test
    fun `best candidate wins`() {
        val match = TasteMatcher.match(
            item(title = "Tu Hai", artist = "Darshan Raval", durationMs = 241_000),
            candidates = listOf(
                MatchCandidate("unrelated01", "Tum Hi Ho", "Arijit Singh", 261_000),
                MatchCandidate("correct0001", "Tu Hai", "Darshan Raval", 241_500)
            )
        )
        assertEquals("correct0001", match?.trackId)
    }
}
