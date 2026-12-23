package com.melopair.app.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.AudioAttributes as AndroidAudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.net.Uri
import android.os.Binder
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.media3.common.C
import androidx.media3.common.FlagSet
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.CommandButton
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.melopair.app.MainActivity
import com.melopair.app.R
import com.melopair.app.auth.AuthRepository
import com.melopair.app.db.MeloPairDatabase
import com.melopair.app.engine.BpmAnalyzer
import com.melopair.app.engine.DualDeckAudioEngine
import com.melopair.app.haptics.TactileHaptics
import com.melopair.app.network.TrackMetaRepository
import com.melopair.app.recommendation.EnergyArcBuilder
import com.melopair.app.recommendation.EnergyArcMode
import com.melopair.app.recommendation.TrackAudioMeta
import com.melopair.app.rooms.RemoteRoomState
import com.melopair.app.rooms.RoomDriftAction
import com.melopair.app.rooms.RoomHostSnapshot
import com.melopair.app.rooms.RoomJoinTarget
import com.melopair.app.rooms.RoomProtocol
import com.melopair.app.rooms.RoomQueueItem
import com.melopair.app.rooms.RoomReaction
import com.melopair.app.rooms.RoomSyncManager
import com.melopair.app.rooms.RoomSyncState
import com.melopair.app.sensors.PaceLockManager
import com.melopair.app.settings.SettingsRepository
import com.melopair.app.cache.MeloPairAudioCache
import com.melopair.app.cache.RecentPlayHistoryStore
import com.melopair.app.taste.DatabaseTasteStore
import com.melopair.app.taste.TasteProfileStore
import com.melopair.app.innertube.InnerTubeAudioPlugin
import com.melopair.app.innertube.RelatedGraphRadioFetcher
import com.melopair.app.innertube.VisitorSessionManager
import com.melopair.app.network.MeloPairNetwork
import com.melopair.app.recommendation.TasteScoringEngine
import com.melopair.app.ui.theme.MeloThemePreferences
import com.melopair.app.model.LyricLine
import com.melopair.app.model.LyricsResult
import com.melopair.app.model.PlaybackProgress
import com.melopair.app.model.PlayOrigin
import com.melopair.app.model.PlayerUiState
import com.melopair.app.model.Track
import com.melopair.app.recommendation.AiRecommendationHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.Collections
import java.util.concurrent.CopyOnWriteArraySet

@UnstableApi
class MeloPairPlaybackService : MediaSessionService() {

    companion object {
        private const val TAG = "MeloPairPlaybackService"
        private const val NOTIF_TAG = "MeloPairNotif"
        const val CHANNEL_ID = "melopair_media_v3"
        const val NOTIFICATION_ID = 1001

        const val ACTION_PLAY = "com.melopair.app.ACTION_PLAY"
        const val ACTION_PAUSE = "com.melopair.app.ACTION_PAUSE"
        const val ACTION_NEXT = "com.melopair.app.ACTION_NEXT"
        const val ACTION_PREV = "com.melopair.app.ACTION_PREV"

        private const val CUSTOM_CMD_TOGGLE_FAVORITE = "com.melopair.app.CMD_TOGGLE_FAVORITE"
        private const val CUSTOM_CMD_CYCLE_REPEAT_SHUFFLE = "com.melopair.app.CMD_CYCLE_REPEAT_SHUFFLE"

        var instance: MeloPairPlaybackService? = null
            private set
    }

    inner class LocalBinder : Binder() {
        val service: MeloPairPlaybackService get() = this@MeloPairPlaybackService
    }

    private val binder = LocalBinder()
    private val serviceJob = SupervisorJob()
    private val scope = CoroutineScope(Dispatchers.Main + serviceJob)
    private val okHttpClient: OkHttpClient get() = MeloPairNetwork.okHttpClient

    lateinit var audioEngine: DualDeckAudioEngine
        private set

    val innerTube by lazy { InnerTubeAudioPlugin(applicationContext) }
    private val visitorSessionManager by lazy { VisitorSessionManager(applicationContext, MeloPairNetwork.okHttpClient) }
    private val relatedGraphRadioFetcher by lazy {
        RelatedGraphRadioFetcher(innerTube, MeloPairNetwork.okHttpClient, visitorSessionManager)
    }
    val recentPlayHistoryStore by lazy { RecentPlayHistoryStore(applicationContext) }
    val tasteScoringEngine by lazy { TasteScoringEngine(applicationContext) }
    val aiRecommendationHelper by lazy { AiRecommendationHelper(applicationContext, innerTube) }
    val database by lazy { MeloPairDatabase.getInstance(applicationContext) }

    // Melo Rooms: service-scoped so listeners survive screen-off and backgrounding.
    val roomSyncManager by lazy { RoomSyncManager(scope, this) }
    val roomSyncState: StateFlow<RoomSyncState> get() = roomSyncManager.syncState

    val authRepository by lazy { AuthRepository(applicationContext, scope) }
    val trackMetaRepository by lazy { TrackMetaRepository(authRepository) }
    private val haptics by lazy { TactileHaptics(applicationContext) }
    // Must stay lazy: a Service's constructor runs before attachBaseContext(), so
    // `applicationContext` is still null while these property initializers execute.
    val paceLock by lazy { PaceLockManager(applicationContext, scope) }
    private val settingsRepository by lazy { SettingsRepository(applicationContext, scope) }

    private var roomDriftJob: Job? = null
    private var roomNudgeJob: Job? = null
    private var paceLockJob: Job? = null
    private var analysisJob: Job? = null
    private var recoveryJob: Job? = null
    private var radioRetryJob: Job? = null
    private var radioRetryAttempt: Int = 0
    private var radioRotation: Int = 0

    // Feeds real play/skip outcomes back into the recommender.
    private var feedbackTrack: Track? = null
    private var feedbackLastPosMs: Long = 0L

    // Native StateFlow for Jetpack Compose UI
    private val _uiState = MutableStateFlow(PlayerUiState())
    val uiState: StateFlow<PlayerUiState> = _uiState.asStateFlow()

    private val _queueShuffleEnabled = MutableStateFlow(false)
    val queueShuffleEnabled: StateFlow<Boolean> = _queueShuffleEnabled.asStateFlow()

    // Authoritative Native Queue
    val nativeQueue = Collections.synchronizedList(mutableListOf<Track>())
    private val playedShuffleIndices = HashSet<Int>()
    @Volatile
    var currentIndex: Int = -1
        private set

    private var mediaSession: MediaSession? = null
    private var forwardingPlayer: DualDeckForwardingPlayer? = null
    @Volatile
    private var currentMediaMetadata: MediaMetadata = MediaMetadata.EMPTY
    private var currentArtwork: Bitmap? = null
    private var artworkFetchJob: Job? = null
    private var preloadJob: Job? = null
    private var isForegroundActive = false
    private var activePlaybackJob: Job? = null
    private var lyricsJob: Job? = null
    private var radioFetchJob: Job? = null
    @Volatile
    private var isFetchingRadio = false
    @Volatile
    private var consecutiveErrorCount = 0

    private val lyricPrefs by lazy {
        getSharedPreferences("melopair_lyric_offsets", Context.MODE_PRIVATE)
    }

    private fun getTrackLyricOffset(trackId: String): Double {
        if (trackId.isBlank()) return 0.0
        return lyricPrefs.getFloat("offset_$trackId", 0.0f).toDouble()
    }

    private fun saveTrackLyricOffset(trackId: String, offsetSec: Double) {
        if (trackId.isBlank()) return
        lyricPrefs.edit().putFloat("offset_$trackId", offsetSec.toFloat()).apply()
    }

