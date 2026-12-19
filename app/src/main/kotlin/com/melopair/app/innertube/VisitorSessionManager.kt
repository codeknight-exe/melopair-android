package com.melopair.app.innertube

import android.content.Context
import android.util.Log
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.Locale

/**
 * Live visitorData Session Manager for YouTube Music (WEB_REMIX).
 * Persists visitorData in SharedPreferences with a 24-hour TTL.
 */
class VisitorSessionManager(
    context: Context,
    private val client: OkHttpClient
) {
    companion object {
        private const val TAG = "MeloPairRadio"
        private const val PREFS = "melopair_visitor_session"
        private const val KEY_VISITOR_DATA = "visitor_data"
        private const val KEY_FETCHED_AT = "fetched_at_ms"
        private const val TTL_MS = 24L * 60 * 60 * 1000
        private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
    }

    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    @Volatile
    var cachedVisitorData: String? = prefs.getString(KEY_VISITOR_DATA, null)
        private set

    fun getDeviceRegionGl(): String = Locale.getDefault().country.ifBlank { "IN" }

    fun invalidate() {
        cachedVisitorData = null
        prefs.edit().remove(KEY_VISITOR_DATA).remove(KEY_FETCHED_AT).apply()
        Log.d(TAG, "visitorData session invalidated")
    }

    suspend fun ensureFreshVisitorData(): String? = withContext(Dispatchers.IO) {
        val current = prefs.getString(KEY_VISITOR_DATA, null)
        val fetchedAt = prefs.getLong(KEY_FETCHED_AT, 0L)
        if (!current.isNullOrBlank() && System.currentTimeMillis() - fetchedAt < TTL_MS) {
            cachedVisitorData = current
            return@withContext current
        }

        val fresh = runCatching {
            val payload = JsonObject().apply {
                add("context", JsonObject().apply {
                    add("client", JsonObject().apply {
                        addProperty("clientName", "WEB_REMIX")
                        addProperty("clientVersion", "1.20260213.01.00")
                        addProperty("gl", getDeviceRegionGl())
                        addProperty("hl", Locale.getDefault().language.ifBlank { "en" })
                    })
                })
            }
            val req = Request.Builder()
                .url("https://music.youtube.com/youtubei/v1/visitor_id")
                .post(payload.toString().toRequestBody(JSON_MEDIA))
                .header("Origin", "https://music.youtube.com")
                .header("Referer", "https://music.youtube.com/")
                .build()
            val res = client.newCall(req).execute()
            val body = res.body?.string().orEmpty()
            res.close()
            if (body.isNotBlank()) {
                val root = JsonParser.parseString(body).asJsonObject
                root.getAsJsonObject("responseContext")?.get("visitorData")?.asString
            } else null
        }.getOrNull()

        if (!fresh.isNullOrBlank()) {
            cachedVisitorData = fresh
            prefs.edit()
                .putString(KEY_VISITOR_DATA, fresh)
                .putLong(KEY_FETCHED_AT, System.currentTimeMillis())
                .apply()
            Log.d(TAG, "visitorData refreshed (len=${fresh.length}, gl=${getDeviceRegionGl()})")
        } else {
            Log.d(TAG, "visitorData refresh skipped/failed; using cached=${!current.isNullOrBlank()}")
        }
        cachedVisitorData
    }
}
