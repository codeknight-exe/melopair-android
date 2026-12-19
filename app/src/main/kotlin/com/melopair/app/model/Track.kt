package com.melopair.app.model

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import com.google.gson.annotations.SerializedName

@Stable
data class Track(
    @SerializedName("id") val id: String = "",
    @SerializedName("videoId") val videoId: String? = null,
    @SerializedName("title") val title: String = "",
    @SerializedName("artist") val artist: String = "Artist",
    @SerializedName("album") val album: String? = null,
    @SerializedName("duration") val duration: Long = 0,
    @SerializedName("durationSec") val durationSec: Long = 0,
    @SerializedName("durationString") val durationString: String = "",
    @SerializedName("thumbnail") val thumbnail: String = "",
    @SerializedName("artwork") val artwork: String? = null,
    @SerializedName("isSong") val isSong: Boolean = true,
    @SerializedName("isVideo") val isVideo: Boolean = false,
    @SerializedName("musicVideoType") val musicVideoType: String = "",
    @SerializedName("streamUrl") var streamUrl: String? = null,
    @SerializedName("userAgent") var userAgent: String? = null,
    @SerializedName("localUri") var localUri: String? = null
) {
    val effectiveId: String
        get() = when {
            !videoId.isNullOrBlank() -> videoId
            id.isNotBlank() -> id
            else -> ""
        }

    val effectiveArtwork: String
        get() = when {
            !artwork.isNullOrBlank() -> artwork
            thumbnail.isNotBlank() -> thumbnail
            else -> ""
        }
}

data class StreamResult(
    val url: String,
    val userAgent: String = "com.google.android.youtube/20.10.38 (Linux; U; Android 14) gzip",
    val headers: Map<String, String> = emptyMap(),
    val source: String = "innertube",
    val itag: Int = 140,
    val bitrate: Long = 128000L,
    val durationMs: Long = 0L,
    val timestamp: Long = System.currentTimeMillis()
)

data class LyricLine(
    val time: Double,
    val text: String
)

data class LyricsResult(
    val synced: Boolean,
    val lyrics: String?,
    val source: String = "LRCLIB",
    val lines: List<LyricLine> = emptyList()
)

data class PlaybackProgress(
    val trackId: String,
    val currentPositionMs: Long,
    val durationMs: Long,
    val isPlaying: Boolean,
    val activeDeck: String,
    val isCrossfading: Boolean
)

data class AlbumInfo(
    val browseId: String,
    val title: String,
    val artist: String,
    val year: String = "",
    val thumbnail: String = "",
    val tracks: List<Track> = emptyList()
)

data class ArtistInfo(
    val browseId: String,
    val name: String,
    val thumbnail: String = "",
    val topSongs: List<Track> = emptyList(),
    val albums: List<AlbumInfo> = emptyList()
)

data class PlaylistInfo(
    val browseId: String,
    val title: String,
    val author: String = "",
    val trackCount: Int = 0,
    val thumbnail: String = "",
    val tracks: List<Track> = emptyList()
)

data class ChartsResult(
    val country: String,
    val topSongs: List<Track> = emptyList(),
    val trending: List<Track> = emptyList()
)

data class HomeFeedResult(
    val quickPicks: List<Track> = emptyList(),
    val trending: List<Track> = emptyList(),
    val newReleases: List<Track> = emptyList(),
    val charts: List<Track> = emptyList()
)
