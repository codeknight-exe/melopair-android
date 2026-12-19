package com.melopair.app.lyrics

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap

data class TranslatedLyricLine(
    val original: String,
    val romanized: String,
    val translated: String
)

/**
 * Inline Tap-to-Translate & Phonetics client backed by Cloudflare Worker (/lyrics/translate).
 */
class LyricTranslationClient(private val workerBaseUrl: String) {

    private val cache = ConcurrentHashMap<String, List<TranslatedLyricLine>>()

    suspend fun translateLines(
        trackId: String,
        lines: List<String>,
        targetLang: String = "en"
    ): List<TranslatedLyricLine> = withContext(Dispatchers.IO) {
        val cacheKey = "$trackId:$targetLang"
        cache[cacheKey]?.let { return@withContext it }

        runCatching {
            val url = URL("${workerBaseUrl.trimEnd('/')}/lyrics/translate")
            val conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                setRequestProperty("Content-Type", "application/json")
                doOutput = true
                connectTimeout = 8000
                readTimeout = 10000
            }
            val body = JSONObject().apply {
                put("trackId", trackId)
                put("targetLang", targetLang)
                put("lines", JSONArray(lines))
            }
            conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }

            if (conn.responseCode in 200..299) {
                val resp = conn.inputStream.bufferedReader().use { it.readText() }
                val arr = JSONObject(resp).optJSONArray("lines") ?: JSONArray()
                val parsed = List(arr.length()) { i ->
                    val item = arr.getJSONObject(i)
                    TranslatedLyricLine(
                        original = item.optString("original"),
                        romanized = item.optString("romanized"),
                        translated = item.optString("translated")
                    )
                }
                cache[cacheKey] = parsed
                parsed
            } else {
                emptyList()
            }
        }.getOrElse { emptyList() }
    }
}
