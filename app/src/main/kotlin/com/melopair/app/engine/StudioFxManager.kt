package com.melopair.app.engine

import android.content.Context
import android.content.SharedPreferences
import android.media.audiofx.BassBoost
import android.media.audiofx.Equalizer
import android.media.audiofx.Virtualizer
import android.util.Log
import kotlin.math.min

/**
 * Native Studio FX DSP Manager wrapping Equalizer (5-Band), BassBoost,
 * and Audiophile Boom 3D Audio Engine persistence.
 *
 * Persists all preset and slider changes into SharedPreferences and safely
 * handles OEM-specific AudioFX exceptions (e.g., UnsupportedOperationException).
 */
class StudioFxManager(private val context: Context) {

    companion object {
        private const val TAG = "StudioFxManager"
        private const val PREFS_NAME = "melopair_studio_fx_prefs"
        private const val KEY_FX_ENABLED = "fx_enabled"
        private const val KEY_PRESET_NAME = "preset_name"
        private const val KEY_BASS_STRENGTH = "bass_strength"
        private const val KEY_SURROUND_STRENGTH = "surround_strength"
        private const val KEY_BAND_PREFIX = "band_gain_"

        // Boom 3D Keys
        private const val KEY_BOOM_ACTIVE = "boom_active"
        private const val KEY_BOOM_WIDTH = "boom_width"
        private const val KEY_BOOM_ELEVATION = "boom_elevation"
        private const val KEY_BOOM_SUB_BASS_ENABLED = "boom_sub_bass_enabled"
        private const val KEY_BOOM_SUB_BASS_GAIN = "boom_sub_bass_gain"
        private const val KEY_BOOM_FIDELITY_ENABLED = "boom_fidelity_enabled"
        private const val KEY_BOOM_FIDELITY_GAIN = "boom_fidelity_gain"
        private const val KEY_BOOM_ROOM_ENABLED = "boom_room_enabled"
        private const val KEY_BOOM_ROOM_MIX = "boom_room_mix"
        private const val KEY_BOOM_NIGHT_MODE = "boom_night_mode"
        private const val KEY_BOOM_PRESET = "boom_preset"
    }

    private val prefs: SharedPreferences = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    var fxEnabled: Boolean = prefs.getBoolean(KEY_FX_ENABLED, false)
        private set

    var currentPreset: String = prefs.getString(KEY_PRESET_NAME, "Flat") ?: "Flat"
        private set

    val bandGains = FloatArray(5) { i ->
        prefs.getFloat("${KEY_BAND_PREFIX}$i", 0f)
    }

    var bassStrength: Int = prefs.getInt(KEY_BASS_STRENGTH, 0)
        private set

    var surroundStrength: Int = prefs.getInt(KEY_SURROUND_STRENGTH, 0)
        private set

    // Boom 3D State
    var boom3dActive: Boolean = prefs.getBoolean(KEY_BOOM_ACTIVE, false)
        private set
    var boom3dWidth: Float = prefs.getFloat(KEY_BOOM_WIDTH, 150f)
        private set
    var boom3dElevation: Float = prefs.getFloat(KEY_BOOM_ELEVATION, 35f)
        private set
    var boom3dSubBassEnabled: Boolean = prefs.getBoolean(KEY_BOOM_SUB_BASS_ENABLED, true)
        private set
    var boom3dSubBassGainDb: Float = prefs.getFloat(KEY_BOOM_SUB_BASS_GAIN, 4.5f)
        private set
    var boom3dFidelityEnabled: Boolean = prefs.getBoolean(KEY_BOOM_FIDELITY_ENABLED, true)
        private set
    var boom3dFidelityGainDb: Float = prefs.getFloat(KEY_BOOM_FIDELITY_GAIN, 3.0f)
        private set
    var boom3dRoomEnabled: Boolean = prefs.getBoolean(KEY_BOOM_ROOM_ENABLED, true)
        private set
    var boom3dRoomMixPercent: Float = prefs.getFloat(KEY_BOOM_ROOM_MIX, 25f)
        private set
    var boom3dNightModeEnabled: Boolean = prefs.getBoolean(KEY_BOOM_NIGHT_MODE, false)
        private set
    var boom3dPreset: String = prefs.getString(KEY_BOOM_PRESET, "3D Holographic") ?: "3D Holographic"
        private set

