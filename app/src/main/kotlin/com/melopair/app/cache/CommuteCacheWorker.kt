package com.melopair.app.cache

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Zero-Data Smart Commute Cache Manager.
 *
 * Monitors unmetered Wi-Fi + charging state to pre-fetch upcoming 15-20 Up Next
 * tracks & LRCLIB lyrics, and evicts played tracks > 2 positions behind.
 */
class CommuteCacheManager(private val context: Context) {

    companion object {
        private const val TAG = "CommuteCacheManager"
        private const val SYNC_INTERVAL_MS = 30 * 60 * 1000L // 30 min
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var syncJob: Job? = null

    fun isUnmeteredWifi(): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    fun isCharging(): Boolean {
        val bm = context.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
        return bm.isCharging
    }

    fun startPeriodicSync(
        requireCharging: Boolean = true,
        onPrefetchWindow: suspend () -> Unit
    ) {
        syncJob?.cancel()
        syncJob = scope.launch {
            while (isActive) {
                if (isUnmeteredWifi() && (!requireCharging || isCharging())) {
                    Log.d(TAG, "Unmetered Wi-Fi ready; running Smart Commute Cache pre-fetch")
                    runCatching { onPrefetchWindow() }
                }
                delay(SYNC_INTERVAL_MS)
            }
        }
    }

    fun stop() {
        syncJob?.cancel()
        syncJob = null
    }
}
