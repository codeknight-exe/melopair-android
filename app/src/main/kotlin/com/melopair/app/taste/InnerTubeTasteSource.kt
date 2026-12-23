package com.melopair.app.taste

import com.google.gson.JsonObject
import com.melopair.app.network.MeloPairNetwork
import com.melopair.app.network.PlayerClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException

/**
 * Opt-in YouTube Music import using the signed-in web session captured on this device.
 *
 * Runs only when explicitly requested, pages slowly, and never leaves the device
 * except as normal YouTube Music API calls. Cookies come from [InnerTubeCookieStore].
 */
class InnerTubeTasteSource(
    private val sessionProvider: () -> InnerTubeCookieStore.Session?,
    private val client: OkHttpClient = MeloPairNetwork.okHttpClient
) : TasteSource {

    companion object {
        private const val BROWSE_URL =
            "https://music.youtube.com/youtubei/v1/browse?prettyPrint=false"
        private const val CLIENT_VERSION = "1.20260213.01.00"
        private const val MAX_PAGES = 8
        private const val PAGE_DELAY_MS = 450L
        private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()

        const val LIKED_SHELF = "FEmusic_liked_videos"
        const val HISTORY_SHELF = "FEmusic_history"
    }

    override val id: TasteSourceId = TasteSourceId.YTM_INNERTUBE

    override suspend fun collect(
        request: TasteImportRequest,
        emit: suspend (List<RawTasteItem>) -> Unit
    ) {
        val session = sessionProvider()
            ?: throw IllegalStateException("YouTube Music is not connected")
        withContext(Dispatchers.IO) {
            importShelf(session, LIKED_SHELF, context = "liked", weight = TasteWeights.LIKED, emit = emit)
            importShelf(session, HISTORY_SHELF, context = "history", weight = TasteWeights.HISTORY, emit = emit)
        }
    }

    private suspend fun importShelf(
        session: InnerTubeCookieStore.Session,
        browseId: String,
        context: String,
        weight: Double,
        emit: suspend (List<RawTasteItem>) -> Unit
    ) {
        var payload = basePayload(session).apply { addProperty("browseId", browseId) }
        var page = 0
        while (page < MAX_PAGES) {
            val raw = post(session, payload.toString())
            val items = InnerTubeLibraryParser.parseItems(raw)
            if (items.isNotEmpty()) {
                emit(
                    items.map {
                        RawTasteItem(
                            source = TasteSourceId.YTM_INNERTUBE,
                            sourceId = it.videoId,
                            title = it.title,
                            artist = it.artist,
                            durationMs = it.durationMs,
                            context = context,
                            weight = weight
                        )
                    }
                )
            }
            val token = InnerTubeLibraryParser.continuationToken(raw) ?: break
            payload = basePayload(session).apply { addProperty("continuation", token) }
            page++
            delay(PAGE_DELAY_MS)
        }
    }

    private fun basePayload(session: InnerTubeCookieStore.Session): JsonObject =
        JsonObject().apply {
            add(
                "context",
                JsonObject().apply {
                    add(
                        "client",
                        JsonObject().apply {
                            addProperty("clientName", "WEB_REMIX")
                            addProperty("clientVersion", CLIENT_VERSION)
                            addProperty("hl", "en")
                            addProperty("gl", "IN")
                            if (session.visitorData.isNotBlank()) {
                                addProperty("visitorData", session.visitorData)
                            }
                        }
                    )
                    add("user", JsonObject())
                }
            )
        }

    private fun post(session: InnerTubeCookieStore.Session, body: String): String {
        val request = Request.Builder()
            .url(BROWSE_URL)
            .post(body.toRequestBody(JSON_MEDIA))
            .header("Cookie", session.cookieHeader)
            .header("Authorization", SapisidHash.authorizationHeader(session.sapisid))
            .header("X-Origin", SapisidHash.ORIGIN)
            .header("X-Goog-AuthUser", "0")
            .header("User-Agent", PlayerClient.WEB_REMIX.userAgent)
            .apply {
                if (session.visitorData.isNotBlank()) {
                    header("X-Goog-Visitor-Id", session.visitorData)
                }
            }
            .build()

        client.newCall(request).execute().use { response ->
            when {
                response.code == 401 || response.code == 403 ->
                    throw IllegalStateException("YouTube Music session expired, sign in again")
                !response.isSuccessful ->
                    throw IOException("YouTube Music browse failed: HTTP ${response.code}")
                else -> return response.body?.string().orEmpty()
            }
        }
    }
}
