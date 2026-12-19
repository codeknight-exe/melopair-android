package com.melopair.app.recommendation

import android.content.Context
import android.util.Log
import com.melopair.app.innertube.InnerTubeAudioPlugin
import com.melopair.app.model.Track
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * MeloPair RVX-Style Auto-Radio & Continuous Queue Engine.
 * 
 * Generates continuous audio-only recommendations using YouTube Music's
 * `RDAMVM<videoId>` radio endpoint, strictly preserving acoustic gradient ordering
 * and eliminating unrelated remix/mashup pollution.
 */
class AiRecommendationHelper(
    private val context: Context,
    private val innerTubePlugin: InnerTubeAudioPlugin
) {

    companion object {
        private const val TAG = "AiRecommendationHelper"
        private const val NORMAL_BATCH_SIZE = 12
        private const val LITE_BATCH_SIZE = 6

        private val REMIX_PATTERN = Regex("\\b(remix|mashup|slowed(\\s*\\+\\s*reverb)?|sped up|bass boosted|nightcore)\\b", RegexOption.IGNORE_CASE)

        fun normalizeKey(track: Track): String {
            val cleanTitle = track.title.lowercase().replace(Regex("[^\\p{L}\\p{N}]", RegexOption.IGNORE_CASE), "").trim()
            val cleanArtist = track.artist.lowercase().replace(Regex("[^\\p{L}\\p{N}]", RegexOption.IGNORE_CASE), "").trim()
            return "${cleanTitle}__${cleanArtist}"
        }
    }

    suspend fun getRadioQueue(
        seedVideoId: String,
        seedArtist: String = "",
        seedTitle: String = "",
        excludeIds: Set<String> = emptySet(),
        isLiteMode: Boolean = false
    ): List<Track> = withContext(Dispatchers.IO) {
        if (seedVideoId.isBlank()) return@withContext emptyList()

        val limit = if (isLiteMode) LITE_BATCH_SIZE else NORMAL_BATCH_SIZE
        try {
            Log.d(TAG, "Fetching radio queue for seed $seedVideoId ('$seedTitle' by '$seedArtist') limit=$limit")
            val rawTracks = innerTubePlugin.getUpNextQueue(seedVideoId, seedArtist, seedTitle).toMutableList()

            val seenKeys = mutableSetOf<String>()
            val seedTrackKey = normalizeKey(Track(id = seedVideoId, videoId = seedVideoId, title = seedTitle, artist = seedArtist))
            seenKeys.add(seedTrackKey)

            val isSeedRemix = REMIX_PATTERN.containsMatchIn(seedTitle)

            // Deduplicate and filter candidates
            fun filterCandidates(tracks: List<Track>): List<Track> {
                val result = mutableListOf<Track>()
                for (track in tracks) {
                    val tid = track.effectiveId
                    if (tid.isBlank() || tid == seedVideoId || excludeIds.contains(tid)) continue
                    if (track.durationSec !in 45..900) continue

                    // If seed is an original song, filter out unauthorized remixes/mashups
                    if (!isSeedRemix && REMIX_PATTERN.containsMatchIn(track.title)) continue

                    val normKey = normalizeKey(track)
                    if (seenKeys.contains(normKey)) continue
                    seenKeys.add(normKey)
                    result.add(track)
                }
                return result
            }

            val filtered = filterCandidates(rawTracks).toMutableList()

            // If filtered tracks < limit, seamlessly paginate via YTM continuation token (NEVER broad artist search)
            if (filtered.size < limit) {
                val contToken = innerTubePlugin.lastRadioContinuationToken
                if (!contToken.isNullOrBlank()) {
                    Log.d(TAG, "Paginating via continuation token for seed $seedVideoId")
                    try {
                        val contTracks = innerTubePlugin.getNextContinuation(contToken)
                        val additional = filterCandidates(contTracks)
                        filtered.addAll(additional)
                    } catch (e: Exception) {
                        Log.w(TAG, "Continuation fetch failed: ${e.message}")
                    }
                }
            }

            // Apply artist diversity while preserving YTM's natural acoustic similarity gradient (NO random shuffling)
            val finalCurated = applyDiversity(filtered, limit)

            Log.i(TAG, "Curated ${finalCurated.size} acoustic-gradient radio tracks for seed $seedVideoId")
            finalCurated
        } catch (e: Exception) {
            Log.e(TAG, "Failed generating radio queue: ${e.message}", e)
            emptyList()
        }
    }

    private fun applyDiversity(tracks: List<Track>, limit: Int): List<Track> {
        if (tracks.isEmpty()) return emptyList()

        val artistCounts = mutableMapOf<String, Int>()
        val result = mutableListOf<Track>()

        // Maintain exact acoustic similarity order, capping max 3 tracks per artist
        for (track in tracks) {
            val normArtist = track.artist.lowercase().trim()
            val count = artistCounts.getOrDefault(normArtist, 0)
            if (count < 3 || normArtist.isBlank()) {
                artistCounts[normArtist] = count + 1
                result.add(track)
                if (result.size >= limit) break
            }
        }

        // Backfill remaining in order if artist caps restricted total below limit
        if (result.size < limit && tracks.size > result.size) {
            val resultIds = result.map { it.effectiveId }.toSet()
            for (track in tracks) {
                if (!resultIds.contains(track.effectiveId)) {
                    result.add(track)
                    if (result.size >= limit) break
                }
            }
        }

        return result
    }
}
