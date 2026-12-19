package com.melopair.app.sync

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.util.Log
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.melopair.app.auth.AuthRepository
import com.melopair.app.db.MeloPairDatabase
import com.melopair.app.model.Track
import com.melopair.app.network.CloudflareConfig
import com.melopair.app.network.MeloPairNetwork
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

sealed class SyncStatus {
    object Idle : SyncStatus()
    object Syncing : SyncStatus()
    data class Synced(val timestampMs: Long) : SyncStatus()
    data class Error(val message: String) : SyncStatus()
}

class CloudSyncRepository(
    private val context: Context,
    private val scope: CoroutineScope,
    private val authRepository: AuthRepository,
    private val database: MeloPairDatabase
) {
    companion object {
        private const val TAG = "CloudSyncRepository"
        private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
        private const val PREFS_LYRIC_OFFSETS = "melopair_lyric_offsets"
    }

    private val client = MeloPairNetwork.okHttpClient
    private val offsetPrefs = context.getSharedPreferences(PREFS_LYRIC_OFFSETS, Context.MODE_PRIVATE)

    private val _syncStatus = MutableStateFlow<SyncStatus>(SyncStatus.Idle)
    val syncStatus: StateFlow<SyncStatus> = _syncStatus.asStateFlow()

    private val _lyricOffsets = MutableStateFlow<Map<String, Long>>(loadLocalLyricOffsets())
    val lyricOffsets: StateFlow<Map<String, Long>> = _lyricOffsets.asStateFlow()

    private fun loadLocalLyricOffsets(): Map<String, Long> {
        val result = mutableMapOf<String, Long>()
        offsetPrefs.all.forEach { (key, value) ->
            if (value is Long) result[key] = value
            else if (value is Int) result[key] = value.toLong()
        }
        return result
    }

    fun getLyricOffset(trackId: String): Long = _lyricOffsets.value[trackId] ?: 0L

    fun setLyricOffset(trackId: String, offsetMs: Long) {
        offsetPrefs.edit().putLong(trackId, offsetMs).apply()
        _lyricOffsets.value = _lyricOffsets.value.toMutableMap().apply { put(trackId, offsetMs) }
        scope.launch(Dispatchers.IO) {
            val token = authRepository.getValidIdToken() ?: return@launch
            try {
                val arr = JsonArray().apply {
                    add(JsonObject().apply {
                        addProperty("track_id", trackId)
                        addProperty("offset_ms", offsetMs)
                        addProperty("updated_at", System.currentTimeMillis())
                    })
                }
                val body = JsonObject().apply { add("lyric_offsets", arr) }
                val req = Request.Builder()
                    .url("${CloudflareConfig.BASE_URL}/sync/push")
                    .header("Authorization", "Bearer $token")
                    .post(body.toString().toRequestBody(JSON_MEDIA))
                    .build()
                client.newCall(req).execute().close()
            } catch (e: Exception) {
                Log.w(TAG, "Failed to push lyric offset", e)
            }
        }
    }

    fun resetAllLyricOffsets() {
        offsetPrefs.edit().clear().apply()
        _lyricOffsets.value = emptyMap()
    }

    fun isNetworkAllowed(syncOverMobileData: Boolean): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return true
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
        ) {
            return true
        }
        return syncOverMobileData && caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)
    }

    suspend fun syncAll(
        mergeLocalGuestData: Boolean = false,
        syncOverMobileData: Boolean = true
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val token = authRepository.getValidIdToken()
        if (token.isNullOrBlank()) {
            return@withContext Result.failure(IllegalStateException("Sign in with Google to sync"))
        }
        if (!isNetworkAllowed(syncOverMobileData)) {
            val msg = "Sync paused: Mobile data sync disabled"
            _syncStatus.value = SyncStatus.Error(msg)
            return@withContext Result.failure(IllegalStateException(msg))
        }

        _syncStatus.value = SyncStatus.Syncing
        try {
            // 1. Push local liked songs & lyric offsets if merging
            if (mergeLocalGuestData) {
                val likedArr = JsonArray()
                database.getLikedTracks().forEach { entity ->
                    likedArr.add(JsonObject().apply {
                        addProperty("track_id", entity.id)
                        addProperty("title", entity.title)
                        addProperty("artist", entity.artist)
                        addProperty("artwork_url", entity.thumbnail)
                        addProperty("duration_ms", entity.durationSec * 1000L)
                        addProperty("source", "youtube")
                        addProperty("added_at", entity.addedAt)
                        addProperty("deleted", 0)
                    })
                }
                val offsetArr = JsonArray()
                val now = System.currentTimeMillis()
                _lyricOffsets.value.forEach { (tid, off) ->
                    offsetArr.add(JsonObject().apply {
                        addProperty("track_id", tid)
                        addProperty("offset_ms", off)
                        addProperty("updated_at", now)
                    })
                }
                val pushPayload = JsonObject().apply {
                    add("liked_songs", likedArr)
                    add("lyric_offsets", offsetArr)
                }
                val pushReq = Request.Builder()
                    .url("${CloudflareConfig.BASE_URL}/sync/push")
                    .header("Authorization", "Bearer $token")
                    .post(pushPayload.toString().toRequestBody(JSON_MEDIA))
                    .build()
                client.newCall(pushReq).execute().close()
            }

            // 2. Pull delta from Cloudflare D1
            val pullReq = Request.Builder()
                .url("${CloudflareConfig.BASE_URL}/sync/pull?since=0")
                .header("Authorization", "Bearer $token")
                .get()
                .build()
            val pullRes = client.newCall(pullReq).execute()
            val pullBody = pullRes.body?.string().orEmpty()
            pullRes.close()

            if (pullRes.isSuccessful && pullBody.isNotBlank()) {
                val json = JsonParser.parseString(pullBody).asJsonObject
                val localIds = database.getLikedTracks().map { it.id }.toSet()
                val missingLocally = mutableListOf<Track>()
                json.getAsJsonArray("liked_songs")?.forEach { el ->
                    val obj = el.asJsonObject
                    val deleted = obj.get("deleted")?.asInt ?: 0
                    val id = obj.get("track_id")?.asString ?: return@forEach
                    if (deleted == 0 && id !in localIds) {
                        val durMs = obj.get("duration_ms")?.asLong ?: 0L
                        val art = obj.get("artwork_url")?.asString ?: ""
                        missingLocally.add(
                            Track(
                                id = id,
                                videoId = id,
                                title = obj.get("title")?.asString ?: "Unknown",
                                artist = obj.get("artist")?.asString ?: "Unknown Artist",
                                durationSec = durMs / 1000L,
                                durationString = "",
                                thumbnail = art,
                                artwork = art,
                                isSong = true
                            )
                        )
                    }
                }
                if (missingLocally.isNotEmpty()) {
                    database.insertLikedTracksBatch(missingLocally)
                }

                val editor = offsetPrefs.edit()
                val updatedOffsets = _lyricOffsets.value.toMutableMap()
                json.getAsJsonArray("lyric_offsets")?.forEach { el ->
                    val obj = el.asJsonObject
                    val tid = obj.get("track_id")?.asString ?: return@forEach
                    val off = obj.get("offset_ms")?.asLong ?: 0L
                    updatedOffsets[tid] = off
                    editor.putLong(tid, off)
                }
                editor.apply()
                _lyricOffsets.value = updatedOffsets
            }

            _syncStatus.value = SyncStatus.Synced(System.currentTimeMillis())
            Result.success(Unit)
        } catch (e: Exception) {
            Log.e(TAG, "Cloudflare sync failed", e)
            _syncStatus.value = SyncStatus.Error(e.message ?: "Sync failed")
            Result.failure(e)
        }
    }
}
