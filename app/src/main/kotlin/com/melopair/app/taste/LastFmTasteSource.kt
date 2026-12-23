package com.melopair.app.taste

import com.melopair.app.network.MeloPairNetwork
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException

/**
 * Last.fm adapter: a username is enough, no OAuth. Covers users who scrobble from
 * any other service.
 */
class LastFmTasteSource(
    private val apiKey: String,
    private val client: OkHttpClient = MeloPairNetwork.okHttpClient
) : TasteSource {

    companion object {
        private const val API = "https://ws.audioscrobbler.com/2.0/"
        private const val PAGE_LIMIT = 200
        private const val MAX_PAGES = 3
        private const val PAGE_DELAY_MS = 400L
    }

    override val id: TasteSourceId = TasteSourceId.LASTFM

    override suspend fun collect(
        request: TasteImportRequest,
        emit: suspend (List<RawTasteItem>) -> Unit
    ) {
        val user = request.username?.trim().orEmpty()
        require(user.isNotEmpty()) { "Last.fm username is required" }
        check(apiKey.isNotBlank()) { "Last.fm API key is not configured" }

        withContext(Dispatchers.IO) {
            fetchPages("user.getTopTracks", user, LastFmParser::parseTopTracks, emit)
            fetchPages("user.getRecentTracks", user, LastFmParser::parseRecentTracks, emit)
        }
    }

    private suspend fun fetchPages(
        method: String,
        user: String,
        parser: (String) -> LastFmParser.Page,
        emit: suspend (List<RawTasteItem>) -> Unit
    ) {
        var page = 1
        while (page <= MAX_PAGES) {
            val url = API.toHttpUrl().newBuilder()
                .addQueryParameter("method", method)
                .addQueryParameter("user", user)
                .addQueryParameter("api_key", apiKey)
                .addQueryParameter("format", "json")
                .addQueryParameter("limit", PAGE_LIMIT.toString())
                .addQueryParameter("page", page.toString())
                .build()

            val body = client.newCall(Request.Builder().url(url).build()).execute().use { res ->
                if (!res.isSuccessful) throw IOException("Last.fm $method failed: HTTP ${res.code}")
                res.body?.string().orEmpty()
            }

            val parsed = parser(body)
            if (parsed.items.isNotEmpty()) emit(parsed.items)
            if (page >= parsed.totalPages) break
            page++
            delay(PAGE_DELAY_MS)
        }
    }
}
