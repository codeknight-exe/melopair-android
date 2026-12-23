package com.melopair.app.innertube

import android.util.Log
import com.google.gson.JsonParser
import com.melopair.app.model.Track
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

data class RelatedPools(
    val similarSongs: List<Track> = emptyList(),
    val recommendedPlaylistIds: List<String> = emptyList(),
    val similarArtistIds: List<String> = emptyList()
)

/**
 * InnerTube Related Tab (MPTRt_) Harvester for the Hybrid Queue Engine.
 */
class RelatedGraphRadioFetcher(
    private val plugin: InnerTubeAudioPlugin,
    private val client: OkHttpClient,
    private val visitorSessionManager: VisitorSessionManager
) {
    companion object {
        private const val TAG = "MeloPairRadio"
        private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
    }

    suspend fun fetchHybridRadioPool(
        seedVideoId: String,
        seedArtist: String,
        seedTitle: String,
        rotationIndex: Int
    ): List<Track> = coroutineScope {
        visitorSessionManager.ensureFreshVisitorData()

        val rdamvmDeferred = async(Dispatchers.IO) {
            plugin.getUpNextQueue(seedVideoId, seedArtist, seedTitle)
        }
        val relatedDeferred = async(Dispatchers.IO) {
            val relatedId = fetchRelatedBrowseId(seedVideoId)
            Log.d(TAG, "relatedBrowseId=$relatedId for seed=$seedVideoId (rotation=$rotationIndex)")
            if (relatedId != null) fetchRelatedPools(relatedId) else RelatedPools()
        }

        val rdamvmTracks = rdamvmDeferred.await()
        val pools = relatedDeferred.await()

        val playlistTracks = if (pools.recommendedPlaylistIds.isNotEmpty()) {
            val plIdx = rotationIndex % pools.recommendedPlaylistIds.size
            fetchPlaylistTracks(pools.recommendedPlaylistIds[plIdx], limit = 25)
        } else {
            emptyList()
        }

        Log.d(
            TAG,
            "Pools for '$seedTitle': rdamvm=${rdamvmTracks.size}, similar=${pools.similarSongs.size}, playlist=${playlistTracks.size}"
        )

        val blended = if (rotationIndex == 0) {
            (rdamvmTracks.take(9) + pools.similarSongs.take(10) + playlistTracks.take(7))
        } else {
            // Rotate the pool on every replay: RDAMVM returns the same graph every time,
            // so without this the same seed always produced the same Up Next.
            rotate(playlistTracks + pools.similarSongs + rdamvmTracks, rotationIndex * 5)
        }
        blended.distinctBy { it.effectiveId }
    }

    private fun <T> rotate(list: List<T>, amount: Int): List<T> {
        if (list.isEmpty()) return list
        val shift = ((amount % list.size) + list.size) % list.size
        return list.drop(shift) + list.take(shift)
    }

    private suspend fun fetchRelatedBrowseId(videoId: String): String? = withContext(Dispatchers.IO) {
        runCatching {
            val body = """{"context":{"client":{"clientName":"WEB_REMIX","clientVersion":"1.20260213.01.00"}},"videoId":"$videoId","isAudioOnly":true}"""
            val req = Request.Builder()
                .url("https://music.youtube.com/youtubei/v1/next")
                .post(body.toRequestBody(JSON_MEDIA))
                .header("Origin", "https://music.youtube.com")
                .apply {
                    visitorSessionManager.cachedVisitorData?.let { header("X-Goog-Visitor-Id", it) }
                }
                .build()
            val res = client.newCall(req).execute()
            val text = res.body?.string().orEmpty()
            res.close()
            val regex = Regex(""""browseId"\s*:\s*"(MPTRt_[^"]+)"""")
            regex.find(text)?.groupValues?.getOrNull(1)
        }.getOrNull()
    }

    suspend fun fetchRelatedPools(relatedBrowseId: String): RelatedPools = withContext(Dispatchers.IO) {
        runCatching {
            val body = """{"context":{"client":{"clientName":"WEB_REMIX","clientVersion":"1.20260213.01.00"}},"browseId":"$relatedBrowseId"}"""
            val req = Request.Builder()
                .url("https://music.youtube.com/youtubei/v1/browse")
                .post(body.toRequestBody(JSON_MEDIA))
                .header("Origin", "https://music.youtube.com")
                .apply {
                    visitorSessionManager.cachedVisitorData?.let { header("X-Goog-Visitor-Id", it) }
                }
                .build()
            val res = client.newCall(req).execute()
            val text = res.body?.string().orEmpty()
            res.close()

            val playlistIds = Regex(""""browseId"\s*:\s*"((?:VL|RDCLAK)[^"]+)"""")
                .findAll(text).map { it.groupValues[1] }.distinct().take(10).toList()
            val artistIds = Regex(""""browseId"\s*:\s*"(UC[^"]+)"""")
                .findAll(text).map { it.groupValues[1] }.distinct().take(10).toList()
            val songs = plugin.parseNextQueueJson(text, "")

            RelatedPools(
                similarSongs = songs,
                recommendedPlaylistIds = playlistIds,
                similarArtistIds = artistIds
            )
        }.getOrElse { RelatedPools() }
    }

    suspend fun fetchPlaylistTracks(playlistBrowseId: String, limit: Int = 25): List<Track> = withContext(Dispatchers.IO) {
        runCatching {
            val body = """{"context":{"client":{"clientName":"WEB_REMIX","clientVersion":"1.20260213.01.00"}},"browseId":"$playlistBrowseId"}"""
            val req = Request.Builder()
                .url("https://music.youtube.com/youtubei/v1/browse")
                .post(body.toRequestBody(JSON_MEDIA))
                .header("Origin", "https://music.youtube.com")
                .apply {
                    visitorSessionManager.cachedVisitorData?.let { header("X-Goog-Visitor-Id", it) }
                }
                .build()
            val res = client.newCall(req).execute()
            val text = res.body?.string().orEmpty()
            res.close()
            plugin.parseNextQueueJson(text, "").take(limit)
        }.getOrElse { emptyList() }
    }
}
