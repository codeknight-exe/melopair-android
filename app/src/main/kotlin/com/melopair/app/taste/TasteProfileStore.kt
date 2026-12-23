package com.melopair.app.taste

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Holds the current taste vector for the recommender. JSON is the source of truth in
 * storage; the parsed vector is cached for cheap reads from the UI/feed.
 *
 * Imported taste is a prior that must fade: [load] applies the weekly decay for the
 * time elapsed since the profile was last written, so a months-old import no longer
 * drowns out what the user actually plays. Decay is by elapsed time (a conservative
 * approximation of "weeks of listening") and is persisted once it crosses a week.
 */
class TasteProfileStore(
    private val store: TasteStore,
    private val nowMs: () -> Long = { System.currentTimeMillis() }
) {

    companion object {
        private const val WEEK_MS = 7L * 24 * 60 * 60 * 1000
    }

    private val _vector = MutableStateFlow<TasteProfileVector?>(null)
    val vector: StateFlow<TasteProfileVector?> = _vector.asStateFlow()

    suspend fun load() {
        val stored = store.loadProfile()
        val vector = stored?.let { TasteProfileVector.fromJson(it.vectorJson) }
        if (vector != null && stored != null) {
            val weeks = (nowMs() - stored.updatedAtMs).coerceAtLeast(0L).toDouble() / WEEK_MS
            if (weeks >= 1.0) {
                val decayed = TasteProfileBuilder.decay(vector, weeks)
                store.saveProfile(
                    TasteProfile(
                        version = decayed.version,
                        vectorJson = decayed.toJson(),
                        updatedAtMs = nowMs()
                    )
                )
                _vector.value = decayed
                return
            }
        }
        _vector.value = vector
    }

    suspend fun save(vector: TasteProfileVector) {
        store.saveProfile(
            TasteProfile(
                version = vector.version,
                vectorJson = vector.toJson(),
                updatedAtMs = nowMs()
            )
        )
        _vector.value = vector
    }

    /** Applies [weeks] of real listening to the stored profile and persists the result. */
    suspend fun decay(weeks: Double) {
        val current = _vector.value ?: return
        val decayed = TasteProfileBuilder.decay(current, weeks)
        if (decayed != current) save(decayed)
    }

    suspend fun clear() {
        store.deleteAll()
        _vector.value = null
    }
}
