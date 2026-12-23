package com.melopair.app.taste

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class TakeoutParserTest {

    private val history: String = resource("/takeout/watch-history.json")
    private val playlistCsv: String = resource("/takeout/playlists/Melo Mix.csv")

    @Test
    fun `imports only music history entries that have a video id`() = runBlocking {
        val items = mutableListOf<RawTasteItem>()
        TakeoutParser.parseTakeout(
            archive("Takeout/YouTube and YouTube Music/history/watch-history.json" to history)
        ) { items += it }

        assertEquals(2, items.size)
        val first = items[0]
        assertEquals(TasteSourceId.YTM_TAKEOUT, first.source)
        assertEquals("fNnQN8dfJrA", first.sourceId)
        assertEquals("Kesa", first.title)
        assertEquals("HK Dybala", first.artist)
        assertEquals("history", first.context)
        assertNotNull(first.playedAtMs)
        assertEquals("jNQXAC9IVRw", items[1].sourceId)
    }

    @Test
    fun `playlist csv is mapped by header and skips rows without ids`() = runBlocking {
        val items = mutableListOf<RawTasteItem>()
        TakeoutParser.parseTakeout(
            archive("Takeout/YouTube and YouTube Music/playlists/Melo Mix.csv" to playlistCsv)
        ) { items += it }

        assertEquals(2, items.size)
        assertEquals("fNnQN8dfJrA", items[0].sourceId)
        assertEquals("Kesa", items[0].title)
        assertEquals("HK Dybala", items[0].artist)
        assertEquals("Kesa", items[0].album)
        assertEquals(215_000L, items[0].durationMs)
        assertEquals("playlist:Melo Mix", items[0].context)
        assertEquals(TasteWeights.PLAYLIST, items[0].weight, 1e-9)
        assertEquals("Tu Hai", items[1].title)
    }

    @Test
    fun `history and playlists emit in batches`() = runBlocking {
        val archive = archive(
            "Takeout/YouTube and YouTube Music/history/watch-history.json" to history,
            "Takeout/YouTube and YouTube Music/playlists/Melo Mix.csv" to playlistCsv
        )
        var batches = 0
        var total = 0
        TakeoutParser.parseTakeout(archive, batchSize = 1) {
            batches++
            total += it.size
        }
        assertEquals(4, total)
        assertEquals(4, batches)
    }

    @Test
    fun `video id extraction handles long and short urls`() {
        assertEquals("dQw4w9WgXcQ", TakeoutParser.videoIdFrom("https://www.youtube.com/watch?v=dQw4w9WgXcQ&t=10"))
        assertEquals("dQw4w9WgXcQ", TakeoutParser.videoIdFrom("https://youtu.be/dQw4w9WgXcQ"))
        assertEquals("", TakeoutParser.videoIdFrom("https://music.youtube.com/watch"))
    }

    @Test
    fun `csv splitter keeps quoted commas`() {
        val cells = TakeoutParser.parseCsvLine("a,\"b, c\",\"d \"\"quoted\"\"\"")
        assertEquals(listOf("a", "b, c", "d \"quoted\""), cells)
    }

    private fun resource(path: String): String =
        javaClass.getResourceAsStream(path)?.bufferedReader()?.use { it.readText() }
            ?: error("missing fixture $path")

    private fun archive(vararg entries: Pair<String, String>): java.io.InputStream {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            for ((name, content) in entries) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(content.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
        }
        return out.toByteArray().inputStream()
    }
}
