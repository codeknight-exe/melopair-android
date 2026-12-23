package com.melopair.app.settings

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

private val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore(name = "melopair_settings")

enum class StreamQuality(val label: String, val bitrateKbps: Int) {
    LOW("Low 64kbps", 64),
    NORMAL("Normal 128kbps", 128),
    HIGH("High 256kbps+", 256)
}

enum class AudioSourcePref(val label: String) {
    AUTO("Auto"),
    YOUTUBE("YouTube InnerTube"),
    JIOSAAVN("JioSaavn")
}

enum class BackdropMode(val label: String) {
    FULL_GLASS("Full Glass + Animated Backdrop"),
    SUBTLE_BLUR("Subtle Blur"),
    AMOLED_BLACK("AMOLED")
}

enum class ThemeAccent(val label: String, val hex: Long) {
    ELECTRIC_CYAN("Electric Cyan", 0xFF38BDF8),
    WARM_GOLD("Warm Gold", 0xFFFFB076),
    DYNAMIC_ART("Dynamic Album Art", 0xFF38BDF8)
}

enum class SleepTimerOption(val label: String, val minutes: Int) {
    OFF("Off", 0),
    MIN_15("15 min", 15),
    MIN_30("30 min", 30),
    MIN_45("45 min", 45),
    MIN_60("60 min", 60),
    END_OF_TRACK("End of Track", -1)
}

data class MeloPairSettings(
    // 1. Account & Sync
    val syncOverMobileData: Boolean = true,
    val crossDeviceHandoff: Boolean = true,

    // 2. Audio Engine & Equalizer
    val crossfadeSeconds: Float = 6f,
    val gaplessPlayback: Boolean = true,
    val audioNormalization: Boolean = false,
    val skipSilence: Boolean = false,
    val eqEnabled: Boolean = false,
    val eqPreset: String = "Flat",
    val eqBands: List<Int> = listOf(0, 0, 0, 0, 0),
    val bassBoostStrength: Int = 0,
    val playbackSpeed: Float = 1.0f,
    val pitchLock: Boolean = true,

    // 3. Streaming & Network Quality
    val wifiQuality: StreamQuality = StreamQuality.HIGH,
    val mobileQuality: StreamQuality = StreamQuality.NORMAL,
    val preferredSource: AudioSourcePref = AudioSourcePref.AUTO,

    // 4. Lyrics & Appearance
    val kineticLyrics: Boolean = true,
    val lyricMoodEmojis: Boolean = true,
    val globalLyricOffsetMs: Long = 0L,
    val backdropMode: BackdropMode = BackdropMode.FULL_GLASS,
    val vinylSpinAnimation: Boolean = true,
    val themeAccent: ThemeAccent = ThemeAccent.ELECTRIC_CYAN,

    // 5. Downloads, Offline Cache & Storage
    val maxCacheSizeMb: Int = 1024,

    // 6. Playback Behavior & System
    val bluetoothAutoResume: Boolean = false,
    val keepScreenOn: Boolean = false,

    // 7. Solo & Audio Intelligence
    val paceLockEnabled: Boolean = false,
    /** 0 = off, 100 = maximum. */
    val hapticsStrength: Int = 0,
    /** Experimental: mirror playback to the earpiece while the speaker plays. */
    val dualOutputEnabled: Boolean = false,
    val energyArcMode: String = "WARM_UP_PEAK_COOL_DOWN",

    // 8. Search History
    val recentSearches: List<String> = emptyList()
)

