package com.melopair.app.recommendation

import com.melopair.app.taste.TastePrior
import com.melopair.app.taste.TasteProfileVector
import com.melopair.app.taste.TasteWeights

/**
 * Pure scoring for a candidate track. Kept out of [TasteScoringEngine] so the ranking
 * math is deterministic, unit-testable, and free of Android dependencies.
 */
object TasteRanker {

    private const val HOURS_48_MS = 48L * 60 * 60 * 1000
    private const val DAYS_7_MS = 7L * 24 * 60 * 60 * 1000

    data class Signals(
        val lastPlayedAtMs: Long = 0L,
        val playCount: Int = 0,
        val earlySkipCount: Int = 0,
        val lastSkipAtMs: Long = 0L,
        val artistSkipCount: Int = 0,
        val artistCompletedCount: Int = 0,
        val artistLikedCount: Int = 0
    )

    /**
     * Stable per-track jitter in [0, 1). Replaces `Random` so the same library always
     * ranks the same way - reproducible bugs, consistent feeds, still varied across tracks.
     *
     * [salt] makes the order change between replays of the same seed (the seed's play
     * count) while staying deterministic for a given salt.
     */
    fun jitter(trackId: String, salt: Int = 0): Float {
        var hash = -0x7ee3623b // 2166136261 (FNV-1a offset basis)
        val key = if (salt == 0) trackId else "$trackId#$salt"
        for (char in key) {
            hash = hash xor char.code
            hash *= 0x01000193
        }
        return (hash and 0x7fffffff) % 10_000 / 10_000f
    }

    /** Effective skip count after time decay (recent skips count more). */
    fun decayedSkips(skips: Int, lastSkipAtMs: Long, nowMs: Long): Float {
        if (skips <= 0) return 0f
        if (lastSkipAtMs <= 0L) return skips.toFloat()
        val ageDays = (nowMs - lastSkipAtMs).coerceAtLeast(0L) / 86_400_000.0
        val decay = TasteWeights.recencyFactor(ageDays, RecommendationWeights.SKIP_HALF_LIFE_DAYS)
        return (skips * decay).toFloat()
    }

    fun score(
        signals: Signals,
        seedArtist: String,
        artist: String,
        trackId: String,
        prior: TasteProfileVector?,
        nowMs: Long,
        salt: Int = 0
    ): Float {
        var score = jitter(trackId, salt) * RecommendationWeights.RANDOM_JITTER

        if (signals.lastPlayedAtMs > 0L || signals.playCount > 0) {
            val age = nowMs - signals.lastPlayedAtMs
            if (signals.lastPlayedAtMs > 0L && age < HOURS_48_MS) {
                score += RecommendationWeights.RECENT_48H_PENALTY
            } else if (signals.lastPlayedAtMs > 0L && age < DAYS_7_MS) {
                score += RecommendationWeights.RECENT_7D_PENALTY
            }

            val skips = decayedSkips(signals.earlySkipCount, signals.lastSkipAtMs, nowMs)
            if (skips > 0f) score += RecommendationWeights.SKIP_PENALTY * skips
            if (signals.playCount == 0) score += RecommendationWeights.NOVELTY_BOOST
        } else {
            score += RecommendationWeights.NOVELTY_BOOST
        }

        if (signals.artistSkipCount >= 2 || signals.artistCompletedCount > 0 || signals.artistLikedCount > 0) {
            if (signals.artistSkipCount >= 2) score += RecommendationWeights.ARTIST_SKIP_PENALTY
            if (signals.artistCompletedCount > 0 || signals.artistLikedCount > 0) {
                score += RecommendationWeights.ARTIST_POSITIVE_BOOST
            }
        }

        if (artist.equals(seedArtist, ignoreCase = true)) {
            score += RecommendationWeights.SEED_ARTIST_PENALTY
        }

        score += TastePrior.boost(prior, trackId, artist)
        return score
    }
}