    // Hardware AudioFX instances per audioSessionId
    private var activeSessionId: Int = 0
    private var equalizer: Equalizer? = null
    private var bassBoost: BassBoost? = null
    private var virtualizer: Virtualizer? = null

    /**
     * Attaches effects to the specified ExoPlayer audioSessionId.
     * Safely releases old effect instances and re-applies current state.
     */
    @Synchronized
    fun attachToAudioSession(audioSessionId: Int) {
        if (audioSessionId == 0 || audioSessionId == -1) return
        if (audioSessionId == activeSessionId && equalizer != null) return

        releaseCurrentEffects()
        activeSessionId = audioSessionId

        // 1. Equalizer setup
        runCatching {
            equalizer = Equalizer(0, audioSessionId).apply {
                enabled = fxEnabled
            }
            applyBandGainsToHardware()
        }.onFailure {
            Log.w(TAG, "Hardware Equalizer init failed on session $audioSessionId: ${it.message}")
        }

        // 2. BassBoost setup
        runCatching {
            bassBoost = BassBoost(0, audioSessionId).apply {
                enabled = fxEnabled
                if (strengthSupported) {
                    setStrength(bassStrength.coerceIn(0, 1000).toShort())
                }
            }
        }.onFailure {
            Log.w(TAG, "Hardware BassBoost init failed on session $audioSessionId: ${it.message}")
        }

        virtualizer = null
        Log.d(TAG, "Studio FX attached to audioSession $audioSessionId (EQ=${equalizer != null}, Bass=${bassBoost != null}, DSP=Spatial3DAudioProcessor)")
    }

    private fun applyBandGainsToHardware() {
        val eq = equalizer ?: return
        runCatching {
            val numBands = min(eq.numberOfBands.toInt(), 5)
            val range = eq.bandLevelRange
            val minMb = range[0]
            val maxMb = range[1]

            for (i in 0 until numBands) {
                val db = bandGains[i]
                val mb = (db * 100).toInt().coerceIn(minMb.toInt(), maxMb.toInt()).toShort()
                eq.setBandLevel(i.toShort(), mb)
            }
        }.onFailure {
            Log.w(TAG, "Failed applying band gains: ${it.message}")
        }
    }

    fun setFxEnabled(enabled: Boolean) {
        fxEnabled = enabled
        prefs.edit().putBoolean(KEY_FX_ENABLED, enabled).apply()
        runCatching { equalizer?.enabled = enabled }
        runCatching { bassBoost?.enabled = enabled }
    }

    fun setBandGain(band: Int, gainDb: Float) {
        if (band in 0..4) {
            bandGains[band] = gainDb.coerceIn(-12f, 12f)
            prefs.edit().putFloat("${KEY_BAND_PREFIX}$band", bandGains[band]).apply()
            currentPreset = "Custom"
            prefs.edit().putString(KEY_PRESET_NAME, "Custom").apply()
            applyBandGainsToHardware()
        }
    }

    fun setEqualizerBand(band: Int, gainDb: Float) = setBandGain(band, gainDb)

    fun setBassBoostStrength(strength: Int) {
        bassStrength = strength.coerceIn(0, 1000)
        prefs.edit().putInt(KEY_BASS_STRENGTH, bassStrength).apply()
        runCatching {
            if (bassBoost?.strengthSupported == true) {
                bassBoost?.setStrength(bassStrength.toShort())
            }
        }
    }

    fun setSurround3DStrength(strength: Int) {
        surroundStrength = strength.coerceIn(0, 1000)
        prefs.edit().putInt(KEY_SURROUND_STRENGTH, surroundStrength).apply()
    }

    // =========================================================================
    // BOOM 3D SETTERS
    // =========================================================================

    fun setBoom3dActive(active: Boolean) {
        boom3dActive = active
        prefs.edit().putBoolean(KEY_BOOM_ACTIVE, active).apply()
    }

    fun setBoom3dWidth(width: Float) {
        boom3dWidth = width.coerceIn(0f, 200f)
        prefs.edit().putFloat(KEY_BOOM_WIDTH, boom3dWidth).apply()
    }

    fun setBoom3dElevation(elevation: Float) {
        boom3dElevation = elevation.coerceIn(-90f, 90f)
        prefs.edit().putFloat(KEY_BOOM_ELEVATION, boom3dElevation).apply()
    }

