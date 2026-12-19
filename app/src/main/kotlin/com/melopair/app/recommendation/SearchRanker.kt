package com.melopair.app.recommendation

import com.melopair.app.model.Track

/**
 * Taste-aware search re-ranker that personalizes InnerTube's global candidate pool
 * using the user's liked songs, play history, and artist affinity without hurting
 * unfamiliar queries.
 */
object SearchRanker {

    private val SUFFIX_STRIP_REGEX = Regex(
        "\\s*[\\(\\[]\\s*(from\\s+[^\\)\\]]+|official\\s*(audio|video|music\\s*video|lyric\\s*video)|lyrical|audio|full\\s*song|hd|4k)\\s*[\\)\\]]",
        RegexOption.IGNORE_CASE
    )
    private val NON_WORD_REGEX = Regex("[^\\p{L}\\p{N}\\s]")
    private val WHITESPACE_REGEX = Regex("\\s+")
    private val ARTIST_SPLIT_REGEX = Regex("(?i:[,&•|]|\\b(?:feat\\.?|ft\\.?|vs\\.?)(?=\\s|$))|\\s+[x×]\\s+")

    fun normalizeTitle(title: String): String {
        return title
            .replace(SUFFIX_STRIP_REGEX, "")
            .replace(NON_WORD_REGEX, " ")
            .replace(WHITESPACE_REGEX, " ")
            .trim()
            .lowercase()
    }

    fun splitArtistTokens(artist: String): List<String> {
        if (artist.isBlank()) return emptyList()
        return artist
            .split(ARTIST_SPLIT_REGEX)
            .map { it.trim().lowercase() }
            .filter { it.isNotEmpty() && it != "artist" }
    }

    fun rank(
        query: String,
        candidates: List<Track>,
        likedTrackIds: Set<String> = emptySet(),
        playedTrackIds: Set<String> = emptySet(),
        affinityArtists: Set<String> = emptySet(),
        localMatchingTracks: List<Track> = emptyList()
    ): List<Track> {
        val normQuery = normalizeTitle(query)
        if (candidates.isEmpty() && localMatchingTracks.isEmpty()) return emptyList()

        val seenIds = LinkedHashSet<String>()
        val indexedCandidates = mutableListOf<Pair<Int, Track>>()

        candidates.forEachIndexed { idx, track ->
            val id = track.effectiveId
            if (id.isNotBlank() && seenIds.add(id)) {
                indexedCandidates.add(idx to track)
            }
        }

        val fallbackStartIdx = candidates.size
        localMatchingTracks.forEachIndexed { localIdx, track ->
            val id = track.effectiveId
            if (id.isNotBlank() && seenIds.add(id)) {
                indexedCandidates.add((fallbackStartIdx + localIdx) to track)
            }
        }

        val normalizedAffinity = affinityArtists
            .flatMap { listOf(it.trim().lowercase()) + splitArtistTokens(it) }
            .filter { it.isNotEmpty() }
            .toSet()

        return indexedCandidates.map { (originalIndex, track) ->
            val id = track.effectiveId
            val basePositionScore = 100 - originalIndex * 2
            val exactTitleBonus = if (normQuery.isNotEmpty() && normalizeTitle(track.title) == normQuery) 45 else 0
            val personalTrackBonus = if (id in likedTrackIds || id in playedTrackIds) 200 else 0

            val trackArtistTokens = splitArtistTokens(track.artist)
            val fullArtistLower = track.artist.trim().lowercase()
            val artistAffinityBonus = if (
                normalizedAffinity.isNotEmpty() &&
                (fullArtistLower in normalizedAffinity || trackArtistTokens.any { it in normalizedAffinity })
            ) {
                130
            } else {
                0
            }

            val totalScore = basePositionScore + exactTitleBonus + personalTrackBonus + artistAffinityBonus
            Triple(track, totalScore, originalIndex)
        }.sortedWith(
            compareByDescending<Triple<Track, Int, Int>> { it.second }
                .thenBy { it.third }
        ).map { it.first }
    }
}
