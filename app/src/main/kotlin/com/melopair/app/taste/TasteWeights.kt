package com.melopair.app.taste

import kotlin.math.ln
import kotlin.math.pow

/**
 * Weights from the Bring Your Taste plan.
 *
 * Imported taste is a prior, not the truth: history fades with a 60-day half-life and
 * the whole profile loses 10% of its influence per week of real listening, so behavior
 * inside MeloPair takes over.
 */
object TasteWeights {
    const val LIKED = 3.0
    const val PLAYLIST = 2.0
    const val HISTORY = 1.0
    const val HALF_LIFE_DAYS = 60.0
    const val WEEKLY_PROFILE_DECAY = 0.9

    /** Repeat plays give diminishing returns, capped at 2.0. */
    fun repeatWeight(plays: Int): Double {
        if (plays <= 0) return 0.0
        return ln(1.0 + plays).coerceAtMost(2.0)
    }

    /** 1.0 now, 0.5 after one half-life, 0.25 after two. */
    fun recencyFactor(ageDays: Double, halfLifeDays: Double = HALF_LIFE_DAYS): Double {
        if (ageDays <= 0.0) return 1.0
        if (halfLifeDays <= 0.0) return 0.0
        return 0.5.pow(ageDays / halfLifeDays)
    }

    fun historyWeight(playedAtMs: Long, nowMs: Long = System.currentTimeMillis()): Double {
        if (playedAtMs <= 0L) return HISTORY
        val ageDays = (nowMs - playedAtMs).coerceAtLeast(0L) / 86_400_000.0
        return HISTORY * recencyFactor(ageDays)
    }

    /** Profile influence after [weeks] of real in-app listening. */
    fun profileInfluence(weeks: Double): Double =
        if (weeks <= 0.0) 1.0 else WEEKLY_PROFILE_DECAY.pow(weeks)
}