    fun setBoom3dSubBass(enabled: Boolean, gainDb: Float) {
        boom3dSubBassEnabled = enabled
        boom3dSubBassGainDb = gainDb.coerceIn(0f, 12f)
        prefs.edit()
            .putBoolean(KEY_BOOM_SUB_BASS_ENABLED, enabled)
            .putFloat(KEY_BOOM_SUB_BASS_GAIN, boom3dSubBassGainDb)
            .apply()
    }

    fun setBoom3dFidelity(enabled: Boolean, gainDb: Float) {
        boom3dFidelityEnabled = enabled
        boom3dFidelityGainDb = gainDb.coerceIn(0f, 12f)
        prefs.edit()
            .putBoolean(KEY_BOOM_FIDELITY_ENABLED, enabled)
            .putFloat(KEY_BOOM_FIDELITY_GAIN, boom3dFidelityGainDb)
            .apply()
    }

    fun setBoom3dRoom(enabled: Boolean, mixPercent: Float) {
        boom3dRoomEnabled = enabled
        boom3dRoomMixPercent = mixPercent.coerceIn(0f, 100f)
        prefs.edit()
            .putBoolean(KEY_BOOM_ROOM_ENABLED, enabled)
            .putFloat(KEY_BOOM_ROOM_MIX, boom3dRoomMixPercent)
            .apply()
    }

    fun setBoom3dNightMode(enabled: Boolean) {
        boom3dNightModeEnabled = enabled
        prefs.edit().putBoolean(KEY_BOOM_NIGHT_MODE, enabled).apply()
    }

    fun setBoom3dPreset(preset: String) {
        boom3dPreset = preset
        prefs.edit().putString(KEY_BOOM_PRESET, preset).apply()
    }

    fun setPreset(name: String) {
        currentPreset = name
        prefs.edit().putString(KEY_PRESET_NAME, name).apply()
        when (name.lowercase()) {
            "bass boost" -> {
                bandGains[0] = 5f; bandGains[1] = 3.5f; bandGains[2] = 0f; bandGains[3] = 1f; bandGains[4] = 2f
                setBassBoostStrength(600)
                setSurround3DStrength(200)
            }
            "studio vocal", "studio", "vocal" -> {
                bandGains[0] = -1.5f; bandGains[1] = 1f; bandGains[2] = 4f; bandGains[3] = 3f; bandGains[4] = 1.5f
                setBassBoostStrength(150)
                setSurround3DStrength(350)
            }
            "custom" -> {
                // Keep existing user-adjusted band gains
            }
            "electronic / dance", "electronic" -> {
                bandGains[0] = 4.5f; bandGains[1] = 2.5f; bandGains[2] = -1f; bandGains[3] = 2.5f; bandGains[4] = 4.5f
                setBassBoostStrength(450)
                setSurround3DStrength(500)
            }
            "chill / acoustic", "chill" -> {
                bandGains[0] = 2f; bandGains[1] = 1f; bandGains[2] = 0f; bandGains[3] = 1.5f; bandGains[4] = 2.5f
                setBassBoostStrength(200)
                setSurround3DStrength(400)
            }
            "late night" -> {
                bandGains[0] = -1f; bandGains[1] = 0f; bandGains[2] = 2f; bandGains[3] = 1f; bandGains[4] = -2f
                setBassBoostStrength(100)
                setSurround3DStrength(300)
            }
            "treble boost" -> {
                bandGains[0] = -2f; bandGains[1] = 0f; bandGains[2] = 1f; bandGains[3] = 3.5f; bandGains[4] = 6f
                setBassBoostStrength(0)
                setSurround3DStrength(250)
            }
            else -> { // Flat
                bandGains[0] = 0f; bandGains[1] = 0f; bandGains[2] = 0f; bandGains[3] = 0f; bandGains[4] = 0f
                setBassBoostStrength(0)
                setSurround3DStrength(0)
            }
        }
        for (i in 0..4) {
            prefs.edit().putFloat("${KEY_BAND_PREFIX}$i", bandGains[i]).apply()
        }
        applyBandGainsToHardware()
    }

    private fun releaseCurrentEffects() {
        runCatching { equalizer?.release() }
        runCatching { bassBoost?.release() }
        runCatching { virtualizer?.release() }
        equalizer = null
        bassBoost = null
        virtualizer = null
        activeSessionId = 0
    }

    fun release() {
        releaseCurrentEffects()
    }
}
