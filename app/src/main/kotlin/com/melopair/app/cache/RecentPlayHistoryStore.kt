package com.melopair.app.cache

import android.content.Context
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
import java.util.concurrent.ConcurrentHashMap

/**
 * Persists a FIFO ring buffer of the last 100 played videoIds and a per-seed
 * play count map in memory (loaded once on init) with debounced IO writes and
 * [flushNow] for lifecycle/process-death persistence.
 */
class RecentPlayHistoryStore(context: Context) {

    companion object {
        private const val PREFS_NAME = "melopair_recent_play_history"
        private const val KEY_RECENT_FIFO = "recent_fifo_json"
        private const val KEY_SEED_COUNTS = "seed_counts_json"
        private const val MAX_RECENT = 100
        private const val WRITE_DEBOUNCE_MS = 1500L
    }

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val recentFifo = ArrayDeque<Pair<String, Long>>(MAX_RECENT)
    private val seedCounts = ConcurrentHashMap<String, Int>()
    private val stateLock = Any()

    private val _historyVersion = MutableStateFlow(0L)
    val historyVersion: StateFlow<Long> = _historyVersion.asStateFlow()

    @OptIn(ExperimentalCoroutinesApi::class)
    private val ioDispatcher = Dispatchers.IO.limitedParallelism(1)
    private val writeScope = CoroutineScope(SupervisorJob() + ioDispatcher)
    private val writeLock = Any()
    private var pendingWriteJob: Job? = null
    @Volatile
    private var dirty = false

    init {
        loadFromPrefsOnce()
    }

    private fun loadFromPrefsOnce() {
        val rawFifo = prefs.getString(KEY_RECENT_FIFO, null)
        if (!rawFifo.isNullOrBlank()) {
            runCatching {
                val arr = JSONArray(rawFifo)
                synchronized(stateLock) {
                    for (i in 0 until arr.length()) {
                        val o = arr.getJSONObject(i)
                        val id = o.optString("id")
                        if (id.isNotBlank()) {
                            recentFifo.addLast(id to o.optLong("ts", 0L))
                        }
                    }
                    while (recentFifo.size > MAX_RECENT) {
                        recentFifo.removeFirst()
                    }
                }
            }
        }

        val rawSeeds = prefs.getString(KEY_SEED_COUNTS, null)
        if (!rawSeeds.isNullOrBlank()) {
            runCatching {
                val obj = JSONObject(rawSeeds)
                obj.keys().forEach { k ->
                    seedCounts[k] = obj.optInt(k, 0)
                }
            }
        }
    }

    fun recordPlayed(videoId: String) {
        val id = videoId.trim()
        if (id.isEmpty()) return
        synchronized(stateLock) {
            recentFifo.removeAll { it.first == id }
            recentFifo.addLast(id to System.currentTimeMillis())
            while (recentFifo.size > MAX_RECENT) {
                recentFifo.removeFirst()
            }
        }
        scheduleWrite()
        _historyVersion.value = _historyVersion.value + 1L
    }

    fun getRecentIds(): Set<String> = synchronized(stateLock) {
        recentFifo.map { it.first }.toSet()
    }

    fun getRecentTracksWithTimestamps(): List<Pair<String, Long>> = synchronized(stateLock) {
        recentFifo.reversed()
    }

    fun incrementSeedCount(videoId: String): Int {
        val id = videoId.trim()
        if (id.isEmpty()) return 0
        val next = seedCounts.compute(id) { _, existing -> (existing ?: 0) + 1 } ?: 1
        scheduleWrite()
        return next
    }

    fun flushNow() {
        synchronized(writeLock) {
            pendingWriteJob?.cancel()
            pendingWriteJob = null
            if (dirty) {
                persistSnapshotSync(useCommit = true)
            }
        }
    }

    private fun scheduleWrite() {
        synchronized(writeLock) {
            dirty = true
            pendingWriteJob?.cancel()
            pendingWriteJob = writeScope.launch {
                delay(WRITE_DEBOUNCE_MS)
                synchronized(writeLock) {
                    if (dirty) {
                        persistSnapshotSync(useCommit = false)
                    }
                }
            }
        }
    }

    private fun persistSnapshotSync(useCommit: Boolean) {
        val fifoSnapshot = synchronized(stateLock) { recentFifo.toList() }
        val arr = JSONArray()
        fifoSnapshot.forEach { (vid, ts) ->
            arr.put(JSONObject().apply {
                put("id", vid)
                put("ts", ts)
            })
        }

        val seedsObj = JSONObject()
        seedCounts.forEach { (k, v) ->
            seedsObj.put(k, v)
        }

        val editor = prefs.edit()
            .putString(KEY_RECENT_FIFO, arr.toString())
            .putString(KEY_SEED_COUNTS, seedsObj.toString())
        if (useCommit) {
            editor.commit()
        } else {
            editor.apply()
        }
        dirty = false
    }
}
