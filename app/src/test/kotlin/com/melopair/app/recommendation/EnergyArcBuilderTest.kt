package com.melopair.app.recommendation

import com.melopair.app.model.Track
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EnergyArcBuilderTest {

    private fun track(id: String) = Track(id = id, videoId = id, title = id, artist = "A")

    @Test
    fun `camelot distance follows harmonic rules`() {
        assertEquals(0, EnergyArcBuilder.camelotDistance("8A", "8A"))
        assertEquals(1, EnergyArcBuilder.camelotDistance("8A", "9A"))
        assertEquals(1, EnergyArcBuilder.camelotDistance("8A", "8B"))
        assertEquals(1, EnergyArcBuilder.camelotDistance("12A", "1A"))
        assertEquals(2, EnergyArcBuilder.camelotDistance("8A", "10A"))
        assertEquals(4, EnergyArcBuilder.camelotDistance("8A", null))
    }

    @Test
    fun `order chains compatible keys`() {
        val meta = mapOf(
            "a" to TrackAudioMeta("a", 124f, "8A", 0.4f),
            "b" to TrackAudioMeta("b", 126f, "9A", 0.6f),
            "c" to TrackAudioMeta("c", 128f, "8B", 0.7f),
            "d" to TrackAudioMeta("d", 130f, "3B", 0.9f)
        )
        val ordered = EnergyArcBuilder.order(
            tracks = listOf(track("d"), track("c"), track("a"), track("b")),
            seedKey = "8A",
            meta = meta
        )
        assertEquals(4, ordered.size)
        assertTrue(
            "first pick should be harmonically close to 8A, was ${ordered.first().effectiveId}",
            ordered.first().effectiveId in setOf("a", "b", "c")
        )
        assertEquals(EnergyArcBuilder.camelotDistance("8A", "9A"), 1)
    }

    @Test
    fun `arc peaks in the middle`() {
        assertTrue(EnergyArcBuilder.arcEnergy(0.5f) > EnergyArcBuilder.arcEnergy(0f))
        assertTrue(EnergyArcBuilder.arcEnergy(0.5f) > EnergyArcBuilder.arcEnergy(1f))
    }

    @Test
    fun `high energy mode front loads the loudest track`() {
        val meta = mapOf(
            "quiet" to TrackAudioMeta("quiet", 120f, "5A", 0.2f),
            "loud" to TrackAudioMeta("loud", 120f, "5A", 0.95f)
        )
        val ordered = EnergyArcBuilder.order(
            tracks = listOf(track("quiet"), track("loud")),
            seedKey = "5A",
            meta = meta,
            mode = EnergyArcMode.HIGH_ENERGY
        )
        assertEquals("loud", ordered.first().effectiveId)
    }
}
