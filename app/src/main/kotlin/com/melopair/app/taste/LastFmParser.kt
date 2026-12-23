package com.melopair.app.taste

import com.google.gson.JsonParser
import java.util.Locale

/**
 * Parses Last.fm `user.getTopTracks` / `user.getRecentTracks` responses into raw items.
 * Kept pure so it runs in JVM tests without Android.
 */
object LastFmParser {

    data class Page(
        val items: List<RawTasteItem>,
        val page: Int,
        val totalPages: Int
    )

    fun parseTopTracks(json: String): Page = parse(json, "toptracks", TasteWeights.PLAYLIST, "top")

    fun parseRecentTracks(json: String): Page = parse(json, "recenttracks", TasteWeights.HISTORY, "recent")

    private fun parse(json: String, rootName: String, weight: Double, context: String): Page {
        val root = runCatching { JsonParser.parseString(json).asJsonObject }.getOrNull()
            ?: return Page(emptyList(), 1, 1)
        val container = root.getAsJsonObject(rootName) ?: return Page(emptyList(), 1, 1)
        val attr = container.getAsJsonObject("@attr")
        val page = attr?.get("page")?.asIntOrNull() ?: 1
        val totalPages = attr?.get("totalPages")?.asIntOrNull() ?: 1

        val items = mutableListOf<RawTasteItem>()
        val array = container.getAsJsonArray("track")
        array?.forEach { element ->
            val obj = element.takeIf { it.isJsonObject }?.asJsonObject ?: return@forEach
            val title = obj.get("name")?.asStringOrNull()?.trim().orEmpty()
            val artist = obj.get("artist")?.let { artistField ->
                if (artistField.isJsonObject) {
                    val a = artistField.asJsonObject
                    a.get("#text")?.asStringOrNull() ?: a.get("name")?.asStringOrNull()
                } else {
                    artistField.asStringOrNull()
                }
            }?.trim().orEmpty()
            if (title.isBlank()) return@forEach

            val durationMs = obj.get("duration")?.asStringOrNull()?.toLongOrNull()?.times(1000L) ?: 0L
            val playedAtMs = obj.getAsJsonObject("date")?.get("uts")
                ?.asStringOrNull()?.toLongOrNull()?.times(1000L)
            val sourceId = sourceId(artist, title)

            items.add(
                RawTasteItem(
                    source = TasteSourceId.LASTFM,
                    sourceId = sourceId,
                    title = title,
                    artist = artist,
                    durationMs = durationMs,
                    context = context,
                    playedAtMs = playedAtMs,
                    weight = weight
                )
            )
        }
        return Page(items, page, totalPages)
    }

    fun sourceId(artist: String, title: String): String =
        "${artist.trim().lowercase(Locale.ROOT)}|${title.trim().lowercase(Locale.ROOT)}"

    private fun com.google.gson.JsonElement.asStringOrNull(): String? =
        runCatching { asString }.getOrNull()?.takeIf { it.isNotBlank() }

    private fun com.google.gson.JsonElement.asIntOrNull(): Int? =
        runCatching { asInt }.getOrNull()
}
