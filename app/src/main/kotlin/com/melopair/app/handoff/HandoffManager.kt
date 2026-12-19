package com.melopair.app.handoff

import android.content.Context
import android.os.Build
import android.util.Log
import com.google.gson.Gson
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.melopair.app.auth.AuthRepository
import com.melopair.app.model.Track
import com.melopair.app.network.MeloPairNetwork
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

data class HandoffDevice(
    val deviceId: String,
    val deviceName: String,
    val platform: String,
    val online: Boolean,
    val lastSeen: Long
)

data class HandoffPayload(
    val targetDeviceId: String = "",
    val fromDeviceName: String = "",
    val track: Track? = null,
    val queue: List<Track> = emptyList(),
    val positionMs: Long = 0L,
    val isPlaying: Boolean = true,
    val timestamp: Long = 0L
)

class HandoffManager(
    private val context: Context,
    private val scope: CoroutineScope,
    private val authRepository: AuthRepository
) {
    companion object {
        private const val TAG = "HandoffManager"
        private const val BASE_RTDB = "https://orbit-57cd6-default-rtdb.firebaseio.com"
        private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
        const val MY_DEVICE_ID = "android_session"
    }

    private val gson = Gson()
    private val client = MeloPairNetwork.okHttpClient

    private val _availableDevices = MutableStateFlow<List<HandoffDevice>>(emptyList())
    val availableDevices: StateFlow<List<HandoffDevice>> = _availableDevices.asStateFlow()

    private val _handoffNotice = MutableStateFlow<String?>(null)
    val handoffNotice: StateFlow<String?> = _handoffNotice.asStateFlow()

    private var presenceJob: Job? = null
    private var handoffListenerJob: Job? = null

    /**
     * Presence + handoff live in Firebase RTDB, which only accepts a Firebase ID
     * token via ?auth=. This app authenticates against the Cloudflare Worker, so the
     * token it holds is a Worker JWT and RTDB rejects it. Rather than polling every
     * 2s and swallowing a 401 forever (battery + log spam), stop after the first
     * rejection and make the reason visible.
     */
    @Volatile
    private var rtdbUnavailable = false

    private fun markRtdbUnavailable(code: Int) {
        if (!rtdbUnavailable) {
            rtdbUnavailable = true
            Log.w(
                TAG,
                "Firebase RTDB rejected the Cloudflare session token (HTTP $code). Cross-device " +
                    "handoff needs a Firebase ID token; it stays inactive until that is wired up."
            )
            _availableDevices.value = emptyList()
            _handoffNotice.value = "Cross-device handoff needs a Firebase sign-in"
        }
    }

    fun startListening(onReceiveHandoff: (payload: HandoffPayload) -> Unit) {
        presenceJob?.cancel()
        presenceJob = scope.launch(Dispatchers.IO) {
            while (isActive && !rtdbUnavailable) {
                val user = authRepository.currentUser.value
                // Guests hold no RTDB-usable token: make zero network calls for them.
                if (user != null && user.uid.isNotBlank() && !user.isAnonymous) {
                    updatePresence(user.uid)
                    pollAvailableDevices(user.uid)
                }
                delay(6000L)
            }
        }

        handoffListenerJob?.cancel()
        handoffListenerJob = scope.launch(Dispatchers.IO) {
            while (isActive && !rtdbUnavailable) {
                val user = authRepository.currentUser.value
                if (user != null && user.uid.isNotBlank() && !user.isAnonymous) {
                    checkIncomingHandoff(user.uid, onReceiveHandoff)
                }
                delay(2000L)
            }
        }
    }

    private suspend fun updatePresence(uid: String) {
        try {
            val token = authRepository.getValidIdToken()
            if (token.isNullOrBlank()) return
            val authQuery = "?auth=$token"
            val payload = JsonObject().apply {
                addProperty("deviceId", MY_DEVICE_ID)
                addProperty("deviceName", "${Build.MANUFACTURER.replaceFirstChar { it.uppercase() }} ${Build.MODEL}")
                addProperty("platform", "android")
                addProperty("online", true)
                addProperty("lastSeen", System.currentTimeMillis())
            }

            val req = Request.Builder()
                .url("$BASE_RTDB/presence/$uid/$MY_DEVICE_ID.json$authQuery")
                .put(payload.toString().toRequestBody(JSON_MEDIA))
                .build()
            val res = client.newCall(req).execute()
            if (res.code == 401 || res.code == 403) markRtdbUnavailable(res.code)
            res.close()
        } catch (e: Exception) {
            Log.w(TAG, "updatePresence warning: ${e.message}")
        }
    }

    private suspend fun pollAvailableDevices(uid: String) {
        try {
            val token = authRepository.getValidIdToken()
            if (token.isNullOrBlank()) return
            val authQuery = "?auth=$token"
            val req = Request.Builder()
                .url("$BASE_RTDB/presence/$uid.json$authQuery")
                .get()
                .build()

            val res = client.newCall(req).execute()
            if (res.code == 401 || res.code == 403) {
                markRtdbUnavailable(res.code)
                res.close()
                return
            }
            if (res.isSuccessful) {
                val body = res.body?.string().orEmpty()
                res.close()
                if (body.isNotBlank() && body != "null") {
                    val json = JsonParser.parseString(body).asJsonObject
                    val now = System.currentTimeMillis()
                    val devices = mutableListOf<HandoffDevice>()

                    for ((devId, devVal) in json.entrySet()) {
                        if (devId == MY_DEVICE_ID) continue
                        val obj = devVal.asJsonObject
                        val lastSeen = obj.get("lastSeen")?.asLong ?: 0L
                        val isOnline = obj.get("online")?.asBoolean ?: false
                        // Consider device online if active within last 25 seconds
                        if (isOnline && (now - lastSeen) < 25_000L) {
                            devices.add(
                                HandoffDevice(
                                    deviceId = devId,
                                    deviceName = obj.get("deviceName")?.asString ?: "Other Device",
                                    platform = obj.get("platform")?.asString ?: "windows",
                                    online = true,
                                    lastSeen = lastSeen
                                )
                            )
                        }
                    }
                    _availableDevices.value = devices
                }
            } else {
                res.close()
            }
        } catch (e: Exception) {
            Log.w(TAG, "pollAvailableDevices warning: ${e.message}")
        }
    }

    private suspend fun checkIncomingHandoff(uid: String, onReceiveHandoff: (HandoffPayload) -> Unit) {
        try {
            val token = authRepository.getValidIdToken()
            if (token.isNullOrBlank()) return
            val authQuery = "?auth=$token"
            val req = Request.Builder()
                .url("$BASE_RTDB/handoff/$uid.json$authQuery")
                .get()
                .build()

            val res = client.newCall(req).execute()
            if (res.code == 401 || res.code == 403) {
                markRtdbUnavailable(res.code)
                res.close()
                return
            }
            if (res.isSuccessful) {
                val body = res.body?.string().orEmpty()
                res.close()
                if (body.isNotBlank() && body != "null") {
                    val json = JsonParser.parseString(body).asJsonObject
                    val targetId = json.get("targetDeviceId")?.asString ?: ""
                    val timestamp = json.get("timestamp")?.asLong ?: 0L
                    val now = System.currentTimeMillis()

                    if (targetId == MY_DEVICE_ID && (now - timestamp) < 20_000L) {
                        Log.i(TAG, "Incoming handoff received from ${json.get("fromDeviceName")?.asString}")
                        val payload = gson.fromJson(json, HandoffPayload::class.java)

                        // Immediately clear handoff node to avoid infinite playback loops
                        clearHandoffNode(uid)

                        scope.launch(Dispatchers.Main) {
                            _handoffNotice.value = "Continued from ${payload.fromDeviceName}"
                            onReceiveHandoff(payload)
                        }
                    }
                }
            } else {
                res.close()
            }
        } catch (e: Exception) {
            Log.w(TAG, "checkIncomingHandoff warning: ${e.message}")
        }
    }

    fun initiateHandoff(
        targetDeviceId: String,
        currentTrack: Track,
        queue: List<Track>,
        positionMs: Long
    ) {
        val user = authRepository.currentUser.value ?: return
        if (user.isAnonymous) {
            _handoffNotice.value = "Sign in with Google to hand off playback"
            return
        }
        scope.launch(Dispatchers.IO) {
            try {
                val token = authRepository.getValidIdToken()
                if (token.isNullOrBlank()) return@launch
                val authQuery = "?auth=$token"
                val payload = JsonObject().apply {
                    addProperty("targetDeviceId", targetDeviceId)
                    addProperty("fromDeviceName", "${Build.MANUFACTURER.replaceFirstChar { it.uppercase() }} ${Build.MODEL}")
                    addProperty("positionMs", positionMs)
                    addProperty("isPlaying", true)
                    addProperty("timestamp", System.currentTimeMillis())
                    add("track", JsonParser.parseString(gson.toJson(currentTrack)).asJsonObject)
                    val queueSlice = queue.take(25)
                    add("queue", JsonParser.parseString(gson.toJson(queueSlice)).asJsonArray)
                }

                val req = Request.Builder()
                    .url("$BASE_RTDB/handoff/${user.uid}.json$authQuery")
                    .put(payload.toString().toRequestBody(JSON_MEDIA))
                    .build()
                client.newCall(req).execute().close()
                Log.i(TAG, "Dispatched handoff to device: $targetDeviceId")
            } catch (e: Exception) {
                Log.e(TAG, "initiateHandoff error: ${e.message}")
            }
        }
    }

    private suspend fun clearHandoffNode(uid: String) {
        try {
            val token = authRepository.getValidIdToken()
            if (token.isNullOrBlank()) return
            val authQuery = "?auth=$token"
            val req = Request.Builder()
                .url("$BASE_RTDB/handoff/$uid.json$authQuery")
                .delete()
                .build()
            client.newCall(req).execute().close()
        } catch (e: Exception) {
            // Ignore
        }
    }

    fun clearNotice() {
        _handoffNotice.value = null
    }

    fun stop() {
        presenceJob?.cancel()
        handoffListenerJob?.cancel()
    }
}
