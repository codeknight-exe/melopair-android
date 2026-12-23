package com.melopair.app.taste

import com.google.gson.JsonElement
import com.google.gson.JsonParser
import java.time.Instant

internal fun JsonElement?.tasteString(): String? =
    this?.takeIf { !it.isJsonNull }?.let { runCatching { it.asString }.getOrNull() }
        ?.takeIf { it.isNotBlank() }

internal fun JsonElement?.tasteLong(): Long? =
    this?.takeIf { !it.isJsonNull }?.let { runCatching { it.asLong }.getOrNull() }

/** Shared parsing for imported taste sources (Spotify JSON shapes). */
object TasteJson {
    fun parseObject(raw: String): com.google.gson.JsonObject? =
        runCatching { JsonParser.parseString(raw).asJsonObject }.getOrNull()

    fun parseIsoInstant(value: String?): Long? =
        runCatching { Instant.parse(value) }.getOrNull()?.toEpochMilli()
}
