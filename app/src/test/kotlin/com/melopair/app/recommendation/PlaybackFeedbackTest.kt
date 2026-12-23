package com.melopair.app.recommendation

import org.junit.Assert.assertEquals
import org.junit.Test

class PlaybackFeedbackTest {

    @Test
    fun `finishing most of a track counts as a completion`() {
        assertEquals(PlaybackFeedback.Outcome.COMPLETED, PlaybackFeedback.classify(250_000, 300_000))
        assertEquals(PlaybackFeedback.Outcome.COMPLETED, PlaybackFeedback.classify(300_000, 300_000))
    }

    @Test
    fun `skipping right away counts as an early skip`() {
        assertEquals(PlaybackFeedback.Outcome.EARLY_SKIP, PlaybackFeedback.classify(3_000, 300_000))
        assertEquals(PlaybackFeedback.Outcome.EARLY_SKIP, PlaybackFeedback.classify(14_999, 0))
    }

    @Test
    fun `skipping within the first third counts as an early skip`() {
        assertEquals(PlaybackFeedback.Outcome.EARLY_SKIP, PlaybackFeedback.classify(40_000, 180_000))
    }

    @Test
    fun `listening past the third but not to the end is neutral`() {
        assertEquals(PlaybackFeedback.Outcome.NONE, PlaybackFeedback.classify(120_000, 300_000))
    }

    @Test
    fun `no position yields no signal`() {
        assertEquals(PlaybackFeedback.Outcome.NONE, PlaybackFeedback.classify(0, 300_000))
        assertEquals(PlaybackFeedback.Outcome.NONE, PlaybackFeedback.classify(-5, 300_000))
    }
}
