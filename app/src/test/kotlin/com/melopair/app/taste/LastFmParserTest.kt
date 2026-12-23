package com.melopair.app.taste

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LastFmParserTest {

    @Test
    fun `parses top tracks`() {
        val json = """
            {"toptracks":{"track":[
              {"name":"Kesariya","playcount":"120","artist":{"name":"Arijit Singh"},"duration":"268"}
            ],"@attr":{"page":"1","totalPages":"3"}}}
        """.trimIndent()

        val page = LastFmParser.parseTopTracks(json)

        assertEquals(1, page.items.size)
        assertEquals(1, page.page)
        assertEquals(3, page.totalPages)
        val item = page.items[0]
        assertEquals("arijit singh|kesariya", item.sourceId)
        assertEquals("Kesariya", item.title)
        assertEquals("Arijit Singh", item.artist)
        assertEquals(268_000L, item.durationMs)
        assertEquals("top", item.context)
        assertEquals(TasteWeights.PLAYLIST, item.weight, 1e-9)
    }

    @Test
    fun `parses recent tracks with timestamps`() {
        val json = """
            {"recenttracks":{"track":[
              {"artist":{"#text":"Darshan Raval"},"name":"Tu Hai","date":{"uts":"1700000000"}},
              {"artist":{"#text":"Darshan Raval"},"name":"Now Playing Song"}
            ],"@attr":{"page":"2","totalPages":"5"}}}
        """.trimIndent()

        val page = LastFmParser.parseRecentTracks(json)

        assertEquals(2, page.items.size)
        assertEquals(2, page.page)
        assertEquals(1_700_000_000_000L, page.items[0].playedAtMs)
        assertNull(page.items[1].playedAtMs)
        assertEquals("recent", page.items[0].context)
        assertEquals(TasteWeights.HISTORY, page.items[0].weight, 1e-9)
    }

    @Test
    fun `malformed json yields an empty page`() {
        val page = LastFmParser.parseTopTracks("not json")
        assertTrue(page.items.isEmpty())
        assertEquals(1, page.totalPages)
    }
}
