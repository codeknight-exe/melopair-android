package com.melopair.app.recommendation

import com.melopair.app.model.Track
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

/** Audio metadata row shared with Cloudflare D1 (`track_audio_meta`). */
data class TrackAudioMeta(
    val videoId: String,
    val bpm: Float? = null,
    val camelotKey: String? = null,
    val energy: Float? = null,
    val updatedAt: Long = 0L
) {
    companion object {
        val EMPTY = TrackAudioMeta("")
    }
}

enum class EnergyArcMode(val label: String) {
    WARM_UP_PEAK_COOL_DOWN("Warm-Up to Peak"),
    HIGH_ENERGY("High Energy")
}

/**
 * Harmonic "Energy-Arc" queue ordering.
 *
 * Tracks are chained so consecutive Camelot keys are compatible (same key, +-1 number,
 * or the relative A/B flip) while the energy target follows an arch: gentle warm-up,
 * peak in the middle, cool-down at the end. [EnergyArcMode.HIGH_ENERGY] keeps the
 * harmonic chaining but pins the target energy at maximum.
 *
 * Missing metadata is tolerated: those tracks fall back to a neutral 0.5 energy and get
 * a small penalty so known tracks are preferred, which keeps the feature usable before
 * D1 has been populated.
 */
object EnergyArcBuilder {

    private const val UNKNOWN_KEY_DISTANCE = 4

    fun camelotDistance(from: String?, to: String?): Int {
        val a = parseCamelot(from) ?: return UNKNOWN_KEY_DISTANCE
        val b = parseCamelot(to) ?: return UNKNOWN_KEY_DISTANCE
        if (a == b) return 0
        val numberDelta = circularDistance(a.first, b.first)
        return when {
            numberDelta == 0 && a.second != b.second -> 1 // 8A <-> 8B
            numberDelta == 1 && a.second == b.second -> 1
            numberDelta == 2 && a.second == b.second -> 2
            numberDelta == 1 -> 3
            else -> UNKNOWN_KEY_DISTANCE
        }
    }

    fun keyCompatible(from: String?, to: String?): Boolean = camelotDistance(from, to) <= 1

    fun order(
        tracks: List<Track>,
        seedKey: String?,
        meta: Map<String, TrackAudioMeta>,
        mode: EnergyArcMode = EnergyArcMode.WARM_UP_PEAK_COOL_DOWN
    ): List<Track> {
        if (tracks.size <= 1) return tracks
        val remaining = tracks.toMutableList()
        val ordered = ArrayList<Track>(tracks.size)
        var previousKey = seedKey
        var slot = 0
        val lastSlot = (tracks.size - 1).coerceAtLeast(1)

        while (remaining.isNotEmpty()) {
            val targetEnergy = if (mode == EnergyArcMode.HIGH_ENERGY) {
                1f
            } else {
                arcEnergy(slot.toFloat() / lastSlot)
            }
            var best: Track? = null
            var bestScore = -Float.MAX_VALUE
            for (candidate in remaining) {
                val info = meta[candidate.effectiveId]
                val distance = camelotDistance(previousKey, info?.camelotKey)
                val harmonic = 1f - distance / UNKNOWN_KEY_DISTANCE.toFloat()
                val energy = (info?.energy ?: 0.5f).coerceIn(0f, 1f)
                val energyFit = 1f - abs(energy - targetEnergy)
                val keyWeight = if (previousKey == null || info?.camelotKey == null) 0.25f else 0.62f
                val penalty = if (info?.energy == null) 0.06f else 0f
                val score = keyWeight * harmonic + (1f - keyWeight) * energyFit - penalty
                if (score > bestScore) {
                    bestScore = score
                    best = candidate
                }
            }
            val chosen = best ?: remaining.first()
            ordered.add(chosen)
            remaining.remove(chosen)
            previousKey = meta[chosen.effectiveId]?.camelotKey ?: previousKey
            slot += 1
        }
        return ordered
    }

    /** Single arch from a gentle warm-up to a peak around 55% and back down. */
    fun arcEnergy(progress: Float): Float {
        val p = progress.coerceIn(0f, 1f)
        return (0.24f + 0.76f * sin(PI * p).toFloat()).coerceIn(0.2f, 1f)
    }

    private fun parseCamelot(key: String?): Pair<Int, Char>? {
        val clean = key?.trim()?.uppercase() ?: return null
        if (clean.length < 2) return null
        val letter = clean.last()
        if (letter != 'A' && letter != 'B') return null
        val number = clean.dropLast(1).toIntOrNull() ?: return null
        if (number !in 1..12) return null
        return number to letter
    }

    private fun circularDistance(a: Int, b: Int): Int {
        val raw = abs(a - b)
        return minOf(raw, 12 - raw)
    }
}
