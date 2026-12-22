package com.melopair.app.model

import androidx.compose.runtime.Immutable

@Immutable
data class PlayerUiState(
    val currentTrack: Track? = null,
    val isPlaying: Boolean = false,
    val currentPositionMs: Long = 0L,
    val durationMs: Long = 0L,
    val isCrossfading: Boolean = false,
    val activeDeck: String = "deckA",
    val queue: List<Track> = emptyList(),
    val currentIndex: Int = -1,
    val isLiteMode: Boolean = false,
    val crossfadeSeconds: Float = 6f,
    val currentPreset: String = "Flat",
    val eqEnabled: Boolean = true,
    val eqBandsDb: List<Float> = listOf(0f, 0f, 0f, 0f, 0f),
    val isBuildingRadioMix: Boolean = false,
    val bassBoostStrength: Int = 0,
    val surround3DStrength: Int = 0,
    val fxEnabled: Boolean = true,
    val lyrics: LyricsResult? = null,
    val currentLyricIndex: Int = -1,
    val lyricsOffsetSec: Double = 0.0,
    val isSponsorBlockSkipping: Boolean = false,
    val lastSponsorBlockCategory: String? = null,
    /** True while a tapped track is resolving its stream, before audio starts. */
    val isResolvingTrack: Boolean = false,
    /** User-visible playback problem (stall recovery failed, stream errors, ...). */
    val lastPlaybackError: String? = null,
    val roomId: String? = null,
    val isRoomHost: Boolean = false,
    val isDownloaded: Boolean = false,
    val isCurrentLiked: Boolean = false,
    val isShuffleEnabled: Boolean = false,
    val repeatMode: Int = 0,
    val is8DOrbitEnabled: Boolean = false,

    // Audiophile Boom 3D DSP Engine State
    val boom3dActive: Boolean = true,
    val boom3dWidth: Float = 150f, // 0..200%
    val boom3dElevation: Float = 35f, // -90..+90 deg
    val boom3dSubBassEnabled: Boolean = true,
    val boom3dSubBassGainDb: Float = 4.5f, // 0..12 dB
    val boom3dFidelityEnabled: Boolean = true,
    val boom3dFidelityGainDb: Float = 3.0f, // 0..12 dB
    val boom3dRoomEnabled: Boolean = true,
    val boom3dRoomMixPercent: Float = 25f, // 0..100%
    val boom3dNightModeEnabled: Boolean = false,
    val boom3dPreset: String = "3D Holographic",

    // Melo Room Karaoke Duel + solo audio intelligence
    val karaokeMode: Boolean = false,
    val paceLockEnabled: Boolean = false,
    val cadenceSpm: Int = 0,
    val hapticsIntensity: String = "OFF",
    val loopStartMs: Long = -1L,
    val loopEndMs: Long = -1L,
    val energyArcMode: String = "WARM_UP_PEAK_COOL_DOWN",

    // Cover Studio & 4-Stem Audio Separator
    val coverStudioActive: Boolean = false,
    val coverStudioEngineMode: String = "LIVE_DSP",
    val coverStudioHasAiStems: Boolean = false,
    val stemVocalGain: Float = 1.0f,
    val stemDrumGain: Float = 1.0f,
    val stemBassGain: Float = 1.0f,
    val stemOtherGain: Float = 1.0f,
    val coverStudioSpeed: Float = 1.0f
)
