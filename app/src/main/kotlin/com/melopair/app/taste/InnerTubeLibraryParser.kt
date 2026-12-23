package com.melopair.app.taste

import com.google.gson.JsonElement
import com.google.gson.JsonObject

/**
 * Tolerant parser for `youtubei/v1/browse` library responses.
 *
 * The response nesting changes often, so instead of hard-coding a path this walks the
 * tree for `musicResponsiveListItemRenderer` nodes and reads what it finds. Anything
 * unrecognized is skipped rather than throwing.
 */
object InnerTubeLibraryParser {

    data class LibraryItem(
        val videoId: String,
        val title: String,
        val artist: String,
        val durationMs: Long
    )

    private val DURATION = Regex("(\\d{1,2}):(\\d{2})")

    fun parseItems(json: String): List<LibraryItem> {
        val root = TasteJson.parseObject(json) ?: return emptyList()
        val renderers = mutableListOf<JsonObject>()
        collectRenderers(root, renderers)
        return renderers.mapNotNull(::toItem).distinctBy { it.videoId }
    }

    fun continuationToken(json: String): String? {
        val root = TasteJson.parseObject(json) ?: return null
        return findString(root, "continuationCommand") { obj -> obj.get("token").tasteString() }
            ?: findString(root, "nextContinuationData") { obj -> obj.get("continuation").tasteString() }
    }

    private fun collectRenderers(element: JsonElement, out: MutableList<JsonObject>) {
        when {
            element.isJsonObject -> element.asJsonObject.entrySet().forEach { (key, value) ->
                if (key == "musicResponsiveListItemRenderer" && value.isJsonObject) {
                    out.add(value.asJsonObject)
                } else {
                    collectRenderers(value, out)
                }
            }
            element.isJsonArray -> element.asJsonArray.forEach { collectRenderers(it, out) }
        }
    }

    private fun toItem(node: JsonObject): LibraryItem? {
        val videoId = findVideoId(node) ?: return null
        val columns = node.get("flexColumns")
            ?.takeIf { it.isJsonArray }
            ?.asJsonArray
            ?.mapNotNull { column ->
                column.takeIf { it.isJsonObject }
                    ?.asJsonObject
                    ?.get("musicResponsiveListItemFlexColumnRenderer")
                    ?.takeIf { it.isJsonObject }
                    ?.asJsonObject
                    ?.get("text")
                    ?.takeIf { it.isJsonObject }
                    ?.asJsonObject
                    ?.get("runs")
                    ?.takeIf { it.isJsonArray }
                    ?.asJsonArray
                    ?.mapNotNull { run ->
                        run.takeIf { it.isJsonObject }?.asJsonObject?.get("text").tasteString()
                    }
                    ?.joinToString("")
            }
            .orEmpty()

        val title = columns.firstOrNull()?.trim().orEmpty()
        if (title.isBlank()) return null
        val subtitle = columns.getOrNull(1).orEmpty()
        val artist = subtitle.substringBefore("•").trim()
        val durationMs = DURATION.find(subtitle)?.let { match ->
            (match.groupValues[1].toLong() * 60L + match.groupValues[2].toLong()) * 1000L
        } ?: 0L

        return LibraryItem(videoId, title, artist, durationMs)
    }

    private fun findVideoId(element: JsonElement): String? {
        when {
            element.isJsonObject -> element.asJsonObject.entrySet().forEach { (key, value) ->
                if (key == "videoId") {
                    value.tasteString()?.let { return it }
                }
                findVideoId(value)?.let { return it }
            }
            element.isJsonArray -> element.asJsonArray.forEach { child ->
                findVideoId(child)?.let { return it }
            }
        }
        return null
    }

    private fun findString(
        element: JsonElement,
        objectKey: String,
        extract: (JsonObject) -> String?
    ): String? {
        when {
            element.isJsonObject -> element.asJsonObject.entrySet().forEach { (key, value) ->
                if (key == objectKey && value.isJsonObject) {
                    extract(value.asJsonObject)?.let { return it }
                }
                findString(value, objectKey, extract)?.let { return it }
            }
            element.isJsonArray -> element.asJsonArray.forEach { child ->
                findString(child, objectKey, extract)?.let { return it }
            }
        }
        return null
    }
}