class SettingsRepository(
    private val context: Context,
    private val scope: CoroutineScope
) {
    private object Keys {
        val SYNC_MOBILE = booleanPreferencesKey("sync_over_mobile_data")
        val HANDOFF = booleanPreferencesKey("cross_device_handoff")
        val CROSSFADE_SEC = floatPreferencesKey("crossfade_seconds")
        val GAPLESS = booleanPreferencesKey("gapless_playback")
        val NORMALIZATION = booleanPreferencesKey("audio_normalization")
        val SKIP_SILENCE = booleanPreferencesKey("skip_silence")
        val EQ_ENABLED = booleanPreferencesKey("eq_enabled")
        val EQ_PRESET = stringPreferencesKey("eq_preset")
        val EQ_BANDS = stringPreferencesKey("eq_bands")
        val BASS_BOOST = intPreferencesKey("bass_boost_strength")
        val PLAYBACK_SPEED = floatPreferencesKey("playback_speed")
        val PITCH_LOCK = booleanPreferencesKey("pitch_lock")
        val WIFI_QUALITY = stringPreferencesKey("wifi_quality")
        val MOBILE_QUALITY = stringPreferencesKey("mobile_quality")
        val PREFERRED_SOURCE = stringPreferencesKey("preferred_source")
        val KINETIC_LYRICS = booleanPreferencesKey("kinetic_lyrics")
        val LYRIC_MOOD_EMOJIS = booleanPreferencesKey("lyric_mood_emojis")
        val GLOBAL_LYRIC_OFFSET = longPreferencesKey("global_lyric_offset_ms")
        val BACKDROP_MODE = stringPreferencesKey("backdrop_mode")
        val VINYL_SPIN = booleanPreferencesKey("vinyl_spin_animation")
        val THEME_ACCENT = stringPreferencesKey("theme_accent")
        val MAX_CACHE_MB = intPreferencesKey("max_cache_size_mb")
        val BT_AUTO_RESUME = booleanPreferencesKey("bluetooth_auto_resume")
        val KEEP_SCREEN_ON = booleanPreferencesKey("keep_screen_on")
        val PACE_LOCK = booleanPreferencesKey("pace_lock_enabled")
        val HAPTICS_INTENSITY = stringPreferencesKey("haptics_intensity") // legacy preset, migrated below
        val HAPTICS_STRENGTH = intPreferencesKey("haptics_strength")
        val DUAL_OUTPUT = booleanPreferencesKey("dual_output_enabled")
        val ENERGY_ARC_MODE = stringPreferencesKey("energy_arc_mode")
        val RECENT_SEARCHES = stringPreferencesKey("recent_searches")
    }

    val settings: StateFlow<MeloPairSettings> = context.settingsDataStore.data
        .map { prefs ->
            MeloPairSettings(
                syncOverMobileData = prefs[Keys.SYNC_MOBILE] ?: true,
                crossDeviceHandoff = prefs[Keys.HANDOFF] ?: true,
                crossfadeSeconds = prefs[Keys.CROSSFADE_SEC] ?: 6f,
                gaplessPlayback = prefs[Keys.GAPLESS] ?: true,
                audioNormalization = prefs[Keys.NORMALIZATION] ?: false,
                skipSilence = prefs[Keys.SKIP_SILENCE] ?: false,
                eqEnabled = prefs[Keys.EQ_ENABLED] ?: false,
                eqPreset = prefs[Keys.EQ_PRESET] ?: "Flat",
                eqBands = prefs[Keys.EQ_BANDS]?.split(",")?.mapNotNull { it.toIntOrNull() }?.takeIf { it.size == 5 }
                    ?: listOf(0, 0, 0, 0, 0),
                bassBoostStrength = prefs[Keys.BASS_BOOST] ?: 0,
                playbackSpeed = prefs[Keys.PLAYBACK_SPEED] ?: 1.0f,
                pitchLock = prefs[Keys.PITCH_LOCK] ?: true,
                wifiQuality = prefs[Keys.WIFI_QUALITY]?.let { runCatching { StreamQuality.valueOf(it) }.getOrNull() }
                    ?: StreamQuality.HIGH,
                mobileQuality = prefs[Keys.MOBILE_QUALITY]?.let { runCatching { StreamQuality.valueOf(it) }.getOrNull() }
                    ?: StreamQuality.NORMAL,
                preferredSource = prefs[Keys.PREFERRED_SOURCE]?.let { runCatching { AudioSourcePref.valueOf(it) }.getOrNull() }
                    ?: AudioSourcePref.AUTO,
                kineticLyrics = prefs[Keys.KINETIC_LYRICS] ?: true,
                lyricMoodEmojis = prefs[Keys.LYRIC_MOOD_EMOJIS] ?: true,
                globalLyricOffsetMs = prefs[Keys.GLOBAL_LYRIC_OFFSET] ?: 0L,
                backdropMode = prefs[Keys.BACKDROP_MODE]?.let { runCatching { BackdropMode.valueOf(it) }.getOrNull() }
                    ?: BackdropMode.FULL_GLASS,
                vinylSpinAnimation = prefs[Keys.VINYL_SPIN] ?: true,
                themeAccent = prefs[Keys.THEME_ACCENT]?.let { runCatching { ThemeAccent.valueOf(it) }.getOrNull() }
                    ?: ThemeAccent.ELECTRIC_CYAN,
                maxCacheSizeMb = prefs[Keys.MAX_CACHE_MB] ?: 1024,
                bluetoothAutoResume = prefs[Keys.BT_AUTO_RESUME] ?: false,
                keepScreenOn = prefs[Keys.KEEP_SCREEN_ON] ?: false,
                paceLockEnabled = prefs[Keys.PACE_LOCK] ?: false,
                hapticsStrength = prefs[Keys.HAPTICS_STRENGTH] ?: when (prefs[Keys.HAPTICS_INTENSITY]) {
                    "SUBTLE" -> 45
                    "CLUB" -> 100
                    else -> 0
                },
                dualOutputEnabled = prefs[Keys.DUAL_OUTPUT] ?: false,
                energyArcMode = prefs[Keys.ENERGY_ARC_MODE] ?: "WARM_UP_PEAK_COOL_DOWN",
                recentSearches = prefs[Keys.RECENT_SEARCHES]
                    ?.split("\n")
                    ?.map { it.trim() }
                    ?.filter { it.isNotEmpty() }
                    ?.take(8)
                    ?: emptyList()
            )
        }
        .stateIn(scope, SharingStarted.Eagerly, MeloPairSettings())

    fun updateSyncOverMobileData(enabled: Boolean) = update { it[Keys.SYNC_MOBILE] = enabled }
    fun updateCrossDeviceHandoff(enabled: Boolean) = update { it[Keys.HANDOFF] = enabled }
    fun updateCrossfadeSeconds(seconds: Float) = update { it[Keys.CROSSFADE_SEC] = seconds.coerceIn(0f, 12f) }
    fun updateGaplessPlayback(enabled: Boolean) = update { it[Keys.GAPLESS] = enabled }
    fun updateAudioNormalization(enabled: Boolean) = update { it[Keys.NORMALIZATION] = enabled }
    fun updateSkipSilence(enabled: Boolean) = update { it[Keys.SKIP_SILENCE] = enabled }
    fun updateEqEnabled(enabled: Boolean) = update { it[Keys.EQ_ENABLED] = enabled }
    fun updateEqPreset(preset: String, bands: List<Int>, bassBoost: Int) = update {
        it[Keys.EQ_PRESET] = preset
        it[Keys.EQ_BANDS] = bands.joinToString(",")
        it[Keys.BASS_BOOST] = bassBoost.coerceIn(0, 1000)
    }
    fun updateEqBand(index: Int, levelMb: Int) = scope.launch {
        context.settingsDataStore.edit { prefs ->
            val current = settings.value.eqBands.toMutableList()
            if (index in current.indices) {
                current[index] = levelMb
                prefs[Keys.EQ_BANDS] = current.joinToString(",")
                prefs[Keys.EQ_PRESET] = "Custom"
            }
        }
    }
    fun updateBassBoost(strength: Int) = update { it[Keys.BASS_BOOST] = strength.coerceIn(0, 1000) }
    fun updatePlaybackSpeed(speed: Float) = update { it[Keys.PLAYBACK_SPEED] = speed.coerceIn(0.5f, 2.0f) }
    fun updatePitchLock(enabled: Boolean) = update { it[Keys.PITCH_LOCK] = enabled }
    fun updateWifiQuality(quality: StreamQuality) = update { it[Keys.WIFI_QUALITY] = quality.name }
    fun updateMobileQuality(quality: StreamQuality) = update { it[Keys.MOBILE_QUALITY] = quality.name }
    fun updatePreferredSource(source: AudioSourcePref) = update { it[Keys.PREFERRED_SOURCE] = source.name }
    fun updateKineticLyrics(enabled: Boolean) = update { it[Keys.KINETIC_LYRICS] = enabled }
    fun updateLyricMoodEmojis(enabled: Boolean) = update { it[Keys.LYRIC_MOOD_EMOJIS] = enabled }
    fun updateGlobalLyricOffset(offsetMs: Long) = update { it[Keys.GLOBAL_LYRIC_OFFSET] = offsetMs.coerceIn(-2000L, 2000L) }
    fun updateBackdropMode(mode: BackdropMode) = update { it[Keys.BACKDROP_MODE] = mode.name }
    fun updateVinylSpinAnimation(enabled: Boolean) = update { it[Keys.VINYL_SPIN] = enabled }
    fun updateThemeAccent(accent: ThemeAccent) = update { it[Keys.THEME_ACCENT] = accent.name }
    fun updateMaxCacheSizeMb(sizeMb: Int) = update { it[Keys.MAX_CACHE_MB] = sizeMb }
    fun updateBluetoothAutoResume(enabled: Boolean) = update { it[Keys.BT_AUTO_RESUME] = enabled }
    fun updateKeepScreenOn(enabled: Boolean) = update { it[Keys.KEEP_SCREEN_ON] = enabled }
    fun updatePaceLock(enabled: Boolean) = update { it[Keys.PACE_LOCK] = enabled }
    fun updateHapticsStrength(value: Int) =
        update { it[Keys.HAPTICS_STRENGTH] = value.coerceIn(0, 100) }

    fun updateDualOutput(enabled: Boolean) = update { it[Keys.DUAL_OUTPUT] = enabled }
    fun updateEnergyArcMode(value: String) = update { it[Keys.ENERGY_ARC_MODE] = value }

    fun addRecentSearch(query: String) {
        val clean = query.replace("\n", " ").trim()
        if (clean.isEmpty()) return
        update { prefs ->
            val existing = prefs[Keys.RECENT_SEARCHES]
                ?.split("\n")
                ?.map { it.trim() }
                ?.filter { it.isNotEmpty() && !it.equals(clean, ignoreCase = true) }
                ?: emptyList()
            val updated = (listOf(clean) + existing).take(8)
            prefs[Keys.RECENT_SEARCHES] = updated.joinToString("\n")
        }
    }

    fun clearRecentSearches() = update { it.remove(Keys.RECENT_SEARCHES) }

    private fun update(block: (androidx.datastore.preferences.core.MutablePreferences) -> Unit) {
        scope.launch {
            context.settingsDataStore.edit(block)
        }
    }
}
