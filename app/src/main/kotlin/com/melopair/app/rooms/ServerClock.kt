package com.melopair.app.rooms

import com.google.gson.JsonParser
import com.melopair.app.network.CloudflareConfig
import com.melopair.app.network.MeloPairNetwork
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

/**
 * Shared wall clock for Melo Rooms.
 *
 * Every room member must agree on "now" or a position stamped by the host is meaningless.
 * Firebase Realtime Database exposes `/.info/serverTimeOffset`, a free, unauthenticated
 * hint of how far the device clock is from Google's server clock. If that endpoint is
 * unreachable we fall back to the `Date` header of the Cloudflare Worker the app already
 * depends on, which is accurate to about half a second.
 */
class ServerClock {

    @Volatile
    var offsetMs: Long = 0L
        private set

    @Volatile
    var valid: Boolean = false
        private set

    fun nowMs(): Long = System.currentTimeMillis() + offsetMs

    fun seedFromServerNow(serverNowMs: Long) {
        if (serverNowMs <= 0L || valid) return
        offsetMs = serverNowMs - System.currentTimeMillis()
        valid = true
    }

    suspend fun refresh(): Boolean = withContext(Dispatchers.IO) {
        val firebase = runCatching { fetchFirebaseOffset() }.getOrNull()
        if (firebase != null) {
            offsetMs = firebase
            valid = true
            return@withContext true
        }
        val headerOffset = runCatching { fetchHeaderOffset() }.getOrNull()
        if (headerOffset != null) {
            offsetMs = headerOffset
            valid = true
            return@withContext true
        }
        false
    }

    private fun fetchFirebaseOffset(): Long? {
        val request = Request.Builder()
            .url("https://orbit-57cd6-default-rtdb.firebaseio.com/.info/serverTimeOffset.json")
            .get()
            .build()
        MeloPairNetwork.okHttpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return null
            val body = response.body?.string().orEmpty().trim()
            if (body.isEmpty() || body == "null") return null
            return JsonParser.parseString(body).asDouble.toLong()
        }
    }

    private fun fetchHeaderOffset(): Long? {
        val request = Request.Builder()
            .url("${CloudflareConfig.BASE_URL}/")
            .head()
            .build()
        val sentAt = System.currentTimeMillis()
        MeloPairNetwork.okHttpClient.newCall(request).execute().use { response ->
            val date = response.header("Date") ?: return null
            val parsed = parseHttpDate(date) ?: return null
            val receivedAt = System.currentTimeMillis()
            val serverMidpoint = parsed + (receivedAt - sentAt) / 2
            return serverMidpoint - receivedAt
        }
    }

    private fun parseHttpDate(value: String): Long? = runCatching {
        val format = SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss zzz", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("GMT")
        }
        format.parse(value)?.time
    }.getOrNull()

    fun startPeriodicRefresh(scope: CoroutineScope) {
        scope.launch(Dispatchers.IO) {
            while (true) {
                refresh()
                kotlinx.coroutines.delay(5 * 60_000L)
            }
        }
    }
}
