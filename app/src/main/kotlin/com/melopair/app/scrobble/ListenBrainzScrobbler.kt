package com.melopair.app.scrobble

import android.content.Context
import android.content.SharedPreferences
import com.melopair.app.model.Track
import com.melopair.app.network.MeloPairNetwork
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.atomic.AtomicReference

/**
 * ListenBrainz scrobbling. ListenBrainz accepts a per-user token, so it works without
 * registering an OAuth application: the listener pastes their token in Settings once.
 */
object ListenBrainzScrobbler {

    private const val PREFS = "melopair_scrobble"
    private const val KEY_TOKEN = "listenbrainz_token"
    private const val KEY_ENABLED = "scrobble_enabled"
    private const val ENDPOINT = "https://api.listenbrainz.org/1/submit-listens"
    private const val MIN_LISTEN_MS = 60_000L
    private const val MAX_LISTEN_MS = 240_000L

    private fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun isEnabled(context: Context): Boolean = prefs(context).getBoolean(KEY_ENABLED, false)

    fun setEnabled(context: Context, enabled: Boolean) =
        prefs(context).edit().putBoolean(KEY_ENABLED, enabled).apply()

    fun getToken(context: Context): String = prefs(context).getString(KEY_TOKEN, "").orEmpty()

    fun setToken(context: Context, token: String) =
        prefs(context).edit().putString(KEY_TOKEN, token.trim()).apply()

    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val lastScrobbledId = AtomicReference("")

    private fun ready(context: Context): String? {
        if (!isEnabled(context)) return null
        val token = getToken(context)
        return token.ifBlank { null }
    }

    /** Sends the "now playing" ping when a track starts. */
    fun nowPlaying(context: Context, track: Track) {
        val token = ready(context) ?: return
        post(context, token, "playing_now", track, listenedAt = null)
    }

    /**
     * Scrobbles once a track has genuinely been listened to (1 minute, or half of a
     * short track, capped at 4 minutes), matching the usual scrobbling rule.
     */
    fun handleProgress(
        context: Context,
        track: Track?,
        positionMs: Long,
        durationMs: Long,
        isPlaying: Boolean
    ) {
        if (track == null || !isPlaying) return
        val id = track.effectiveId.ifBlank { track.title }
        if (id.isBlank() || lastScrobbledId.get() == id) return
        val threshold = if (durationMs > 0) {
            (durationMs / 2).coerceAtLeast(MIN_LISTEN_MS).coerceAtMost(MAX_LISTEN_MS)
        } else {
            MIN_LISTEN_MS
        }
        if (positionMs < threshold) return
        if (!lastScrobbledId.compareAndSet("", id) && lastScrobbledId.get() == id) return
        lastScrobbledId.set(id)
        val token = ready(context) ?: return
        post(context, token, "single", track, listenedAt = System.currentTimeMillis() / 1000)
    }

    private fun post(context: Context, token: String, listenType: String, track: Track, listenedAt: Long?) {
        scope.launch {
            try {
                val metadata = JsonObject().apply {
                    addProperty("artist_name", track.artist.ifBlank { "Unknown Artist" })
                    addProperty("track_name", track.title.ifBlank { "Unknown Track" })
                    track.album?.takeIf { it.isNotBlank() }?.let { addProperty("release_name", it) }
                    if (track.durationSec > 0) {
                        val additionalInfo = JsonObject().apply {
                            addProperty("duration_ms", track.durationSec * 1000L)
                            addProperty("media_player", "MeloPair")
                        }
                        add("additional_info", additionalInfo)
                    }
                }
                val listen = JsonObject().apply {
                    listenedAt?.let { addProperty("listened_at", it) }
                    add("track_metadata", metadata)
                }
                val body = JsonObject().apply {
                    addProperty("listen_type", listenType)
                    add("payload", JsonArray().apply { add(listen) })
                }
                val request = Request.Builder()
                    .url(ENDPOINT)
                    .header("Authorization", "Token $token")
                    .post(body.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                    .build()
                MeloPairNetwork.okHttpClient.newCall(request).execute().close()
            } catch (_: Exception) {
                // Scrobbling is best-effort; never disturb playback.
            }
        }
    }

    /** Clears the per-track guard so a replayed track can scrobble again. */
    fun resetTrack(context: Context) {
        lastScrobbledId.set("")
    }
}
