package com.melopair.app.taste

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SpotifyParserTest {

    @Test
    fun `saved tracks come from the track wrapper`() {
        val json = """
            {"items":[
              {"added_at":"2026-01-01T00:00:00Z","track":{
                "id":"sp1","name":"Kesariya","duration_ms":268000,
                "artists":[{"name":"Arijit Singh"},{"name":"Pritam"}],
                "album":{"name":"Brahmastra"}}}
            ],"next":null}
        """.trimIndent()

        val items = SpotifyParser.parseSavedTracks(json)
        assertEquals(1, items.size)
        val item = items[0]
        assertEquals(TasteSourceId.SPOTIFY, item.source)
        assertEquals("sp1", item.sourceId)
        assertEquals("Kesariya", item.title)
        assertEquals("Arijit Singh, Pritam", item.artist)
        assertEquals("Brahmastra", item.album)
        assertEquals(268_000L, item.durationMs)
        assertEquals("liked", item.context)
        assertEquals(TasteWeights.LIKED, item.weight, 1e-9)
        assertNull(SpotifyParser.nextPageUrl(json))
    }

    @Test
    fun `top tracks are plain track objects`() {
        val json = """
            {"items":[
              {"id":"sp2","name":"Tu Hai","duration_ms":241000,"artists":[{"name":"Darshan Raval"}]}
            ]}
        """.trimIndent()

        val items = SpotifyParser.parseTopTracks(json)
        assertEquals(1, items.size)
        assertEquals("sp2", items[0].sourceId)
        assertEquals("Darshan Raval", items[0].artist)
        assertEquals("top", items[0].context)
    }

    @Test
    fun `recently played keeps the played timestamp`() {
        val json = """
            {"items":[
              {"played_at":"2026-12-20T18:12:03.123Z","track":{"id":"sp3","name":"Song","artists":[{"name":"A"}]}}
            ]}
        """.trimIndent()

        val items = SpotifyParser.parseRecentlyPlayed(json)
        assertEquals(1, items.size)
        assertEquals(1_797_790_323_123L, items[0].playedAtMs)
    }

    @Test
    fun `next page url is read for pagination`() {
        val json = """{"items":[],"next":"https://api.spotify.com/v1/me/tracks?offset=50&limit=50"}"""
        assertEquals("https://api.spotify.com/v1/me/tracks?offset=50&limit=50", SpotifyParser.nextPageUrl(json))
    }

    @Test
    fun `malformed payloads yield nothing`() {
        assertTrue(SpotifyParser.parseSavedTracks("not json").isEmpty())
        assertTrue(SpotifyParser.parseSavedTracks("""{"items":[{"track":{}}]}""").isEmpty())
    }
}
