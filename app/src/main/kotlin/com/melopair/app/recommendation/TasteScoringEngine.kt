package com.melopair.app.recommendation

import android.content.Context
import com.melopair.app.model.Track
import com.melopair.app.taste.TastePrior
import com.melopair.app.taste.TasteProfileVector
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
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

/**
 * Spotify-Style Local Behavioral Scoring Engine.
 *
 * Tracks per-song (max 500) and per-artist (max 200) play/completion/skip signals
 * in memory (loaded once from SharedPreferences on init) and debounces JSON persistence
 * onto a single-threaded IO coroutine, with [flushNow] for lifecycle/process-death safety.
 */
class TasteScoringEngine(context: Context) {

    companion object {
        private const val PREFS = "melopair_taste_scoring"
        private const val KEY_TRACKS = "tracks_json"
        private const val KEY_ARTISTS = "artists_json"
        private const val MAX_TRACKS = 500
        private const val MAX_ARTISTS = 200
        private const val WRITE_DEBOUNCE_MS = 1500L
    }

    private data class TrackSignal(
        @Volatile var lastPlayedAtMs: Long = 0L,
        @Volatile var playCount: Int = 0,
        @Volatile var completedCount: Int = 0,
        @Volatile var earlySkipCount: Int = 0,
        @Volatile var lastSkipAtMs: Long = 0L
    )

    private data class ArtistSignal(
        @Volatile var completedCount: Int = 0,
        @Volatile var earlySkipCount: Int = 0,
        @Volatile var likedCount: Int = 0,
        @Volatile var lastTouchedAtMs: Long = 0L
    )

    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val trackSignals = ConcurrentHashMap<String, TrackSignal>()
    private val artistSignals = ConcurrentHashMap<String, ArtistSignal>()

    private val _signalsVersion = MutableStateFlow(0L)
    val signalsVersion: StateFlow<Long> = _signalsVersion.asStateFlow()

    @Volatile
    private var tastePrior: TasteProfileVector? = null

    /** Seeds ranking with an imported taste profile; null clears it. */
    fun setTastePrior(vector: TasteProfileVector?) {
        tastePrior = vector
    }

    fun getTastePrior(): TasteProfileVector? = tastePrior

    data class TrackSignalSnapshot(
        val videoId: String,
        val lastPlayedAtMs: Long,
        val playCount: Int,
        val completedCount: Int,
        val earlySkipCount: Int
    )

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
        val tracksJson = loadJsonMap(KEY_TRACKS)
        tracksJson.keys().forEach { id ->
            tracksJson.optJSONObject(id)?.let { o ->
                trackSignals[id] = TrackSignal(
                    lastPlayedAtMs = o.optLong("lastPlayedAtMs", 0L),
                    playCount = o.optInt("playCount", 0),
                    completedCount = o.optInt("completedCount", 0),
                    earlySkipCount = o.optInt("earlySkipCount", 0),
                    lastSkipAtMs = o.optLong("lastSkipAtMs", 0L)
                )
            }
        }

