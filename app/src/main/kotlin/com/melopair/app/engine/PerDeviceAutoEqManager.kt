package com.melopair.app.engine

import android.content.Context
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Handler
import android.os.Looper

/**
 * Per-Device Auto-EQ Profiles.
 *
 * Listens for audio output route changes (Bluetooth A2DP, Wired Headset, USB, Speaker)
 * via AudioManager.AudioDeviceCallback and automatically applies the user's saved
 * EQ preset & Spatial 3D state for that device.
 */
class PerDeviceAutoEqManager(
    private val context: Context,
    private val onApplyProfile: (deviceKey: String, deviceLabel: String, eqPresetId: String, spatialEnabled: Boolean) -> Unit
) {
    private val prefs = context.getSharedPreferences("melopair_device_eq", Context.MODE_PRIVATE)
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val handler = Handler(Looper.getMainLooper())
    private var registered = false

    private val callback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) {
            val preferred = addedDevices.firstOrNull { isOutputRoute(it.type) } ?: return
            val key = deviceKey(preferred)
            val preset = prefs.getString("${key}_eq", null) ?: return
            val spatial = prefs.getBoolean("${key}_spatial", false)
            onApplyProfile(key, preferred.productName?.toString().orEmpty().ifBlank { "Audio Device" }, preset, spatial)
        }
    }

    fun start() {
        if (registered) return
        audioManager.registerAudioDeviceCallback(callback, handler)
        registered = true
    }

    fun stop() {
        if (!registered) return
        audioManager.unregisterAudioDeviceCallback(callback)
        registered = false
    }

    fun saveDeviceProfile(deviceKey: String, eqPresetId: String, spatialEnabled: Boolean) {
        prefs.edit()
            .putString("${deviceKey}_eq", eqPresetId)
            .putBoolean("${deviceKey}_spatial", spatialEnabled)
            .apply()
    }

    fun currentOutputDeviceKey(): String {
        val devices = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        val active = devices.firstOrNull { isOutputRoute(it.type) }
        return if (active != null) deviceKey(active) else "speaker_default"
    }

    private fun deviceKey(info: AudioDeviceInfo): String {
        val rawName = info.productName?.toString().orEmpty().replace(Regex("[^a-zA-Z0-9_-]"), "_")
        return "${rawName}_${info.type}"
    }

    private fun isOutputRoute(type: Int): Boolean {
        return type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
            type == AudioDeviceInfo.TYPE_BLE_HEADSET ||
            type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
            type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
            type == AudioDeviceInfo.TYPE_USB_HEADSET ||
            type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
    }
}
