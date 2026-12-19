package com.melopair.app.rooms

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.util.Log
import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import com.melopair.app.model.Track
import com.melopair.app.network.CloudflareConfig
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
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.util.UUID

data class RoomHostSnapshot(
    val track: Track?,
    val positionMs: Long,
    val isPlaying: Boolean,
    val isReady: Boolean = true
)

data class RoomSyncState(
    val connected: Boolean = false,
    val isHost: Boolean = false,
    val transport: RoomTransport = RoomTransport.CLOUD_RELAY,
    val roomId: String = "",
    val hostAddress: String = "",
    val qrBitmap: Bitmap? = null,
    val rttMs: Long = 0L,
    val clockOffsetMs: Long = 0L,
    val userLatencyNudgeMs: Long = 0L,
    val membersCount: Int = 1,
    val members: List<RoomMember> = emptyList(),
    val queue: List<RoomQueueItem> = emptyList(),
    val reactions: List<RoomReaction> = emptyList(),
    val karaokeMode: Boolean = false,
    val driftMs: Long = 0L,
    val lastError: String? = null,
    val localJoinUrl: String? = null,
    val localBrowserQrBitmap: Bitmap? = null,
    val currentRoomLyrics: String? = null,
    val isCrossfading: Boolean = false,
    val crossfadeProgress: Float = 0f,
    val passTheAuxEnabled: Boolean = true,
    val vibePrompts: List<RoomVibePrompt> = emptyList(),
    val autoSyncEnabled: Boolean = true,
    val jitterMs: Double = 0.0,
    val driftDoubleMs: Double = 0.0,
    val pllLocked: Boolean = false,
    val lockMode: String = "OPEN",
    val pinRequired: Boolean = false,
    val lowDataGuestMode: Boolean = false,
    val activeLyricLine: String = "",
    val activeLyricIndex: Int = -1,
    val hasWebGuests: Boolean = false,
    val cloudStatus: String = "Cloud: Connecting",
    val isCalibrated: Boolean = false,
    val chatMessages: List<RoomVibePrompt> = emptyList()
)

/**
 * Melo Room client/server.
 *
 * Phase 1 root-cause fixes vs the previous implementation:
 *  - Speaks the Desktop host protocol (LAN `ws://host:port`, `join` / `pong` / `state_sync`)
 *    instead of inventing a third protocol.
 *  - Parses the Desktop snapshot shape (`track{...}`, `position` seconds) *and* the flat
 *    Android shape (`trackId`, `positionMs`), so either side can host.
 *  - Publishes positions in ms **and** seconds so both sides understand them.
 *  - Anchors every snapshot to a shared server clock ([ServerClock]) so drift is
 *    measurable in milliseconds rather than "whatever this phone's clock says".
 *
 * This object is owned by [com.melopair.app.service.MeloPairPlaybackService] so the room
 * keeps syncing with the screen off and while the app is backgrounded.
 */
