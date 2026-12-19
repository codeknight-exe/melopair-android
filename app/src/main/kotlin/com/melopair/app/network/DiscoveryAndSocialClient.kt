package com.melopair.app.network

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

data class RadioTuneParams(
    val familiarity: Float = 0.5f,
    val eraMinYear: Int = 1990,
    val eraMaxYear: Int = 2026,
    val energy: Float = 0.5f,
    val vocalRatio: Float = 0.5f
)

data class SongDnaReason(
    val seedTrackTitle: String,
    val bpmDelta: Float,
    val keyRelation: String,
    val matchedSliderTags: List<String>
)

data class MusicPostcard(
    val id: String,
    val senderUid: String,
    val trackId: String,
    val startMs: Long,
    val endMs: Long,
    val lyricSnippet: String,
    val note: String
)

/**
 * Phase 3 & 4 Client:
 * - Live Radio Tuning Sliders (POST /radio/tune)
 * - Dynamic Smart Playlists (POST /smart-playlists/evaluate)
 * - Sample & Remix Tree (GET /track/lineage)
 * - Async Music Postcards (POST /postcards, GET /postcards/:id)
 */
class DiscoveryAndSocialClient(private val workerBaseUrl: String) {

    suspend fun tuneRadio(uid: String, params: RadioTuneParams): JSONArray = withContext(Dispatchers.IO) {
        val body = JSONObject().apply {
            put("uid", uid)
            put("familiarity", params.familiarity)
            put("eraMinYear", params.eraMinYear)
            put("eraMaxYear", params.eraMaxYear)
            put("energy", params.energy)
            put("vocalRatio", params.vocalRatio)
        }
        val resp = postJson("/radio/tune", body)
        resp?.optJSONArray("tracks") ?: JSONArray()
    }

    suspend fun evaluateSmartPlaylist(uid: String, rulesJson: JSONObject): JSONArray = withContext(Dispatchers.IO) {
        val body = JSONObject(rulesJson.toString()).apply { put("uid", uid) }
        val resp = postJson("/smart-playlists/evaluate", body)
        resp?.optJSONArray("tracks") ?: JSONArray()
    }

    suspend fun createPostcard(postcard: MusicPostcard): String? = withContext(Dispatchers.IO) {
        val body = JSONObject().apply {
            put("senderUid", postcard.senderUid)
            put("trackId", postcard.trackId)
            put("startMs", postcard.startMs)
            put("endMs", postcard.endMs)
            put("lyricSnippet", postcard.lyricSnippet)
            put("note", postcard.note)
        }
        postJson("/postcards", body)?.optString("deepLink")
    }

    private fun postJson(path: String, body: JSONObject): JSONObject? = runCatching {
        val url = URL("${workerBaseUrl.trimEnd('/')}$path")
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            setRequestProperty("Content-Type", "application/json")
            doOutput = true
            connectTimeout = 8000
            readTimeout = 10000
        }
        conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
        if (conn.responseCode in 200..299) {
            JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
        } else null
    }.getOrNull()
}
