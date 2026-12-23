package com.melopair.app.taste

import java.util.Locale
import kotlin.math.abs
import kotlin.math.min

/** A track the imported item could refer to (from InnerTube search or the local library). */
data class MatchCandidate(
    val trackId: String,
    val title: String,
    val artist: String,
    val durationMs: Long = 0L
)

data class TasteMatch(
    val trackId: String,
    val confidence: Double,
    val status: TasteMatchStatus
)

/**
 * Matches imported items to MeloPair tracks (YouTube videoIds).
 *
 * There is no local catalog with ISRCs, so identity comes first from the source itself:
 * items that already carry a videoId match exactly. Everything else is normalized and
 * ranked against search candidates, and anything uncertain goes to the review queue
 * instead of silently matching the wrong song.
 */
object TasteMatcher {

    const val VIDEO_ID_CONFIDENCE = 1.0
    const val EXACT_CONFIDENCE = 0.95
    const val AUTO_THRESHOLD = 0.85
    const val REVIEW_THRESHOLD = 0.5
    const val FUZZY_TITLE_THRESHOLD = 0.85
    private const val DURATION_TOLERANCE_MS = 3_000L

    private val VIDEO_ID = Regex("^[A-Za-z0-9_-]{11}$")

    private val NOISE = listOf(
        Regex("\\((?:official|lyric|music|audio|video|visualizer|mv|m/v)[^)]*\\)"),
        Regex("\\[(?:official|lyric|music|audio|video|visualizer|mv|m/v)[^]]*\\]"),
        Regex("\\((?:from|remaster(?:ed)?)[^)]*\\)"),
        Regex("\\bfrom\\s+\"[^\"]*\""),
        Regex("\\b(?:official\\s+)?(?:music\\s+)?(?:video|audio|lyrics?|visualizer)\\b"),
        Regex("\\b(?:feat|ft|featuring)\\.?\\s+.*$"),
        Regex("\\s+-\\s+topic$")
    )

    /**
     * Returns the best candidate, or null when nothing reaches [REVIEW_THRESHOLD].
     * A source item that already carries a videoId is accepted as-is.
     */
    fun match(item: RawTasteItem, candidates: List<MatchCandidate>): TasteMatch? {
        val sourceId = item.sourceId.trim()
        if (VIDEO_ID.matches(sourceId)) {
            return TasteMatch(sourceId, VIDEO_ID_CONFIDENCE, TasteMatchStatus.AUTO)
        }

        val normTitle = normalizeTitle(item.title)
        if (normTitle.isBlank()) return null
        val primary = primaryArtist(item.artist)

        var best: TasteMatch? = null
        for (candidate in candidates) {
            val candTitle = normalizeTitle(candidate.title)
            if (candTitle.isBlank()) continue
            val candArtist = primaryArtist(candidate.artist)
            val titleSim = trigramSimilarity(normTitle, candTitle)
            val artistSim = artistSimilarity(primary, candArtist)
            val durationOk = item.durationMs > 0 && candidate.durationMs > 0 &&
                abs(item.durationMs - candidate.durationMs) <= DURATION_TOLERANCE_MS

            val confidence = when {
                normTitle == candTitle && primary.isNotBlank() && primary == candArtist ->
                    EXACT_CONFIDENCE
                titleSim >= FUZZY_TITLE_THRESHOLD && artistSim >= 0.5 ->
                    (0.55 * titleSim + 0.30 * artistSim + 0.15 * (if (durationOk) 1.0 else 0.0))
                        .coerceAtMost(0.9)
                else -> continue
            }
            val status = when {
                confidence >= AUTO_THRESHOLD -> TasteMatchStatus.AUTO
                confidence >= REVIEW_THRESHOLD -> TasteMatchStatus.REVIEW
                else -> continue
            }
            val current = best
            if (current == null || confidence > current.confidence) {
                best = TasteMatch(candidate.trackId, confidence, status)
            }
        }
        return best
    }

    /** Lowercases, drops release noise and keeps only letters/numbers (Unicode-safe). */
    fun normalizeTitle(raw: String): String {
        var value = raw.lowercase(Locale.ROOT).trim()
        for (noise in NOISE) {
            value = noise.replace(value, " ")
        }
        // \p{M} keeps combining marks (Devanagari/Gurmukhi matras) attached to their letters.
        return value.replace(Regex("[^\\p{L}\\p{N}\\p{M}]+"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    /** First credited artist, normalized: "A, B & C" -> "a". */
    fun primaryArtist(raw: String): String {
        val first = raw.lowercase(Locale.ROOT)
            .split(Regex("[,;&]|\\bfeat\\.?\\b|\\bft\\.?\\b|\\bfeaturing\\b"))
            .firstOrNull()
            .orEmpty()
        return first.replace(Regex("[^\\p{L}\\p{N}\\p{M}]+"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    /** Dice coefficient over trigram multisets; 1.0 for identical strings. */
    fun trigramSimilarity(a: String, b: String): Double {
        val x = a.trim()
        val y = b.trim()
        if (x.isEmpty() || y.isEmpty()) return 0.0
        if (x == y) return 1.0
        val tx = trigrams(x)
        val ty = trigrams(y)
        val total = tx.values.sum() + ty.values.sum()
        if (total == 0) return 0.0
        val remaining = ty.toMutableMap()
        var overlap = 0
        for ((gram, count) in tx) {
            val available = remaining[gram] ?: continue
            val used = min(count, available)
            overlap += used
            remaining[gram] = available - used
        }
        return 2.0 * overlap / total
    }

    private fun trigrams(value: String): Map<String, Int> {
        val out = mutableMapOf<String, Int>()
        if (value.length < 3) {
            out[value] = 1
            return out
        }
        for (i in 0..value.length - 3) {
            val gram = value.substring(i, i + 3)
            out[gram] = (out[gram] ?: 0) + 1
        }
        return out
    }

    private fun artistSimilarity(a: String, b: String): Double {
        if (a.isBlank() || b.isBlank()) return 0.0
        if (a == b) return 1.0
        if (a.contains(b) || b.contains(a)) return 0.9
        return trigramSimilarity(a, b)
    }
}
