package com.melopair.app.cache

import android.content.Context
import com.melopair.app.model.Track
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/**
 * Structured two-tier search history item:
 * - [QueryItem]: deduplicated search query with frecency counters.
 * - [TrackItem]: clicked song with full [Track] metadata for 0ms instant replay.
 */
sealed interface RecentSearchEntity {
    val id: String
    val useCount: Int
    val lastUsedAt: Long

    data class QueryItem(
        override val id: String,
        val query: String,
        override val useCount: Int = 1,
        override val lastUsedAt: Long = System.currentTimeMillis()
    ) : RecentSearchEntity

    data class TrackItem(
        override val id: String,
        val videoId: String,
        val title: String,
        val artist: String,
        val thumbnailUrl: String,
        val durationMs: Long,
        override val useCount: Int = 1,
        override val lastUsedAt: Long = System.currentTimeMillis()
    ) : RecentSearchEntity {
        fun toTrack(): Track {
            val durSec = (durationMs / 1000L).coerceAtLeast(0L)
            val durStr = if (durSec > 0L) "%d:%02d".format(durSec / 60, durSec % 60) else ""
            return Track(
                id = videoId,
                videoId = videoId,
                title = title,
                artist = artist,
                duration = durSec,
                durationSec = durSec,
                durationString = durStr,
                thumbnail = thumbnailUrl,
                artwork = thumbnailUrl,
                isSong = true,
                isVideo = false
            )
        }
    }
}

/**
 * Two-tier, frecency-ranked search history store backed by in-memory [StateFlow]
 * and debounced [SharedPreferences] persistence (capped at [MAX_ITEMS]).
 */
class SearchHistoryStore(context: Context) {

    companion object {
        private const val PREFS_NAME = "melopair_search_history_v2"
        private const val KEY_ITEMS_JSON = "history_items_json"
        private const val MAX_ITEMS = 30
        private const val WRITE_DEBOUNCE_MS = 400L
        private const val HALF_LIFE_HOURS = 24.0
    }

    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val stateLock = Any()
    private val itemsList = mutableListOf<RecentSearchEntity>()

    private val _historyItems = MutableStateFlow<List<RecentSearchEntity>>(emptyList())
    val historyItems: StateFlow<List<RecentSearchEntity>> = _historyItems.asStateFlow()

    @OptIn(ExperimentalCoroutinesApi::class)
    private val ioDispatcher = Dispatchers.IO.limitedParallelism(1)
    private val writeScope = CoroutineScope(SupervisorJob() + ioDispatcher)
    private val writeLock = Any()
    private var pendingWriteJob: Job? = null

    init {
        loadFromPrefsOnce()
    }

    private fun frecencyScore(item: RecentSearchEntity, nowMs: Long): Double {
        val ageHours = ((nowMs - item.lastUsedAt).coerceAtLeast(0L)) / 3_600_000.0
        val decay = 1.0 / (1.0 + ageHours / HALF_LIFE_HOURS)
        return item.useCount * decay
    }

    private fun sortAndTrimLocked(nowMs: Long = System.currentTimeMillis()) {
        itemsList.sortByDescending { frecencyScore(it, nowMs) }
        if (itemsList.size > MAX_ITEMS) {
            val trimmed = itemsList.take(MAX_ITEMS)
            itemsList.clear()
            itemsList.addAll(trimmed)
        }
        _historyItems.value = itemsList.toList()
    }

    fun recordQuery(rawQuery: String) {
        val clean = rawQuery.replace("\n", " ").trim()
        if (clean.isEmpty()) return
        val key = clean.lowercase()
        val now = System.currentTimeMillis()

        synchronized(stateLock) {
            val existingIdx = itemsList.indexOfFirst { it is RecentSearchEntity.QueryItem && it.id == key }
            if (existingIdx >= 0) {
                val existing = itemsList[existingIdx] as RecentSearchEntity.QueryItem
                itemsList[existingIdx] = existing.copy(
                    query = clean,
                    useCount = existing.useCount + 1,
                    lastUsedAt = now
                )
            } else {
                itemsList.add(
                    RecentSearchEntity.QueryItem(
                        id = key,
                        query = clean,
                        useCount = 1,
                        lastUsedAt = now
                    )
                )
            }
            sortAndTrimLocked(now)
        }
        scheduleWrite()
    }

    fun recordClickedTrack(track: Track) {
        val vid = track.effectiveId.trim()
        if (vid.isEmpty() || track.title.isBlank()) return
        val now = System.currentTimeMillis()
        val durationMs = (track.durationSec.takeIf { it > 0L } ?: track.duration).coerceAtLeast(0L) * 1000L

        synchronized(stateLock) {
            val existingIdx = itemsList.indexOfFirst { it is RecentSearchEntity.TrackItem && it.id == vid }
            if (existingIdx >= 0) {
                val existing = itemsList[existingIdx] as RecentSearchEntity.TrackItem
                itemsList[existingIdx] = existing.copy(
                    title = track.title,
                    artist = track.artist,
                    thumbnailUrl = track.effectiveArtwork.ifBlank { existing.thumbnailUrl },
                    durationMs = if (durationMs > 0L) durationMs else existing.durationMs,
                    useCount = existing.useCount + 1,
                    lastUsedAt = now
                )
            } else {
                itemsList.add(
                    RecentSearchEntity.TrackItem(
                        id = vid,
                        videoId = vid,
                        title = track.title,
                        artist = track.artist,
                        thumbnailUrl = track.effectiveArtwork,
                        durationMs = durationMs,
                        useCount = 1,
                        lastUsedAt = now
                    )
                )
            }
            sortAndTrimLocked(now)
        }
        scheduleWrite()
    }