class RoomSyncManager(
    private val scope: CoroutineScope,
    private val appContext: Context? = null
) {

    companion object {
        private const val TAG = "RoomSyncManager"
        private const val STATE_INTERVAL_MS = 2_500L
        private const val STATE_INTERVAL_PAUSED_MS = 2_500L
        private const val PRESENCE_INTERVAL_MS = 4_000L
        private const val MEMBER_TIMEOUT_MS = 14_000L
        private const val REACTION_TTL_MS = 4_500L
        private const val VIBE_TTL_MS = 5_000L
    }

    interface Listener {
        /** Host snapshot that should be applied to this device's player. */
        fun onRemoteState(state: RemoteRoomState)

        /** Authoritative shared queue changed (host broadcast). */
        fun onQueueChanged(queue: List<RoomQueueItem>)

        /** A member floated a karaoke reaction burst. */
        fun onReaction(reaction: RoomReaction)

        /** Karaoke mode changed for the room. */
        fun onKaraokeChanged(enabled: Boolean)

        /** Transport connected/disconnected. */
        fun onConnectionChanged(connected: Boolean)

        /** Real-time synced lyrics updated for the room. */
        fun onLyricsSync(lrcText: String) {}

        /** Scheduled 1 kHz acoustic sync chime. */
        fun onSyncBeep(delayMs: Long) {}

        /** Host emitted PRELOAD_NEXT 10s before crossfade/end. */
        fun onPreloadNext(track: Track) {}
    }

    private val gson = Gson()
    private val client = MeloPairNetwork.okHttpClient
    val clockSyncEngine = ClockSyncEngine()
    val pllController = PllSyncController()
    private var calibrationLoopJob: Job? = null

    /**
     * Lazy on purpose: constructing this manager must never touch the network, Firebase or
     * any other subsystem. A previous revision did clock/Firebase work from `init`, and
     * because the manager was built while the ViewModel was being created, that killed the
     * app on launch with "Default FirebaseApp is not initialized". Nothing here may throw
     * before a room is actually hosted or joined.
     */
    private val serverClock by lazy { ServerClock() }
    private val firebaseRoomSync by lazy { FirebaseRoomSync() }

    val myUid: String = "android_${UUID.randomUUID().toString().take(8)}"
    private val myDeviceName: String = RoomProtocol.deviceName

    private val _syncState = MutableStateFlow(RoomSyncState())
    val syncState: StateFlow<RoomSyncState> = _syncState.asStateFlow()

    var listener: Listener? = null

    @Volatile
    var currentRoomId: String? = null
        private set

    @Volatile
    var isHost: Boolean = false
        private set

    @Volatile
    var userLatencyNudgeMs: Long = 0L

    @Volatile
    private var karaokeMode: Boolean = false

    @Volatile
    private var lastRemoteState: RemoteRoomState? = null

    private var webSocket: WebSocket? = null
    private var transport: RoomTransport = RoomTransport.CLOUD_RELAY
    private var hostAddress: String = ""

    private var hostSyncJob: Job? = null
    private var presenceJob: Job? = null
    private var housekeepingJob: Job? = null
    private var reconnectJob: Job? = null
    private var clockJob: Job? = null
    private var reconnectAttempt = 0
    private var manualDisconnect = false
    private var sequenceId = 0L
    @Volatile
    private var localStateVersion = 0L
    @Volatile
    private var trackEpoch = 0L
    @Volatile
    private var lastTrackEpochTrackId: String = ""
    @Volatile
    private var explicitStopped = false
    private var clockRefreshJob: Job? = null

    private val members = linkedMapOf<String, RoomMember>()
    private val reactions = mutableListOf<RoomReaction>()
    private val vibePrompts = mutableListOf<RoomVibePrompt>()
    private var passTheAuxEnabled: Boolean = true
    private var networkCallback: android.net.ConnectivityManager.NetworkCallback? = null
    private val queue = mutableListOf<RoomQueueItem>()

    private var hostSnapshotProvider: (() -> RoomHostSnapshot)? = null
    private var localHostServer: LocalRoomHostServer? = null
    private var browserListenersCount: Int = 0
    private var liveTapA: com.melopair.app.engine.LiveRoomAudioTap? = null
    private var liveTapB: com.melopair.app.engine.LiveRoomAudioTap? = null
    private var liveAudioBroadcaster: LiveAudioBroadcaster? = null
    @Volatile
    private var lastHostTrack: Track? = null
    @Volatile
    private var lastHostStreamUrl: String = ""
    @Volatile
    private var lastHostStateAtMs: Long = 0L
    @Volatile
    private var lastPreloadedTrackId: String = ""
    @Volatile
    private var roomPinCode: String = ""
    private val chatMessages = mutableListOf<RoomVibePrompt>()

    @Volatile
    private var currentRoomLyrics: String? = null

    fun updateHostAudioSource(
        streamUrl: String,
        headers: Map<String, String> = emptyMap(),
        track: Track? = null,
        isPlaying: Boolean = false,
        positionMs: Long = 0L
    ) {
        val prevId = lastHostTrack?.effectiveId
        lastHostTrack = track
        if (streamUrl.isNotBlank()) {
            lastHostStreamUrl = streamUrl
        } else if (track?.effectiveId != prevId) {
            lastHostStreamUrl = ""
        }
        localHostServer?.activeAudioSource = LocalRoomHostServer.ActiveAudioSource(
            streamUrl = streamUrl,
            headers = headers,
            track = track,
            isPlaying = isPlaying,
            positionMs = positionMs
        )
    }

    fun attachLiveAudioTaps(
        tapA: com.melopair.app.engine.LiveRoomAudioTap,
        tapB: com.melopair.app.engine.LiveRoomAudioTap
    ) {
        liveTapA = tapA
        liveTapB = tapB
        syncLiveBroadcasterState()
    }

    private fun syncLiveBroadcasterState() {
        val shouldRun = isHost &&
            !manualDisconnect &&
            transport == RoomTransport.CLOUD_RELAY &&
            browserListenersCount > 0 &&
            webSocket != null
        if (shouldRun) {
            val tapA = liveTapA ?: return
            val tapB = liveTapB ?: return
            val broadcaster = liveAudioBroadcaster ?: LiveAudioBroadcaster(
                scope = scope,
                tapA = tapA,
                tapB = tapB,
                sendBinary = { bytes -> webSocket?.send(bytes) == true }
            ).also { liveAudioBroadcaster = it }
            broadcaster.start()
        } else {
            liveAudioBroadcaster?.stop()
        }
    }

    fun publishLyrics(lrcText: String) {
        currentRoomLyrics = lrcText
        _syncState.value = _syncState.value.copy(currentRoomLyrics = lrcText)
        if (!isHost) return
        sendJson(JsonObject().apply {
            addProperty("type", RoomProtocol.TYPE_LYRICS_SYNC)
            addProperty("uid", myUid)
            addProperty("currentRoomLyrics", lrcText)
        })
    }

    // ---------------------------------------------------------------------
    // Public controls
    // ---------------------------------------------------------------------

    fun setLatencyNudge(nudgeMs: Long, deviceKey: String = "speaker") {
        val clamped = nudgeMs.coerceIn(-250L, 250L)
        userLatencyNudgeMs = clamped
        _syncState.value = _syncState.value.copy(userLatencyNudgeMs = clamped)
        runCatching {
            appContext?.getSharedPreferences("melopair_room_nudge", Context.MODE_PRIVATE)
                ?.edit()
                ?.putLong("nudge_$deviceKey", clamped)
                ?.apply()
        }
    }

    fun loadLatencyNudgeForDevice(deviceKey: String): Long {
        val saved = runCatching {
            appContext?.getSharedPreferences("melopair_room_nudge", Context.MODE_PRIVATE)
                ?.getLong("nudge_$deviceKey", 0L)
        }.getOrNull() ?: 0L
        userLatencyNudgeMs = saved.coerceIn(-250L, 250L)
        _syncState.value = _syncState.value.copy(userLatencyNudgeMs = userLatencyNudgeMs)
        return userLatencyNudgeMs
    }

    fun setAutoSyncEnabled(enabled: Boolean) {
        _syncState.value = _syncState.value.copy(autoSyncEnabled = enabled)
    }

    fun forceResync() {
        clockSyncEngine.reset()
        pllController.reset()
        localStateVersion = 0L
        trackEpoch = 0L
        lastTrackEpochTrackId = ""
        explicitStopped = false
        start6PingCalibration()
        if (!isHost) {
            sendJson(JsonObject().apply {
                addProperty("type", RoomProtocol.TYPE_REQUEST_SYNC)
                addProperty("uid", myUid)
                addProperty("roomCode", currentRoomId ?: "")
            })
            lastRemoteState?.let { dispatchToMain { listener?.onRemoteState(it) } }
        } else {
            scope.launch { broadcastState(force = true) }
        }
    }

    fun triggerSyncBeep() {
        val triggerHostMonoMs = clockSyncEngine.nowMonoMs() +
            (if (isHost) 0.0 else clockSyncEngine.clockOffsetMs) + 600.0
        val beepServerTimeMs = hostServerNowMs() + 600L
        sendJson(JsonObject().apply {
            addProperty("type", RoomProtocol.TYPE_SYNC_BEEP)
            addProperty("uid", myUid)
            addProperty("triggerHostMonoMs", triggerHostMonoMs)
            addProperty("beepServerTimeMs", beepServerTimeMs)
        })
        dispatchToMain { listener?.onSyncBeep(600L) }
    }

    fun hostServerNowMs(): Long =
        android.os.SystemClock.elapsedRealtime() + clockSyncEngine.clockOffsetMs.toLong()

    private fun start6PingCalibration() {
        clockSyncEngine.startCalibrationBurst(scope, count = 5, intervalMs = 120L) { sendMs ->
            sendJson(JsonObject().apply {
                addProperty("type", RoomProtocol.TYPE_PING)
                addProperty("t0", sendMs)
                addProperty("clientSendMs", sendMs)
                addProperty("t1", sendMs.toLong())
            })
        }
    }

    private fun startPeriodicCalibrationLoop() {
        calibrationLoopJob?.cancel()
        calibrationLoopJob = scope.launch(Dispatchers.IO) {
            // Hard 1,500 ms initial calibration timeout: never block on "Calibrating..."
            withTimeoutOrNull(1_500L) {
                start6PingCalibration()
                while (isActive && clockSyncEngine.sampleCount < 3) {
                    delay(50L)
                }
            }
            if (!clockSyncEngine.isCalibrated) {
                clockSyncEngine.markCalibrated()
            }
            _syncState.value = _syncState.value.copy(
                isCalibrated = true,
                cloudStatus = if (_syncState.value.connected) "Cloud: Connected" else _syncState.value.cloudStatus
            )
            while (isActive && !manualDisconnect) {
                delay(5_000L)
                start6PingCalibration()
            }
        }
    }

    /** Latest expected position for the current remote snapshot (null when idle). */
    fun expectedRemotePositionMs(outputPipelineLatencyMs: Double = 0.0): Long? {
        val state = lastRemoteState ?: return null
        if (!state.isPlaying) return null
        if (transport == RoomTransport.DESKTOP_HOST && state.hostMonoMs > 0.0 && clockSyncEngine.sampleCount > 0) {
            val expected = pllController.computeExpectedPosMs(
                basePosMs = state.positionMs.toDouble(),
                isPlaying = state.isPlaying,
                hostMonoMs = state.hostMonoMs,
                localMonoMs = clockSyncEngine.nowMonoMs(),
                clockOffsetMs = clockSyncEngine.clockOffsetMs,
                userLatencyNudgeMs = userLatencyNudgeMs.toDouble(),
                outputPipelineLatencyMs = outputPipelineLatencyMs
            )
            return expected.toLong()
        }
        return state.expectedPositionMs(userLatencyNudgeMs) + outputPipelineLatencyMs.toLong()
    }

    fun remoteIsPlaying(): Boolean? = lastRemoteState?.isPlaying

    fun reportDrift(driftMs: Double) {
        val rounded = driftMs.toLong()
        val locked = kotlin.math.abs(driftMs) <= 2.0
        if (_syncState.value.driftMs == rounded && _syncState.value.pllLocked == locked) return
        _syncState.value = _syncState.value.copy(
            driftMs = rounded,
            driftDoubleMs = driftMs,
            pllLocked = locked
        )
    }

    fun setKaraokeMode(enabled: Boolean) {
        karaokeMode = enabled
        _syncState.value = _syncState.value.copy(karaokeMode = enabled)
        dispatchToMain { listener?.onKaraokeChanged(enabled) }
        if (isHost) {
            scope.launch { broadcastState(force = true) }
        } else {
            sendJson(JsonObject().apply {
                addProperty("type", RoomProtocol.TYPE_KARAOKE)
                addProperty("uid", myUid)
                addProperty("enabled", enabled)
            })
        }
    }

    fun sendReaction(emoji: String) {
        val clean = emoji.trim().take(8)
        if (clean.isEmpty()) return
        val reaction = RoomReaction(
            id = UUID.randomUUID().toString().take(8),
            uid = myUid,
            emoji = clean,
            atMs = System.currentTimeMillis(),
            senderName = myDeviceName
        )
        appendReaction(reaction)
        sendJson(JsonObject().apply {
            addProperty("type", RoomProtocol.TYPE_REACTION)
            addProperty("uid", myUid)
            addProperty("deviceName", myDeviceName)
            addProperty("emoji", clean)
            addProperty("atMs", reaction.atMs)
        })
    }

    fun sendVibePrompt(text: String) {
        val clean = text.trim().take(48)
        if (clean.isEmpty()) return
        val prompt = RoomVibePrompt(
            id = UUID.randomUUID().toString().take(8),
            senderName = myDeviceName,
            text = clean,
            atMs = System.currentTimeMillis()
        )
        appendVibePrompt(prompt)
        sendJson(JsonObject().apply {
            addProperty("type", RoomProtocol.TYPE_VIBE_PROMPT)
            addProperty("uid", myUid)
            addProperty("deviceName", myDeviceName)
            addProperty("text", clean)
            addProperty("atMs", prompt.atMs)
        })
    }

    fun setPassTheAuxEnabled(enabled: Boolean) {
        if (!isHost) return
        passTheAuxEnabled = enabled
        _syncState.value = _syncState.value.copy(passTheAuxEnabled = enabled)
        sendJson(JsonObject().apply {
            addProperty("type", RoomProtocol.TYPE_PASS_THE_AUX)
            addProperty("uid", myUid)
            addProperty("enabled", enabled)
        })
        scope.launch { broadcastState(force = true) }
    }

    fun transferHost(targetUid: String) {
        if (!isHost || targetUid.isBlank() || targetUid == myUid) return
        sendJson(JsonObject().apply {
            addProperty("type", RoomProtocol.TYPE_HOST_TRANSFER)
            addProperty("uid", myUid)
            addProperty("targetUid", targetUid)
        })
        isHost = false
        hostSyncJob?.cancel()
        _syncState.value = _syncState.value.copy(isHost = false)
    }

    fun kickMember(targetUid: String) {
        if (!isHost || targetUid.isBlank() || targetUid == myUid) return
        sendJson(JsonObject().apply {
            addProperty("type", RoomProtocol.TYPE_KICK_MEMBER)
            addProperty("uid", myUid)
            addProperty("targetUid", targetUid)
        })
        members.remove(targetUid)
        publishMembers()
    }

    fun setHostMode(mode: RoomTransport) {
        if (!isHost) return
        transport = mode
        val code = currentRoomId ?: return
        val localUrl = localHostServer?.buildJoinUrl()
        val globalUrl = "${RoomProtocol.CLOUD_JOIN_URL_PREFIX}$code"
        val primaryQrContent = if (mode == RoomTransport.DESKTOP_HOST && !localUrl.isNullOrBlank()) localUrl else globalUrl
        _syncState.value = _syncState.value.copy(
            transport = mode,
            localJoinUrl = localUrl,
            localBrowserQrBitmap = localUrl?.let { generateQrBitmap(it) },
            qrBitmap = generateQrBitmap(primaryQrContent)
        )
    }

    fun addToRoomQueue(track: Track, addedBy: String = myDeviceName) {
        if (!isHost && !passTheAuxEnabled) return
        val item = RoomQueueItem(
            id = track.effectiveId.ifBlank { UUID.randomUUID().toString().take(8) },
            videoId = track.effectiveId,
            title = track.title,
            artist = track.artist,
            artwork = track.effectiveArtwork,
            durationSec = track.durationSec,
            addedBy = addedBy
        )
        if (item.videoId.isBlank()) return
        if (isHost) {
            if (queue.none { it.videoId == item.videoId }) queue.add(item)
            publishQueue()
        } else {
            sendJson(RoomProtocol.queueItemToJson(item).apply {
                addProperty("type", RoomProtocol.TYPE_QUEUE_ADD)
                addProperty("uid", myUid)
            })
        }
    }

    fun toggleUpvote(itemId: String) {
        if (isHost) {
            applyVote(itemId, myUid)
            publishQueue()
        } else {
            sendJson(JsonObject().apply {
                addProperty("type", RoomProtocol.TYPE_QUEUE_VOTE)
                addProperty("uid", myUid)
                addProperty("itemId", itemId)
            })
        }
    }

    /** Host only: pop the highest-voted queued track (auto-advance on song end). */
    fun takeNextQueuedTrack(): Track? {
        if (!isHost) return null
        val next = queue.sortedWith(compareByDescending<RoomQueueItem> { it.upvotes }.thenBy { queue.indexOf(it) })
            .firstOrNull() ?: return null
        queue.removeAll { it.id == next.id }
        publishQueue()
        return RoomProtocol.queueItemToTrack(next)
    }

    fun hasQueuedTracks(): Boolean = queue.isNotEmpty()

    // ---------------------------------------------------------------------
    // Hosting
    // ---------------------------------------------------------------------

    fun startHosting(roomCode: String, snapshotProvider: () -> RoomHostSnapshot) {
        disconnectInternal()
        manualDisconnect = false
        hostSnapshotProvider = snapshotProvider
        val code = RoomProtocol.sanitizeCode(roomCode).ifBlank { (100000..999999).random().toString() }
        currentRoomId = code
        isHost = true
        transport = RoomTransport.CLOUD_RELAY
        hostAddress = ""
        sequenceId = 0L
        members.clear()
        queue.clear()
        reactions.clear()

        val server = appContext?.let { ctx ->
            LocalRoomHostServer(ctx, code) { lanMsg ->
                // Bridge incoming LAN client message to local handler + Cloud Relay
                handleMessage(lanMsg)
                webSocket?.send(lanMsg)
            }.also { it.start() }
        }
        localHostServer = server
        val localUrl = server?.buildJoinUrl()
        val localQr = localUrl?.let { generateQrBitmap(it) }
        val globalUrl = "${RoomProtocol.CLOUD_JOIN_URL_PREFIX}$code"

        if (appContext != null) {
            networkCallback = NetworkUtils.registerNetworkChangeCallback(appContext) {
                val updatedUrl = localHostServer?.buildJoinUrl()
                val updatedLocalQr = updatedUrl?.let { generateQrBitmap(it) }
                val activeMode = _syncState.value.transport
                val primaryQr = if (activeMode == RoomTransport.DESKTOP_HOST && !updatedUrl.isNullOrBlank()) {
                    updatedLocalQr
                } else {
                    generateQrBitmap(globalUrl)
                }
                _syncState.value = _syncState.value.copy(
                    localJoinUrl = updatedUrl,
                    localBrowserQrBitmap = updatedLocalQr,
                    qrBitmap = primaryQr
                )
            }
        }

        _syncState.value = RoomSyncState(
            connected = false,
            isHost = true,
            transport = RoomTransport.CLOUD_RELAY,
            roomId = code,
            qrBitmap = generateQrBitmap(globalUrl),
            localJoinUrl = localUrl,
            localBrowserQrBitmap = localQr,
            userLatencyNudgeMs = userLatencyNudgeMs,
            membersCount = 1,
            members = listOf(RoomMember(myUid, myDeviceName, "android", System.currentTimeMillis())),
            passTheAuxEnabled = passTheAuxEnabled
        )

        startClockRefresh()

        firebaseRoomSync.writeRoomMeta(scope, code, myUid, myDeviceName)
        firebaseRoomSync.writeMember(scope, code, myUid, myDeviceName)
        connectCloudRelay(code)
        startHostBroadcastLoop()
        startPresenceLoop(code)
        startHousekeeping()
    }

    fun notifyHostStateChanged(explicitPlay: Boolean = false, explicitStop: Boolean = false) {
        if (!isHost || manualDisconnect) return
        if (explicitStop) {
            broadcastStop()
            return
        }
        if (explicitPlay) {
            explicitStopped = false
            localStateVersion += 1L
        }
        startHostBroadcastLoop()
    }

    fun broadcastStop() {
        if ((!isHost && !passTheAuxEnabled) || manualDisconnect) return
        explicitStopped = true
        localStateVersion += 1L
        val payload = JsonObject().apply {
            addProperty("type", RoomProtocol.TYPE_ROOM_STOPPED)
            addProperty("roomCode", currentRoomId ?: "")
            addProperty("stateVersion", localStateVersion)
            addProperty("trackId", lastTrackEpochTrackId)
            addProperty("trackEpoch", trackEpoch)
            addProperty("explicitStopped", true)
            addProperty("isPlaying", false)
            addProperty("positionMs", 0L)
            addProperty("positionSec", 0.0)
            addProperty("serverTimestampMs", hostServerNowMs())
        }
        sendJson(payload)
        currentRoomId?.let { code ->
            scope.launch(Dispatchers.IO) {
                firebaseRoomSync.pushHostState(
                    roomCode = code,
                    uid = myUid,
                    track = null,
                    positionMs = 0L,
                    isPlaying = false,
                    explicitStopped = true,
                    stateVersion = localStateVersion,
                    karaokeMode = karaokeMode,
                    sequenceId = sequenceId,
                    force = true,
                    trackEpoch = trackEpoch,
                    serverTimestampMs = hostServerNowMs()
                )
            }
        }
        if (isHost) {
            startHostBroadcastLoop()
        }
    }

    private fun startHostBroadcastLoop() {
        hostSyncJob?.cancel()
        hostSyncJob = scope.launch(Dispatchers.IO) {
            while (isActive && !manualDisconnect && isHost) {
                val isPlaying = broadcastState(force = true)
                delay(if (isPlaying) STATE_INTERVAL_MS else STATE_INTERVAL_PAUSED_MS)
            }
        }
    }

    private data class SampledHostState(
        val snapshot: RoomHostSnapshot,
        val serverMs: Long,
        val epochMs: Long,
        val monoMs: Double
    )

    private suspend fun broadcastState(force: Boolean = false): Boolean {
        if (!isHost) return false
        // The host snapshot reads ExoPlayer state (position / isPlaying), which may only be
        // touched on the application thread. Sample positionMs and timestamps at the exact same instant.
        val sampled = withContext(Dispatchers.Main.immediate) {
            val snap = hostSnapshotProvider?.invoke() ?: return@withContext null
            SampledHostState(
                snapshot = snap,
                serverMs = serverClock.nowMs(),
                epochMs = System.currentTimeMillis(),
                monoMs = clockSyncEngine.nowMonoMs()
            )
        } ?: return false
        val snapshot = sampled.snapshot
        val activeTrack = snapshot.track
        val resolvedUrl = activeTrack?.streamUrl?.takeIf { it.isNotBlank() }
            ?: activeTrack?.localUri?.takeIf { it.isNotBlank() }
            ?: ""
        val prevHostId = lastHostTrack?.effectiveId
        lastHostTrack = activeTrack
        val activeTrackId = activeTrack?.effectiveId.orEmpty()
        if (activeTrackId.isNotBlank() && activeTrackId != lastTrackEpochTrackId) {
            trackEpoch += 1L
            lastTrackEpochTrackId = activeTrackId
            localStateVersion += 1L
            Log.i(
                TAG,
                "Track change: prev=${prevHostId.orEmpty()} next=$activeTrackId trackEpoch=$trackEpoch " +
                    "posMs=${snapshot.positionMs} isReady=${snapshot.isReady} isPlaying=${snapshot.isPlaying} " +
                    "hostEpochMs=${sampled.epochMs} browserListeners=$browserListenersCount"
            )
        }
        if (resolvedUrl.isNotBlank()) {
            lastHostStreamUrl = resolvedUrl
        } else if (activeTrack?.effectiveId != prevHostId) {
            lastHostStreamUrl = ""
        }
        if (localHostServer != null) {
            val prev = localHostServer?.activeAudioSource
            val nextUrl = if (resolvedUrl.isNotBlank()) {
                resolvedUrl
            } else if (prev?.track?.effectiveId == activeTrack?.effectiveId && !prev?.streamUrl.isNullOrBlank()) {
                prev!!.streamUrl
            } else {
                ""
            }
            val headers = activeTrack?.userAgent?.takeIf { it.isNotBlank() }
                ?.let { mapOf("User-Agent" to it) }
                ?: prev?.headers?.takeIf { prev?.track?.effectiveId == activeTrack?.effectiveId }
                ?: emptyMap()
            localHostServer?.activeAudioSource = LocalRoomHostServer.ActiveAudioSource(
                streamUrl = nextUrl,
                headers = headers,
                track = activeTrack,
                isPlaying = snapshot.isPlaying && snapshot.isReady,
                positionMs = if (snapshot.isReady) snapshot.positionMs else 0L
            )
        }
        sequenceId += 1
        // Never publish a playing state or stale position before the player is READY for the track.
        val effectivePlaying = if (explicitStopped || !snapshot.isReady) false else snapshot.isPlaying
        val effectivePosMs = if (explicitStopped || !snapshot.isReady) 0L else snapshot.positionMs.coerceAtLeast(0L)
        if (effectivePlaying && explicitStopped) explicitStopped = false
        val message = RoomProtocol.buildHostState(
            roomCode = currentRoomId ?: "",
            track = activeTrack,
            positionMs = effectivePosMs,
            isPlaying = effectivePlaying,
            updatedAtServerMs = sampled.serverMs,
            sequenceId = sequenceId,
            deviceName = myDeviceName,
            karaokeMode = karaokeMode,
            currentRoomLyrics = currentRoomLyrics,
            trackEpoch = trackEpoch
        )
        val json = RoomProtocol.parseJson(message) ?: return effectivePlaying
        json.addProperty("stateVersion", localStateVersion)
        json.addProperty("trackEpoch", trackEpoch)
        json.addProperty("explicitStopped", explicitStopped)
        json.addProperty("passTheAuxEnabled", passTheAuxEnabled)
        json.addProperty("serverTimestamp", sampled.epochMs)
        json.addProperty("serverTimestampMs", sampled.serverMs)
        json.addProperty("hostEpochMs", sampled.epochMs)
        json.addProperty("hostMonoMs", sampled.monoMs)
        json.addProperty("thumbnailUrl", activeTrack?.effectiveArtwork ?: "")
        json.addProperty("durationMs", (activeTrack?.durationSec ?: 0L) * 1000L)
        val streamReady = activeTrack != null && (
            !activeTrack.streamUrl.isNullOrBlank() ||
                !activeTrack.localUri.isNullOrBlank() ||
                activeTrack.effectiveId.isNotBlank()
            )
        json.addProperty("streamReady", streamReady)
        if (queue.isNotEmpty()) json.add("queue", queueToJson())
        sendJson(json)
        if (activeTrack != null) {
            sendJson(JsonObject().apply {
                addProperty("type", RoomProtocol.TYPE_PLAY_STATE)
                addProperty("trackId", activeTrack.effectiveId)
                addProperty("videoId", activeTrack.effectiveId)
                addProperty("trackEpoch", trackEpoch)
                addProperty("title", activeTrack.title)
                addProperty("artist", activeTrack.artist)
                addProperty("artworkUrl", activeTrack.effectiveArtwork)
                addProperty("isPlaying", effectivePlaying)
                addProperty("explicitStopped", explicitStopped)
                addProperty("stateVersion", localStateVersion)
                addProperty("positionMs", effectivePosMs)
                addProperty("hostEpochMs", sampled.epochMs)
                addProperty("hostMonoMs", sampled.monoMs)
                addProperty("serverTimestampMs", sampled.serverMs)
            })
        }
        Log.i(
            TAG,
            "State push: trackId=$activeTrackId trackEpoch=$trackEpoch isPlaying=$effectivePlaying " +
                "isReady=${snapshot.isReady} posMs=$effectivePosMs stateVer=$localStateVersion " +
                "srvTs=${sampled.serverMs} hostEpochMs=${sampled.epochMs}"
        )
        currentRoomId?.let { code ->
            val pushed = firebaseRoomSync.pushHostState(
                roomCode = code,
                uid = myUid,
                track = activeTrack,
                positionMs = effectivePosMs,
                isPlaying = effectivePlaying,
                explicitStopped = explicitStopped,
                stateVersion = localStateVersion,
                karaokeMode = karaokeMode,
                sequenceId = sequenceId,
                force = force,
                trackEpoch = trackEpoch,
                serverTimestampMs = sampled.serverMs
            )
            if (pushed && !_syncState.value.connected) {
                setConnected(true)
                _syncState.value = _syncState.value.copy(
                    isCalibrated = true,
                    cloudStatus = "Live • Firebase Sync",
                    lastError = null
                )
            }
        }
        return effectivePlaying
    }

    fun broadcastScheduledTrackStart(track: Track, holdMs: Long = 650L): Long {
        if (!isHost) return 0L
        val vid = track.effectiveId
        if (vid.isNotBlank() && vid != lastTrackEpochTrackId) {
            trackEpoch += 1L
            lastTrackEpochTrackId = vid
        }
        localStateVersion += 1L
        val nowSrv = hostServerNowMs()
        val nowEpoch = System.currentTimeMillis()
        val nowMono = clockSyncEngine.nowMonoMs()
        val startAtServerMs = nowSrv + holdMs
        Log.i(
            TAG,
            "Track change (scheduled): trackId=$vid trackEpoch=$trackEpoch posMs=0 " +
                "startAt=$startAtServerMs stateVer=$localStateVersion hostEpochMs=$nowEpoch"
        )
        sendJson(JsonObject().apply {
            addProperty("type", RoomProtocol.TYPE_PLAY_STATE)
            addProperty("trackId", vid)
            addProperty("videoId", vid)
            addProperty("trackEpoch", trackEpoch)
            addProperty("stateVersion", localStateVersion)
            addProperty("title", track.title)
            addProperty("artist", track.artist)
            addProperty("artworkUrl", track.effectiveArtwork)
            addProperty("isPlaying", true)
            addProperty("positionMs", 0L)
            addProperty("startAtServerMs", startAtServerMs)
            addProperty("hostEpochMs", nowEpoch)
            addProperty("hostMonoMs", nowMono)
            addProperty("serverTimestampMs", nowSrv)
        })
        return startAtServerMs
    }

    private fun publishQueue() {
        _syncState.value = _syncState.value.copy(queue = queue.toList())
        val json = JsonObject().apply {
            addProperty("type", RoomProtocol.TYPE_QUEUE_STATE)
            add("queue", queueToJson())
            addProperty("updatedAtServerMs", serverClock.nowMs())
        }
        sendJson(json)
        dispatchToMain { listener?.onQueueChanged(queue.toList()) }
    }

    private fun queueToJson(): JsonArray {
        val array = JsonArray()
        queue.forEach { array.add(RoomProtocol.queueItemToJson(it)) }
        return array
    }

    private fun applyVote(itemId: String, uid: String) {
        val index = queue.indexOfFirst { it.id == itemId }
        if (index < 0) return
        val item = queue[index]
        val voters = item.upvotedBy.toMutableList()
        if (voters.contains(uid)) voters.remove(uid) else voters.add(uid)
        queue[index] = item.copy(upvotedBy = voters, upvotes = voters.size)
    }

    // ---------------------------------------------------------------------
    // Joining
    // ---------------------------------------------------------------------

    fun join(target: RoomJoinTarget) {
        disconnectInternal()
        manualDisconnect = false
        currentRoomId = target.roomCode
        isHost = false
        transport = target.transport
        hostAddress = target.hostAddress
        if (target.hostAddress.isNotBlank()) {
            runCatching {
                appContext?.getSharedPreferences("melopair_settings", Context.MODE_PRIVATE)
                    ?.edit()
                    ?.putString("lastDesktopHostAddress", target.hostAddress)
                    ?.apply()
            }
        }
        sequenceId = 0L
        members.clear()
        queue.clear()
        reactions.clear()

        _syncState.value = RoomSyncState(
            connected = false,
            isHost = false,
            transport = target.transport,
            roomId = target.roomCode,
            hostAddress = target.hostAddress,
            userLatencyNudgeMs = userLatencyNudgeMs
        )

        if (target.transport == RoomTransport.DESKTOP_HOST) {
            connectDesktopHost(target.hostAddress, target.roomCode)
        } else {
            startClockRefresh()
            firebaseRoomSync.writeMember(scope, target.roomCode, myUid, myDeviceName)
            firebaseRoomSync.startListening(
                scope = scope,
                roomCode = target.roomCode,
                onConnected = {
                    setConnected(true)
                    _syncState.value = _syncState.value.copy(
                        isCalibrated = true,
                        cloudStatus = "Live • Firebase Sync",
                        lastError = null
                    )
                },
                onStateJson = { fbJson ->
                    if (isHost) return@startListening
                    val fbState = firebaseRoomSync.parseState(
                        json = fbJson,
                        receivedAtLocalMs = System.currentTimeMillis(),
                        serverClockOffsetMs = serverClock.offsetMs
                    ) ?: return@startListening
                    if (fbState.stateVersion > 0L && fbState.stateVersion < localStateVersion) return@startListening
                    if (fbState.stateVersion == 0L && fbState.sequenceId > 0L && fbState.sequenceId < sequenceId && sequenceId - fbState.sequenceId < 4L) {
                        return@startListening
                    }
                    localStateVersion = maxOf(localStateVersion, fbState.stateVersion)
                    explicitStopped = fbState.explicitStopped
                    lastHostStateAtMs = System.currentTimeMillis()
                    lastRemoteState = fbState
                    sequenceId = maxOf(sequenceId, fbState.sequenceId)
                    karaokeMode = fbState.karaokeMode
                    _syncState.value = _syncState.value.copy(karaokeMode = fbState.karaokeMode)
                    dispatchToMain { listener?.onRemoteState(fbState) }
                }
            )
            connectCloudRelay(target.roomCode)
            startPresenceLoop(target.roomCode)
        }
        startHousekeeping()
    }

    private fun startClockRefresh() {
        if (clockRefreshJob?.isActive != true) {
            clockRefreshJob = scope.launch(Dispatchers.IO) {
                while (isActive && !manualDisconnect) {
                    serverClock.refresh()
                    _syncState.value = _syncState.value.copy(clockOffsetMs = serverClock.offsetMs)
                    delay(5 * 60_000L)
                }
            }
        }
    }

    private fun connectCloudRelay(roomCode: String) {
        val request = Request.Builder()
            .url("${CloudflareConfig.WS_BASE_URL}/room/${roomCode.uppercase()}")
            .build()

        webSocket = client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(socket: WebSocket, response: Response) {
                reconnectAttempt = 0
                setConnected(true)
                _syncState.value = _syncState.value.copy(cloudStatus = "Cloud: Connected", lastError = null)
                if (isHost) {
                    sendJson(JsonObject().apply {
                        addProperty("type", RoomProtocol.TYPE_HOST_HELLO)
                        addProperty("uid", myUid)
                        addProperty("deviceName", myDeviceName)
                        addProperty("platform", "android")
                        addProperty("roomCode", roomCode)
                        addProperty("hostMonoMs", clockSyncEngine.nowMonoMs())
                        addProperty("hostEpochMs", System.currentTimeMillis())
                    })
                    scope.launch { broadcastState(force = true) }
                } else {
                    sendJson(JsonObject().apply {
                        addProperty("type", RoomProtocol.TYPE_MEMBER_JOIN)
                        addProperty("uid", myUid)
                        addProperty("deviceName", myDeviceName)
                        addProperty("platform", "android")
                        addProperty("atMs", serverClock.nowMs())
                    })
                }
                startPeriodicCalibrationLoop()
                syncLiveBroadcasterState()
                Log.i(TAG, "Cloud relay connected to room $roomCode (isHost=$isHost)")
            }

            override fun onMessage(socket: WebSocket, text: String) {
                handleMessage(text)
            }

            override fun onClosed(socket: WebSocket, code: Int, reason: String) {
                liveAudioBroadcaster?.stop()
                if (!firebaseRoomSync.isConnected) {
                    setConnected(false)
                    _syncState.value = _syncState.value.copy(cloudStatus = "Cloud: Reconnecting")
                }
                if (!manualDisconnect) scheduleReconnect { connectCloudRelay(roomCode) }
            }

            override fun onFailure(socket: WebSocket, t: Throwable, response: Response?) {
                liveAudioBroadcaster?.stop()
                if (!firebaseRoomSync.isConnected) {
                    setConnected(false)
                    _syncState.value = _syncState.value.copy(
                        cloudStatus = "Cloud: Reconnecting (${t.message?.take(24) ?: "offline"})"
                    )
                }
                Log.w(TAG, "Cloud relay failure in room $roomCode: ${t.message}")
                if (!manualDisconnect) scheduleReconnect { connectCloudRelay(roomCode) }
            }
        })
    }

    private fun connectDesktopHost(hostAddress: String, roomCode: String) {
        val url = "ws://$hostAddress"
        val request = Request.Builder().url(url).build()

        webSocket = client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(socket: WebSocket, response: Response) {
                reconnectAttempt = 0
                setConnected(true)
                _syncState.value = _syncState.value.copy(cloudStatus = "Cloud: Connected", lastError = null)
                sendJson(JsonObject().apply {
                    addProperty("type", "join")
                    addProperty("room", roomCode.uppercase())
                    addProperty("deviceName", myDeviceName)
                    addProperty("uid", myUid)
                    addProperty("platform", "android")
                })
                startPeriodicCalibrationLoop()
                Log.i(TAG, "Desktop host $url joined as room ${roomCode.uppercase()}")
            }

            override fun onMessage(socket: WebSocket, text: String) {
                handleMessage(text)
            }

            override fun onClosed(socket: WebSocket, code: Int, reason: String) {
                setConnected(false)
                if (!manualDisconnect) scheduleReconnect { connectDesktopHost(hostAddress, roomCode) }
            }

            override fun onFailure(socket: WebSocket, t: Throwable, response: Response?) {
                setConnected(false)
                // Release builds are TLS-only (see res/xml/network_security_config.xml), so a
                // plain ws:// LAN host is refused by the platform network policy. Report it
                // once instead of reconnecting forever.
                val blockedByPolicy = t.message?.contains("CLEARTEXT", ignoreCase = true) == true
                if (blockedByPolicy) {
                    Log.w(TAG, "Desktop host $url blocked by network security policy")
                    _syncState.value = _syncState.value.copy(
                        lastError = "LAN rooms need plain ws://, which release builds block. Use the cloud relay or a debug build."
                    )
                    return
                }
                Log.w(TAG, "Desktop host failure at $url: ${t.message}")
                if (!manualDisconnect) scheduleReconnect { connectDesktopHost(hostAddress, roomCode) }
            }
        })
    }

    private fun scheduleReconnect(connect: () -> Unit) {
        reconnectJob?.cancel()
        reconnectJob = scope.launch(Dispatchers.IO) {
            val delayMs = (1_000L * (1 shl reconnectAttempt.coerceAtMost(4))).coerceAtMost(15_000L)
            reconnectAttempt += 1
            delay(delayMs)
            if (!manualDisconnect) connect()
        }
    }

    private fun startPresenceLoop(roomCode: String) {
        presenceJob?.cancel()
        presenceJob = scope.launch(Dispatchers.IO) {
            while (isActive && !manualDisconnect) {
                sendJson(JsonObject().apply {
                    addProperty("type", RoomProtocol.TYPE_MEMBER_PRESENCE)
                    addProperty("uid", myUid)
                    addProperty("deviceName", myDeviceName)
                    addProperty("platform", "android")
                    addProperty("room", roomCode)
                    addProperty("atMs", serverClock.nowMs())
                })
                if (transport == RoomTransport.DESKTOP_HOST) {
                    // The Desktop host answers `ping` with `pong` carrying its server time,
                    // which is how we measure the host clock offset and round-trip time.
                    sendJson(JsonObject().apply {
                        addProperty("type", RoomProtocol.TYPE_PING)
                        addProperty("t1", System.currentTimeMillis())
                    })
                }
                delay(PRESENCE_INTERVAL_MS)
            }
        }
    }

    private fun startHousekeeping() {
        housekeepingJob?.cancel()
        housekeepingJob = scope.launch(Dispatchers.IO) {
            while (isActive && !manualDisconnect) {
                delay(1_000L)
                val now = System.currentTimeMillis()
                val expired = members.filterValues { now - it.lastSeenMs > MEMBER_TIMEOUT_MS }.keys
                if (expired.isNotEmpty()) {
                    expired.forEach { members.remove(it) }
                    publishMembers()
                }
                val staleReactions = reactions.filter { now - it.atMs > REACTION_TTL_MS }
                if (staleReactions.isNotEmpty()) {
                    reactions.removeAll(staleReactions)
                    _syncState.value = _syncState.value.copy(reactions = reactions.toList())
                }
                val staleVibes = vibePrompts.filter { now - it.atMs > VIBE_TTL_MS }
                if (staleVibes.isNotEmpty()) {
                    vibePrompts.removeAll(staleVibes)
                    _syncState.value = _syncState.value.copy(vibePrompts = vibePrompts.toList())
                }
                if (!isHost && _syncState.value.connected && lastHostStateAtMs > 0L && now - lastHostStateAtMs > 15_000L) {
                    val oldestGuest = members.values.minByOrNull { it.lastSeenMs }
                    if (oldestGuest == null || oldestGuest.uid == myUid) {
                        isHost = true
                        _syncState.value = _syncState.value.copy(isHost = true)
                        startHostBroadcastLoop()
                        lastHostStateAtMs = 0L
                        Log.i(TAG, "Auto-promoted self to Host after 15s host drop")
                    }
                }
            }
        }
    }

    // ---------------------------------------------------------------------
    // Inbound messages
    // ---------------------------------------------------------------------

    private fun handleMessage(text: String) {
        try {
            handleMessageInternal(text)
        } catch (t: Throwable) {
            // Payloads are authored by other devices on a shared relay. A wrong JSON type or
            // a hostile field must degrade to "ignored", never to a process crash on the
            // OkHttp callback thread (where nothing would catch it).
            Log.w(TAG, "Ignored malformed room message: ${t.message}")
        }
    }

    // Gson throws on type mismatches; these read defensively instead.
    private fun JsonObject.str(name: String): String? =
        get(name)?.takeIf { !it.isJsonNull }?.let { runCatching { it.asString }.getOrNull() }

    private fun JsonObject.num(name: String): Long? =
        get(name)?.takeIf { !it.isJsonNull }?.let { runCatching { it.asLong }.getOrNull() }

    private fun JsonObject.flag(name: String): Boolean? =
        get(name)?.takeIf { !it.isJsonNull }?.let { runCatching { it.asBoolean }.getOrNull() }

    private fun JsonObject.arr(name: String): JsonArray? =
        get(name)?.takeIf { it.isJsonArray }?.asJsonArray

    fun setLowDataGuestMode(enabled: Boolean) {
        _syncState.value = _syncState.value.copy(lowDataGuestMode = enabled)
    }

    fun setRoomPin(pin: String) {
        if (!isHost) return
        val cleanPin = pin.filter { it.isDigit() }.take(4)
        roomPinCode = cleanPin
        _syncState.value = _syncState.value.copy(pinRequired = cleanPin.isNotEmpty())
        sendJson(JsonObject().apply {
            addProperty("type", RoomProtocol.TYPE_ROOM_PERMS)
            addProperty("lockMode", if (passTheAuxEnabled) "OPEN" else "DJ_ONLY")
            addProperty("pin", cleanPin)
        })
    }

    fun emitPreloadNext(track: Track) {
        if (!isHost || !_syncState.value.connected) return
        val vid = track.effectiveId
        if (vid.isBlank() || vid == lastPreloadedTrackId) return
        lastPreloadedTrackId = vid
        sendJson(JsonObject().apply {
            addProperty("type", RoomProtocol.TYPE_PRELOAD_NEXT)
            addProperty("videoId", vid)
            addProperty("title", track.title)
            addProperty("artist", track.artist)
            addProperty("addedBy", myDeviceName)
        })
    }

    fun broadcastLyricLine(videoId: String, lineIndex: Int, lineText: String, positionMs: Long) {
        if (!isHost || !_syncState.value.connected) return
        _syncState.value = _syncState.value.copy(activeLyricIndex = lineIndex, activeLyricLine = lineText)
        sendJson(JsonObject().apply {
            addProperty("type", RoomProtocol.TYPE_LYRIC_SYNC)
            addProperty("videoId", videoId)
            addProperty("lineIndex", lineIndex)
            addProperty("lineText", lineText)
            addProperty("positionMs", positionMs)
        })
    }

    fun sendChatMessage(text: String) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        val item = RoomVibePrompt(
            id = UUID.randomUUID().toString().take(8),
            senderName = myDeviceName,
            text = clean,
            atMs = System.currentTimeMillis()
        )
        chatMessages.add(item)
        while (chatMessages.size > 20) chatMessages.removeAt(0)
        _syncState.value = _syncState.value.copy(chatMessages = chatMessages.toList())
        sendJson(JsonObject().apply {
            addProperty("type", RoomProtocol.TYPE_CHAT_MSG)
            addProperty("senderName", myDeviceName)
            addProperty("text", clean)
            addProperty("timestampMs", item.atMs)
        })
    }

    private fun handleMessageInternal(text: String) {
        val json = RoomProtocol.parseJson(text) ?: return
        val type = json.str("type") ?: return

        // Route PONG / CLOCK_PONG directly before any stateVersion or senderUid checks
        if (type == RoomProtocol.TYPE_PONG || type == RoomProtocol.TYPE_PONG_UPPER || type == RoomProtocol.TYPE_CLOCK_PONG) {
            val clientSend = json.get("t0")?.takeIf { !it.isJsonNull }?.asDouble
                ?: json.get("clientSendMs")?.takeIf { !it.isJsonNull }?.asDouble
                ?: json.get("clientTimeMs")?.takeIf { !it.isJsonNull }?.asDouble
                ?: return
            val serverRecv = json.get("t1")?.takeIf { !it.isJsonNull }?.asDouble
                ?: json.get("serverRecvMs")?.takeIf { !it.isJsonNull }?.asDouble
                ?: json.get("serverTimeMs")?.takeIf { !it.isJsonNull }?.asDouble
                ?: json.get("serverNow")?.takeIf { !it.isJsonNull }?.asDouble
                ?: json.num("serverTime")?.toDouble()
                ?: return
            val serverSend = json.get("t2")?.takeIf { !it.isJsonNull }?.asDouble
                ?: json.get("serverSendMs")?.takeIf { !it.isJsonNull }?.asDouble
                ?: serverRecv
            clockSyncEngine.onPong(clientSend, serverRecv, serverSend)
            val offsetLong = clockSyncEngine.clockOffsetMs.toLong()
            _syncState.value = _syncState.value.copy(
                rttMs = clockSyncEngine.rttMs.toLong(),
                clockOffsetMs = offsetLong,
                jitterMs = clockSyncEngine.jitterMs,
                isCalibrated = true
            )
            serverClockOverride(offsetLong)
            return
        }

        // Seed ServerClock & ClockSyncEngine immediately from serverNow on initial snapshot/state
        val serverNow = json.num("serverNow") ?: 0L
        if (serverNow > 0L) {
            serverClock.seedFromServerNow(serverNow)
            clockSyncEngine.seedOffset(serverNow.toDouble() - clockSyncEngine.nowMonoMs())
            if (!_syncState.value.isCalibrated) {
                _syncState.value = _syncState.value.copy(
                    clockOffsetMs = clockSyncEngine.clockOffsetMs.toLong(),
                    isCalibrated = true
                )
            }
        }

        val senderUid = json.str("uid")

        // Ignore our own relayed traffic (the Durable Object fans out to everyone else,
        // the Desktop LAN server does the same, but be defensive).
        if (senderUid != null && senderUid == myUid && type != RoomProtocol.TYPE_STATE) return
        if (localHostServer?.shouldAcceptBridgedMessage(text) == false) return
        if (isHost && type != RoomProtocol.TYPE_STATE) {
            localHostServer?.broadcastToLanClients(text)
        }

        if (type == RoomProtocol.TYPE_LYRICS_SYNC) {
            val lrc = json.str("currentRoomLyrics").orEmpty()
            currentRoomLyrics = lrc
            _syncState.value = _syncState.value.copy(currentRoomLyrics = lrc)
            dispatchToMain { listener?.onLyricsSync(lrc) }
            return
        }

        when {
            type == RoomProtocol.TYPE_SYNC_BEEP -> {
                val triggerHostMonoMs = json.get("triggerHostMonoMs")?.takeIf { !it.isJsonNull }?.asDouble ?: return
                val localExpectedNow = clockSyncEngine.nowMonoMs() + (if (isHost) 0.0 else clockSyncEngine.clockOffsetMs)
                val delayMs = (triggerHostMonoMs - localExpectedNow).toLong().coerceIn(0L, 2500L)
                dispatchToMain { listener?.onSyncBeep(delayMs) }
            }

            type == RoomProtocol.TYPE_PRELOAD_NEXT -> {
                if (isHost) return
                val vid = json.str("videoId") ?: return
                val nextTrack = Track(
                    id = vid,
                    title = json.str("title") ?: "Next Track",
                    artist = json.str("artist") ?: ""
                )
                dispatchToMain { listener?.onPreloadNext(nextTrack) }
            }

            type == RoomProtocol.TYPE_LYRIC_SYNC -> {
                if (isHost) return
                val idx = json.num("lineIndex")?.toInt() ?: -1
                val line = json.str("lineText").orEmpty()
                _syncState.value = _syncState.value.copy(activeLyricIndex = idx, activeLyricLine = line)
            }

            type == RoomProtocol.TYPE_ROOM_PERMS -> {
                val mode = json.str("lockMode") ?: "OPEN"
                val open = mode == "OPEN"
                passTheAuxEnabled = open
                val kickId = json.str("kickGuestId")
                val newHost = json.str("newHostId")
                if (kickId == myUid) {
                    disconnect()
                    _syncState.value = _syncState.value.copy(lastError = "Removed from room by host")
                    return
                }
                if (newHost != null) {
                    if (newHost == myUid && !isHost) {
                        isHost = true
                        _syncState.value = _syncState.value.copy(isHost = true)
                        startHostBroadcastLoop()
                    } else if (newHost != myUid && isHost) {
                        isHost = false
                        hostSyncJob?.cancel()
                        _syncState.value = _syncState.value.copy(isHost = false)
                    }
                }
                _syncState.value = _syncState.value.copy(
                    passTheAuxEnabled = open,
                    lockMode = mode,
                    pinRequired = json.str("pin")?.isNotEmpty() == true
                )
            }

            type == RoomProtocol.TYPE_CHAT_MSG -> {
                val msgText = json.str("text") ?: return
                val sender = json.str("senderName") ?: "Guest"
                val item = RoomVibePrompt(
                    id = UUID.randomUUID().toString().take(8),
                    senderName = sender,
                    text = msgText,
                    atMs = json.num("timestampMs") ?: System.currentTimeMillis()
                )
                chatMessages.add(item)
                while (chatMessages.size > 20) chatMessages.removeAt(0)
                _syncState.value = _syncState.value.copy(chatMessages = chatMessages.toList())
            }

            RoomProtocol.isStateType(type) -> {
                val state = RoomProtocol.parseRoomState(json, System.currentTimeMillis(), effectiveClockOffset()) ?: return
                if (isHost) return
                if (state.stateVersion > 0L && state.stateVersion < localStateVersion) {
                    return
                }
                if (state.stateVersion == 0L && state.sequenceId > 0L && state.sequenceId < sequenceId && sequenceId - state.sequenceId < 4L) {
                    // Out-of-order relay delivery: ignore older snapshots.
                    return
                }
                localStateVersion = maxOf(localStateVersion, state.stateVersion)
                explicitStopped = state.explicitStopped
                lastHostStateAtMs = System.currentTimeMillis()
                lastRemoteState = state
                sequenceId = maxOf(sequenceId, state.sequenceId)
                karaokeMode = state.karaokeMode
                _syncState.value = _syncState.value.copy(karaokeMode = state.karaokeMode)
                json.arr("queue")?.let { array ->
                    if (array.size() > 0) {
                        val parsed = array.mapNotNull { element ->
                            runCatching { RoomProtocol.parseQueueItem(element.asJsonObject) }.getOrNull()
                        }
                        queue.clear()
                        queue.addAll(parsed)
                        _syncState.value = _syncState.value.copy(queue = queue.toList())
                        dispatchToMain { listener?.onQueueChanged(queue.toList()) }
                    }
                }
                dispatchToMain { listener?.onRemoteState(state) }
            }

            type == RoomProtocol.TYPE_MEMBER_JOIN || type == RoomProtocol.TYPE_MEMBER_PRESENCE -> {
                val uid = senderUid ?: return
                if (uid == myUid) return
                members[uid] = RoomMember(
                    uid = uid,
                    deviceName = json.str("deviceName") ?: "Device",
                    platform = json.str("platform") ?: "unknown",
                    lastSeenMs = System.currentTimeMillis()
                )
                publishMembers()
            }

            type == RoomProtocol.TYPE_QUEUE_ADD -> {
                if (!isHost || !passTheAuxEnabled) return
                val item = RoomProtocol.parseQueueItem(json) ?: return
                if (queue.none { it.videoId == item.videoId }) {
                    queue.add(item)
                    publishQueue()
                }
            }

            type == RoomProtocol.TYPE_PASS_THE_AUX -> {
                val enabled = json.flag("enabled") ?: return
                passTheAuxEnabled = enabled
                _syncState.value = _syncState.value.copy(passTheAuxEnabled = enabled)
            }

            type == RoomProtocol.TYPE_HOST_TRANSFER -> {
                val targetUid = json.str("targetUid") ?: return
                if (targetUid == myUid && !isHost) {
                    isHost = true
                    _syncState.value = _syncState.value.copy(isHost = true)
                    startHostBroadcastLoop()
                    syncLiveBroadcasterState()
                } else if (targetUid != myUid && isHost) {
                    isHost = false
                    hostSyncJob?.cancel()
                    _syncState.value = _syncState.value.copy(isHost = false)
                    syncLiveBroadcasterState()
                }
            }

            type == RoomProtocol.TYPE_BROWSER_LISTENERS -> {
                val prevCount = browserListenersCount
                val nextCount = json.num("count")?.toInt() ?: 0
                browserListenersCount = nextCount
                if (prevCount != nextCount) {
                    Log.i(TAG, "Browser listeners count changed: $prevCount -> $nextCount")
                }
                syncLiveBroadcasterState()
            }

            type == RoomProtocol.TYPE_KICK_MEMBER || type == RoomProtocol.TYPE_KICK_SHORT -> {
                val targetUid = json.str("targetUid") ?: return
                if (targetUid == myUid) {
                    disconnect()
                    _syncState.value = _syncState.value.copy(lastError = "Removed from room by host")
                }
            }

            type == RoomProtocol.TYPE_VIBE_PROMPT -> {
                val textMsg = json.str("text") ?: return
                val sender = json.str("deviceName") ?: "Guest"
                appendVibePrompt(
                    RoomVibePrompt(
                        id = UUID.randomUUID().toString().take(8),
                        senderName = sender,
                        text = textMsg,
                        atMs = System.currentTimeMillis()
                    )
                )
            }

            type == RoomProtocol.TYPE_QUEUE_VOTE -> {
                if (!isHost) return
                val itemId = json.str("itemId") ?: return
                val uid = senderUid ?: return
                applyVote(itemId, uid)
                publishQueue()
            }

            type == RoomProtocol.TYPE_QUEUE_STATE -> {
                if (isHost) return
                val array = json.arr("queue") ?: return
                val parsed = array.mapNotNull { element ->
                    runCatching { RoomProtocol.parseQueueItem(element.asJsonObject) }.getOrNull()
                }
                queue.clear()
                queue.addAll(parsed)
                _syncState.value = _syncState.value.copy(queue = queue.toList())
                dispatchToMain { listener?.onQueueChanged(queue.toList()) }
            }

            type == RoomProtocol.TYPE_REACTION -> {
                val emoji = json.str("emoji") ?: return
                val uid = senderUid ?: "remote"
                val sender = json.str("deviceName") ?: "Guest"
                val reaction = RoomReaction(
                    id = UUID.randomUUID().toString().take(8),
                    uid = uid,
                    emoji = emoji,
                    atMs = System.currentTimeMillis(),
                    senderName = sender
                )
                appendReaction(reaction)
            }

            type == RoomProtocol.TYPE_KARAOKE -> {
                val enabled = json.flag("enabled") ?: return
                karaokeMode = enabled
                _syncState.value = _syncState.value.copy(karaokeMode = enabled)
                dispatchToMain { listener?.onKaraokeChanged(enabled) }
                if (isHost) scope.launch { broadcastState() }
            }
        }
    }

    private fun appendReaction(reaction: RoomReaction) {
        reactions.add(reaction)
        _syncState.value = _syncState.value.copy(reactions = reactions.toList())
        dispatchToMain { listener?.onReaction(reaction) }
    }

    private fun appendVibePrompt(prompt: RoomVibePrompt) {
        vibePrompts.add(prompt)
        _syncState.value = _syncState.value.copy(vibePrompts = vibePrompts.toList())
    }

    private fun publishMembers() {
        val roster = members.values.toList()
        _syncState.value = _syncState.value.copy(
            members = roster,
            membersCount = roster.size + 1
        )
    }

    // ---------------------------------------------------------------------
    // Plumbing
    // ---------------------------------------------------------------------

    private fun effectiveClockOffset(): Long {
        if (transport == RoomTransport.CLOUD_RELAY) {
            return serverClock.offsetMs
        }
        val manual = _syncState.value.clockOffsetMs
        return if (manual != 0L) manual else serverClock.offsetMs
    }

    private fun serverClockOverride(offset: Long) {
        // Desktop host pong wins: it is the exact host clock we must follow.
        if (transport == RoomTransport.DESKTOP_HOST) {
            _syncState.value = _syncState.value.copy(clockOffsetMs = offset)
        }
    }

    private fun sendJson(json: JsonObject) {
        val srv = localHostServer
        val payload = if (srv != null) srv.tagWithBridgeMeta(json) else gson.toJson(json)
        webSocket?.send(payload)
        srv?.broadcastToLanClients(payload)
    }

    private fun setConnected(connected: Boolean) {
        if (_syncState.value.connected == connected) return
        _syncState.value = _syncState.value.copy(connected = connected)
        dispatchToMain { listener?.onConnectionChanged(connected) }
    }

    /**
     * Room messages arrive on the OkHttp WebSocket thread, but listeners drive playback
     * (play / pause / seek / speed), and ExoPlayer only accepts that on the application
     * thread. Every listener callback is marshalled here.
     */
    private fun dispatchToMain(block: () -> Unit) {
        scope.launch(Dispatchers.Main.immediate) { block() }
    }

    private fun disconnectInternal() {
        liveAudioBroadcaster?.stop()
        liveAudioBroadcaster = null
        browserListenersCount = 0
        hostSyncJob?.cancel()
        presenceJob?.cancel()
        housekeepingJob?.cancel()
        reconnectJob?.cancel()
        clockJob?.cancel()
        clockRefreshJob?.cancel()
        clockRefreshJob = null
        calibrationLoopJob?.cancel()
        calibrationLoopJob = null
        firebaseRoomSync.stop()
        clockSyncEngine.reset()
        pllController.reset()
        localStateVersion = 0L
        trackEpoch = 0L
        lastTrackEpochTrackId = ""
        explicitStopped = false
        runCatching { webSocket?.close(1000, "User disconnected") }
        webSocket = null
        runCatching { localHostServer?.stop() }
        localHostServer = null
        appContext?.let { NetworkUtils.unregisterNetworkChangeCallback(it, networkCallback) }
        networkCallback = null
        lastRemoteState = null
    }

    fun disconnect() {
        manualDisconnect = true
        disconnectInternal()
        currentRoomId = null
        isHost = false
        members.clear()
        queue.clear()
        reactions.clear()
        hostSnapshotProvider = null
        _syncState.value = RoomSyncState(userLatencyNudgeMs = userLatencyNudgeMs)
    }

    private fun generateQrBitmap(content: String): Bitmap? = try {
        val size = 512
        val bits = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, size, size)
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.RGB_565)
        for (x in 0 until size) {
            for (y in 0 until size) {
                bitmap.setPixel(x, y, if (bits[x, y]) Color.BLACK else Color.WHITE)
            }
        }
        bitmap
    } catch (e: Exception) {
        null
    }
}
