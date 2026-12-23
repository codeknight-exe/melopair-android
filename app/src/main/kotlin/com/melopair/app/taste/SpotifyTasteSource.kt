package com.melopair.app.taste

import com.melopair.app.network.MeloPairNetwork
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException

/**
 * Spotify adapter. The access token is supplied by a provider so token storage and
 * the OAuth UI stay outside the source (they are device-only and encrypted).
 */
class SpotifyTasteSource(
    private val accessTokenProvider: suspend () -> String?,
    private val client: OkHttpClient = MeloPairNetwork.okHttpClient
) : TasteSource {

    companion object {
        private const val API = "https://api.spotify.com/v1"
        private const val MAX_PAGES = 4
        private const val PAGE_DELAY_MS = 300L
    }

    override val id: TasteSourceId = TasteSourceId.SPOTIFY

    override suspend fun collect(
        request: TasteImportRequest,
        emit: suspend (List<RawTasteItem>) -> Unit
    ) {
        val token = accessTokenProvider()?.takeIf { it.isNotBlank() }
            ?: throw IllegalStateException("Spotify is not connected")
        withContext(Dispatchers.IO) {
            fetchPages("$API/me/tracks?limit=50", token, SpotifyParser::parseSavedTracks, SpotifyParser::nextPageUrl, emit)
            fetchPages("$API/me/top/tracks?limit=50&time_range=medium_term", token, SpotifyParser::parseTopTracks, SpotifyParser::nextPageUrl, emit)
            fetchPages("$API/me/player/recently-played?limit=50", token, SpotifyParser::parseRecentlyPlayed, SpotifyParser::nextPageUrl, emit)
        }
    }

    private suspend fun fetchPages(
        startUrl: String,
        token: String,
        parse: (String) -> List<RawTasteItem>,
        nextUrl: (String) -> String?,
        emit: suspend (List<RawTasteItem>) -> Unit
    ) {
        var url: String? = startUrl
        var pages = 0
        while (url != null && pages < MAX_PAGES) {
            val body: String = client.newCall(
                Request.Builder()
                    .url(url)
                    .header("Authorization", "Bearer $token")
                    .build()
            ).execute().use { res ->
                when {
                    res.code == 401 -> throw IllegalStateException("Spotify session expired, reconnect your account")
                    res.code == 429 -> throw IOException("Spotify rate limit reached, try again later")
                    !res.isSuccessful -> throw IOException("Spotify request failed: HTTP ${res.code}")
                    else -> res.body?.string().orEmpty()
                }
            }
            val items = parse(body)
            if (items.isNotEmpty()) emit(items)
            url = nextUrl(body)
            pages++
            if (url != null) delay(PAGE_DELAY_MS)
        }
    }
}