    /**
     * 0ms in-memory prefix + fuzzy/token filter.
     * Matching [RecentSearchEntity.TrackItem]s are surfaced first, followed by matching [RecentSearchEntity.QueryItem]s.
     */
    fun filterMatching(rawPrefix: String): List<RecentSearchEntity> {
        val q = rawPrefix.trim().lowercase()
        val snapshot = _historyItems.value
        if (q.isEmpty()) return snapshot

        val tokens = q.split(Regex("\\s+")).filter { it.isNotEmpty() }
        val now = System.currentTimeMillis()

        data class ScoredMatch(val item: RecentSearchEntity, val matchTier: Int, val frecency: Double)

        return snapshot.mapNotNull { item ->
            val fields = when (item) {
                is RecentSearchEntity.TrackItem -> listOf(item.title.lowercase(), item.artist.lowercase())
                is RecentSearchEntity.QueryItem -> listOf(item.query.lowercase())
            }
            val joined = fields.joinToString(" ")
            val isPrefix = fields.any { it.startsWith(q) }
            val isSubstring = fields.any { it.contains(q) }
            val isAllTokens = tokens.isNotEmpty() && tokens.all { tok -> joined.contains(tok) }

            if (!isPrefix && !isSubstring && !isAllTokens) return@mapNotNull null

            val tier = when {
                item is RecentSearchEntity.TrackItem && isPrefix -> 5
                item is RecentSearchEntity.TrackItem && isSubstring -> 4
                item is RecentSearchEntity.TrackItem && isAllTokens -> 3
                isPrefix -> 2
                isSubstring -> 1
                else -> 0
            }
            ScoredMatch(item, tier, frecencyScore(item, now))
        }.sortedWith(
            compareByDescending<ScoredMatch> { it.matchTier }
                .thenByDescending { it.frecency }
        ).map { it.item }
    }

    fun removeItem(id: String) {
        synchronized(stateLock) {
            itemsList.removeAll { it.id == id }
            _historyItems.value = itemsList.toList()
        }
        scheduleWrite()
    }

    fun clearAll() {
        synchronized(stateLock) {
            itemsList.clear()
            _historyItems.value = emptyList()
        }
        scheduleWrite()
    }

    private fun loadFromPrefsOnce() {
        val raw = prefs.getString(KEY_ITEMS_JSON, null) ?: return
        runCatching {
            val arr = JSONArray(raw)
            val loaded = mutableListOf<RecentSearchEntity>()
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                when (obj.optString("type")) {
                    "track" -> {
                        val vid = obj.optString("videoId")
                        val title = obj.optString("title")
                        if (vid.isNotBlank() && title.isNotBlank()) {
                            loaded.add(
                                RecentSearchEntity.TrackItem(
                                    id = vid,
                                    videoId = vid,
                                    title = title,
                                    artist = obj.optString("artist", "Artist"),
                                    thumbnailUrl = obj.optString("thumbnailUrl", ""),
                                    durationMs = obj.optLong("durationMs", 0L),
                                    useCount = obj.optInt("useCount", 1).coerceAtLeast(1),
                                    lastUsedAt = obj.optLong("lastUsedAt", 0L)
                                )
                            )
                        }
                    }
                    "query" -> {
                        val query = obj.optString("query")
                        if (query.isNotBlank()) {
                            loaded.add(
                                RecentSearchEntity.QueryItem(
                                    id = query.trim().lowercase(),
                                    query = query.trim(),
                                    useCount = obj.optInt("useCount", 1).coerceAtLeast(1),
                                    lastUsedAt = obj.optLong("lastUsedAt", 0L)
                                )
                            )
                        }
                    }
                }
            }
            synchronized(stateLock) {
                itemsList.clear()
                itemsList.addAll(loaded)
                sortAndTrimLocked()
            }
        }
    }

    private fun scheduleWrite() {
        synchronized(writeLock) {
            pendingWriteJob?.cancel()
            pendingWriteJob = writeScope.launch {
                delay(WRITE_DEBOUNCE_MS)
                persistNow()
            }
        }
    }

    private fun persistNow() {
        val snapshot = synchronized(stateLock) { itemsList.toList() }
        val arr = JSONArray()
        for (item in snapshot) {
            val obj = JSONObject()
            when (item) {
                is RecentSearchEntity.TrackItem -> {
                    obj.put("type", "track")
                    obj.put("videoId", item.videoId)
                    obj.put("title", item.title)
                    obj.put("artist", item.artist)
                    obj.put("thumbnailUrl", item.thumbnailUrl)
                    obj.put("durationMs", item.durationMs)
                    obj.put("useCount", item.useCount)
                    obj.put("lastUsedAt", item.lastUsedAt)
                }
                is RecentSearchEntity.QueryItem -> {
                    obj.put("type", "query")
                    obj.put("query", item.query)
                    obj.put("useCount", item.useCount)
                    obj.put("lastUsedAt", item.lastUsedAt)
                }
            }
            arr.put(obj)
        }
        prefs.edit().putString(KEY_ITEMS_JSON, arr.toString()).apply()
    }
}