    // Centralized AudioFocus Manager (Single Focus Controller for Dual Decks)
    private val audioManager by lazy { getSystemService(Context.AUDIO_SERVICE) as AudioManager }
    private var roomWakeLock: android.os.PowerManager.WakeLock? = null
    private var roomWifiLock: android.net.wifi.WifiManager.WifiLock? = null
    private var playbackWakeLock: android.os.PowerManager.WakeLock? = null
    private var playbackWifiLock: android.net.wifi.WifiManager.WifiLock? = null
    private var resumeAfterDeviceReturn = false
    private val roomAudioDeviceCallback = object : android.media.AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out android.media.AudioDeviceInfo>?) {
            if (resumeAfterDeviceReturn) {
                resumeAfterDeviceReturn = false
                if (settingsRepository.settings.value.bluetoothAutoResume &&
                    !runCatching { audioEngine.isPlaying() }.getOrDefault(false)
                ) {
                    resume()
                }
            }
            if (roomSyncManager.syncState.value.connected) {
                roomSyncManager.loadLatencyNudgeForDevice(audioEngine.getCurrentOutputDeviceKey())
            }
        }

        override fun onAudioDevicesRemoved(removedDevices: Array<out android.media.AudioDeviceInfo>?) {
            // Headphones unplugged / Bluetooth lost: remember so we can resume when it returns.
            if (runCatching { audioEngine.isPlaying() }.getOrDefault(false)) {
                resumeAfterDeviceReturn = true
            }
            if (roomSyncManager.syncState.value.connected) {
                roomSyncManager.loadLatencyNudgeForDevice(audioEngine.getCurrentOutputDeviceKey())
            }
        }
    }
    private var audioFocusRequest: AudioFocusRequest? = null
    private var hasAudioFocus = false
    private var resumeOnFocusGain = false

    private val audioFocusChangeListener = AudioManager.OnAudioFocusChangeListener { focusChange ->
        when (focusChange) {
            AudioManager.AUDIOFOCUS_LOSS -> {
                Log.w(TAG, "AudioFocus permanent LOSS: pausing both decks.")
                hasAudioFocus = false
                resumeOnFocusGain = false
                audioEngine.pause()
                releasePlaybackLocks()
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                Log.w(TAG, "AudioFocus TRANSIENT loss: pausing.")
                hasAudioFocus = false
                if (audioEngine.isPlaying()) {
                    resumeOnFocusGain = true
                    audioEngine.pause()
                }
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                Log.d(TAG, "AudioFocus DUCK: reducing volume to 0.25f.")
                audioEngine.activeDeck.volume = 0.25f
                if (audioEngine.isCrossfading) {
                    audioEngine.standbyDeck.volume = 0.25f
                }
            }
            AudioManager.AUDIOFOCUS_GAIN -> {
                Log.d(TAG, "AudioFocus GAINED: restoring volume.")
                hasAudioFocus = true
                if (!audioEngine.isCrossfading) {
                    audioEngine.activeDeck.volume = 1f
                }
                if (resumeOnFocusGain) {
                    resumeOnFocusGain = false
                    audioEngine.resume()
                }
            }
        }
    }

    private fun requestCentralizedAudioFocus(): Boolean {
        if (hasAudioFocus) return true
        val result = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val playbackAttributes = AndroidAudioAttributes.Builder()
                .setUsage(AndroidAudioAttributes.USAGE_MEDIA)
                .setContentType(AndroidAudioAttributes.CONTENT_TYPE_MUSIC)
                .build()

            val focusReq = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(playbackAttributes)
                .setAcceptsDelayedFocusGain(true)
                .setOnAudioFocusChangeListener(audioFocusChangeListener)
                .build()

            audioFocusRequest = focusReq
            audioManager.requestAudioFocus(focusReq)
        } else {
            @Suppress("DEPRECATION")
            audioManager.requestAudioFocus(
                audioFocusChangeListener,
                AudioManager.STREAM_MUSIC,
                AudioManager.AUDIOFOCUS_GAIN
            )
        }

        hasAudioFocus = (result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED)
        Log.d(TAG, "Centralized AudioFocus request granted: $hasAudioFocus")
        return hasAudioFocus
    }

    private fun abandonCentralizedAudioFocus() {
        if (!hasAudioFocus) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            audioFocusRequest?.let { audioManager.abandonAudioFocusRequest(it) }
        } else {
            @Suppress("DEPRECATION")
            audioManager.abandonAudioFocus(audioFocusChangeListener)
        }
        hasAudioFocus = false
        resumeOnFocusGain = false
        Log.d(TAG, "Centralized AudioFocus abandoned.")
    }

    @Volatile
    private var streamRetryCount = 0

    override fun onCreate() {
        super.onCreate()
        instance = this
        createNotificationChannel()
        runCatching {
            audioManager.registerAudioDeviceCallback(roomAudioDeviceCallback, android.os.Handler(android.os.Looper.getMainLooper()))
        }

        // Keep the home-screen widget pack in sync with playback, progress, and live lyrics.
        scope.launch {
            _uiState
                .map { st ->
                    val lines = st.lyrics?.lines.orEmpty()
                    val posSec = (st.currentPositionMs / 1000.0) + st.lyricsOffsetSec
                    val activeLyricIdx = if (lines.isNotEmpty()) lines.indexOfLast { it.time <= posSec } else -1
                    listOf(
                        st.currentTrack?.effectiveId,
                        st.currentTrack?.title,
                        st.isPlaying,
                        activeLyricIdx,
                        (st.currentPositionMs / 2000L)
                    )
                }
                .distinctUntilChanged()
                .collect {
                    runCatching { com.melopair.app.widget.MeloPairWidgetProvider.updateAll(applicationContext) }
                }
        }
        Log.d(NOTIF_TAG, "PlaybackService.onCreate() channel=$CHANNEL_ID")

        // Configure DefaultMediaNotificationProvider with monochrome small icon and "melopair_media_v3" channel
        val notificationProvider = DefaultMediaNotificationProvider.Builder(this)
            .setChannelId(CHANNEL_ID)
            .setChannelName(R.string.app_name)
            .setNotificationId(NOTIFICATION_ID)
            .build().apply {
                setSmallIcon(R.drawable.ic_notification)
            }
        setMediaNotificationProvider(notificationProvider)

        // The audio cache evictor is configured once at first use, so Lite Mode must be
        // applied BEFORE the engine (and therefore the cache) is constructed.
        val initialLite = MeloThemePreferences.getInitialLiteMode(this)
        MeloPairAudioCache.setLiteMode(initialLite)
        audioEngine = DualDeckAudioEngine(applicationContext, scope)
        audioEngine.isLiteMode = initialLite

        setupAudioEngineListener()
        setupRoomSync()
        setupHaptics()
        observeSoloSettings()

        // Bring Your Taste: seed the recommender with the imported profile, if any.
        scope.launch(Dispatchers.IO) {
            runCatching {
                val profileStore = TasteProfileStore(DatabaseTasteStore(database))
                profileStore.load()
                tasteScoringEngine.setTastePrior(profileStore.vector.value)
            }.onFailure { Log.w(TAG, "Taste profile load failed: ${it.message}") }
        }

        // Sync persisted Boom 3D settings into StateFlow
        val fx = audioEngine.studioFxManager
        _uiState.update {
            it.copy(
                eqEnabled = fx.fxEnabled,
                currentPreset = fx.currentPreset,
                eqBandsDb = fx.bandGains.toList(),
                boom3dActive = fx.boom3dActive,
                boom3dWidth = fx.boom3dWidth,
                boom3dElevation = fx.boom3dElevation,
                boom3dSubBassEnabled = fx.boom3dSubBassEnabled,
                boom3dSubBassGainDb = fx.boom3dSubBassGainDb,
                boom3dFidelityEnabled = fx.boom3dFidelityEnabled,
                boom3dFidelityGainDb = fx.boom3dFidelityGainDb,
                boom3dRoomEnabled = fx.boom3dRoomEnabled,
                boom3dRoomMixPercent = fx.boom3dRoomMixPercent,
                boom3dNightModeEnabled = fx.boom3dNightModeEnabled,
                boom3dPreset = fx.boom3dPreset
            )
        }

        val openAppIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val contentPendingIntent = PendingIntent.getActivity(
            this,
            0,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        // Stable ForwardingPlayer delegating dynamically to audioEngine.activeDeck
        val stablePlayer = DualDeckForwardingPlayer(audioEngine.deckA)
        forwardingPlayer = stablePlayer

        // Initialize Media3 MediaSession connected to the stable ForwardingPlayer
        mediaSession = MediaSession.Builder(this, stablePlayer)
            .setId("MeloPairMediaSession")
            .setSessionActivity(contentPendingIntent)
            .setCallback(object : MediaSession.Callback {
                override fun onConnect(
                    session: MediaSession,
                    controller: MediaSession.ControllerInfo
                ): MediaSession.ConnectionResult {
                    val sessionCommands = MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS.buildUpon()
                        .add(SessionCommand(CUSTOM_CMD_TOGGLE_FAVORITE, Bundle.EMPTY))
                        .add(SessionCommand(CUSTOM_CMD_CYCLE_REPEAT_SHUFFLE, Bundle.EMPTY))
                        .build()
                    val playerCommands = MediaSession.ConnectionResult.DEFAULT_PLAYER_COMMANDS
                    return MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                        .setAvailableSessionCommands(sessionCommands)
                        .setAvailablePlayerCommands(playerCommands)
                        .build()
                }

                override fun onCustomCommand(
                    session: MediaSession,
                    controller: MediaSession.ControllerInfo,
                    customCommand: SessionCommand,
                    args: Bundle
                ): ListenableFuture<SessionResult> {
                    when (customCommand.customAction) {
                        CUSTOM_CMD_TOGGLE_FAVORITE -> {
                            val track = getCurrentTrack()
                            if (track != null) {
                                scope.launch(Dispatchers.Main) {
                                    val liked = database.toggleLike(track)
                                    _uiState.update { it.copy(isCurrentLiked = liked) }
                                    updateSessionCustomLayout()
                                }
                            }
                            return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                        }
                        CUSTOM_CMD_CYCLE_REPEAT_SHUFFLE -> {
                            toggleShuffleOrRepeatMode()
                            return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                        }
                    }
                    return super.onCustomCommand(session, controller, customCommand, args)
                }

                @Suppress("DEPRECATION")
                override fun onPlayerCommandRequest(
                    session: MediaSession,
                    controller: MediaSession.ControllerInfo,
                    playerCommand: Int
                ): Int {
                    when (playerCommand) {
                        Player.COMMAND_SEEK_TO_NEXT, Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM -> {
                            scope.launch(Dispatchers.Main) { advanceNextTrack(isManual = true) }
                            return SessionResult.RESULT_SUCCESS
                        }
                        Player.COMMAND_SEEK_TO_PREVIOUS, Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM -> {
                            scope.launch(Dispatchers.Main) { playPreviousTrack() }
                            return SessionResult.RESULT_SUCCESS
                        }
                    }
                    return super.onPlayerCommandRequest(session, controller, playerCommand)
                }
            })
            .build()

        updateSessionCustomLayout()
    }

    private fun setupAudioEngineListener() {
        audioEngine.listener = object : DualDeckAudioEngine.Listener {
            override fun onProgressUpdate(progress: PlaybackProgress) {
                if (progress.trackId.isNotBlank() && progress.trackId == feedbackTrack?.effectiveId) {
                    feedbackLastPosMs = progress.currentPositionMs
                }
                val pendingSeek = pendingRoomSeekMs
                if (pendingSeek != null && progress.durationMs > 0L) {
                    pendingRoomSeekMs = null
                    audioEngine.seekTo(pendingSeek.coerceIn(0L, progress.durationMs))
                }

                val globalLyricOffsetSec =
                    settingsRepository.settings.value.globalLyricOffsetMs / 1000.0
                val effectiveSec =
                    (progress.currentPositionMs / 1000.0 + _uiState.value.lyricsOffsetSec +
                        globalLyricOffsetSec + 0.15).coerceAtLeast(0.0)
                val currentLyrics = _uiState.value.lyrics

                var activeIdx = -1
                if (currentLyrics != null && currentLyrics.synced && currentLyrics.lines.isNotEmpty()) {
                    val lines = currentLyrics.lines
                    // Efficient binary search for active lyric line
                    var low = 0
                    var high = lines.size - 1
                    while (low <= high) {
                        val mid = (low + high) ushr 1
                        if (lines[mid].time <= effectiveSec) {
                            activeIdx = mid
                            low = mid + 1
                        } else {
                            high = mid - 1
                        }
                    }
                }

                _uiState.update { prev ->
                    prev.copy(
                        currentPositionMs = progress.currentPositionMs,
                        durationMs = progress.durationMs,
                        isPlaying = progress.isPlaying,
                        isCrossfading = progress.isCrossfading,
                        activeDeck = progress.activeDeck,
                        currentLyricIndex = activeIdx
                    )
                }

                val activeId = audioEngine.currentTrack?.effectiveId
                if (!isApplyingRemoteState && roomSyncManager.isHost) {
                    if (progress.isPlaying && (!lastRoomNotifiedPlaying || activeId != lastRoomNotifiedTrackId)) {
                        lastRoomNotifiedPlaying = true
                        lastRoomNotifiedTrackId = activeId
                        roomSyncManager.notifyHostStateChanged(explicitPlay = true)
                    } else if (!progress.isPlaying && lastRoomNotifiedPlaying) {
                        lastRoomNotifiedPlaying = false
                    }
                }

                com.melopair.app.scrobble.ListenBrainzScrobbler.handleProgress(
                    context = this@MeloPairPlaybackService,
                    track = audioEngine.currentTrack,
                    positionMs = progress.currentPositionMs,
                    durationMs = progress.durationMs,
                    isPlaying = progress.isPlaying
                )
            }

            override fun onTrackChanged(track: Track?) {
                // Close out the previous track's learning signal before switching.
                evaluatePlaybackFeedback()
                feedbackTrack = track
                feedbackLastPosMs = 0L

                if (track != null) {
                    val safeTitle = track.title.ifBlank { "Unknown Track" }
                    val safeArtist = track.artist.ifBlank { "Unknown Artist" }
                    val baseMeta = MediaMetadata.Builder()
                        .setTitle(safeTitle)
                        .setDisplayTitle(safeTitle)
                        .setArtist(safeArtist)
                        .setSubtitle(safeArtist)
                        .setAlbumTitle(track.album)
                        .setArtworkUri(if (track.effectiveArtwork.isNotBlank()) Uri.parse(track.effectiveArtwork) else null)
                        .build()
                    currentMediaMetadata = baseMeta
                    forwardingPlayer?.notifyDeckOrMetadataChanged()
                    fetchAndPublishArtwork(track, baseMeta)

                    val vid = track.effectiveId
                    com.melopair.app.scrobble.ListenBrainzScrobbler.resetTrack(this@MeloPairPlaybackService)
                    com.melopair.app.scrobble.ListenBrainzScrobbler.nowPlaying(this@MeloPairPlaybackService, track)
                    scope.launch(Dispatchers.IO) {
                        database.recordHistoryPlay(track)
                        val isDl = audioEngine.offlineDownloadManager.isDownloaded(vid)
                        val isLiked = database.isLiked(vid)
                        withContext(Dispatchers.Main) {
                            _uiState.update { it.copy(isDownloaded = isDl, isCurrentLiked = isLiked) }
                            updateSessionCustomLayout()
                        }
                    }
                    loadLyricsForTrack(track)
                    scheduleTrackAnalysis(track)
                } else {
                    currentMediaMetadata = MediaMetadata.EMPTY
                    forwardingPlayer?.notifyDeckOrMetadataChanged()
                }
                val resolvedIdx = if (track != null) {
                    synchronized(nativeQueue) {
                        val idx = nativeQueue.indexOfFirst { it.effectiveId == track.effectiveId }
                        if (idx >= 0) {
                            currentIndex = idx
                            idx
                        } else {
                            currentIndex
                        }
                    }
                } else {
                    currentIndex
                }
                _uiState.update { prev ->
                    prev.copy(
                        currentTrack = track,
                        queue = ArrayList(nativeQueue),
                        currentIndex = resolvedIdx,
                        isResolvingTrack = false,
                        lastPlaybackError = null
                    )
                }
                pruneQueueWindow()
                if (!isApplyingRemoteState && roomSyncManager.isHost) {
                    lastRoomNotifiedPlaying = false
                    lastRoomNotifiedTrackId = track?.effectiveId
                    roomSyncManager.notifyHostStateChanged(explicitPlay = true)
                }
            }

            override fun onPrebufferNeeded(currentTrack: Track?, epoch: Long) {
                prebufferNextTrack(epoch)
            }

            override fun onAutoAdvanceNeeded(isCrossfadeReady: Boolean, epoch: Long) {
                Log.i(TAG, "Native auto-advance triggered by audio engine (crossfadeReady=$isCrossfadeReady, epoch=$epoch).")
                scope.launch(Dispatchers.Main) {
                    try {
                        if (epoch != audioEngine.transitionEpoch.get()) {
                            Log.d(TAG, "Ignoring stale auto-advance for epoch=$epoch (current=${audioEngine.transitionEpoch.get()})")
                            audioEngine.resetTransitionInProgress("onAutoAdvanceNeeded stale epoch=$epoch (current=${audioEngine.transitionEpoch.get()})")
                            return@launch
                        }
                        handleAutoAdvance(isCrossfadeReady, epoch)
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        audioEngine.resetTransitionInProgress("onAutoAdvanceNeeded cancelled (epoch=$epoch)")
                        throw e
                    } catch (t: Throwable) {
                        audioEngine.resetTransitionInProgress("onAutoAdvanceNeeded exception: ${t.message} (epoch=$epoch)")
                        throw t
                    }
                }
            }

            override fun onPlaybackError(track: Track?, message: String, isRetryable: Boolean, isHttp403: Boolean) {
                val cachedUrlAgeMs = track?.let { innerTube.getCachedStreamAgeMs(it.effectiveId, audioEngine.isLiteMode) }
                val configAgeMs = innerTube.getClientConfigAgeMs()
                Log.e(
                    TAG,
                    "AudioEngine error on ${track?.title} (id=${track?.effectiveId}): $message " +
                        "(403or410=$isHttp403, retryCount=$streamRetryCount, " +
                        "cachedUrlAgeMs=${cachedUrlAgeMs ?: -1L}, configAgeMs=${configAgeMs ?: -1L})"
                )
                if (track != null && isHttp403) {
                    innerTube.invalidateCache(track.effectiveId)
                    com.melopair.app.cache.MeloPairAudioCache.removeTrackEntries(
                        applicationContext,
                        track.effectiveId,
                        track.streamUrl
                    )
                }
                if (track != null && (isHttp403 || isRetryable) && streamRetryCount < 2) {
                    val retryAttempt = ++streamRetryCount
                    val lastPos = audioEngine.getCurrentPositionMs()
                    Log.w(TAG, "Triggering automatic stream failover retry #$retryAttempt for '${track.title}' from ${lastPos}ms")

                    scope.launch(Dispatchers.Main) {
                        val streamResult = withContext(Dispatchers.IO) {
                            if (retryAttempt == 1) {
                                // Retry 1: Force-refresh bypassing cached URL and stale visitor session
                                visitorSessionManager.invalidate()
                                innerTube.invalidateCache(track.effectiveId)
                                innerTube.resolveAudioStream(
                                    videoId = track.effectiveId,
                                    isLiteMode = audioEngine.isLiteMode,
                                    forceRefresh = true,
                                    fallbackTitle = track.title,
                                    fallbackArtist = track.artist
                                )
                            } else {
                                // Retry 2: Secondary source fallback (JioSaavn search)
                                innerTube.searchAndResolveSaavnFallback(track.title, track.artist, audioEngine.isLiteMode)
                            }
                        }

                        if (streamResult != null && streamResult.url.isNotBlank()) {
                            consecutiveErrorCount = 0
                            track.streamUrl = streamResult.url
                            track.userAgent = streamResult.userAgent
                            val retryEpoch = audioEngine.nextTransitionEpoch()
                            audioEngine.commitTrackTransition(track, streamResult.url, streamResult.userAgent, 0f, isManual = false, epoch = retryEpoch)
                            if (lastPos > 1000L) {
                                audioEngine.seekTo(lastPos)
                            }
                            return@launch
                        }

                        // If both retries fail, advance next track
                        streamRetryCount = 0
                        advanceNextTrack()
                    }
                    return
                }

                streamRetryCount = 0
                if (!isRetryable) {
                    consecutiveErrorCount++
                    if (consecutiveErrorCount <= 3) {
                        Log.w(TAG, "Advancing after non-retryable error ($consecutiveErrorCount/3)")
                        scope.launch(Dispatchers.Main) {
                            advanceNextTrack()
                        }
                    } else if (consecutiveErrorCount <= 8) {
                        val delayMs = (15_000L * (consecutiveErrorCount - 3)).coerceAtMost(60_000L)
                        Log.e(TAG, "AudioEngine error limit reached ($consecutiveErrorCount/8). Scheduling recovery in ${delayMs}ms.")
                        schedulePlaybackRecovery("Playback interrupted: $message", delayMs)
                    } else {
                        Log.e(TAG, "AudioEngine still failing after 8 attempts. Pausing playback loop.")
                        consecutiveErrorCount = 0
                        _uiState.update { it.copy(lastPlaybackError = "Playback stopped after repeated errors: $message") }
                        audioEngine.pause()
                    }
                }
            }

            override fun onSponsorBlockSkipped(category: String, startSec: Float, endSec: Float) {
                _uiState.update { prev ->
                    prev.copy(
                        isSponsorBlockSkipping = true,
                        lastSponsorBlockCategory = category
                    )
                }
                scope.launch {
                    kotlinx.coroutines.delay(2000L)
                    _uiState.update { it.copy(isSponsorBlockSkipping = false) }
                }
            }

            override fun onActiveDeckPromoted(newActiveDeckId: String) {
                Log.d(TAG, "Active deck promoted: $newActiveDeckId. Notifying ForwardingPlayer.")
                forwardingPlayer?.notifyDeckOrMetadataChanged()
                _uiState.update { it.copy(activeDeck = newActiveDeckId) }
            }

            override fun onPlaybackStalled(track: Track?, positionMs: Long) {
                if (track == null || isApplyingRemoteState) return
                Log.w(TAG, "Playback stalled at ${positionMs}ms on '${track.title}'. Refreshing stream.")
                if (recoveryJob?.isActive == true) return
                recoveryJob = scope.launch(Dispatchers.Main) {
                    recoverTrackPlayback(track, positionMs)
                }
            }
        }
    }

    /**
     * Re-resolves a dead stream (expired URL, dropped CDN connection) and resumes the
     * same track at [fromPositionMs]. Used by the stall watchdog and error recovery.
     */
    private suspend fun recoverTrackPlayback(track: Track, fromPositionMs: Long) {
        _uiState.update { it.copy(isResolvingTrack = true, lastPlaybackError = null) }
        val streamResult = withContext(Dispatchers.IO) {
            visitorSessionManager.invalidate()
            innerTube.invalidateCache(track.effectiveId)
            MeloPairAudioCache.removeTrackEntries(applicationContext, track.effectiveId, track.streamUrl)
            innerTube.resolveAudioStream(
                videoId = track.effectiveId,
                isLiteMode = audioEngine.isLiteMode,
                forceRefresh = true,
                fallbackTitle = track.title,
                fallbackArtist = track.artist
            ) ?: innerTube.searchAndResolveSaavnFallback(track.title, track.artist, audioEngine.isLiteMode)
        }
        if (streamResult == null || streamResult.url.isBlank()) {
            Log.e(TAG, "Recovery failed: no stream for '${track.title}'")
            _uiState.update {
                it.copy(
                    isResolvingTrack = false,
                    lastPlaybackError = "Could not resume '${track.title}'. Check your connection."
                )
            }
            return
        }
        track.streamUrl = streamResult.url
        track.userAgent = streamResult.userAgent
        consecutiveErrorCount = 0
        radioRetryAttempt = 0
        val epoch = audioEngine.nextTransitionEpoch()
        audioEngine.commitTrackTransition(track, streamResult.url, streamResult.userAgent, 0f, isManual = false, epoch = epoch)
        if (fromPositionMs > 1000L) audioEngine.seekTo(fromPositionMs)
    }

    private fun schedulePlaybackRecovery(reason: String, delayMs: Long) {
        _uiState.update { it.copy(lastPlaybackError = reason) }
        if (recoveryJob?.isActive == true) return
        recoveryJob = scope.launch(Dispatchers.Main) {
            Log.i(TAG, "Playback recovery scheduled in ${delayMs}ms")
            kotlinx.coroutines.delay(delayMs)
            val track = getCurrentTrack() ?: return@launch
            val positionMs = audioEngine.getCurrentPositionMs()
            recoverTrackPlayback(track, positionMs)
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? {
        return mediaSession
    }

    override fun onBind(intent: Intent?): IBinder? {
        if (intent?.action == SERVICE_INTERFACE) {
            Log.d(NOTIF_TAG, "onBind: delegating MediaSessionService interface to super")
            return super.onBind(intent)
        }
        return binder
    }

    override fun onUpdateNotification(session: MediaSession, startInForegroundRequired: Boolean) {
        Log.d(
            NOTIF_TAG,
            "onUpdateNotification(startInForegroundRequired=$startInForegroundRequired, isPlaying=${audioEngine.isPlaying()}, state=${audioEngine.activeDeck.playbackState}, title=${currentMediaMetadata.title})"
        )
        super.onUpdateNotification(session, startInForegroundRequired)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_PLAY -> resume()
            ACTION_PAUSE -> pause()
            ACTION_NEXT -> scope.launch(Dispatchers.Main) { advanceNextTrack(isManual = true) }
            ACTION_PREV -> scope.launch(Dispatchers.Main) { playPreviousTrack() }
        }
        return super.onStartCommand(intent, flags, startId)
    }

    // =========================================================================
    // AUTHORITATIVE NATIVE QUEUE LOGIC (RUNS EVEN WHEN SCREEN IS LOCKED)
    // =========================================================================

    fun playTrack(track: Track, crossfadeSec: Float) = playTrack(track, PlayOrigin.DISCOVERY, crossfadeSec)

    fun playTrack(track: Track, origin: PlayOrigin = PlayOrigin.DISCOVERY, crossfadeSec: Float = audioEngine.crossfadeSeconds) {
        // Optimistic UI: the tapped song appears immediately, before its stream resolves.
        _uiState.update {
            it.copy(currentTrack = track, isResolvingTrack = true, lastPlaybackError = null)
        }
        when (origin) {
            PlayOrigin.DISCOVERY -> {
                radioFetchJob?.cancel()
                isFetchingRadio = false
                synchronized(nativeQueue) {
                    nativeQueue.clear()
                    nativeQueue.add(track)
                    currentIndex = 0
                    playedShuffleIndices.clear()
                    playedShuffleIndices.add(0)
                }
                _uiState.update {
                    it.copy(
                        queue = ArrayList(nativeQueue),
                        currentIndex = 0,
                        isBuildingRadioMix = true
                    )
                }
                playCurrentTrackNative(crossfadeSec = crossfadeSec, isManual = true)
                fetchRadioMixForTrack(track)
            }
            PlayOrigin.QUEUE -> {
                synchronized(nativeQueue) {
                    val idx = nativeQueue.indexOfFirst { it.effectiveId == track.effectiveId }
                    if (idx >= 0) {
                        currentIndex = idx
                    }
                }
                _uiState.update { it.copy(currentIndex = currentIndex) }
                playCurrentTrackNative(crossfadeSec = crossfadeSec, isManual = true)
                checkRadioQueueNeeded()
            }
            PlayOrigin.PLAYLIST -> {
                synchronized(nativeQueue) {
                    val idx = nativeQueue.indexOfFirst { it.effectiveId == track.effectiveId }
                    if (idx >= 0) {
                        currentIndex = idx
                    } else {
                        nativeQueue.add(0, track)
                        currentIndex = 0
                    }
                }
                _uiState.update { it.copy(queue = ArrayList(nativeQueue), currentIndex = currentIndex) }
                playCurrentTrackNative(crossfadeSec = crossfadeSec, isManual = true)
                checkRadioQueueNeeded()
            }
            PlayOrigin.CONTROL -> {
                synchronized(nativeQueue) {
                    val idx = nativeQueue.indexOfFirst { it.effectiveId == track.effectiveId }
                    if (idx >= 0) {
                        currentIndex = idx
                    }
                }
                _uiState.update { it.copy(currentIndex = currentIndex) }
                playCurrentTrackNative(crossfadeSec = crossfadeSec, isManual = true)
                checkRadioQueueNeeded()
            }
        }
    }

    fun setNativeQueue(tracks: List<Track>, startIndex: Int = 0) {
        synchronized(nativeQueue) {
            nativeQueue.clear()
            nativeQueue.addAll(tracks)
            currentIndex = if (startIndex in tracks.indices) startIndex else if (tracks.isNotEmpty()) 0 else -1
            playedShuffleIndices.clear()
            if (currentIndex in nativeQueue.indices) playedShuffleIndices.add(currentIndex)
        }
        Log.i(TAG, "Set native queue: ${tracks.size} tracks, currentIndex: $currentIndex")
        _uiState.update { it.copy(queue = ArrayList(nativeQueue), currentIndex = currentIndex) }
        if (currentIndex in nativeQueue.indices) {
            playCurrentTrackNative(crossfadeSec = audioEngine.crossfadeSeconds, isManual = true)
        }
    }

    fun addToNativeQueue(track: Track) {
        synchronized(nativeQueue) {
            nativeQueue.add(track)
        }
        _uiState.update { it.copy(queue = ArrayList(nativeQueue)) }
    }

    fun addToNativeQueueNext(track: Track) {
        synchronized(nativeQueue) {
            val insertIdx = if (currentIndex >= 0 && currentIndex < nativeQueue.size) currentIndex + 1 else 0
            nativeQueue.add(insertIdx, track)
        }
        _uiState.update { it.copy(queue = ArrayList(nativeQueue)) }
    }

    /**
     * Reorders the native queue (long-press drag in the Up Next sheet) while keeping
     * currentIndex pointing at the track that is actually playing.
     */
    fun moveQueueItem(from: Int, to: Int) {
        var newCurrent = currentIndex
        synchronized(nativeQueue) {
            if (from !in nativeQueue.indices || to !in nativeQueue.indices || from == to) return
            val moving = nativeQueue.removeAt(from)
            nativeQueue.add(to, moving)
            newCurrent = when {
                from == currentIndex -> to
                from < currentIndex && to >= currentIndex -> currentIndex - 1
                from > currentIndex && to <= currentIndex -> currentIndex + 1
                else -> currentIndex
            }
        }
        currentIndex = newCurrent
        _uiState.update { it.copy(queue = ArrayList(nativeQueue), currentIndex = currentIndex) }
    }

    /**
     * Keeps the queue bounded around the playhead. Auto-radio appends tracks forever,
     * so without this a long session grows the queue and Up Next without limit.
     */
    private fun pruneQueueWindow(maxBehind: Int = 40, maxAhead: Int = 160) {
        synchronized(nativeQueue) {
            if (currentIndex < 0 || nativeQueue.size <= maxBehind + maxAhead) return
            val start = (currentIndex - maxBehind).coerceAtLeast(0)
            val end = (currentIndex + maxAhead).coerceAtMost(nativeQueue.size)
            if (start == 0 && end == nativeQueue.size) return

            val kept = ArrayList(nativeQueue.subList(start, end))
            nativeQueue.clear()
            nativeQueue.addAll(kept)
            currentIndex -= start
            val remapped = playedShuffleIndices
                .map { it - start }
                .filter { it in nativeQueue.indices }
                .toHashSet()
            playedShuffleIndices.clear()
            playedShuffleIndices.addAll(remapped)
        }
        _uiState.update { it.copy(queue = ArrayList(nativeQueue), currentIndex = currentIndex) }
        Log.i(TAG, "Pruned queue to a window of ${nativeQueue.size} around index $currentIndex")
    }

    private fun evaluatePlaybackFeedback() {
        val previous = feedbackTrack ?: return
        val durationMs = previous.durationSec * 1000L
        when (com.melopair.app.recommendation.PlaybackFeedback.classify(feedbackLastPosMs, durationMs)) {
            com.melopair.app.recommendation.PlaybackFeedback.Outcome.COMPLETED ->
                tasteScoringEngine.recordCompletion(previous)
            com.melopair.app.recommendation.PlaybackFeedback.Outcome.EARLY_SKIP ->
                tasteScoringEngine.recordEarlySkip(previous)
            com.melopair.app.recommendation.PlaybackFeedback.Outcome.NONE -> Unit
        }
    }

    /** Explicit "less like this" from Up Next: teaches the ranker, then removes the track. */
    fun dislikeTrack(track: Track) {
        tasteScoringEngine.recordExplicitDislike(track)
        val wasCurrent = getCurrentTrack()?.effectiveId == track.effectiveId

        synchronized(nativeQueue) {
            val idx = nativeQueue.indexOfFirst { it.effectiveId == track.effectiveId }
            if (idx >= 0) {
                nativeQueue.removeAt(idx)
                if (idx < currentIndex) currentIndex--
            }
        }
        _uiState.update { it.copy(queue = ArrayList(nativeQueue), currentIndex = currentIndex) }

        if (wasCurrent) {
            if (currentIndex in nativeQueue.indices) {
                playCurrentTrackNative(
                    crossfadeSec = audioEngine.crossfadeSeconds,
                    isManual = true
                )
            } else {
                checkRadioQueueNeeded(forceFetch = true)
            }
        }
    }

    fun playTrackAtIndex(index: Int) {
        if (index in nativeQueue.indices) {
            activePlaybackJob?.cancel()
            preloadJob?.cancel()
            currentIndex = index
            synchronized(nativeQueue) { playedShuffleIndices.add(index) }
            _uiState.update { it.copy(currentIndex = index) }
            playCurrentTrackNative(crossfadeSec = audioEngine.crossfadeSeconds, isManual = true)
        }
    }

    private fun handleAutoAdvance(isCrossfadeReady: Boolean, epoch: Long) {
        if (epoch != audioEngine.transitionEpoch.get()) {
            audioEngine.resetTransitionInProgress("handleAutoAdvance stale epoch=$epoch (current=${audioEngine.transitionEpoch.get()})")
            return
        }

        // Melo Room "Pass the Aux": when the host finishes a song the highest-voted
        // room queue entry wins over the local RDAMVM auto-radio expansion.
        if (roomSyncManager.isHost) {
            val votedNext = runCatching { roomSyncManager.takeNextQueuedTrack() }.getOrNull()
            if (votedNext != null) {
                Log.i(TAG, "Room vote auto-advance -> ${votedNext.title}")
                pendingRoomSeekMs = null
                audioEngine.resetTransitionInProgress("handleAutoAdvance room voted next")
                playTrack(votedNext, PlayOrigin.PLAYLIST, 0f)
                return
            }
        }

        val nextTrackInfo: Pair<Int, Track>? = synchronized(nativeQueue) {
            val state = _uiState.value
            val targetIdx = when {
                state.repeatMode == Player.REPEAT_MODE_ONE && currentIndex in nativeQueue.indices -> currentIndex
                _queueShuffleEnabled.value && nativeQueue.isNotEmpty() -> pickNextShuffledIndexLocked(state.repeatMode)
                currentIndex + 1 < nativeQueue.size -> currentIndex + 1
                state.repeatMode == Player.REPEAT_MODE_ALL && nativeQueue.isNotEmpty() -> 0
                else -> -1
            }
            if (targetIdx in nativeQueue.indices) targetIdx to nativeQueue[targetIdx] else null
        }

        if (nextTrackInfo == null) {
            Log.i(TAG, "Native queue ended. Checking auto-radio expansion.")
            audioEngine.resetTransitionInProgress("handleAutoAdvance queue ended")
            checkRadioQueueNeeded(forceFetch = true)
            return
        }

        val (nextIdx, nextTrack) = nextTrackInfo
        val newEpoch = audioEngine.nextTransitionEpoch()
        activePlaybackJob?.cancel()
        preloadJob?.cancel()
        currentIndex = nextIdx
        _uiState.update { it.copy(currentIndex = nextIdx) }

        if (isCrossfadeReady && audioEngine.preloadedTrackId == nextTrack.effectiveId) {
            requestCentralizedAudioFocus()
            audioEngine.commitTrackTransition(
                track = nextTrack,
                streamUrl = null,
                userAgent = null,
                crossfadeSec = audioEngine.crossfadeSeconds,
                isManual = false,
                epoch = newEpoch
            )
            checkRadioQueueNeeded()
        } else {
            resolveAndCommitTrack(
                track = nextTrack,
                crossfadeSec = audioEngine.crossfadeSeconds,
                isManual = false,
                epoch = newEpoch
            )
        }
    }

    private fun pickNextShuffledIndexLocked(repeatMode: Int): Int {
        if (nativeQueue.isEmpty()) return -1
        if (currentIndex in nativeQueue.indices) {
            playedShuffleIndices.add(currentIndex)
        }
        val unplayed = nativeQueue.indices.filter { it !in playedShuffleIndices }
        if (unplayed.isNotEmpty()) {
            val picked = unplayed.random()
            playedShuffleIndices.add(picked)
            return picked
        }
        if (repeatMode == Player.REPEAT_MODE_ALL) {
            playedShuffleIndices.clear()
            val picked = nativeQueue.indices.random()
            playedShuffleIndices.add(picked)
            return picked
        }
        return -1
    }

    fun advanceNextTrack(isManual: Boolean = true) {
        activePlaybackJob?.cancel()
        preloadJob?.cancel()
        val fadeSec = audioEngine.crossfadeSeconds
        val nextPair: Pair<Int, Track>? = synchronized(nativeQueue) {
            val repeatMode = _uiState.value.repeatMode
            val targetIdx = when {
                _queueShuffleEnabled.value && nativeQueue.isNotEmpty() -> pickNextShuffledIndexLocked(repeatMode)
                currentIndex + 1 < nativeQueue.size -> currentIndex + 1
                repeatMode == Player.REPEAT_MODE_ALL && nativeQueue.isNotEmpty() -> 0
                else -> -1
            }
            if (targetIdx in nativeQueue.indices) targetIdx to nativeQueue[targetIdx] else null
        }

        if (nextPair == null) {
            Log.i(TAG, "Native queue ended. Checking auto-radio expansion.")
            checkRadioQueueNeeded(forceFetch = true)
            return
        }

        val (targetIdx, nextTrack) = nextPair
        currentIndex = targetIdx
        _uiState.update { it.copy(currentIndex = currentIndex) }

        // Pre-buffered next track fast-path: 0ms wait crossfade if standbyDeck is already STATE_READY
        if (audioEngine.preloadedTrackId == nextTrack.effectiveId &&
            audioEngine.standbyDeck.playbackState == Player.STATE_READY
        ) {
            val newEpoch = audioEngine.nextTransitionEpoch()
            requestCentralizedAudioFocus()
            ensureServiceStarted()
            audioEngine.playWithCrossfade(
                track = nextTrack,
                streamUrl = null,
                userAgent = null,
                isManualTransition = isManual,
                crossfadeSec = fadeSec,
                epoch = newEpoch
            )
            checkRadioQueueNeeded()
        } else {
            playCurrentTrackNative(crossfadeSec = fadeSec, isManual = isManual)
        }
    }

    fun playPreviousTrack() {
        val transitionInFlight = activePlaybackJob?.isActive == true ||
            audioEngine.isCrossfading ||
            audioEngine.transitionInProgress.get()
        val curPosMs = audioEngine.getCurrentPositionMs()
        if (!transitionInFlight && curPosMs > 3000L) {
            audioEngine.seekTo(0)
            return
        }
        activePlaybackJob?.cancel()
        preloadJob?.cancel()
        synchronized(nativeQueue) {
            if (currentIndex > 0) {
                currentIndex--
                _uiState.update { it.copy(currentIndex = currentIndex) }
                playCurrentTrackNative(crossfadeSec = audioEngine.crossfadeSeconds, isManual = true)
            } else {
                audioEngine.nextTransitionEpoch()
                audioEngine.seekTo(0)
                val activeTrack = audioEngine.currentTrack
                if (activeTrack != null) {
                    _uiState.update { it.copy(currentTrack = activeTrack, currentIndex = 0) }
                }
            }
        }
    }

    fun getCurrentTrack(): Track? {
        return synchronized(nativeQueue) {
            if (currentIndex in nativeQueue.indices) nativeQueue[currentIndex] else audioEngine.currentTrack
        }
    }

    private fun playCurrentTrackNative(crossfadeSec: Float = audioEngine.crossfadeSeconds, isManual: Boolean = false) {
        val track = getCurrentTrack() ?: return
        val epoch = audioEngine.nextTransitionEpoch()
        resolveAndCommitTrack(track, crossfadeSec, isManual, epoch)
    }

    private fun resolveAndCommitTrack(
        track: Track,
        crossfadeSec: Float,
        isManual: Boolean,
        epoch: Long
    ) {
        _uiState.update {
            it.copy(
                coverStudioActive = false,
                coverStudioEngineMode = "LIVE_DSP",
                coverStudioHasAiStems = false,
                stemVocalGain = 1f,
                stemDrumGain = 1f,
                stemBassGain = 1f,
                stemOtherGain = 1f,
                coverStudioSpeed = 1f,
                loopStartMs = -1L,
                loopEndMs = -1L
            )
        }

        activePlaybackJob?.cancel()
        preloadJob?.cancel()
        acquirePlaybackLocks()
        requestCentralizedAudioFocus()
        ensureServiceStarted()

        _uiState.update { it.copy(isResolvingTrack = true) }
        activePlaybackJob = scope.launch(Dispatchers.Main) {
            try {
                if (epoch != audioEngine.transitionEpoch.get()) {
                    audioEngine.resetTransitionInProgress("resolveAndCommitTrack stale epoch=$epoch before start")
                    return@launch
                }
                Log.i(TAG, "▶ Resolving track epoch #$epoch: ${track.title} (queue pos: $currentIndex/${nativeQueue.size}, isManual=$isManual)")

                // 1. Check local offline download
                val downloadedFile = audioEngine.offlineDownloadManager.getDownloadedFile(track.effectiveId)
                if (downloadedFile != null && downloadedFile.exists()) {
                    if (epoch != audioEngine.transitionEpoch.get()) {
                        audioEngine.resetTransitionInProgress("resolveAndCommitTrack stale epoch=$epoch offline path")
                        return@launch
                    }
                    Log.i(TAG, "⚡ Instant offline playback: ${downloadedFile.absolutePath}")
                    audioEngine.commitTrackTransition(track, downloadedFile.absolutePath, null, crossfadeSec, isManual, epoch)
                    checkRadioQueueNeeded()
                    prebufferNextTrack(epoch)
                    return@launch
                }

                // 2. Resolve stream URL natively via InnerTube (with automatic fallback to JioSaavn)
                var streamResult = withContext(Dispatchers.IO) {
                    innerTube.resolveAudioStream(
                        videoId = track.effectiveId,
                        isLiteMode = audioEngine.isLiteMode,
                        fallbackTitle = track.title,
                        fallbackArtist = track.artist
                    )
                }

                if (epoch != audioEngine.transitionEpoch.get()) {
                    Log.d(TAG, "Discarding stale stream resolve for ${track.title} (epoch=$epoch)")
                    audioEngine.resetTransitionInProgress("resolveAndCommitTrack stale epoch=$epoch after primary resolve")
                    return@launch
                }

                if (streamResult == null || streamResult.url.isBlank()) {
                    Log.w(TAG, "Primary stream resolution failed for ${track.title}. Attempting JioSaavn fallback...")
                    streamResult = withContext(Dispatchers.IO) {
                        innerTube.searchAndResolveSaavnFallback(track.title, track.artist, audioEngine.isLiteMode)
                    }
                }

                if (epoch != audioEngine.transitionEpoch.get()) {
                    Log.d(TAG, "Discarding stale fallback resolve for ${track.title} (epoch=$epoch)")
                    audioEngine.resetTransitionInProgress("resolveAndCommitTrack stale epoch=$epoch after fallback resolve")
                    return@launch
                }

                if (streamResult != null && streamResult.url.isNotBlank()) {
                    consecutiveErrorCount = 0
                    streamRetryCount = 0
                    track.streamUrl = streamResult.url
                    track.userAgent = streamResult.userAgent
                    audioEngine.commitTrackTransition(track, streamResult.url, streamResult.userAgent, crossfadeSec, isManual, epoch)
                    checkRadioQueueNeeded()
                } else {
                    Log.e(TAG, "Native stream resolution failed for: ${track.title}. Checking auto-advance error limit.")
                    consecutiveErrorCount++
                    if (consecutiveErrorCount <= 3) {
                        audioEngine.resetTransitionInProgress("resolveAndCommitTrack failed resolve retry advance ($consecutiveErrorCount/3)")
                        advanceNextTrack(isManual = false)
                    } else if (consecutiveErrorCount <= 8) {
                        val delayMs = (15_000L * (consecutiveErrorCount - 3)).coerceAtMost(60_000L)
                        Log.e(TAG, "Native stream resolution failed ($consecutiveErrorCount/8). Scheduling recovery in ${delayMs}ms.")
                        audioEngine.resetTransitionInProgress("resolveAndCommitTrack failed resolve recovery scheduled")
                        schedulePlaybackRecovery("Could not start playback: stream unavailable", delayMs)
                    } else {
                        Log.e(TAG, "Native stream resolution failed 8 consecutive times. Pausing auto-advance.")
                        consecutiveErrorCount = 0
                        audioEngine.resetTransitionInProgress("resolveAndCommitTrack failed resolve limit reached")
                        _uiState.update { it.copy(lastPlaybackError = "Could not start playback after repeated attempts.") }
                        audioEngine.pause()
                    }
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                audioEngine.resetTransitionInProgress("resolveAndCommitTrack cancelled (epoch=$epoch)")
                throw e
            } catch (t: Throwable) {
                audioEngine.resetTransitionInProgress("resolveAndCommitTrack exception: ${t.message} (epoch=$epoch)")
                throw t
            } finally {
                _uiState.update { it.copy(isResolvingTrack = false) }
            }
        }
    }

    private fun prebufferNextTrack(epoch: Long) {
        if (epoch != audioEngine.transitionEpoch.get()) return
        if (audioEngine.isCrossfading || audioEngine.transitionInProgress.get()) return
        val nextIdx = currentIndex + 1
        val nextTwo = synchronized(nativeQueue) {
            listOfNotNull(
                nativeQueue.getOrNull(nextIdx),
                nativeQueue.getOrNull(nextIdx + 1)
            )
        }
        if (nextTwo.isEmpty()) return
        val nextTrack = nextTwo.first()

        // Pre-warm stream URLs for the next 2 queue tracks concurrently
        scope.launch(Dispatchers.IO) {
            innerTube.prewarmStreams(nextTwo, audioEngine.isLiteMode)
        }

        if (audioEngine.preloadedTrackId == nextTrack.effectiveId) {
            return
        }

        preloadJob?.cancel()
        preloadJob = scope.launch(Dispatchers.IO) {
            if (epoch != audioEngine.transitionEpoch.get()) return@launch
            val downloadedFile = audioEngine.offlineDownloadManager.getDownloadedFile(nextTrack.effectiveId)
            if (downloadedFile != null && downloadedFile.exists()) {
                if (epoch == audioEngine.transitionEpoch.get()) {
                    audioEngine.preloadNextTrack(nextTrack, downloadedFile.absolutePath, null, epoch)
                }
                return@launch
            }

            var streamResult = innerTube.resolveAudioStream(
                videoId = nextTrack.effectiveId,
                isLiteMode = audioEngine.isLiteMode,
                fallbackTitle = nextTrack.title,
                fallbackArtist = nextTrack.artist
            )
            if (epoch != audioEngine.transitionEpoch.get()) return@launch
            if (streamResult == null || streamResult.url.isBlank()) {
                streamResult = innerTube.searchAndResolveSaavnFallback(nextTrack.title, nextTrack.artist, audioEngine.isLiteMode)
            }
            if (epoch != audioEngine.transitionEpoch.get()) return@launch
            if (streamResult != null && streamResult.url.isNotBlank()) {
                audioEngine.preloadNextTrack(nextTrack, streamResult.url, streamResult.userAgent, epoch)
            }
        }
    }

    private fun fetchRadioMixForTrack(seedTrack: Track) {
        radioFetchJob?.cancel()
        radioFetchJob = scope.launch(Dispatchers.IO) {
            isFetchingRadio = true
            _uiState.update { it.copy(isBuildingRadioMix = true) }
            try {
                val historyIds = try {
                    database.getHistory(30).map { it.videoId }.toSet()
                } catch (e: Exception) {
                    emptySet()
                }
                recentPlayHistoryStore.recordPlayed(seedTrack.effectiveId)
                val seedCount = recentPlayHistoryStore.incrementSeedCount(seedTrack.effectiveId)
                val recentIds = recentPlayHistoryStore.getRecentIds()

                val existingIds = synchronized(nativeQueue) { nativeQueue.map { it.effectiveId }.toSet() }
                val excludeIds = existingIds + historyIds + recentIds + seedTrack.effectiveId

                val rawHybridTracks = runCatching {
                    relatedGraphRadioFetcher.fetchHybridRadioPool(
                        seedVideoId = seedTrack.effectiveId,
                        seedArtist = seedTrack.artist,
                        seedTitle = seedTrack.title,
                        rotationIndex = (seedCount - 1).coerceAtLeast(0)
                    )
                }.getOrElse { emptyList() }

                val rawRadioTracks = if (rawHybridTracks.isNotEmpty()) {
                    rawHybridTracks
                } else {
                    aiRecommendationHelper.getRadioQueue(
                        seedVideoId = seedTrack.effectiveId,
                        seedArtist = seedTrack.artist,
                        seedTitle = seedTrack.title,
                        excludeIds = excludeIds,
                        isLiteMode = audioEngine.isLiteMode
                    )
                }

                val radioTracks = tasteScoringEngine.rankAndDiversify(
                    candidates = rawRadioTracks,
                    activeQueueIds = existingIds + seedTrack.effectiveId,
                    seedArtist = seedTrack.artist,
                    // Replaying the same seed rotates the order instead of repeating it.
                    rotation = (seedCount - 1).coerceAtLeast(0)
                )
                Log.d("MeloPairRadio", "Final scored hybrid queue size=${radioTracks.size} for '${seedTrack.title}'")
                if (radioTracks.isNotEmpty()) {
                    synchronized(nativeQueue) {
                        nativeQueue.addAll(radioTracks)
                    }
                    Log.i(TAG, "Appended ${radioTracks.size} RDAMVM radio tracks seeded on '${seedTrack.title}'")
                    _uiState.update { it.copy(queue = ArrayList(nativeQueue), isBuildingRadioMix = false) }
                    prebufferNextTrack(audioEngine.transitionEpoch.get())
                }
            } catch (e: Exception) {
                Log.w(TAG, "Failed seeding radio queue: ${e.message}")
            } finally {
                isFetchingRadio = false
                _uiState.update { it.copy(isBuildingRadioMix = false) }
            }
        }
    }

    private fun checkRadioQueueNeeded(forceFetch: Boolean = false) {
        val curTrack = getCurrentTrack() ?: return
        val remaining = nativeQueue.size - (currentIndex + 1)
        if ((remaining <= 4 || forceFetch) && !isFetchingRadio) {
            isFetchingRadio = true
            radioFetchJob?.cancel()
            radioFetchJob = scope.launch(Dispatchers.IO) {
                try {
                    val historyIds = try {
                        database.getHistory(30).map { it.videoId }.toSet()
                    } catch (e: Exception) {
                        emptySet()
                    }
                    val existingIds = synchronized(nativeQueue) { nativeQueue.map { it.effectiveId }.toSet() }
                    val excludeIds = existingIds + historyIds + curTrack.effectiveId

                    var radioTracks = aiRecommendationHelper.getRadioQueue(
                        seedVideoId = curTrack.effectiveId,
                        seedArtist = curTrack.artist,
                        seedTitle = curTrack.title,
                        excludeIds = excludeIds,
                        isLiteMode = audioEngine.isLiteMode
                    )
                    if (radioTracks.isEmpty()) {
                        val hybridFallback = runCatching {
                            relatedGraphRadioFetcher.fetchHybridRadioPool(
                                seedVideoId = curTrack.effectiveId,
                                seedArtist = curTrack.artist,
                                seedTitle = curTrack.title,
                                rotationIndex = 1
                            )
                        }.getOrElse { emptyList() }
                        radioTracks = tasteScoringEngine.rankAndDiversify(
                            candidates = hybridFallback,
                            activeQueueIds = existingIds + curTrack.effectiveId,
                            seedArtist = curTrack.artist,
                            rotation = radioRotation++
                        )
                    }
                    if (radioTracks.isNotEmpty()) {
                        radioRetryAttempt = 0
                        synchronized(nativeQueue) {
                            nativeQueue.addAll(radioTracks)
                        }
                        Log.i(TAG, "Appended ${radioTracks.size} auto-radio recommendations to native queue")
                        _uiState.update { it.copy(queue = ArrayList(nativeQueue)) }
                        if (forceFetch && currentIndex + 1 < nativeQueue.size) {
                            withContext(Dispatchers.Main) {
                                currentIndex++
                                playCurrentTrackNative()
                            }
                        }
                    } else {
                        withContext(Dispatchers.Main) { scheduleRadioRetry() }
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "Failed expanding radio queue: ${e.message}")
                    withContext(Dispatchers.Main) { scheduleRadioRetry() }
                } finally {
                    isFetchingRadio = false
                }
            }
        }
    }

    /**
     * Auto-radio can fail transiently (bot checks, flaky network). Retry a few times
     * with backoff instead of leaving the queue ended and playback silently stopped.
     */
    private fun scheduleRadioRetry() {
        if (radioRetryAttempt >= 3) {
            radioRetryAttempt = 0
            _uiState.update { it.copy(lastPlaybackError = "Auto-radio could not find more tracks.") }
            return
        }
        radioRetryAttempt++
        val delayMs = 20_000L * radioRetryAttempt
        Log.w(TAG, "Auto-radio empty; retry $radioRetryAttempt/3 in ${delayMs}ms")
        radioRetryJob?.cancel()
        radioRetryJob = scope.launch(Dispatchers.Main) {
            kotlinx.coroutines.delay(delayMs)
            checkRadioQueueNeeded(forceFetch = true)
        }
    }

    private fun loadLyricsForTrack(track: Track) {
        lyricsJob?.cancel()
        val savedOffset = getTrackLyricOffset(track.effectiveId)
        _uiState.update { it.copy(lyrics = null, currentLyricIndex = -1, lyricsOffsetSec = savedOffset) }
        lyricsJob = scope.launch(Dispatchers.IO) {
            val result = innerTube.fetchLyrics(
                title = track.title,
                artist = track.artist,
                durationSec = track.durationSec,
                videoId = track.effectiveId
            )
            withContext(Dispatchers.Main) {
                _uiState.update { it.copy(lyrics = result) }
            }
        }
    }

    // =========================================================================
    // AUDIO ENGINE CONTROLS EXPOSED TO COMPOSE UI
    // =========================================================================

    fun pause() {
        audioEngine.pause()
        releasePlaybackLocks()
        abandonCentralizedAudioFocus()
        lastRoomNotifiedPlaying = false
        _uiState.update { it.copy(isPlaying = false) }
        if (!isApplyingRemoteState && roomSyncManager.isHost) {
            roomSyncManager.notifyHostStateChanged()
        }
    }

    fun resume() {
        ensureServiceStarted()
        acquirePlaybackLocks()
        requestCentralizedAudioFocus()
        audioEngine.resume()
        _uiState.update { it.copy(isPlaying = true) }
        if (!isApplyingRemoteState && roomSyncManager.isHost) {
            roomSyncManager.notifyHostStateChanged(explicitPlay = true)
        }
    }

    fun stopRoomPlayback() {
        audioEngine.setPlaybackSpeed(1f)
        audioEngine.pause()
        audioEngine.seekTo(0L)
        releasePlaybackLocks()
        abandonCentralizedAudioFocus()
        _uiState.update { it.copy(isPlaying = false, currentPositionMs = 0L) }
        if (!isApplyingRemoteState && (roomSyncManager.isHost || roomSyncManager.syncState.value.passTheAuxEnabled)) {
            roomSyncManager.broadcastStop()
        }
    }

    private fun ensureServiceStarted() {
        val intent = Intent(applicationContext, MeloPairPlaybackService::class.java)
        runCatching { startService(intent) }.onFailure {
            runCatching { ContextCompat.startForegroundService(applicationContext, intent) }
        }
    }

    fun togglePlayPause() {
        val playing = audioEngine.isPlaying()
        if (playing) pause() else resume()
    }

    fun seekTo(positionMs: Long) {
        _uiState.update { it.copy(currentPositionMs = positionMs) }
        audioEngine.seekTo(positionMs) {
            if (!isApplyingRemoteState && roomSyncManager.isHost) {
                roomSyncManager.notifyHostStateChanged()
            }
        }
    }

    fun setCrossfadeSeconds(seconds: Float) {
        audioEngine.crossfadeSeconds = seconds
        _uiState.update { it.copy(crossfadeSeconds = seconds) }
    }

    fun setPreset(name: String) {
        audioEngine.setPreset(name)
        val fx = audioEngine.studioFxManager
        _uiState.update {
            it.copy(
                currentPreset = fx.currentPreset,
                eqBandsDb = fx.bandGains.toList(),
                bassBoostStrength = fx.bassStrength,
                surround3DStrength = fx.surroundStrength
            )
        }
    }

    fun setBassBoostStrength(strength: Int) {
        audioEngine.setBassBoostStrength(strength)
        _uiState.update { it.copy(bassBoostStrength = strength) }
    }

    fun setSurround3DStrength(strength: Int) {
        audioEngine.setSurround3DStrength(strength)
        _uiState.update { it.copy(surround3DStrength = strength) }
    }

    fun set8DOrbitEnabled(enabled: Boolean) {
        audioEngine.set8DOrbitEnabled(enabled)
        _uiState.update { it.copy(is8DOrbitEnabled = enabled) }
    }

    // =========================================================================
    // AUDIOPHILE BOOM 3D ENGINE CONTROLS
    // =========================================================================

    fun setBoom3dActive(active: Boolean) {
        audioEngine.setBoom3dActive(active)
        _uiState.update { it.copy(boom3dActive = active) }
    }

    fun setBoom3dWidth(width: Float) {
        audioEngine.setBoom3dWidth(width)
        _uiState.update { it.copy(boom3dWidth = width) }
    }

    fun setBoom3dElevation(elevation: Float) {
        audioEngine.setBoom3dElevation(elevation)
        _uiState.update { it.copy(boom3dElevation = elevation) }
    }

    fun setBoom3dSubBass(enabled: Boolean, gainDb: Float) {
        audioEngine.setBoom3dSubBass(enabled, gainDb)
        _uiState.update { it.copy(boom3dSubBassEnabled = enabled, boom3dSubBassGainDb = gainDb) }
    }

    fun setBoom3dFidelity(enabled: Boolean, gainDb: Float) {
        audioEngine.setBoom3dFidelity(enabled, gainDb)
        _uiState.update { it.copy(boom3dFidelityEnabled = enabled, boom3dFidelityGainDb = gainDb) }
    }

    fun setBoom3dRoom(enabled: Boolean, mixPercent: Float) {
        audioEngine.setBoom3dRoom(enabled, mixPercent)
        _uiState.update { it.copy(boom3dRoomEnabled = enabled, boom3dRoomMixPercent = mixPercent) }
    }

    fun setBoom3dNightMode(enabled: Boolean) {
        audioEngine.setBoom3dNightMode(enabled)
        _uiState.update { it.copy(boom3dNightModeEnabled = enabled) }
    }

    fun setBoom3dProfile(profileName: String) {
        audioEngine.setBoom3dProfile(profileName)
        val fx = audioEngine.studioFxManager
        _uiState.update {
            it.copy(
                boom3dPreset = profileName,
                boom3dActive = fx.boom3dActive,
                boom3dWidth = fx.boom3dWidth,
                boom3dElevation = fx.boom3dElevation,
                boom3dSubBassEnabled = fx.boom3dSubBassEnabled,
                boom3dSubBassGainDb = fx.boom3dSubBassGainDb,
                boom3dFidelityEnabled = fx.boom3dFidelityEnabled,
                boom3dFidelityGainDb = fx.boom3dFidelityGainDb,
                boom3dRoomEnabled = fx.boom3dRoomEnabled,
                boom3dRoomMixPercent = fx.boom3dRoomMixPercent,
                boom3dNightModeEnabled = fx.boom3dNightModeEnabled
            )
        }
    }

    fun setFxEnabled(enabled: Boolean) {
        audioEngine.studioFxManager.setFxEnabled(enabled)
        _uiState.update { it.copy(fxEnabled = enabled, eqEnabled = enabled) }
    }

    fun setEqualizerBand(band: Int, gainDb: Float) {
        audioEngine.setEqualizerBand(band, gainDb)
        val fx = audioEngine.studioFxManager
        _uiState.update {
            it.copy(
                eqBandsDb = fx.bandGains.toList(),
                currentPreset = fx.currentPreset
            )
        }
    }

    fun setSkipSilence(enabled: Boolean) {
        audioEngine.skipSilenceEnabled = enabled
    }

    fun setLiteMode(enabled: Boolean) {
        audioEngine.isLiteMode = enabled
        _uiState.update { it.copy(isLiteMode = enabled) }
    }

    fun setLyricsOffset(offsetSec: Double) {
        _uiState.update { it.copy(lyricsOffsetSec = offsetSec) }
        val currentTrackId = _uiState.value.currentTrack?.effectiveId
        if (!currentTrackId.isNullOrBlank()) {
            saveTrackLyricOffset(currentTrackId, offsetSec)
        }
    }

    fun nudgeLyricsOffset(deltaSec: Double) {
        val newOffset = if (deltaSec == 0.0) 0.0 else _uiState.value.lyricsOffsetSec + deltaSec
        _uiState.update { it.copy(lyricsOffsetSec = newOffset) }
        val currentTrackId = _uiState.value.currentTrack?.effectiveId
        if (!currentTrackId.isNullOrBlank()) {
            saveTrackLyricOffset(currentTrackId, newOffset)
        }
    }

    // =========================================================================
    // MELO ROOMS, PACE-LOCK, A-B LOOP, HAPTICS, ENERGY ARC
    // =========================================================================

    fun startRoomHosting(roomCode: String) {
        roomSyncManager.attachLiveAudioTaps(audioEngine.liveTapA, audioEngine.liveTapB)
        roomSyncManager.startHosting(roomCode) {
            RoomHostSnapshot(
                track = getCurrentTrack(),
                positionMs = audioEngine.getCurrentPositionMs(),
                isPlaying = audioEngine.isPlaying(),
                isReady = audioEngine.isActiveDeckReady()
            )
        }
        startRoomDriftLoop()
    }

    fun joinRoom(target: RoomJoinTarget) {
        roomSyncManager.join(target)
        startRoomDriftLoop()
    }

    fun leaveRoom() {
        roomSyncManager.disconnect()
        stopRoomDriftLoop()
        pendingRoomSeekMs = null
        audioEngine.setPlaybackSpeed(1f)
        setKaraokeEnabled(false, syncRoom = false)
    }

    fun addCurrentTrackToRoomQueue() {
        val track = getCurrentTrack() ?: return
        roomSyncManager.addToRoomQueue(track)
    }

    fun toggleRoomUpvote(itemId: String) = roomSyncManager.toggleUpvote(itemId)

    fun sendRoomReaction(emoji: String) = roomSyncManager.sendReaction(emoji)

    fun setRoomKaraoke(enabled: Boolean) = setKaraokeEnabled(enabled, syncRoom = true)

    fun setKaraokeEnabled(enabled: Boolean, syncRoom: Boolean = true) {
        audioEngine.setKaraokeEnabled(enabled)
        _uiState.update { it.copy(karaokeMode = enabled) }
        if (syncRoom) roomSyncManager.setKaraokeMode(enabled)
    }

    fun setPaceLockEnabled(enabled: Boolean) {
        if (enabled) {
            paceLock.start()
            _uiState.update { it.copy(paceLockEnabled = true) }
            paceLockJob?.cancel()
            paceLockJob = scope.launch(Dispatchers.Main) {
                var smoothed = 1f
                paceLock.cadenceSpm.collect { spm ->
                    _uiState.update { it.copy(cadenceSpm = spm) }
                    // Silent Disco owns the rate while a guest is locked to a room host.
                    if (!roomSyncManager.isHost && roomSyncManager.syncState.value.connected) return@collect
                    val target = PaceLockManager.speedForCadence(spm) ?: 1f
                    smoothed += (target - smoothed) * 0.35f
                    audioEngine.setPlaybackSpeed(if (kotlin.math.abs(smoothed - 1f) < 0.004f) 1f else smoothed)
                }
            }
        } else {
            paceLockJob?.cancel()
            paceLockJob = null
            paceLock.stop()
            audioEngine.setPlaybackSpeed(1f)
            _uiState.update { it.copy(paceLockEnabled = false, cadenceSpm = 0) }
        }
    }

    fun setHapticsStrength(percent: Int) {
        val value = percent.coerceIn(0, 100)
        val intensity = value / 100f
        haptics.setIntensity(intensity)
        audioEngine.setHapticsEnabled(value > 0, threshold = haptics.detectionThreshold())
        audioEngine.setHapticsKickListener(
            if (value == 0) null else { strength -> haptics.onKickDetected(strength) }
        )
        _uiState.update { it.copy(hapticsStrength = value) }
    }

    fun setLyricLoop(startMs: Long, endMs: Long) {
        if (startMs < 0L || endMs <= startMs) return
        audioEngine.setAbLoop(startMs, endMs)
        val pos = audioEngine.getCurrentPositionMs()
        if (pos < startMs || pos > endMs) audioEngine.seekTo(startMs)
        _uiState.update { it.copy(loopStartMs = startMs, loopEndMs = endMs) }
    }

    fun clearLyricLoop() {
        audioEngine.clearAbLoop()
        _uiState.update { it.copy(loopStartMs = -1L, loopEndMs = -1L) }
    }

    fun switchToTrackById(trackId: String) {
        val idx = synchronized(nativeQueue) {
            nativeQueue.indexOfFirst { it.effectiveId == trackId }
        }
        if (idx >= 0) {
            playTrackAtIndex(idx)
        }
    }

    fun applyEnergyArc(mode: EnergyArcMode) {
        scope.launch(Dispatchers.IO) {
            val snapshot = synchronized(nativeQueue) { nativeQueue.toList() }
            val start = currentIndex + 1
            if (start <= 0 || start >= snapshot.size) {
                _uiState.update { it.copy(energyArcMode = mode.name) }
                return@launch
            }
            val upcoming = snapshot.subList(start, snapshot.size)
            val ids = upcoming.map { it.effectiveId } +
                (snapshot.getOrNull(currentIndex)?.effectiveId ?: "")
            val meta = trackMetaRepository.fetch(ids)
            val seedKey = snapshot.getOrNull(currentIndex)?.let { meta[it.effectiveId]?.camelotKey }
            val ordered = EnergyArcBuilder.order(upcoming, seedKey, meta, mode)
            synchronized(nativeQueue) {
                val head = nativeQueue.take(currentIndex + 1)
                nativeQueue.clear()
                nativeQueue.addAll(head)
                nativeQueue.addAll(ordered)
            }
            _uiState.update { it.copy(queue = ArrayList(nativeQueue), energyArcMode = mode.name) }
            Log.i(TAG, "Energy-Arc ($mode) reordered ${ordered.size} upcoming tracks")
        }
    }

    @Volatile
    private var pendingRoomSeekMs: Long? = null
    @Volatile
    private var lastRoomNotifiedPlaying = false
    @Volatile
    private var lastRoomNotifiedTrackId: String? = null

    @Volatile
    private var isApplyingRemoteState: Boolean = false
    private var remoteStateGuardJob: Job? = null
    @Volatile
    private var lastAppliedStateVersion: Long = 0L

    private fun withRemoteStateGuard(block: () -> Unit) {
        isApplyingRemoteState = true
        remoteStateGuardJob?.cancel()
        try {
            block()
        } finally {
            remoteStateGuardJob = scope.launch(Dispatchers.Main) {
                delay(300L)
                isApplyingRemoteState = false
            }
        }
    }

    private fun setupRoomSync() {
        roomSyncManager.listener = object : RoomSyncManager.Listener {
            override fun onRemoteState(state: RemoteRoomState) {
                applyRemoteRoomState(state)
            }

            override fun onQueueChanged(queue: List<RoomQueueItem>) = Unit

            override fun onReaction(reaction: RoomReaction) = Unit

            override fun onKaraokeChanged(enabled: Boolean) {
                setKaraokeEnabled(enabled, syncRoom = false)
            }

            override fun onSyncBeep(delayMs: Long) {
                com.melopair.app.rooms.SyncBeepSynthesizer.scheduleBeep(scope, delayMs)
            }

            override fun onPreloadNext(track: Track) {
                scope.launch(Dispatchers.IO) {
                    val resolved = runCatching {
                        innerTube.resolveAudioStream(
                            videoId = track.effectiveId,
                            fallbackTitle = track.title,
                            fallbackArtist = track.artist
                        )
                    }.getOrNull() ?: return@launch
                    audioEngine.preloadNextTrack(track, resolved.url, resolved.userAgent)
                }
            }

            override fun onConnectionChanged(connected: Boolean) {
                if (connected) {
                    acquireRoomLocks()
                    roomSyncManager.loadLatencyNudgeForDevice(audioEngine.getCurrentOutputDeviceKey())
                    startRoomDriftLoop()
                } else {
                    // Leaving a room must not drop the locks that keep normal playback alive.
                    releaseRoomLocks()
                    stopRoomDriftLoop()
                }
            }
        }
    }

    private fun setupHaptics() {
        audioEngine.setHapticsKickListener(null)
        audioEngine.setHapticsEnabled(false)
    }

    private fun observeSoloSettings() {
        scope.launch {
            settingsRepository.settings.collect { settings ->
                setHapticsStrength(settings.hapticsStrength)
                if (audioEngine.earpieceMirrorEnabled != settings.dualOutputEnabled) {
                    audioEngine.earpieceMirrorEnabled = settings.dualOutputEnabled
                }
                if (settings.paceLockEnabled != paceLock.isRunning()) {
                    setPaceLockEnabled(settings.paceLockEnabled)
                }
                audioEngine.gaplessEnabled = settings.gaplessPlayback
                audioEngine.updatePitchLock(settings.pitchLock)
                if (!paceLock.isRunning()) {
                    audioEngine.setPlaybackSpeed(settings.playbackSpeed)
                }
                _uiState.update { it.copy(energyArcMode = settings.energyArcMode) }
            }
        }
    }

    private fun applyRemoteRoomState(state: RemoteRoomState) {
        if (state.stateVersion > 0L && state.stateVersion < lastAppliedStateVersion) {
            return
        }
        lastAppliedStateVersion = maxOf(lastAppliedStateVersion, state.stateVersion)

        if (state.explicitStopped) {
            withRemoteStateGuard {
                pendingRoomSeekMs = null
                audioEngine.setPlaybackSpeed(1f)
                audioEngine.pause()
                audioEngine.seekTo(0L)
                abandonCentralizedAudioFocus()
                _uiState.update { it.copy(isPlaying = false, currentPositionMs = 0L) }
            }
            return
        }

        val track = state.audibleTrack ?: return
        val current = getCurrentTrack()
        val expected = state.expectedPositionMs(roomSyncManager.userLatencyNudgeMs)

        if (current?.effectiveId != track.effectiveId) {
            withRemoteStateGuard {
                pendingRoomSeekMs = expected
                playTrack(track, PlayOrigin.PLAYLIST, 0f)
                scheduleTrackAnalysis(track)
                if (!state.isPlaying) pause()
            }
            return
        }

        if (!state.isPlaying && audioEngine.isPlaying()) {
            withRemoteStateGuard { pause() }
        } else if (state.isPlaying && !audioEngine.isPlaying()) {
            withRemoteStateGuard { resume() }
        }
    }

    private fun acquireRoomLocks() {
        runCatching {
            if (roomWakeLock == null) {
                val pm = getSystemService(Context.POWER_SERVICE) as? android.os.PowerManager
                roomWakeLock = pm?.newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "MeloPair:MeloRoomSync")?.apply {
                    setReferenceCounted(false)
                }
            }
            if (roomWakeLock?.isHeld == false) roomWakeLock?.acquire(4 * 60 * 60 * 1000L)
        }
        runCatching {
            if (roomWifiLock == null) {
                val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as? android.net.wifi.WifiManager
                @Suppress("DEPRECATION")
                roomWifiLock = wm?.createWifiLock(android.net.wifi.WifiManager.WIFI_MODE_FULL_HIGH_PERF, "MeloPair:MeloRoomWifi")?.apply {
                    setReferenceCounted(false)
                }
            }
            if (roomWifiLock?.isHeld == false) roomWifiLock?.acquire()
        }
    }

    private fun releaseRoomLocks() {
        runCatching { if (roomWakeLock?.isHeld == true) roomWakeLock?.release() }
        runCatching { if (roomWifiLock?.isHeld == true) roomWifiLock?.release() }
    }

    private fun acquirePlaybackLocks() {
        runCatching {
            if (playbackWakeLock == null) {
                val pm = getSystemService(Context.POWER_SERVICE) as? android.os.PowerManager
                playbackWakeLock = pm?.newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "MeloPair:PlaybackCpu")?.apply {
                    setReferenceCounted(false)
                }
            }
            if (playbackWakeLock?.isHeld == false) playbackWakeLock?.acquire(4 * 60 * 60 * 1000L)
        }
        runCatching {
            if (playbackWifiLock == null) {
                val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as? android.net.wifi.WifiManager
                @Suppress("DEPRECATION")
                playbackWifiLock = wm?.createWifiLock(android.net.wifi.WifiManager.WIFI_MODE_FULL_HIGH_PERF, "MeloPair:PlaybackWifi")?.apply {
                    setReferenceCounted(false)
                }
            }
            if (playbackWifiLock?.isHeld == false) playbackWifiLock?.acquire()
        }
    }

    private fun releasePlaybackLocks() {
        runCatching { if (playbackWakeLock?.isHeld == true) playbackWakeLock?.release() }
        runCatching { if (playbackWifiLock?.isHeld == true) playbackWifiLock?.release() }
    }

    private fun startRoomDriftLoop() {
        if (roomDriftJob?.isActive == true) return
        roomDriftJob = scope.launch(Dispatchers.Main) {
            while (isActive) {
                delay(300L)
                if (roomSyncManager.isHost) {
                    val dur = audioEngine.getDurationMs()
                    val pos = audioEngine.getCurrentPositionMs()
                    if (dur > 20_000L && dur - pos in 1L..10_000L) {
                        val topQueued = roomSyncManager.syncState.value.queue
                            .sortedByDescending { it.upvotes }
                            .firstOrNull()
                        if (topQueued != null) {
                            roomSyncManager.emitPreloadNext(RoomProtocol.queueItemToTrack(topQueued))
                        }
                    }
                    continue
                }
                if (paceLock.isRunning()) continue
                val outputLatency = audioEngine.getOutputPipelineLatencyMs()
                val expected = roomSyncManager.expectedRemotePositionMs(outputLatency) ?: continue
                if (!audioEngine.isPlaying()) continue
                val actual = audioEngine.getCurrentPositionMs()
                val drift = (expected - actual).toDouble()
                roomSyncManager.reportDrift(drift)
                when (val action = roomSyncManager.pllController.evaluate(
                    drift,
                    roomSyncManager.syncState.value.autoSyncEnabled
                )) {
                    is com.melopair.app.rooms.PllAction.Seek -> {
                        val seekStart = android.os.SystemClock.elapsedRealtimeNanos() / 1_000_000.0
                        audioEngine.setPlaybackSpeed(1f)
                        audioEngine.seekTo(expected + action.targetLeadMs.toLong())
                        roomSyncManager.pllController.recordSeekCompleted(
                            (android.os.SystemClock.elapsedRealtimeNanos() / 1_000_000.0) - seekStart
                        )
                        Log.i(TAG, "PLL hard-sync seek (drift=${"%.1f".format(drift)}ms, lead=${"%.1f".format(action.targetLeadMs)}ms)")
                    }
                    is com.melopair.app.rooms.PllAction.Nudge -> {
                        audioEngine.setPlaybackSpeed(action.speed)
                    }
                    is com.melopair.app.rooms.PllAction.Lock -> {
                        audioEngine.setPlaybackSpeed(action.speed)
                    }
                }
            }
        }
    }

    private fun stopRoomDriftLoop() {
        roomDriftJob?.cancel()
        roomDriftJob = null
        roomNudgeJob?.cancel()
        roomNudgeJob = null
    }

    /**
     * Analyses the first ~20s of decoded PCM for tempo + energy and records it in D1 so
     * the harmonic Energy-Arc queue has real data. Runs off the main thread and never
     * blocks playback.
     */
    private fun scheduleTrackAnalysis(track: Track) {
        if (track.effectiveId.isBlank()) return
        analysisJob?.cancel()
        audioEngine.setAnalysisCaptureEnabled(true)
        analysisJob = scope.launch(Dispatchers.IO) {
            delay(20_000L)
            val ring = audioEngine.analysisRing(audioEngine.activeDeckIdString)
            if (ring.availableFrames() < ring.sampleRate * 8) {
                audioEngine.setAnalysisCaptureEnabled(false)
                return@launch
            }
            val result = runCatching { BpmAnalyzer.analyze(ring, maxSeconds = 20) }.getOrNull()
            val energy = measureEnergy(ring)
            audioEngine.setAnalysisCaptureEnabled(false)
            if (result == null || result.bpm !in 50f..200f || result.confidence < 0.12f) return@launch
            trackMetaRepository.post(
                listOf(TrackAudioMeta(track.effectiveId, result.bpm, null, energy))
            )
            Log.d(TAG, "Analysed ${track.title}: ${result.bpm} BPM, energy ${energy}")
        }
    }

    private fun measureEnergy(ring: com.melopair.app.engine.PcmRingBuffer): Float {
        val frames = minOf(ring.availableFrames(), ring.sampleRate * 5)
        if (frames < ring.sampleRate) return 0.5f
        val samples = FloatArray(frames * ring.channels)
        val read = ring.readLookback(samples, samples.size, samples.size)
        if (read <= 0) return 0.5f
        var sum = 0.0
        for (value in samples) sum += value * value
        val rms = kotlin.math.sqrt(sum / samples.size).coerceAtLeast(1e-6)
        val db = (20.0 * kotlin.math.log10(rms)).toFloat()
        return ((db + 40f) / 40f).coerceIn(0f, 1f)
    }

    // =========================================================================
    // NOTIFICATION & FOREGROUND SERVICE LIFECYCLE
    // =========================================================================

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "MeloPair Playback Service",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "MeloPair Background Music Playback and Lockscreen Controls"
                setShowBadge(false)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            }
            val manager = getSystemService(NotificationManager::class.java)
            manager?.createNotificationChannel(channel)
        }
    }

    fun toggleQueueShuffle(): Boolean {
        val next = !_queueShuffleEnabled.value
        setQueueShuffleEnabled(next)
        return next
    }

    fun setQueueShuffleEnabled(enabled: Boolean) {
        synchronized(nativeQueue) {
            playedShuffleIndices.clear()
            if (enabled && currentIndex in nativeQueue.indices) {
                playedShuffleIndices.add(currentIndex)
            }
        }
        _queueShuffleEnabled.value = enabled
        _uiState.update { it.copy(isShuffleEnabled = enabled) }
        updateSessionCustomLayout()
    }

    private fun toggleShuffleOrRepeatMode() {
        val currentRepeat = _uiState.value.repeatMode
        val nextRepeat = when (currentRepeat) {
            Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
            Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
            else -> Player.REPEAT_MODE_OFF
        }
        _uiState.update { it.copy(repeatMode = nextRepeat) }
        updateSessionCustomLayout()
    }

    private fun updateSessionCustomLayout() {
        val session = mediaSession ?: return
        val isLiked = _uiState.value.isCurrentLiked
        val repeatMode = _uiState.value.repeatMode

        val favBtn = CommandButton.Builder()
            .setDisplayName(if (isLiked) "Unlike" else "Like")
            .setIconResId(if (isLiked) android.R.drawable.btn_star_big_on else android.R.drawable.btn_star_big_off)
            .setSessionCommand(SessionCommand(CUSTOM_CMD_TOGGLE_FAVORITE, Bundle.EMPTY))
            .build()

        val repeatLabel = when (repeatMode) {
            Player.REPEAT_MODE_ONE -> "Repeat One"
            Player.REPEAT_MODE_ALL -> "Repeat All"
            else -> "Repeat Off"
        }
        val repeatBtn = CommandButton.Builder()
            .setDisplayName(repeatLabel)
            .setIconResId(android.R.drawable.ic_menu_rotate)
            .setSessionCommand(SessionCommand(CUSTOM_CMD_CYCLE_REPEAT_SHUFFLE, Bundle.EMPTY))
            .build()

        session.setCustomLayout(ImmutableList.of(favBtn, repeatBtn))
    }

    private fun fetchAndPublishArtwork(track: Track, baseMetadata: MediaMetadata) {
        artworkFetchJob?.cancel()
        val artUrl = track.effectiveArtwork
        if (artUrl.isBlank()) return

        artworkFetchJob = scope.launch(Dispatchers.IO) {
            try {
                val req = Request.Builder().url(artUrl).build()
                val res = okHttpClient.newCall(req).execute()
                if (res.isSuccessful) {
                    val bytes = res.body?.bytes()
                    if (bytes != null && bytes.isNotEmpty()) {
                        val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                        if (decoded != null) {
                            val maxDim = 512
                            val scaled = if (decoded.width > maxDim || decoded.height > maxDim) {
                                val ratio = minOf(maxDim.toFloat() / decoded.width, maxDim.toFloat() / decoded.height)
                                Bitmap.createScaledBitmap(
                                    decoded,
                                    (decoded.width * ratio).toInt().coerceAtLeast(1),
                                    (decoded.height * ratio).toInt().coerceAtLeast(1),
                                    true
                                )
                            } else {
                                decoded
                            }
                            val baos = ByteArrayOutputStream()
                            scaled.compress(Bitmap.CompressFormat.JPEG, 88, baos)
                            val jpegBytes = baos.toByteArray()
                            currentArtwork = scaled

                            withContext(Dispatchers.Main) {
                                if (getCurrentTrack()?.effectiveId == track.effectiveId) {
                                    currentMediaMetadata = baseMetadata.buildUpon()
                                        .setArtworkData(jpegBytes, MediaMetadata.PICTURE_TYPE_FRONT_COVER)
                                        .build()
                                    forwardingPlayer?.notifyDeckOrMetadataChanged()
                                }
                            }
                        }
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "Artwork fetch failed for ${track.title}: ${e.message}")
            }
        }
    }

    /**
     * Stable ForwardingPlayer that dynamically delegates to audioEngine.activeDeck
     * so MediaSession & Lock Screen never lose connection when deckA <-> deckB swaps.
     */
    private inner class DualDeckForwardingPlayer(basePlayer: Player) : ForwardingPlayer(basePlayer) {
        private val listeners = CopyOnWriteArraySet<Player.Listener>()

        init {
            val forwarder = { deck: Player ->
                object : Player.Listener {
                    private fun emitEvents(vararg events: Int) {
                        val flagSet = FlagSet.Builder().addAll(*events).build()
                        val playerEvents = Player.Events(flagSet)
                        listeners.forEach { it.onEvents(this@DualDeckForwardingPlayer, playerEvents) }
                    }

                    override fun onIsPlayingChanged(isPlaying: Boolean) {
                        if (deck !== audioEngine.activeDeck && !audioEngine.isCrossfading) return
                        val enginePlaying = audioEngine.isPlaying()
                        if (enginePlaying) {
                            Log.d(
                                NOTIF_TAG,
                                "ForwardingPlayer emit isPlaying=true (state=${audioEngine.activeDeck.playbackState}, title=${currentMediaMetadata.title})"
                            )
                        }
                        listeners.forEach { it.onIsPlayingChanged(enginePlaying) }
                        emitEvents(Player.EVENT_IS_PLAYING_CHANGED)
                    }

                    override fun onPlaybackStateChanged(playbackState: Int) {
                        if (deck !== audioEngine.activeDeck) return
                        listeners.forEach { it.onPlaybackStateChanged(playbackState) }
                        emitEvents(Player.EVENT_PLAYBACK_STATE_CHANGED)
                    }

                    override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                        if (deck !== audioEngine.activeDeck) return
                        listeners.forEach { it.onPlayWhenReadyChanged(playWhenReady, reason) }
                        emitEvents(Player.EVENT_PLAY_WHEN_READY_CHANGED)
                    }

                    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                        if (deck !== audioEngine.activeDeck) return
                        listeners.forEach { it.onMediaItemTransition(mediaItem, reason) }
                        emitEvents(Player.EVENT_MEDIA_ITEM_TRANSITION)
                    }

                    override fun onTimelineChanged(timeline: androidx.media3.common.Timeline, reason: Int) {
                        if (deck !== audioEngine.activeDeck) return
                        listeners.forEach { it.onTimelineChanged(timeline, reason) }
                        emitEvents(Player.EVENT_TIMELINE_CHANGED)
                    }

                    override fun onPositionDiscontinuity(
                        oldPosition: Player.PositionInfo,
                        newPosition: Player.PositionInfo,
                        reason: Int
                    ) {
                        if (deck !== audioEngine.activeDeck) return
                        listeners.forEach { it.onPositionDiscontinuity(oldPosition, newPosition, reason) }
                        emitEvents(Player.EVENT_POSITION_DISCONTINUITY)
                    }
                }
            }
            audioEngine.deckA.addListener(forwarder(audioEngine.deckA))
            audioEngine.deckB.addListener(forwarder(audioEngine.deckB))
        }

        fun notifyDeckOrMetadataChanged() {
            val active = audioEngine.activeDeck
            val enginePlaying = audioEngine.isPlaying()
            if (enginePlaying) {
                Log.d(
                    NOTIF_TAG,
                    "ForwardingPlayer notifyDeckOrMetadataChanged isPlaying=true (state=${active.playbackState}, title=${currentMediaMetadata.title})"
                )
            }
            val playerEvents = Player.Events(
                FlagSet.Builder().addAll(
                    Player.EVENT_MEDIA_ITEM_TRANSITION,
                    Player.EVENT_MEDIA_METADATA_CHANGED,
                    Player.EVENT_PLAYBACK_STATE_CHANGED,
                    Player.EVENT_PLAY_WHEN_READY_CHANGED,
                    Player.EVENT_IS_PLAYING_CHANGED,
                    Player.EVENT_TIMELINE_CHANGED
                ).build()
            )
            listeners.forEach { l ->
                l.onMediaItemTransition(active.currentMediaItem, Player.MEDIA_ITEM_TRANSITION_REASON_AUTO)
                l.onMediaMetadataChanged(currentMediaMetadata)
                l.onPlaybackStateChanged(active.playbackState)
                l.onPlayWhenReadyChanged(active.playWhenReady, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
                l.onIsPlayingChanged(enginePlaying)
                l.onTimelineChanged(active.currentTimeline, Player.TIMELINE_CHANGE_REASON_SOURCE_UPDATE)
                l.onEvents(this@DualDeckForwardingPlayer, playerEvents)
            }
        }

        override fun addListener(listener: Player.Listener) {
            listeners.add(listener)
        }

        override fun removeListener(listener: Player.Listener) {
            listeners.remove(listener)
        }

        override fun isPlaying(): Boolean = audioEngine.isPlaying()
        override fun getPlaybackState(): Int = audioEngine.activeDeck.playbackState
        override fun getPlayWhenReady(): Boolean = audioEngine.activeDeck.playWhenReady
        override fun getCurrentPosition(): Long = audioEngine.getCurrentPositionMs().coerceAtLeast(0L)
        override fun getContentPosition(): Long = audioEngine.getCurrentPositionMs().coerceAtLeast(0L)
        override fun getDuration(): Long {
            val d = audioEngine.getDurationMs()
            return if (d > 0L) d else C.TIME_UNSET
        }

        override fun getMediaMetadata(): MediaMetadata = currentMediaMetadata
        override fun getPlaylistMetadata(): MediaMetadata = currentMediaMetadata
        override fun getCurrentMediaItem(): MediaItem? = audioEngine.activeDeck.currentMediaItem
        override fun getCurrentTimeline(): androidx.media3.common.Timeline = audioEngine.activeDeck.currentTimeline
        override fun getCurrentMediaItemIndex(): Int = audioEngine.activeDeck.currentMediaItemIndex
        override fun getBufferedPosition(): Long = audioEngine.activeDeck.bufferedPosition
        override fun getTotalBufferedDuration(): Long = audioEngine.activeDeck.totalBufferedDuration
        override fun getPlaybackParameters(): androidx.media3.common.PlaybackParameters = audioEngine.activeDeck.playbackParameters
        override fun getRepeatMode(): Int = _uiState.value.repeatMode
        override fun getShuffleModeEnabled(): Boolean = _uiState.value.isShuffleEnabled
        override fun getAudioAttributes(): androidx.media3.common.AudioAttributes = audioEngine.activeDeck.audioAttributes
        override fun getVolume(): Float = audioEngine.activeDeck.volume

        override fun getAvailableCommands(): Player.Commands {
            return Player.Commands.Builder()
                .addAll(
                    Player.COMMAND_PLAY_PAUSE,
                    Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM,
                    Player.COMMAND_SEEK_TO_NEXT,
                    Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
                    Player.COMMAND_SEEK_TO_PREVIOUS,
                    Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM,
                    Player.COMMAND_GET_CURRENT_MEDIA_ITEM,
                    Player.COMMAND_GET_METADATA,
                    Player.COMMAND_GET_TIMELINE
                )
                .build()
        }

        override fun isCommandAvailable(command: Int): Boolean = availableCommands.contains(command)

        override fun play() = resume()
        override fun pause() = this@MeloPairPlaybackService.pause()
        override fun setPlayWhenReady(playWhenReady: Boolean) {
            if (playWhenReady) resume() else this@MeloPairPlaybackService.pause()
        }

        override fun seekTo(positionMs: Long) = this@MeloPairPlaybackService.seekTo(positionMs)
        override fun seekToNext() {
            scope.launch(Dispatchers.Main) { advanceNextTrack(isManual = true) }
        }
        override fun seekToNextMediaItem() = seekToNext()
        override fun seekToPrevious() {
            scope.launch(Dispatchers.Main) { playPreviousTrack() }
        }
        override fun seekToPreviousMediaItem() = seekToPrevious()
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
        runCatching { tasteScoringEngine.flushNow() }
        runCatching { recentPlayHistoryStore.flushNow() }
    }

    override fun onDestroy() {
        super.onDestroy()
        instance = null
        runCatching { tasteScoringEngine.flushNow() }
        runCatching { recentPlayHistoryStore.flushNow() }
        abandonCentralizedAudioFocus()
        runCatching { audioManager.unregisterAudioDeviceCallback(roomAudioDeviceCallback) }
        releaseRoomLocks()
        releasePlaybackLocks()
        activePlaybackJob?.cancel()
        preloadJob?.cancel()
        artworkFetchJob?.cancel()
        lyricsJob?.cancel()
        roomDriftJob?.cancel()
        roomNudgeJob?.cancel()
        paceLockJob?.cancel()
        analysisJob?.cancel()
        recoveryJob?.cancel()
        radioRetryJob?.cancel()
        runCatching { paceLock.stop() }
        runCatching { haptics.cancel() }
        runCatching { roomSyncManager.disconnect() }
        serviceJob.cancel()
        audioEngine.release()
        mediaSession?.run {
            release()
            mediaSession = null
        }
    }
}