        val artistsJson = loadJsonMap(KEY_ARTISTS)
        artistsJson.keys().forEach { artist ->
            artistsJson.optJSONObject(artist)?.let { o ->
                artistSignals[artist] = ArtistSignal(
                    completedCount = o.optInt("completedCount", 0),
                    earlySkipCount = o.optInt("earlySkipCount", 0),
                    likedCount = o.optInt("likedCount", 0),
                    lastTouchedAtMs = o.optLong("lastTouchedAtMs", 0L)
                )
            }
        }
    }

    fun recordCompletion(track: Track) {
        val id = track.effectiveId
        if (id.isBlank()) return
        val tSig = trackSignals.getOrPut(id) { TrackSignal() }
        tSig.lastPlayedAtMs = System.currentTimeMillis()
        tSig.playCount += 1
        tSig.completedCount += 1
        enforceTrackCap()

        val artistKey = track.artist.trim().lowercase()
        if (artistKey.isNotBlank()) {
            val aSig = artistSignals.getOrPut(artistKey) { ArtistSignal() }
            aSig.completedCount += 1
            aSig.lastTouchedAtMs = System.currentTimeMillis()
            enforceArtistCap()
        }
        scheduleWrite()
        _signalsVersion.value = _signalsVersion.value + 1L
    }

    fun recordEarlySkip(track: Track) {
        val id = track.effectiveId
        if (id.isBlank()) return
        val now = System.currentTimeMillis()
        val tSig = trackSignals.getOrPut(id) { TrackSignal() }
        tSig.lastPlayedAtMs = now
        tSig.playCount += 1
        tSig.earlySkipCount += 1
        tSig.lastSkipAtMs = now
        enforceTrackCap()

        val artistKey = track.artist.trim().lowercase()
        if (artistKey.isNotBlank()) {
            val aSig = artistSignals.getOrPut(artistKey) { ArtistSignal() }
            aSig.earlySkipCount += 1
            aSig.lastTouchedAtMs = now
            enforceArtistCap()
        }
        scheduleWrite()
        _signalsVersion.value = _signalsVersion.value + 1L
    }

    /** Explicit "less like this": weighs more than an inferred early skip. */
    fun recordExplicitDislike(track: Track) {
        val id = track.effectiveId
        if (id.isBlank()) return
        val now = System.currentTimeMillis()
        val tSig = trackSignals.getOrPut(id) { TrackSignal() }
        tSig.lastPlayedAtMs = now
        tSig.earlySkipCount += 2
        tSig.lastSkipAtMs = now
        enforceTrackCap()

        val artistKey = track.artist.trim().lowercase()
        if (artistKey.isNotBlank()) {
            val aSig = artistSignals.getOrPut(artistKey) { ArtistSignal() }
            aSig.earlySkipCount += 1
            aSig.lastTouchedAtMs = now
            enforceArtistCap()
        }
        scheduleWrite()
        _signalsVersion.value = _signalsVersion.value + 1L
    }

    fun rankAndDiversify(
        candidates: List<Track>,
        activeQueueIds: Set<String>,
        seedArtist: String,
        /** Changes the order between replays of the same seed; same rotation = same list. */
        rotation: Int = 0
    ): List<Track> {
        val now = System.currentTimeMillis()

        // Deduplicate by videoId and normalized title+artist
        val seenKeys = HashSet<String>()
        val deduped = candidates.filter { track ->
            val id = track.effectiveId
            val normKey = "${track.title.trim().lowercase()}|${track.artist.trim().lowercase()}"
            id.isNotBlank() && !activeQueueIds.contains(id) && seenKeys.add(id) && seenKeys.add(normKey)
        }

        val scored = deduped.map { track ->
            val tSig = trackSignals[track.effectiveId]
            val aSig = artistSignals[track.artist.trim().lowercase()]
            track to TasteRanker.score(
                signals = TasteRanker.Signals(
                    lastPlayedAtMs = tSig?.lastPlayedAtMs ?: 0L,
                    playCount = tSig?.playCount ?: 0,
                    earlySkipCount = tSig?.earlySkipCount ?: 0,
                    lastSkipAtMs = tSig?.lastSkipAtMs ?: 0L,
                    artistSkipCount = aSig?.earlySkipCount ?: 0,
                    artistCompletedCount = aSig?.completedCount ?: 0,
                    artistLikedCount = aSig?.likedCount ?: 0
                ),
                seedArtist = seedArtist,
                artist = track.artist,
                trackId = track.effectiveId,
                prior = tastePrior,
                nowMs = now,
                salt = rotation
            )
        }.sortedByDescending { it.second }.map { it.first }

        // Enforce Artist Spacing: no two tracks by same primary artist within 3 slots
        if (scored.size < 6) return scored
        val result = ArrayList<Track>(scored.size)
        val pool = scored.toMutableList()
        while (pool.isNotEmpty()) {
            val recentArtists = result.takeLast(3).map { it.artist.trim().lowercase() }.toSet()
            val pickIdx = pool.indexOfFirst { it.artist.trim().lowercase() !in recentArtists }
                .let { if (it >= 0) it else 0 }
            result.add(pool.removeAt(pickIdx))
        }
        return result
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
        val tracksJson = JSONObject()
        trackSignals.entries.take(MAX_TRACKS).forEach { (id, sig) ->
            tracksJson.put(id, JSONObject().apply {
                put("lastPlayedAtMs", sig.lastPlayedAtMs)
                put("playCount", sig.playCount)
                put("completedCount", sig.completedCount)
                put("earlySkipCount", sig.earlySkipCount)
                put("lastSkipAtMs", sig.lastSkipAtMs)
            })
        }

        val artistsJson = JSONObject()
        artistSignals.entries.take(MAX_ARTISTS).forEach { (artist, sig) ->
            artistsJson.put(artist, JSONObject().apply {
                put("completedCount", sig.completedCount)
                put("earlySkipCount", sig.earlySkipCount)
                put("likedCount", sig.likedCount)
                put("lastTouchedAtMs", sig.lastTouchedAtMs)
            })
        }

        val editor = prefs.edit()
            .putString(KEY_TRACKS, tracksJson.toString())
            .putString(KEY_ARTISTS, artistsJson.toString())
        if (useCommit) {
            editor.commit()
        } else {
            editor.apply()
        }
        dirty = false
    }

    private fun enforceTrackCap() {
        if (trackSignals.size <= MAX_TRACKS) return
        val toRemove = trackSignals.entries
            .sortedBy { it.value.lastPlayedAtMs }
            .take(trackSignals.size - MAX_TRACKS)
            .map { it.key }
        toRemove.forEach { trackSignals.remove(it) }
    }

    private fun enforceArtistCap() {
        if (artistSignals.size <= MAX_ARTISTS) return
        val excess = artistSignals.size - MAX_ARTISTS
        // Evict the least recently touched artist, not an arbitrary one.
        artistSignals.entries
            .sortedBy { it.value.lastTouchedAtMs }
            .take(excess)
            .forEach { artistSignals.remove(it.key) }
    }

    fun getPlayedTrackIds(): Set<String> =
        trackSignals.entries.asSequence()
            .filter { it.value.playCount > 0 || it.value.completedCount > 0 }
            .map { it.key }
            .toSet()

    fun getPositiveAffinityArtists(): Set<String> {
        val result = LinkedHashSet<String>()
        artistSignals.forEach { (artist, sig) ->
            val score = sig.completedCount + (sig.likedCount * 2) - sig.earlySkipCount
            if (score > 0 && artist.isNotBlank()) {
                result.add(artist)
                SearchRanker.splitArtistTokens(artist).forEach { result.add(it) }
            }
        }
        TastePrior.artists(tastePrior).forEach { result.add(it) }
        return result
    }

    fun getTopAffinityArtists(limit: Int = 5): List<String> {
        val fromBehavior = artistSignals.entries
            .map { (artist, sig) ->
                artist to (sig.completedCount + (sig.likedCount * 2) - sig.earlySkipCount)
            }
            .filter { it.second > 0 && it.first.isNotBlank() }
            .sortedByDescending { it.second }
            .map { it.first }
        return (fromBehavior + TastePrior.artists(tastePrior)).distinct().take(limit)
    }

    fun getTrackSignalSnapshots(): Map<String, TrackSignalSnapshot> {
        return trackSignals.entries.associate { (id, sig) ->
            id to TrackSignalSnapshot(
                videoId = id,
                lastPlayedAtMs = sig.lastPlayedAtMs,
                playCount = sig.playCount,
                completedCount = sig.completedCount,
                earlySkipCount = sig.earlySkipCount
            )
        }
    }

    fun getArtistAffinityScore(artist: String): Float {
        if (artist.isBlank()) return 0f
        val tokens = listOf(artist.trim().lowercase()) + SearchRanker.splitArtistTokens(artist)
        var best = 0f
        tokens.distinct().forEach { tok ->
            val sig = artistSignals[tok] ?: return@forEach
            val s = (sig.completedCount * 10f) + (sig.likedCount * 15f) - (sig.earlySkipCount * 25f)
            if (tok == artist.trim().lowercase() || kotlin.math.abs(s) > kotlin.math.abs(best)) {
                best = s
            }
        }
        return best
    }

    fun isEarlySkipped(track: Track): Boolean {
        val tSig = trackSignals[track.effectiveId]
        if (tSig != null && tSig.earlySkipCount > tSig.completedCount) return true
        return getArtistAffinityScore(track.artist) < -20f
    }

    private fun loadJsonMap(key: String): JSONObject = runCatching {
        JSONObject(prefs.getString(key, "{}") ?: "{}")
    }.getOrElse { JSONObject() }
}
