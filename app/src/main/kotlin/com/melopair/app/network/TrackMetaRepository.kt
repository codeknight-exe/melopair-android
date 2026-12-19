package com.melopair.app.network

import android.util.Log
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.melopair.app.auth.AuthRepository
import com.melopair.app.recommendation.TrackAudioMeta
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * Client for the Worker `track_audio_meta` endpoints.
 *
 * Reads are public (tempo/key/energy is not personal data); writes carry the existing
 * Cloudflare session JWT that [AuthRepository] already maintains, so no new auth
 * surface is introduced.
 */
class TrackMetaRepository(private val authRepository: AuthRepository) {

    companion object {
        private const val TAG = "TrackMetaRepository"
        private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
    }

    private val client = MeloPairNetwork.okHttpClient

    suspend fun fetch(videoIds: List<String>): Map<String, TrackAudioMeta> {
        val ids = videoIds.filter { it.isNotBlank() }.distinct().take(200)
        if (ids.isEmpty()) return emptyMap()
        return runCatching {
            val request = Request.Builder()
                .url("${CloudflareConfig.BASE_URL}/tracks/meta?ids=${ids.joinToString(",")}")
                .get()
                .build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    Log.w(TAG, "meta fetch failed HTTP ${response.code}")
                    return emptyMap()
                }
                val body = response.body?.string().orEmpty()
                parseTracks(body)
            }
        }.getOrElse {
            Log.w(TAG, "meta fetch error: ${it.message}")
            emptyMap()
        }
    }

    suspend fun post(entries: List<TrackAudioMeta>): Boolean {
        val payload = entries.filter { it.videoId.isNotBlank() }
        if (payload.isEmpty()) return false
        val token = authRepository.getValidIdToken() ?: return false

        return runCatching {
            val array = JsonArray()
            payload.forEach { meta ->
                array.add(JsonObject().apply {
                    addProperty("video_id", meta.videoId)
                    meta.bpm?.let { addProperty("bpm", it) }
                    meta.camelotKey?.let { addProperty("camelot_key", it) }
                    meta.energy?.let { addProperty("energy", it) }
                })
            }
            val root = JsonObject().apply { add("tracks", array) }

            val request = Request.Builder()
                .url("${CloudflareConfig.BASE_URL}/tracks/meta")
                .header("Authorization", "Bearer $token")
                .post(root.toString().toRequestBody(JSON_MEDIA))
                .build()
            client.newCall(request).execute().use { response ->
                if (response.isSuccessful) {
                    return@runCatching true
                }
                if (response.code == 401 || response.code == 403) {
                    Log.w(TAG, "meta upload rejected (${response.code}); sign-in required")
                }
                false
            }
        }.getOrElse {
            Log.w(TAG, "meta upload error: ${it.message}")
            false
        }
    }

    private fun parseTracks(body: String): Map<String, TrackAudioMeta> {
        if (body.isBlank()) return emptyMap()
        val root = runCatching { JsonParser.parseString(body).asJsonObject }.getOrNull() ?: return emptyMap()
        val array = root.getAsJsonArray("tracks") ?: return emptyMap()
        val result = mutableMapOf<String, TrackAudioMeta>()
        array.forEach { element ->
            val obj = runCatching { element.asJsonObject }.getOrNull() ?: return@forEach
            val id = obj.get("video_id")?.takeIf { !it.isJsonNull }?.asString ?: return@forEach
            result[id] = TrackAudioMeta(
                videoId = id,
                bpm = obj.get("bpm")?.takeIf { !it.isJsonNull }?.asFloat,
                camelotKey = obj.get("camelot_key")?.takeIf { !it.isJsonNull }?.asString,
                energy = obj.get("energy")?.takeIf { !it.isJsonNull }?.asFloat,
                updatedAt = obj.get("updated_at")?.takeIf { !it.isJsonNull }?.asLong ?: 0L
            )
        }
        return result
    }
}
