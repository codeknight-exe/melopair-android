package com.melopair.app.taste

import com.google.gson.Gson
import java.util.Locale

/** One matched item about to influence the profile. */
data class TasteSignal(
    val trackId: String,
    val title: String,
    val artist: String,
    val baseWeight: Double,
    val playedAtMs: Long? = null
)

/**
 * The recommender seed. Distributions are normalized (sum 1) and [influence] is the
 * single multiplier that decays as the user actually listens inside MeloPair.
 */
data class TasteProfileVector(
    val version: Int = TasteProfileBuilder.VERSION,
    val influence: Double = 1.0,
    val artists: Map<String, Double> = emptyMap(),
    val tracks: Map<String, Double> = emptyMap(),
    val generatedAtMs: Long = 0L,
    val itemCount: Int = 0
) {
    fun toJson(): String = Gson().toJson(this)

    companion object {
        fun fromJson(raw: String): TasteProfileVector? = runCatching {
            Gson().fromJson(raw, TasteProfileVector::class.java)
        }.getOrNull()?.takeIf { it.version == TasteProfileBuilder.VERSION }
    }
}

/**
 * Aggregates imported signals into a compact taste vector.
 *
 * Weighting follows the plan: the source already supplies the base weight (liked 3.0,
 * playlist 2.0, repeat log-capped, history 1.0) and history entries fade with the
 * 60-day half-life before they are counted.
 */
object TasteProfileBuilder {

    const val VERSION = 1
    private const val MAX_TRACKS = 200

    fun build(signals: List<TasteSignal>, nowMs: Long = System.currentTimeMillis()): TasteProfileVector {
        val artistAcc = mutableMapOf<String, Double>()
        val trackAcc = mutableMapOf<String, Double>()

        for (signal in signals) {
            if (signal.trackId.isBlank() || signal.baseWeight <= 0.0) continue
            val recency = signal.playedAtMs?.let { playedAt ->
                val ageDays = (nowMs - playedAt).coerceAtLeast(0L) / 86_400_000.0
                TasteWeights.recencyFactor(ageDays)
            } ?: 1.0
            val weight = signal.baseWeight * recency
            if (weight <= 0.0) continue

            val artistKey = signal.artist.lowercase(Locale.ROOT).trim()
            if (artistKey.isNotBlank()) {
                artistAcc[artistKey] = (artistAcc[artistKey] ?: 0.0) + weight
            }
            trackAcc[signal.trackId] = (trackAcc[signal.trackId] ?: 0.0) + weight
        }

        val tracks = normalize(trackAcc)
            .entries
            .sortedByDescending { it.value }
            .take(MAX_TRACKS)
            .associate { it.key to it.value }

        return TasteProfileVector(
            version = VERSION,
            influence = 1.0,
            artists = normalize(artistAcc),
            tracks = tracks,
            generatedAtMs = nowMs,
            itemCount = signals.size
        )
    }

    /** Loses 10% of its influence per week of real listening; distributions stay intact. */
    fun decay(vector: TasteProfileVector, weeks: Double): TasteProfileVector =
        vector.copy(influence = (vector.influence * TasteWeights.profileInfluence(weeks)).coerceIn(0.0, 1.0))

    private fun normalize(values: Map<String, Double>): Map<String, Double> {
        val sum = values.values.sum()
        if (sum <= 0.0) return emptyMap()
        return values.mapValues { it.value / sum }
    }
}
