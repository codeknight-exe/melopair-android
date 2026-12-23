package com.melopair.app.taste

import java.util.Locale

/**
 * How an imported taste profile nudges ranking.
 *
 * Kept out of [com.melopair.app.recommendation.TasteScoringEngine] so the math is
 * unit-testable without Android. Imported taste is a prior: it adds points, it never
 * overrides the user's real skips or completions.
 */
object TastePrior {

    const val TRACK_BONUS = 25f
    const val ARTIST_SCALE = 80f
    const val ARTIST_MAX = 30f
    private const val MIN_INFLUENCE = 0.05

    /** Ranking boost for one candidate. Returns 0 when there is no usable prior. */
    fun boost(prior: TasteProfileVector?, trackId: String, artist: String): Float {
        if (prior == null || prior.influence <= 0.0) return 0f
        val influence = prior.influence.toFloat()
        var score = 0f
        if (trackId.isNotBlank() && prior.tracks.containsKey(trackId)) {
            score += TRACK_BONUS * influence
        }
        val mass = prior.artists[artist.trim().lowercase(Locale.ROOT)] ?: 0.0
        if (mass > 0.0) {
            score += (mass.toFloat() * ARTIST_SCALE).coerceAtMost(ARTIST_MAX) * influence
        }
        return score
    }

    /** Imported top artists, strongest first, once the profile still has influence. */
    fun artists(prior: TasteProfileVector?, limit: Int = 20): List<String> {
        if (prior == null || prior.influence <= MIN_INFLUENCE) return emptyList()
        return prior.artists.entries
            .sortedByDescending { it.value }
            .take(limit)
            .map { it.key }
    }
}
