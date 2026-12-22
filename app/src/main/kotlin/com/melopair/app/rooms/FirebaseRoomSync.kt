package com.melopair.app.rooms

import android.util.Log
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.melopair.app.model.Track
import com.melopair.app.network.CloudflareConfig
import com.melopair.app.network.MeloPairNetwork
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * Reliable HTTPS room state sync via the MeloPair Cloudflare Worker
 * (`https://melopair-cloudflare.melopair.workers.dev`).
 *
 * `/api/room/{code}/state` is served by the Worker and forwards to the Durable Object,
 * so guests that cannot keep a WebSocket open still get host state.
 */
class FirebaseRoomSync {

    companion object {
        private const val TAG = "FirebaseRoomSync"
        val BASE_URL: String = CloudflareConfig.BASE_URL
        private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
    }

    private val client = MeloPairNetwork.okHttpClient

    @Volatile
    var isConnected: Boolean = false
        private set

    private var listenerJob: Job? = null
    @Volatile
    private var lastPushAtMs = 0L
    @Volatile
    private var lastPushSignature = ""

    fun stop() {
        isConnected = false
        listenerJob?.cancel()
        listenerJob = null
        lastPushAtMs = 0L
        lastPushSignature = ""
    }

    fun writeRoomMeta(scope: CoroutineScope, roomCode: String, hostUid: String, hostName: String) {
        // Room state is initialized by pushHostState; no separate meta endpoint required.
    }

    fun writeMember(scope: CoroutineScope, roomCode: String, uid: String, name: String) {
        // Presence is optional over HTTPS sync.
    }

    fun pushHostState(
        roomCode: String,
        uid: String,
        track: Track?,
        positionMs: Long,
        isPlaying: Boolean,
        explicitStopped: Boolean,
        stateVersion: Long,
        karaokeMode: Boolean,
        sequenceId: Long,
        force: Boolean = false,
        trackEpoch: Long = 0L,
        serverTimestampMs: Long = 0L
    ): Boolean {
        val code = roomCode.uppercase()
        val trackId = track?.effectiveId.orEmpty()
        val sig = "$trackId|$trackEpoch|$isPlaying|$explicitStopped|$stateVersion|$karaokeMode"
        val now = System.currentTimeMillis()
        if (!force && sig == lastPushSignature && now - lastPushAtMs < 800L) {
            return isConnected
        }
        lastPushSignature = sig
        lastPushAtMs = now

        val payload = JsonObject().apply {
            addProperty("trackId", trackId)
            addProperty("trackEpoch", trackEpoch)
            addProperty("title", track?.title.orEmpty())
            addProperty("artist", track?.artist.orEmpty())
            addProperty("thumbnail", track?.effectiveArtwork.orEmpty())
            addProperty("durationMs", (track?.durationSec ?: 0L) * 1000L)
            addProperty("positionMs", if (explicitStopped) 0L else positionMs.coerceAtLeast(0L))
            addProperty("isPlaying", if (explicitStopped) false else isPlaying)
            addProperty("explicitStopped", explicitStopped)
            addProperty("stateVersion", stateVersion)
            addProperty("karaokeMode", karaokeMode)
            addProperty("uid", uid)
            addProperty("seq", sequenceId)
            if (serverTimestampMs > 0L) {
                addProperty("serverTimestampMs", serverTimestampMs)
            }
        }
        return postJson("$BASE_URL/api/room/$code/state", payload)
    }

    fun startListening(
        scope: CoroutineScope,
        roomCode: String,
        onConnected: () -> Unit,
        onStateJson: (JsonObject) -> Unit
    ) {
        listenerJob?.cancel()
        val code = roomCode.uppercase()
        val stateUrl = "$BASE_URL/api/room/$code/state"

        listenerJob = scope.launch(Dispatchers.IO) {
            while (isActive) {
                fetchOnce(stateUrl)?.let { snap ->
                    isConnected = true
                    onConnected()
                    onStateJson(snap)
                }
                delay(1000L)
            }
        }
    }

