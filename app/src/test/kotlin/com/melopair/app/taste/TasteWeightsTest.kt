package com.melopair.app.taste

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TasteWeightsTest {

    @Test
    fun `repeat plays have diminishing returns and a cap`() {
        assertEquals(0.0, TasteWeights.repeatWeight(0), 1e-9)
        assertEquals(0.6931, TasteWeights.repeatWeight(1), 1e-3)
        assertTrue(TasteWeights.repeatWeight(5) > TasteWeights.repeatWeight(2))
        assertEquals(2.0, TasteWeights.repeatWeight(10_000), 1e-9)
    }

    @Test
    fun `recency halves every half life`() {
        assertEquals(1.0, TasteWeights.recencyFactor(0.0), 1e-9)
        assertEquals(0.5, TasteWeights.recencyFactor(60.0), 1e-9)
        assertEquals(0.25, TasteWeights.recencyFactor(120.0), 1e-9)
        assertEquals(1.0, TasteWeights.recencyFactor(-5.0), 1e-9)
    }

    @Test
    fun `history weight fades with age`() {
        val now = 1_000_000_000_000L
        val oneHalfLifeAgo = now - (60L * 86_400_000L)
        assertEquals(1.0, TasteWeights.historyWeight(now, now), 1e-9)
        assertEquals(0.5, TasteWeights.historyWeight(oneHalfLifeAgo, now), 1e-6)
        // Unknown timestamp keeps the plain history weight.
        assertEquals(1.0, TasteWeights.historyWeight(0L, now), 1e-9)
    }

    @Test
    fun `profile influence decays ten percent per week`() {
        assertEquals(1.0, TasteWeights.profileInfluence(0.0), 1e-9)
        assertEquals(0.9, TasteWeights.profileInfluence(1.0), 1e-9)
        assertEquals(0.81, TasteWeights.profileInfluence(2.0), 1e-9)
    }
}
