package com.melopair.app.taste

/**
 * Parses Spotify Web API payloads into raw taste items.
 * Handles saved tracks (`items[].track`), top tracks (track objects) and
 * recently played (`items[].track` + `played_at`).
 */
object SpotifyParser {

    fun parseSavedTracks(json: String): List<RawTasteItem> =
        parseItems(json, context = "liked", weight = TasteWeights.LIKED)

    fun parseTopTracks(json: String): List<RawTasteItem> =
        parseItems(json, context = "top", weight = TasteWeights.PLAYLIST)

    fun parseRecentlyPlayed(json: String): List<RawTasteItem> =
        parseItems(json, context = "recent", weight = TasteWeights.HISTORY)

    /** Spotify pagination cursor, null on the last page. */
    fun nextPageUrl(json: String): String? =
        TasteJson.parseObject(json)?.get("next").tasteString()

    private fun parseItems(json: String, context: String, weight: Double): List<RawTasteItem> {
        val root = TasteJson.parseObject(json) ?: return emptyList()
        val items = root.get("items")?.takeIf { it.isJsonArray }?.asJsonArray ?: return emptyList()
        val out = mutableListOf<RawTasteItem>()
        for (element in items) {
            val wrapper = element.takeIf { it.isJsonObject }?.asJsonObject ?: continue
            val track = wrapper.get("track")
                ?.takeIf { it.isJsonObject }
                ?.asJsonObject
                ?: wrapper
            val id = track.get("id").tasteString() ?: continue
            val name = track.get("name").tasteString() ?: continue
            val artist = track.get("artists")
                ?.takeIf { it.isJsonArray }
                ?.asJsonArray
                ?.mapNotNull { a ->
                    a.takeIf { it.isJsonObject }?.asJsonObject?.get("name").tasteString()
                }
                ?.joinToString(", ")
                .orEmpty()
            val durationMs = track.get("duration_ms").tasteLong() ?: 0L
            val playedAt = TasteJson.parseIsoInstant(wrapper.get("played_at").tasteString())

            out.add(
                RawTasteItem(
                    source = TasteSourceId.SPOTIFY,
                    sourceId = id,
                    title = name,
                    artist = artist,
                    album = track.get("album")
                        ?.takeIf { it.isJsonObject }
                        ?.asJsonObject
                        ?.get("name")
                        .tasteString(),
                    durationMs = durationMs,
                    context = context,
                    playedAtMs = playedAt,
                    weight = weight
                )
            )
        }
        return out
    }
}