    fun parseState(
        json: JsonObject,
        receivedAtLocalMs: Long,
        serverClockOffsetMs: Long
    ): RemoteRoomState? {
        val trackObj = json.get("track")?.takeIf { it.isJsonObject }?.asJsonObject
        val playbackObj = json.get("playback")?.takeIf { it.isJsonObject }?.asJsonObject

        val trackId = trackObj?.get("videoId")?.takeIf { !it.isJsonNull }?.asString
            ?: json.get("trackId")?.takeIf { !it.isJsonNull }?.asString
            ?: ""
        val explicitStopped = playbackObj?.get("explicitStopped")?.takeIf { !it.isJsonNull }?.asBoolean
            ?: json.get("explicitStopped")?.takeIf { !it.isJsonNull }?.asBoolean
            ?: false
        if (trackId.isBlank() && !explicitStopped) return null

        val title = trackObj?.get("title")?.takeIf { !it.isJsonNull }?.asString
            ?: json.get("title")?.takeIf { !it.isJsonNull }?.asString
            ?: ""
        val artist = trackObj?.get("artist")?.takeIf { !it.isJsonNull }?.asString
            ?: json.get("artist")?.takeIf { !it.isJsonNull }?.asString
            ?: ""
        val thumb = trackObj?.get("artworkUrl")?.takeIf { !it.isJsonNull }?.asString
            ?: json.get("thumbnail")?.takeIf { !it.isJsonNull }?.asString
            ?: ""
        val durationMs = trackObj?.get("durationMs")?.takeIf { !it.isJsonNull }?.asLong
            ?: json.get("durationMs")?.takeIf { !it.isJsonNull }?.asLong
            ?: 0L
        val positionMs = playbackObj?.get("positionMs")?.takeIf { !it.isJsonNull }?.asLong
            ?: json.get("positionMs")?.takeIf { !it.isJsonNull }?.asLong
            ?: 0L
        val isPlaying = playbackObj?.get("isPlaying")?.takeIf { !it.isJsonNull }?.asBoolean
            ?: json.get("isPlaying")?.takeIf { !it.isJsonNull }?.asBoolean
            ?: false
        val stateVersion = playbackObj?.get("stateVersion")?.takeIf { !it.isJsonNull }?.asLong
            ?: json.get("stateVersion")?.takeIf { !it.isJsonNull }?.asLong
            ?: 0L
        val karaokeMode = json.get("karaokeMode")?.takeIf { !it.isJsonNull }?.asBoolean ?: false
        val seq = json.get("seq")?.takeIf { !it.isJsonNull }?.asLong ?: 0L
        val updatedAt = playbackObj?.get("serverTimestampMs")?.takeIf { !it.isJsonNull }?.asLong
            ?: json.get("serverNow")?.takeIf { !it.isJsonNull }?.asLong
            ?: json.get("updatedAt")?.takeIf { !it.isJsonNull }?.asLong
            ?: 0L

        val track = if (trackId.isNotBlank()) {
            Track(
                id = trackId,
                title = title.ifBlank { "Shared Track" },
                artist = artist,
                artwork = thumb,
                thumbnail = thumb,
                durationSec = (durationMs / 1000L).coerceAtLeast(0L)
            )
        } else {
            null
        }

        val anchorLocal = if (updatedAt > 0L) {
            receivedAtLocalMs - (System.currentTimeMillis() + serverClockOffsetMs - updatedAt)
        } else {
            receivedAtLocalMs
        }

        return RemoteRoomState(
            track = track,
            positionMs = if (explicitStopped) 0L else positionMs,
            isPlaying = if (explicitStopped) false else isPlaying,
            anchorLocalMs = anchorLocal,
            receivedAtLocalMs = receivedAtLocalMs,
            sequenceId = seq,
            karaokeMode = karaokeMode,
            explicitStopped = explicitStopped,
            stateVersion = stateVersion
        )
    }

    private fun fetchOnce(url: String): JsonObject? = runCatching {
        val req = Request.Builder().url(url).get().build()
        client.newCall(req).execute().use { res ->
            if (!res.isSuccessful) {
                Log.w(TAG, "GET $url failed: HTTP ${res.code}")
                return@use null
            }
            val body = res.body?.string()?.trim().orEmpty()
            if (body.isEmpty() || body == "null") return@use null
            JsonParser.parseString(body).asJsonObject
        }
    }.getOrNull()

    private fun postJson(url: String, payload: JsonObject): Boolean = runCatching {
        val req = Request.Builder()
            .url(url)
            .post(payload.toString().toRequestBody(JSON_MEDIA))
            .build()
        client.newCall(req).execute().use { res ->
            if (!res.isSuccessful) {
                Log.w(TAG, "POST $url failed: HTTP ${res.code}")
                false
            } else {
                isConnected = true
                true
            }
        }
    }.getOrDefault(false)
}
