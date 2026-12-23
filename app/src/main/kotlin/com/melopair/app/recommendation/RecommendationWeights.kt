package com.melopair.app.recommendation

/** All tunable numbers for local ranking, in one place. */
object RecommendationWeights {
    const val RANDOM_JITTER = 12f
    const val RECENT_48H_PENALTY = -100f
    const val RECENT_7D_PENALTY = -35f
    const val SKIP_PENALTY = -50f
    const val NOVELTY_BOOST = 25f
    const val ARTIST_SKIP_PENALTY = -25f
    const val ARTIST_POSITIVE_BOOST = 15f
    const val SEED_ARTIST_PENALTY = -5f

    /** Skips fade with this half-life so one bad phase doesn't mark a song forever. */
    const val SKIP_HALF_LIFE_DAYS = 30.0
}
