package com.melopair.app.taste

/**
 * Bring Your Taste: shared models for importing a user's existing music taste.
 *
 * The pipeline is deliberately staged:
 *   raw item (immutable) -> matched item (recomputable) -> taste profile
 * so a source can be re-imported or re-matched without losing the original data.
 */

enum class TasteSourceId(val wire: String) {
    YTM_TAKEOUT("ytm-takeout"),
    SPOTIFY("spotify"),
    LASTFM("lastfm"),
    YTM_INNERTUBE("ytm-innertube");

    companion object {
        fun fromWire(value: String?): TasteSourceId? = entries.firstOrNull { it.wire == value }
    }
}

enum class TasteImportStatus {
    QUEUED, FETCHING, MATCHING, PROFILE, DONE, FAILED;

    companion object {
        fun fromName(value: String?): TasteImportStatus =
            entries.firstOrNull { it.name.equals(value, ignoreCase = true) } ?: QUEUED
    }
}

enum class TasteMatchStatus {
    AUTO, REVIEW, REJECTED;

    companion object {
        fun fromName(value: String?): TasteMatchStatus =
            entries.firstOrNull { it.name.equals(value, ignoreCase = true) } ?: AUTO
    }
}

/** One item as it came from a source. Never mutated after import. */
data class RawTasteItem(
    val source: TasteSourceId,
    /** Stable id within the source (videoId, Spotify track id, "artist|title", ...). */
    val sourceId: String,
    val title: String,
    val artist: String,
    val album: String? = null,
    val durationMs: Long = 0L,
    /** liked | playlist:<name> | history | top | recent */
    val context: String? = null,
    val playedAtMs: Long? = null,
    val weight: Double = 1.0
)

data class TasteImportJob(
    val id: String,
    val source: TasteSourceId,
    val status: TasteImportStatus = TasteImportStatus.QUEUED,
    val totalItems: Int = 0,
    val matchedItems: Int = 0,
    val lastOffset: Int = 0,
    val errorMessage: String? = null,
    val startedAtMs: Long = System.currentTimeMillis(),
    val finishedAtMs: Long? = null
)

data class MatchedTasteItem(
    val id: String,
    val importedItemId: String,
    /** MeloPair track identity (YouTube videoId). */
    val trackId: String,
    val confidence: Double,
    val status: TasteMatchStatus = TasteMatchStatus.AUTO
)

/** Serialized recommender seed; [vectorJson] is owned by the recommender. */
data class TasteProfile(
    val version: Int,
    val vectorJson: String,
    val updatedAtMs: Long
)

/** A low-confidence match the user has to accept or reject. */
data class TasteReviewItem(
    val matchId: String,
    val trackId: String,
    val title: String,
    val artist: String,
    val confidence: Double
)
