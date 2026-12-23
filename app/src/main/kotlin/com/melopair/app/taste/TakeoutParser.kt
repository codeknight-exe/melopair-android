package com.melopair.app.taste

import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import java.io.BufferedReader
import java.io.InputStream
import java.io.InputStreamReader
import java.io.Reader
import java.time.Instant
import java.util.Locale
import java.util.zip.ZipInputStream

/**
 * Streams a Google Takeout export and emits normalized [RawTasteItem]s.
 *
 * - `watch-history.json`: only YouTube Music entries, with the videoId taken from the
 *   title URL and the play timestamp preserved.
 * - playlist CSVs: header-mapped columns, so minor Takeout column changes don't break it.
 *
 * Everything is streamed from the zip entry, so a 100 MB history file never has to be
 * loaded into memory as one string.
 */
object TakeoutParser {

    private val VIDEO_ID = Regex("[?&]v=([A-Za-z0-9_-]{11})")
    private val SHORT_LINK = Regex("youtu\\.be/([A-Za-z0-9_-]{11})")
    private const val MAX_TITLE_LENGTH = 300

    suspend fun parseTakeout(
        input: InputStream,
        batchSize: Int = 200,
        emit: suspend (List<RawTasteItem>) -> Unit
    ) {
        val batch = ArrayList<RawTasteItem>(batchSize)
        suspend fun flush() {
            if (batch.isNotEmpty()) {
                emit(ArrayList(batch))
                batch.clear()
            }
        }

        ZipInputStream(input.buffered()).use { zip ->
            var entry = zip.nextEntry
            while (entry != null) {
                val name = entry.name.lowercase(Locale.ROOT)
                val reader = InputStreamReader(zip, Charsets.UTF_8)
                when {
                    name.endsWith("watch-history.json") -> forEachMusicHistoryItem(reader) { item ->
                        batch.add(item)
                        if (batch.size >= batchSize) flush()
                    }
                    name.endsWith(".csv") && name.contains("playlist") -> forEachPlaylistItem(reader, entry.name) { item ->
                        batch.add(item)
                        if (batch.size >= batchSize) flush()
                    }
                }
                zip.closeEntry()
                entry = zip.nextEntry
            }
        }
        flush()
    }

    /** Reads a Takeout watch-history array and emits only YouTube Music plays. */
    suspend fun forEachMusicHistoryItem(
        reader: Reader,
        onItem: suspend (RawTasteItem) -> Unit
    ) {
        val json = JsonReader(reader)
        if (json.peek() != JsonToken.BEGIN_ARRAY) return
        json.beginArray()
        while (json.hasNext()) {
            var header = ""
            var title = ""
            var titleUrl = ""
            var artist = ""
            var playedAtMs: Long? = null
            var isMusicProduct = false

            json.beginObject()
            while (json.hasNext()) {
                when (json.nextName()) {
                    "header" -> header = json.stringOrEmpty()
                    "title" -> title = json.stringOrEmpty()
                    "titleUrl" -> titleUrl = json.stringOrEmpty()
                    "subtitles" -> {
                        json.beginArray()
                        var first = true
                        while (json.hasNext()) {
                            json.beginObject()
                            while (json.hasNext()) {
                                when (json.nextName()) {
                                    "name" -> if (first) artist = json.stringOrEmpty() else json.skipValue()
                                    else -> json.skipValue()
                                }
                            }
                            json.endObject()
                            first = false
                        }
                        json.endArray()
                    }
                    "time" -> playedAtMs = parseTimestamp(json.stringOrEmpty())
                    "products" -> {
                        json.beginArray()
                        while (json.hasNext()) {
                            if (json.stringOrEmpty().contains("Music", ignoreCase = true)) isMusicProduct = true
                        }
                        json.endArray()
                    }
                    else -> json.skipValue()
                }
            }
            json.endObject()

            val isMusic = header.equals("YouTube Music", ignoreCase = true) ||
                titleUrl.contains("music.youtube.com", ignoreCase = true) ||
                isMusicProduct
            val videoId = videoIdFrom(titleUrl)
            val cleanTitle = cleanTitle(title)
            if (isMusic && videoId.isNotBlank() && cleanTitle.isNotBlank()) {
                onItem(
                    RawTasteItem(
                        source = TasteSourceId.YTM_TAKEOUT,
                        sourceId = videoId,
                        title = cleanTitle,
                        artist = artist.trim(),
                        context = "history",
                        playedAtMs = playedAtMs,
                        weight = TasteWeights.HISTORY
                    )
                )
            }
        }
        json.endArray()
    }

