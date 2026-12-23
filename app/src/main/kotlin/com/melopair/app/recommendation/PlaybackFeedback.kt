package com.melopair.app.recommendation

/**
 * Turns "how much of a track was actually played" into a learning signal for
 * [TasteScoringEngine]. Pure so the thresholds are unit-tested.
 */
object PlaybackFeedback {

    enum class Outcome { NONE, COMPLETED, EARLY_SKIP }

    const val EARLY_SKIP_MS = 15_000L

    fun classify(positionMs: Long, durationMs: Long): Outcome {
        if (positionMs <= 0L) return Outcome.NONE
        return when {
            durationMs > 0L && positionMs >= durationMs * 0.8 -> Outcome.COMPLETED
            positionMs < EARLY_SKIP_MS -> Outcome.EARLY_SKIP
            durationMs > 0L && positionMs < durationMs / 3 -> Outcome.EARLY_SKIP
            else -> Outcome.NONE
        }
    }
}
