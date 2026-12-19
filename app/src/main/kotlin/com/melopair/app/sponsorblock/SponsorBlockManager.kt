package com.melopair.app.sponsorblock

import android.content.Context
import android.util.Log
import android.util.LruCache
import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonParser
import com.melopair.app.network.MeloPairNetwork
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.io.File
import java.util.concurrent.TimeUnit

data class SkipSegment(
    val category: String,
    val startSec: Float,
    val endSec: Float,
    val actionType: String = "skip"
)

/**
 * Ported from Echo-Music: SponsorBlock API integration for skipping
 * spoken intros, mid-song music video skits, and extended outros.
 */
class SponsorBlockManager(private val context: Context) {

    companion object {
        private const val TAG = "SponsorBlockManager"
        private const val BASE_URL = "https://sponsor.ajay.app/api/skipSegments"
        private const val CATEGORIES_PARAM =
            "[\"music_offtopic\",\"intro\",\"outro\",\"preview\",\"filler\"]"
        private const val CACHE_TTL_MS = 24 * 60 * 60 * 1000L // 24 Hours
    }

    private val gson = Gson()
    private val memoryCache = LruCache<String, List<SkipSegment>>(100)
    private val cacheDir = File(context.cacheDir, "sponsorblock_cache").apply { mkdirs() }

    @Volatile
    var isEnabled: Boolean = true

    @Volatile
    var isLiteMode: Boolean = false

    suspend fun getSkipSegments(videoId: String): List<SkipSegment> = withContext(Dispatchers.IO) {
        if (!isEnabled || videoId.isBlank()) return@withContext emptyList()

        // 1. Check in-memory cache
        val cached = memoryCache.get(videoId)
        if (cached != null) return@withContext cached

        // 2. Check disk cache
        val diskFile = File(cacheDir, "$videoId.json")
        if (diskFile.exists()) {
            try {
                val json = diskFile.readText()
                val segments = parseSegmentsJson(json)
                memoryCache.put(videoId, segments)
                return@withContext segments
            } catch (e: Exception) {
                diskFile.delete()
            }
        }

        // In Lite Mode, skip network call if not already cached to save data and battery
        if (isLiteMode) return@withContext emptyList()

        // 3. Network fetch from sponsor.ajay.app
        try {
            val url = "$BASE_URL?videoID=$videoId&categories=${CATEGORIES_PARAM}"
            val request = Request.Builder()
                .url(url)
                .header("User-Agent", "MeloPairAndroid/${com.melopair.app.BuildConfig.VERSION_NAME} (Linux; Android)")
                .header("Accept", "application/json")
                .build()

            MeloPairNetwork.okHttpClient.newBuilder()
                .connectTimeout(5, TimeUnit.SECONDS)
                .readTimeout(5, TimeUnit.SECONDS)
                .build()
                .newCall(request).execute().use { response ->
                    if (response.code == 404) {
                        // 404 means no skip segments submitted for this song - normal
                        val empty = emptyList<SkipSegment>()
                        memoryCache.put(videoId, empty)
                        diskFile.writeText("[]")
                        return@withContext empty
                    }

                    if (!response.isSuccessful) return@withContext emptyList()

                    val body = response.body?.string() ?: return@withContext emptyList()
                    val segments = parseSegmentsJson(body)
                    memoryCache.put(videoId, segments)
                    diskFile.writeText(body)
                    Log.d(TAG, "Loaded ${segments.size} SponsorBlock segments for $videoId")
                    return@withContext segments
                }
        } catch (e: Exception) {
            Log.w(TAG, "SponsorBlock request failed for $videoId: ${e.message}")
            emptyList()
        }
    }

    private fun parseSegmentsJson(json: String): List<SkipSegment> {
        val result = mutableListOf<SkipSegment>()
        try {
            val root = JsonParser.parseString(json)
            if (root.isJsonArray) {
                val arr = root.asJsonArray
                for (elem in arr) {
                    if (elem.isJsonObject) {
                        val obj = elem.asJsonObject
                        val category = obj.get("category")?.asString.orEmpty()
                        val actionType = obj.get("actionType")?.asString ?: "skip"
                        val segArr = obj.getAsJsonArray("segment")
                        if (segArr != null && segArr.size() >= 2) {
                            val start = segArr[0].asFloat
                            val end = segArr[1].asFloat
                            if (end > start) {
                                result.add(SkipSegment(category, start, end, actionType))
                            }
                        }
                    }
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed parsing SponsorBlock JSON: ${e.message}")
        }
        return result
    }

    /**
     * Determines if current position requires skipping.
     * Returns target seek timestamp in seconds, or null if no skip needed.
     */
    fun findSkipTarget(segments: List<SkipSegment>, currentSec: Float): SkipSegment? {
        if (segments.isEmpty()) return null
        for (seg in segments) {
            // If current playback is within segment (with 0.3s tolerance at start)
            if (currentSec >= (seg.startSec - 0.2f) && currentSec < (seg.endSec - 0.3f)) {
                return seg
            }
        }
        return null
    }
}