    /** Reads one Takeout playlist CSV, mapping columns by header name. */
    suspend fun forEachPlaylistItem(
        reader: Reader,
        entryName: String,
        onItem: suspend (RawTasteItem) -> Unit
    ) {
        val buffered = if (reader is BufferedReader) reader else BufferedReader(reader)
        val headerLine = buffered.readLine() ?: return
        val header = parseCsvLine(headerLine).map { it.trim().lowercase(Locale.ROOT) }
        fun columnOf(vararg needles: String): Int =
            header.indexOfFirst { cell -> needles.any { cell.contains(it) } }

        val idIdx = columnOf("track id")
        val titleIdx = columnOf("track name", "title")
        if (idIdx < 0 || titleIdx < 0) return
        val artistIdx = columnOf("artist")
        val albumIdx = columnOf("album")
        val durationIdx = columnOf("duration")
        val playlistNameIdx = columnOf("playlist name")
        val fallbackName = entryName.substringAfterLast('/').removeSuffix(".csv")

        var line = buffered.readLine()
        while (line != null) {
            val cells = parseCsvLine(line)
            val videoId = cells.getOrNull(idIdx)?.trim().orEmpty()
            val title = cells.getOrNull(titleIdx)?.trim().orEmpty()
            if (videoId.isNotBlank() && title.isNotBlank()) {
                val playlistName = cells.getOrNull(playlistNameIdx)
                    ?.takeIf { it.isNotBlank() }
                    ?: fallbackName
                onItem(
                    RawTasteItem(
                        source = TasteSourceId.YTM_TAKEOUT,
                        sourceId = videoId,
                        title = title.take(MAX_TITLE_LENGTH),
                        artist = cells.getOrNull(artistIdx)?.trim().orEmpty(),
                        album = cells.getOrNull(albumIdx)?.trim()?.takeIf { it.isNotBlank() },
                        durationMs = cells.getOrNull(durationIdx)?.trim()?.toLongOrNull() ?: 0L,
                        context = "playlist:$playlistName",
                        weight = TasteWeights.PLAYLIST
                    )
                )
            }
            line = buffered.readLine()
        }
    }

    fun videoIdFrom(url: String): String {
        if (url.isBlank()) return ""
        VIDEO_ID.find(url)?.let { return it.groupValues[1] }
        SHORT_LINK.find(url)?.let { return it.groupValues[1] }
        return ""
    }

    fun cleanTitle(title: String): String {
        return title.removePrefix("Watched ")
            .trim()
            .take(MAX_TITLE_LENGTH)
    }

    private fun parseTimestamp(value: String): Long? =
        runCatching { Instant.parse(value).toEpochMilli() }.getOrNull()

    private fun JsonReader.stringOrEmpty(): String =
        if (peek() == JsonToken.NULL) {
            nextNull()
            ""
        } else {
            nextString()
        }

    /** RFC 4180-ish splitter: handles quoted fields and doubled quotes. */
    internal fun parseCsvLine(line: String): List<String> {
        val cells = mutableListOf<String>()
        val current = StringBuilder()
        var inQuotes = false
        var i = 0
        while (i < line.length) {
            val c = line[i]
            when {
                c == '"' && inQuotes && i + 1 < line.length && line[i + 1] == '"' -> {
                    current.append('"')
                    i++
                }
                c == '"' -> inQuotes = !inQuotes
                c == ',' && !inQuotes -> {
                    cells.add(current.toString())
                    current.clear()
                }
                else -> current.append(c)
            }
            i++
        }
        cells.add(current.toString())
        return cells
    }
}
