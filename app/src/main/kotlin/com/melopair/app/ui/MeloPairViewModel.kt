package com.melopair.app.ui

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.util.Log
import android.widget.Toast
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.melopair.app.auth.AuthRepository
import com.melopair.app.cache.MeloPairAudioCache
import com.melopair.app.cache.RecentPlayHistoryStore
import com.melopair.app.cache.RecentSearchEntity
import com.melopair.app.cache.SearchHistoryStore
import com.melopair.app.recommendation.SearchRanker
import com.melopair.app.recommendation.TasteScoringEngine
import com.melopair.app.settings.MeloPairSettings
import com.melopair.app.settings.SettingsRepository
import com.melopair.app.settings.SleepTimerOption
import com.melopair.app.taste.DatabaseTasteStore
import com.melopair.app.taste.TakeoutTasteSource
import com.melopair.app.taste.TasteImportRequest
import com.melopair.app.taste.TasteImportRunner
import com.melopair.app.taste.TasteImportStatus
import com.melopair.app.taste.TasteProfileStore
import com.melopair.app.taste.TasteSourceId
import com.melopair.app.sync.CloudSyncRepository
import com.melopair.app.sync.SyncStatus
import com.melopair.app.auth.AuthState
import com.melopair.app.auth.AuthUser
import com.melopair.app.db.MeloPairDatabase
import com.melopair.app.db.PlaylistEntity
import com.melopair.app.handoff.HandoffDevice
import com.melopair.app.handoff.HandoffManager
import com.melopair.app.innertube.InnerTubeAudioPlugin
import com.melopair.app.model.PlayOrigin
import com.melopair.app.model.PlayerUiState
import com.melopair.app.model.Track
import com.melopair.app.network.MeloPairNetwork
import com.melopair.app.offline.OfflineDownloadManager
import com.melopair.app.recommendation.EnergyArcMode
import com.melopair.app.recommendation.HomeFeedEngine
import com.melopair.app.recommendation.HomeFeedState
import com.melopair.app.rooms.RoomProtocol
import com.melopair.app.rooms.RoomSyncState
import com.melopair.app.rooms.RoomTransport
import com.melopair.app.service.MeloPairPlaybackService
import com.melopair.app.update.GitHubUpdateManager
import com.melopair.app.update.UpdateState
import com.melopair.app.ui.theme.MeloThemePreferences
import com.google.gson.JsonParser
import com.google.gson.JsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class DiscoveredLanRoom(
    val serviceName: String,
    val roomCode: String,
    val host: String,
    val port: Int
)

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class MeloPairViewModel(application: Application) : AndroidViewModel(application) {

    private val context = application.applicationContext
    private val database = MeloPairDatabase.getInstance(context)
    private val innerTube = InnerTubeAudioPlugin(context)
    val downloadManager = OfflineDownloadManager(context)
    val authRepository = AuthRepository(context, viewModelScope)
    val settingsRepository = SettingsRepository(context, viewModelScope)
    val settings: StateFlow<MeloPairSettings> = settingsRepository.settings
    val cloudSyncRepository = CloudSyncRepository(context, viewModelScope, authRepository, database)
    val zeroLoginProfileManager = com.melopair.app.sync.ZeroLoginProfileManager(context, database)
    val syncStatus: StateFlow<SyncStatus> = cloudSyncRepository.syncStatus
    val handoffManager = HandoffManager(context, viewModelScope, authRepository)

    val availableHandoffDevices: StateFlow<List<HandoffDevice>> = handoffManager.availableDevices
    val handoffNotice: StateFlow<String?> = handoffManager.handoffNotice

    // In-App GitHub Releases Updater
    val updateManager = GitHubUpdateManager(context, viewModelScope)
    val updateState: StateFlow<UpdateState> = updateManager.updateState
    val isForceUpdate: StateFlow<Boolean> = updateManager.isForceUpdate
    val downloadSizeText: StateFlow<String> = updateManager.downloadSizeText
    val upToDateNotice: StateFlow<String?> = updateManager.upToDateNotice

    fun checkForUpdates(forceManual: Boolean = true) {
        updateManager.checkForUpdate(force = forceManual)
    }

    fun downloadAndInstallUpdate(activity: Activity? = null) {
        updateManager.downloadAndInstall(activity = activity)
    }

    fun openUpdateUrl() {
        updateManager.openReleasePage()
    }

    fun dismissUpdateBanner() {
        updateManager.dismissUpdate()
    }

    fun clearUpToDateNotice() {
        updateManager.clearUpToDateNotice()
    }

    fun showUpdateSheetFromNotification() {
        updateManager.showSheetFromNotification()
    }

    val currentUser: StateFlow<AuthUser?> = authRepository.currentUser
    val authState: StateFlow<AuthState> = authRepository.authState
    val isSettingsSheetVisible = MutableStateFlow(false)

    fun syncNow() {
        viewModelScope.launch {
            cloudSyncRepository.syncAll(
                mergeLocalGuestData = true,
                syncOverMobileData = settings.value.syncOverMobileData
            )
        }
    }

    private val _sleepTimerOption = MutableStateFlow(SleepTimerOption.OFF)
    val sleepTimerOption: StateFlow<SleepTimerOption> = _sleepTimerOption.asStateFlow()

    private val _sleepTimerRemainingSec = MutableStateFlow<Int?>(null)
    val sleepTimerRemainingSec: StateFlow<Int?> = _sleepTimerRemainingSec.asStateFlow()

    private var sleepTimerJob: kotlinx.coroutines.Job? = null

    fun startSleepTimer(option: SleepTimerOption) {
        sleepTimerJob?.cancel()
        _sleepTimerOption.value = option
        if (option == SleepTimerOption.OFF) {
            _sleepTimerRemainingSec.value = null
            return
        }
        if (option == SleepTimerOption.END_OF_TRACK) {
            _sleepTimerRemainingSec.value = -1
            return
        }
        val totalSeconds = option.minutes * 60
        _sleepTimerRemainingSec.value = totalSeconds
        sleepTimerJob = viewModelScope.launch {
            var remaining = totalSeconds
            while (remaining > 0) {
                kotlinx.coroutines.delay(1000L)
                remaining--
                _sleepTimerRemainingSec.value = remaining
            }
            MeloPairPlaybackService.instance?.pause()
            _sleepTimerOption.value = SleepTimerOption.OFF
            _sleepTimerRemainingSec.value = null
        }
    }

    fun cancelSleepTimer() = startSleepTimer(SleepTimerOption.OFF)

    private val _audioCacheSizeMb = MutableStateFlow(0f)
    val audioCacheSizeMb: StateFlow<Float> = _audioCacheSizeMb.asStateFlow()

    private val _imageCacheSizeMb = MutableStateFlow(0f)
    val imageCacheSizeMb: StateFlow<Float> = _imageCacheSizeMb.asStateFlow()

    fun refreshCacheStats() {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val audioDir = java.io.File(getApplication<android.app.Application>().cacheDir, "melopair_audio_cache")
            val imageDir = java.io.File(getApplication<android.app.Application>().cacheDir, "image_cache")
            _audioCacheSizeMb.value = dirSizeMb(audioDir)
            _imageCacheSizeMb.value = dirSizeMb(imageDir)
        }
    }

    fun clearAudioCache() {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            MeloPairAudioCache.clearCache(getApplication())
            refreshCacheStats()
        }
    }

    fun clearImageCache() {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            java.io.File(getApplication<android.app.Application>().cacheDir, "image_cache").deleteRecursively()
            refreshCacheStats()
        }
    }

    private fun dirSizeMb(dir: java.io.File): Float {
        if (!dir.exists()) return 0f
        var bytes = 0L
        dir.walkTopDown().forEach { if (it.isFile) bytes += it.length() }
        return bytes / (1024f * 1024f)
    }

    // Player UI State observed directly from Foreground Playback Service
    private val defaultPlayerState = MutableStateFlow(PlayerUiState())
    val playerUiState: StateFlow<PlayerUiState>
        get() = MeloPairPlaybackService.instance?.uiState ?: defaultPlayerState

    val isNowPlayingExpanded = MutableStateFlow(false)
    val isBoom3dSheetVisible = MutableStateFlow(false)
    val currentTab = MutableStateFlow(0) // 0: Home, 1: Search, 2: Library, 3: Rooms
    val isBottomDockCollapsed = MutableStateFlow(false)

    // Library Data
    private val _likedTracks = MutableStateFlow<List<Track>>(emptyList())
    val likedTracks: StateFlow<List<Track>> = _likedTracks.asStateFlow()

    private val _historyTracks = MutableStateFlow<List<Track>>(emptyList())
    val historyTracks: StateFlow<List<Track>> = _historyTracks.asStateFlow()

    private val _downloadedTracks = MutableStateFlow<List<Track>>(emptyList())
    val downloadedTracks: StateFlow<List<Track>> = _downloadedTracks.asStateFlow()

    /** Downloads with file size / date, for the Offline management tab. */
    private val _downloadedItems = MutableStateFlow<List<com.melopair.app.offline.DownloadedTrackItem>>(emptyList())
    val downloadedItems: StateFlow<List<com.melopair.app.offline.DownloadedTrackItem>> = _downloadedItems.asStateFlow()

    /** Total bytes used by offline downloads on this device. */
    val downloadStorageBytes = MutableStateFlow(0L)

    /** True while local audio files picked from storage are being imported. */
    val isImportingLocal = MutableStateFlow(false)

    private val _playlists = MutableStateFlow<List<PlaylistEntity>>(emptyList())
    val playlists: StateFlow<List<PlaylistEntity>> = _playlists.asStateFlow()

    // Search Data
    val searchHistoryStore = SearchHistoryStore(context)
    val searchHistoryItems: StateFlow<List<RecentSearchEntity>> = searchHistoryStore.historyItems
    private val fallbackPlayHistoryStore by lazy { RecentPlayHistoryStore(context) }
    private val fallbackTasteScoringEngine by lazy { TasteScoringEngine(context) }

    private val activePlayHistoryStore: RecentPlayHistoryStore
        get() = MeloPairPlaybackService.instance?.recentPlayHistoryStore ?: fallbackPlayHistoryStore

    private val activeTasteScoringEngine: TasteScoringEngine
        get() = MeloPairPlaybackService.instance?.tasteScoringEngine ?: fallbackTasteScoringEngine

    val searchQuery = MutableStateFlow("")
    private val searchSuggestionInput = MutableStateFlow("")
    private val _searchResults = MutableStateFlow<List<Track>>(emptyList())
    val searchResults: StateFlow<List<Track>> = _searchResults.asStateFlow()

    private val _localHistoryMatches = MutableStateFlow<List<RecentSearchEntity>>(emptyList())
    val localHistoryMatches: StateFlow<List<RecentSearchEntity>> = _localHistoryMatches.asStateFlow()

    private val _artistRefinementChips = MutableStateFlow<List<String>>(emptyList())
    val artistRefinementChips: StateFlow<List<String>> = _artistRefinementChips.asStateFlow()

    private val _searchSuggestions = MutableStateFlow<List<InnerTubeAudioPlugin.SearchSuggestion>>(emptyList())
    val searchSuggestions: StateFlow<List<InnerTubeAudioPlugin.SearchSuggestion>> = _searchSuggestions.asStateFlow()

    val isSearching = MutableStateFlow(false)

    // Home Discovery Data
    private val _homeFeedState = MutableStateFlow(HomeFeedState())
    val homeFeedState: StateFlow<HomeFeedState> = _homeFeedState.asStateFlow()

    private var homeLoadJob: Job? = null

    private val _homeTrending = MutableStateFlow<List<Track>>(emptyList())
    val homeTrending: StateFlow<List<Track>> = _homeTrending.asStateFlow()

    private val _homePicked = MutableStateFlow<List<Track>>(emptyList())
    val homePicked: StateFlow<List<Track>> = _homePicked.asStateFlow()

    private val _homeNewReleases = MutableStateFlow<List<Track>>(emptyList())
    val homeNewReleases: StateFlow<List<Track>> = _homeNewReleases.asStateFlow()

    private val _homeCharts = MutableStateFlow<List<Track>>(emptyList())
    val homeCharts: StateFlow<List<Track>> = _homeCharts.asStateFlow()

    val isHomeRefreshing = MutableStateFlow(false)

    /** True while any offline download is running, so the UI can show progress. */
    val downloadingIds = MutableStateFlow<Set<String>>(emptySet())

    /** One-shot message surfaced as a toast (download started/finished/failed). */
    val downloadMessage = MutableStateFlow<String?>(null)

    fun clearDownloadMessage() {
        downloadMessage.value = null
    }

    /** Pull-to-refresh entry point for Home: reloads discovery feed and library rows. */
    fun refreshHome() {
        loadLibraryData()
        loadHomeData(selectedMoodChip.value)
    }

    private val homeMorePage = java.util.concurrent.atomic.AtomicInteger(0)
    private var homeMoreJob: Job? = null
    companion object {
        private const val MAX_HOME_MORE_PAGES = 30
        private const val MAX_HOME_FEED_SIZE = 400
    }

    private val homeMoreQueries = listOf(
        "Trending songs this week",
        "Punjabi hits 2026",
        "Hindi romantic hits",
        "Lo-fi chill beats",
        "International top 50",
        "Party anthems",
        "90s Bollywood classics",
        "Indie India new",
        "Workout energy songs",
        "Late night drive playlist"
    )

    /**
     * Appends another page of discoveries to the Home feed so the list keeps growing
     * instead of ending after a couple of screens.
     */
    fun loadMoreHome() {
        if (homeMoreJob?.isActive == true) return
        if (homeMorePage.get() >= MAX_HOME_MORE_PAGES) return
        homeMoreJob = viewModelScope.launch(Dispatchers.IO) {
            val page = homeMorePage.getAndIncrement()
            val query = homeMoreQueries[page % homeMoreQueries.size]
            val more = runCatching { innerTube.searchMusic(query) }.getOrDefault(emptyList())
            if (more.isEmpty()) return@launch
            withContext(Dispatchers.Main) {
                val known = (_homeTrending.value + _homePicked.value + _homeNewReleases.value)
                    .map { it.effectiveId }
                    .toSet()
                val fresh = more.filter { it.effectiveId.isNotBlank() && it.effectiveId !in known }
                if (fresh.isNotEmpty()) {
                    _homeTrending.value = (_homeTrending.value + fresh)
                        .distinctBy { it.effectiveId }
                        .take(MAX_HOME_FEED_SIZE)
                }
            }
        }
    }

    // Room Sync State
    val roomCodeInput = MutableStateFlow("")
    val activeRoomCode = MutableStateFlow<String?>(null)
    val isHostingRoom = MutableStateFlow(false)

    private val _discoveredLanRooms = MutableStateFlow<List<DiscoveredLanRoom>>(emptyList())
    val discoveredLanRooms: StateFlow<List<DiscoveredLanRoom>> = _discoveredLanRooms.asStateFlow()
    private var nsdManager: NsdManager? = null
    private var nsdDiscoveryListener: NsdManager.DiscoveryListener? = null

    private var searchJob: Job? = null
    private var suggestionsJob: Job? = null

    init {
        loadLibraryData()
        loadHomeData()
        setupHandoff()
        viewModelScope.launch {
            settingsRepository.settings
                .map { it.crossfadeSeconds }
                .distinctUntilChanged()
                .collect { sec ->
                    defaultPlayerState.update { it.copy(crossfadeSeconds = sec) }
                    MeloPairPlaybackService.instance?.setCrossfadeSeconds(sec)
                }
        }
        @OptIn(FlowPreview::class)
        viewModelScope.launch {
            searchSuggestionInput
                .map { it.trim() }
                .debounce(200L)
                .distinctUntilChanged()
                .collectLatest { q ->
                    if (q.isEmpty()) {
                        _searchSuggestions.value = emptyList()
                    } else {
                        val suggestions = withContext(Dispatchers.IO) {
                            innerTube.getSearchSuggestions(q)
                        }
                        if (searchQuery.value.trim() == q) {
                            _searchSuggestions.value = suggestions
                        }
                    }
                }
        }
        @OptIn(FlowPreview::class)
        viewModelScope.launch {
            combine(
                activePlayHistoryStore.historyVersion,
                activeTasteScoringEngine.signalsVersion
            ) { h, s -> h to s }
                .drop(1)
                .debounce(1200L)
                .collectLatest {
                    // Only refresh library/history lists on play signal changes;
                    // do not silently rebuild the Home feed while the user is browsing it.
                    loadLibraryData()
                }
        }
    }

    private fun setupHandoff() {
        handoffManager.startListening { payload ->
            val service = MeloPairPlaybackService.instance ?: return@startListening
            val targetTrack = payload.track ?: return@startListening
            if (payload.queue.isNotEmpty()) {
                service.setNativeQueue(payload.queue, 0)
            } else {
                service.playTrack(targetTrack, 0f)
            }
            if (payload.positionMs > 0) {
                service.seekTo(payload.positionMs)
            }
        }
    }

    fun handoffPlaybackTo(targetDeviceId: String) {
        val service = MeloPairPlaybackService.instance ?: return
        val currentTrack = service.getCurrentTrack() ?: return
        val queue = service.nativeQueue.toList()
        val pos = service.audioEngine.getCurrentPositionMs()
        service.pause()
        handoffManager.initiateHandoff(targetDeviceId, currentTrack, queue, pos)
    }

    fun dismissHandoffNotice() {
        handoffManager.clearNotice()
    }

    fun loadLibraryData() {
        viewModelScope.launch(Dispatchers.IO) {
            val likes = database.getLikedTracks().map { it.toTrack() }
            val hist = database.getHistory().map { it.toTrack() }
            val dlItems = downloadManager.getDownloadedItems()
            val pls = database.getPlaylists()

            withContext(Dispatchers.Main) {
                _likedTracks.value = likes
                _historyTracks.value = hist
                _downloadedItems.value = dlItems
                _downloadedTracks.value = dlItems.map { it.toTrack() }
                downloadStorageBytes.value = dlItems.sumOf { it.fileSize }
                _playlists.value = pls
                MeloPairPlaybackService.instance?.setCrossfadeSeconds(settingsRepository.settings.value.crossfadeSeconds)
            }
        }
    }

    fun loadHomeData(moodFilter: String? = null, silent: Boolean = false) {
        val initialPicked = listOf(
            Track(
                id = "k_16_mH2eX8",
                videoId = "k_16_mH2eX8",
                title = "Hoor",
                artist = "Atif Aslam • Sachin-Jigar",
                durationSec = 236,
                durationString = "3:56",
                thumbnail = "https://i.ytimg.com/vi/k_16_mH2eX8/hqdefault.jpg"
            ),
            Track(
                id = "34Na4j8AVgA",
                videoId = "34Na4j8AVgA",
                title = "Starboy",
                artist = "The Weeknd • Daft Punk",
                durationSec = 230,
                durationString = "3:50",
                thumbnail = "https://i.ytimg.com/vi/34Na4j8AVgA/hqdefault.jpg"
            ),
            Track(
                id = "BddP6PYo2gs",
                videoId = "BddP6PYo2gs",
                title = "Kesariya",
                artist = "Arijit Singh • Pritam",
                durationSec = 268,
                durationString = "4:28",
                thumbnail = "https://i.ytimg.com/vi/BddP6PYo2gs/hqdefault.jpg"
            ),
            Track(
                id = "4NRXx6U8ABQ",
                videoId = "4NRXx6U8ABQ",
                title = "Blinding Lights",
                artist = "The Weeknd",
                durationSec = 200,
                durationString = "3:20",
                thumbnail = "https://i.ytimg.com/vi/4NRXx6U8ABQ/hqdefault.jpg"
            )
        )
        if (_homePicked.value.isEmpty()) {
            _homePicked.value = initialPicked
        }

        if (!silent) {
            isHomeRefreshing.value = true
        }
        homeLoadJob?.cancel()
        homeLoadJob = viewModelScope.launch(Dispatchers.IO) {
            val likes = _likedTracks.value.ifEmpty { database.getLikedTracks().map { it.toTrack() } }
            val hist = _historyTracks.value.ifEmpty { database.getHistory().map { it.toTrack() } }
            val engine = HomeFeedEngine(innerTube, activeTasteScoringEngine, activePlayHistoryStore)
            val state = engine.buildHomeFeed(
                historyTracks = hist,
                likedTracks = likes,
                countryCode = "IN",
                moodFilter = moodFilter
            )
            withContext(Dispatchers.Main) {
                _homeFeedState.value = state
                if (state.quickPicks.isNotEmpty()) {
                    _homePicked.value = state.quickPicks
                }
                if (state.trendingNow.isNotEmpty()) {
                    _homeTrending.value = state.trendingNow
                } else if (_homeTrending.value.isEmpty()) {
                    _homeTrending.value = initialPicked.reversed()
                }
                _homeNewReleases.value = state.newReleases
                isHomeRefreshing.value = false
                if (_homeTrending.value.size < 25) {
                    loadMoreHome()
                }
            }
            val topHome = (state.quickPicks + state.trendingNow).distinctBy { it.effectiveId }.take(3)
            if (topHome.isNotEmpty()) {
                innerTube.prewarmStreams(topHome)
            }
        }
    }

    // =========================================================================
    // PLAYBACK ACTIONS
    // =========================================================================

    @Volatile
    private var inFlightTrackId: String? = null
    @Volatile
    private var inFlightAtMs: Long = 0L

    fun playTrack(track: Track, origin: PlayOrigin = PlayOrigin.DISCOVERY) {
        val trackId = track.effectiveId
        val now = android.os.SystemClock.elapsedRealtime()
        if (trackId.isNotBlank() && inFlightTrackId == trackId && (now - inFlightAtMs) < 1200L) {
            isNowPlayingExpanded.value = true
            return
        }
        inFlightTrackId = trackId
        inFlightAtMs = now

        // Optimistic UI update (<16ms) before InnerTube stream resolution completes
        defaultPlayerState.update {
            it.copy(
                currentTrack = track,
                isPlaying = true
            )
        }
        isNowPlayingExpanded.value = true

        val service = MeloPairPlaybackService.instance ?: return
        service.playTrack(track, origin)
        loadLibraryData()
    }

    fun playSurpriseShuffle() {
        val candidates = (_historyTracks.value + _homeTrending.value + _homePicked.value + _homeNewReleases.value)
            .distinctBy { it.effectiveId }
            .shuffled()
        val randomTrack = candidates.firstOrNull() ?: return
        playTrack(randomTrack, PlayOrigin.DISCOVERY)
    }

    fun playFromQueueIndex(index: Int) {
        val service = MeloPairPlaybackService.instance ?: return
        val trk = service.nativeQueue.getOrNull(index)
        if (trk != null) {
            service.playTrack(trk, PlayOrigin.QUEUE)
        } else {
            service.playTrackAtIndex(index)
        }
    }

    fun togglePlayPause() {
        val service = MeloPairPlaybackService.instance ?: return
        service.togglePlayPause()
    }

    fun nextTrack() {
        val service = MeloPairPlaybackService.instance ?: return
        service.advanceNextTrack()
    }

    fun previousTrack() {
        val service = MeloPairPlaybackService.instance ?: return
        service.playPreviousTrack()
    }

    fun toggleQueueShuffle() {
        val service = MeloPairPlaybackService.instance ?: return
        service.toggleQueueShuffle()
    }

    /** Cycles Repeat: Off → All → One → Off. */
    fun toggleRepeatMode() {
        val service = MeloPairPlaybackService.instance ?: return
        service.toggleRepeatMode()
    }

    /** Appends a song to the end of Up Next without interrupting playback. */
    fun addToUpNext(track: Track) {
        val service = MeloPairPlaybackService.instance ?: return
        service.addToNativeQueue(track)
        android.widget.Toast.makeText(
            context,
            "Added \"${track.title}\" to Up Next",
            android.widget.Toast.LENGTH_SHORT
        ).show()
    }

    /** Slots a song in right after the current track (plays next). */
    fun playNext(track: Track) {
        val service = MeloPairPlaybackService.instance ?: return
        service.addToNativeQueueNext(track)
        android.widget.Toast.makeText(
            context,
            "\"${track.title}\" plays next",
            android.widget.Toast.LENGTH_SHORT
        ).show()
    }

    fun seekTo(positionMs: Long) {
        val service = MeloPairPlaybackService.instance ?: return
        service.seekTo(positionMs)
    }

    fun setCrossfadeSeconds(sec: Float) {
        val clamped = sec.coerceIn(0f, 12f)
        settingsRepository.updateCrossfadeSeconds(clamped)
        defaultPlayerState.update { it.copy(crossfadeSeconds = clamped) }
        MeloPairPlaybackService.instance?.setCrossfadeSeconds(clamped)
    }

    fun setPreset(name: String) {
        val service = MeloPairPlaybackService.instance ?: return
        service.setPreset(name)
    }

    fun setBassBoost(strength: Int) {
        val service = MeloPairPlaybackService.instance ?: return
        service.setBassBoostStrength(strength)
    }

    fun setSurround3D(strength: Int) {
        val service = MeloPairPlaybackService.instance ?: return
        service.setSurround3DStrength(strength)
    }

    fun toggle8DOrbit() {
        val next = !playerUiState.value.is8DOrbitEnabled
        defaultPlayerState.update { it.copy(is8DOrbitEnabled = next) }
        MeloPairPlaybackService.instance?.set8DOrbitEnabled(next)
    }

    // =========================================================================
    // AUDIOPHILE BOOM 3D ENGINE CONTROLS
    // =========================================================================

    fun setBoom3dActive(active: Boolean) {
        defaultPlayerState.update { it.copy(boom3dActive = active) }
        MeloPairPlaybackService.instance?.setBoom3dActive(active)
    }

    fun toggleBoom3dBypass() {
        val next = !playerUiState.value.boom3dActive
        setBoom3dActive(next)
    }

    fun setBoom3dWidth(width: Float) {
        defaultPlayerState.update { it.copy(boom3dWidth = width) }
        MeloPairPlaybackService.instance?.setBoom3dWidth(width)
    }

    fun setBoom3dElevation(elevation: Float) {
        defaultPlayerState.update { it.copy(boom3dElevation = elevation) }
        MeloPairPlaybackService.instance?.setBoom3dElevation(elevation)
    }

    fun setBoom3dSubBass(enabled: Boolean, gainDb: Float) {
        defaultPlayerState.update { it.copy(boom3dSubBassEnabled = enabled, boom3dSubBassGainDb = gainDb) }
        MeloPairPlaybackService.instance?.setBoom3dSubBass(enabled, gainDb)
    }

    fun setBoom3dFidelity(enabled: Boolean, gainDb: Float) {
        defaultPlayerState.update { it.copy(boom3dFidelityEnabled = enabled, boom3dFidelityGainDb = gainDb) }
        MeloPairPlaybackService.instance?.setBoom3dFidelity(enabled, gainDb)
    }

    fun setBoom3dRoom(enabled: Boolean, mixPercent: Float) {
        defaultPlayerState.update { it.copy(boom3dRoomEnabled = enabled, boom3dRoomMixPercent = mixPercent) }
        MeloPairPlaybackService.instance?.setBoom3dRoom(enabled, mixPercent)
    }

    fun setBoom3dNightMode(enabled: Boolean) {
        defaultPlayerState.update { it.copy(boom3dNightModeEnabled = enabled) }
        MeloPairPlaybackService.instance?.setBoom3dNightMode(enabled)
    }

    fun setBoom3dProfile(profileName: String) {
        defaultPlayerState.update { it.copy(boom3dPreset = profileName) }
        MeloPairPlaybackService.instance?.setBoom3dProfile(profileName)
    }

    fun setEqualizerBand(band: Int, gainDb: Float) {
        MeloPairPlaybackService.instance?.setEqualizerBand(band, gainDb)
    }

    fun setFxEnabled(enabled: Boolean) {
        defaultPlayerState.update { it.copy(fxEnabled = enabled, eqEnabled = enabled) }
        MeloPairPlaybackService.instance?.setFxEnabled(enabled)
    }

    fun toggleLiteMode() {
        val service = MeloPairPlaybackService.instance ?: return
        val current = playerUiState.value.isLiteMode
        val next = !current
        MeloThemePreferences.setLiteMode(context, next)
        service.setLiteMode(next)
    }

    fun nudgeLyrics(deltaSec: Double) {
        val service = MeloPairPlaybackService.instance ?: return
        service.nudgeLyricsOffset(deltaSec)
    }

    fun seekToLyric(timeSec: Double) {
        val service = MeloPairPlaybackService.instance ?: return
        service.seekTo((timeSec * 1000.0).toLong())
    }

    // =========================================================================
    // SEARCH & AUTOCOMPLETE
    // =========================================================================

    fun onSearchQueryChanged(query: String) {
        searchQuery.value = query
        searchJob?.cancel()

        // 0ms instant local prefix/fuzzy filter from SearchHistoryStore
        _localHistoryMatches.value = if (query.isBlank()) {
            emptyList()
        } else {
            searchHistoryStore.filterMatching(query)
        }
        updateArtistRefinementChips(query)
        searchSuggestionInput.value = query

        if (query.isBlank()) {
            _searchSuggestions.value = emptyList()
            _searchResults.value = emptyList()
            _artistRefinementChips.value = emptyList()
            isSearching.value = false
            return
        }

        isSearching.value = true

        // Live results while typing: the user no longer has to press Enter to see songs.
        searchJob = viewModelScope.launch(Dispatchers.IO) {
            delay(320L) // debounce
            val filter = selectedSearchFilter.value
            val rawResults = innerTube.searchMusic(query, filter)
            val ranked = rankSearchCandidates(query, rawResults)
            withContext(Dispatchers.Main) {
                if (searchQuery.value == query) {
                    _searchResults.value = ranked
                    isSearching.value = false
                }
            }
            if (ranked.isNotEmpty()) {
                innerTube.prewarmStreams(ranked.take(3))
            }
        }
    }

    val selectedSearchFilter = MutableStateFlow("All")
    val selectedMoodChip = MutableStateFlow<String?>(null)

    fun onSearchFilterChanged(filter: String) {
        selectedSearchFilter.value = filter
        if (searchQuery.value.isNotBlank()) {
            performSearch(searchQuery.value)
        }
    }

    fun onMoodChipSelected(mood: String?) {
        selectedMoodChip.value = mood
        loadHomeData(mood)
    }

    fun performSearch(query: String) {
        searchQuery.value = query
        searchSuggestionInput.value = ""
        _searchSuggestions.value = emptyList()
        _localHistoryMatches.value = emptyList()
        _artistRefinementChips.value = emptyList()
        searchJob?.cancel()

        if (query.isNotBlank()) {
            searchHistoryStore.recordQuery(query)
            settingsRepository.addRecentSearch(query)
        }

        isSearching.value = true
        searchJob = viewModelScope.launch(Dispatchers.IO) {
            val filter = selectedSearchFilter.value
            val rawResults = innerTube.searchMusic(query, filter)
            val ranked = rankSearchCandidates(query, rawResults)
            withContext(Dispatchers.Main) {
                _searchResults.value = ranked
                isSearching.value = false
            }
            if (ranked.isNotEmpty()) {
                innerTube.prewarmStreams(ranked.take(3))
            }
        }
    }

    private fun rankSearchCandidates(query: String, candidates: List<Track>): List<Track> {
        val liked = _likedTracks.value
        val history = _historyTracks.value
        val likedIds = liked.mapNotNull { it.effectiveId.takeIf(String::isNotBlank) }.toSet()
        val playedIds = buildSet {
            addAll(activePlayHistoryStore.getRecentIds())
            addAll(activeTasteScoringEngine.getPlayedTrackIds())
            history.forEach { t -> if (t.effectiveId.isNotBlank()) add(t.effectiveId) }
        }
        val affinityArtists = buildSet {
            addAll(activeTasteScoringEngine.getPositiveAffinityArtists())
            (liked + history).forEach { t ->
                if (t.artist.isNotBlank()) {
                    add(t.artist.trim().lowercase())
                    SearchRanker.splitArtistTokens(t.artist).forEach { add(it) }
                }
            }
        }
        val normQuery = SearchRanker.normalizeTitle(query)
        val localMatches = if (normQuery.isNotEmpty()) {
            (liked + history).filter { t ->
                val nt = SearchRanker.normalizeTitle(t.title)
                nt == normQuery || nt.contains(normQuery)
            }
        } else {
            emptyList()
        }
        return SearchRanker.rank(
            query = query,
            candidates = candidates,
            likedTrackIds = likedIds,
            playedTrackIds = playedIds,
            affinityArtists = affinityArtists,
            localMatchingTracks = localMatches
        )
    }

    private fun updateArtistRefinementChips(query: String) {
        val clean = query.trim()
        if (clean.length < 2) {
            _artistRefinementChips.value = emptyList()
            return
        }
        val lower = clean.lowercase()
        val topFromTaste = activeTasteScoringEngine.getTopAffinityArtists(6)
            .flatMap { SearchRanker.splitArtistTokens(it) }
        val topFromHistory = (_historyTracks.value + _likedTracks.value)
            .flatMap { SearchRanker.splitArtistTokens(it.artist) }
            .groupingBy { it }
            .eachCount()
            .entries
            .sortedByDescending { it.value }
            .map { it.key }

        val chips = (topFromTaste + topFromHistory)
            .distinct()
            .filter { artist -> artist.length >= 2 && !lower.contains(artist) }
            .take(3)
            .map { artist -> "$clean $artist" }
        _artistRefinementChips.value = chips
    }

    fun onSearchTrackClicked(track: Track) {
        searchHistoryStore.recordClickedTrack(track)
        playTrack(track)
    }

    fun removeSearchHistoryItem(id: String) {
        searchHistoryStore.removeItem(id)
        if (searchQuery.value.isNotBlank()) {
            _localHistoryMatches.value = searchHistoryStore.filterMatching(searchQuery.value)
        }
    }

    fun clearRecentSearches() {
        searchHistoryStore.clearAll()
        settingsRepository.clearRecentSearches()
        _localHistoryMatches.value = emptyList()
    }

    // =========================================================================
    // LIBRARY ACTIONS (LIKES, DOWNLOADS, PLAYLISTS)
    // =========================================================================

    fun toggleLike(track: Track) {
        viewModelScope.launch(Dispatchers.IO) {
            val isNowLiked = database.toggleLike(track)
            authRepository.syncLikedTrackToCloud(track, isNowLiked)
            loadLibraryData()
        }
    }

    fun toggleDownload(track: Track) {
        val vid = track.effectiveId
        if (vid.isBlank()) return
        viewModelScope.launch(Dispatchers.IO) {
            if (downloadManager.isDownloaded(vid)) {
                downloadManager.deleteDownload(vid)
                withContext(Dispatchers.Main) {
                    downloadMessage.value = "Removed download: ${track.title}"
                }
            } else {
                if (downloadingIds.value.contains(vid)) return@launch
                downloadingIds.value = downloadingIds.value + vid
                withContext(Dispatchers.Main) {
                    downloadMessage.value = "Downloading ${track.title}…"
                }

                // Resolve exactly like playback does (lite flag + title/artist fallbacks),
                // and keep the resolved UA so googlevideo does not reject the file fetch.
                var url = track.streamUrl
                var ua = track.userAgent
                if (url.isNullOrBlank()) {
                    val resolved = innerTube.resolveAudioStream(
                        videoId = vid,
                        isLiteMode = playerUiState.value.isLiteMode,
                        fallbackTitle = track.title,
                        fallbackArtist = track.artist
                    )
                    url = resolved?.url
                    ua = resolved?.userAgent
                }
                if (url.isNullOrBlank()) {
                    val saavn = innerTube.searchAndResolveSaavnFallback(track.title, track.artist, false)
                    url = saavn?.url
                    ua = saavn?.userAgent
                }

                val ok = if (!url.isNullOrBlank()) {
                    downloadManager.downloadTrack(track, url, ua)
                } else {
                    false
                }

                downloadingIds.value = downloadingIds.value - vid
                withContext(Dispatchers.Main) {
                    downloadMessage.value = if (ok) {
                        "Downloaded offline: ${track.title}"
                    } else {
                        "Download failed for ${track.title} — try again on Wi-Fi."
                    }
                }
            }
            loadLibraryData()
        }
    }

    /** Removes one downloaded track from the Offline tab and from disk. */
    fun deleteDownloadById(id: String) {
        if (id.isBlank()) return
        viewModelScope.launch(Dispatchers.IO) {
            val title = _downloadedItems.value.firstOrNull { it.id == id }?.title ?: "Track"
            val ok = downloadManager.deleteDownload(id)
            withContext(Dispatchers.Main) {
                downloadMessage.value = if (ok) "Deleted $title from downloads" else "Could not delete $title"
            }
            loadLibraryData()
        }
    }

    fun deleteAllDownloads() {
        viewModelScope.launch(Dispatchers.IO) {
            val removed = downloadManager.deleteAllDownloads()
            withContext(Dispatchers.Main) {
                downloadMessage.value = "Removed all $removed offline download(s)"
            }
            loadLibraryData()
        }
    }

    /** Imports audio files the user picked from device storage into the Offline tab. */
    fun importLocalFiles(uris: List<android.net.Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch(Dispatchers.IO) {
            isImportingLocal.value = true
            var imported = 0
            for (uri in uris) {
                // importLocalFile already registers the track in the SQLite offline table.
                if (downloadManager.importLocalFile(uri) != null) imported++
            }
            withContext(Dispatchers.Main) {
                isImportingLocal.value = false
                downloadMessage.value = if (imported == 0) {
                    "No audio files could be imported"
                } else {
                    "Imported $imported local file(s) to Offline"
                }
            }
            loadLibraryData()
        }
    }

    /** Moves a queue row (long-press drag in the Up Next sheet). */
    fun moveQueueItem(from: Int, to: Int) {
        MeloPairPlaybackService.instance?.moveQueueItem(from, to)
    }

    fun createPlaylist(name: String) {
        if (name.isBlank()) return
        viewModelScope.launch(Dispatchers.IO) {
            database.createPlaylist(name)
            loadLibraryData()
        }
    }

    fun deletePlaylist(playlistId: String) {
        viewModelScope.launch(Dispatchers.IO) {
            database.deletePlaylist(playlistId)
            loadLibraryData()
        }
    }

    fun addTrackToPlaylist(playlistId: String, track: Track) {
        viewModelScope.launch(Dispatchers.IO) {
            database.addTrackToPlaylist(playlistId, track)
            loadLibraryData()
        }
    }

    fun importPlaylistFromUrl(url: String, onDone: (Boolean, String) -> Unit) {
        val cleanUrl = url.trim()
        if (cleanUrl.isBlank()) {
            onDone(false, "Please provide a valid playlist link")
            return
        }

        val jsonMedia = "application/json; charset=utf-8".toMediaType()

        viewModelScope.launch(Dispatchers.IO) {
            try {
                // 1. Spotify Playlist
                val spotifyRegex = Regex("playlist/([a-zA-Z0-9]+)", RegexOption.IGNORE_CASE)
                val spotifyMatch = spotifyRegex.find(cleanUrl)
                if (spotifyMatch != null) {
                    val plId = spotifyMatch.groupValues[1]
                    val embedUrl = "https://open.spotify.com/embed/playlist/$plId"
                    val req = Request.Builder()
                        .url(embedUrl)
                        .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36")
                        .build()
                    val res = MeloPairNetwork.okHttpClient.newCall(req).execute()
                    val body = res.body?.string().orEmpty()
                    res.close()

                    val nextIdx = body.indexOf("id=\"__NEXT_DATA__\"")
                    if (nextIdx != -1) {
                        val start = body.indexOf(">", nextIdx) + 1
                        val end = body.indexOf("</script>", start)
                        val json = JsonParser.parseString(body.substring(start, end)).asJsonObject
                        val entity = json.getAsJsonObject("props")
                            ?.getAsJsonObject("pageProps")
                            ?.getAsJsonObject("state")
                            ?.getAsJsonObject("data")
                            ?.getAsJsonObject("entity")

                        val title = entity?.get("name")?.asString ?: "Spotify Playlist"
                        val trackList = entity?.getAsJsonArray("trackList") ?: com.google.gson.JsonArray()

                        val playlist = database.createPlaylist(title)
                        for (i in 0 until trackList.size()) {
                            val item = trackList.get(i).asJsonObject
                            val tTitle = item.get("title")?.asString.orEmpty()
                            val tArtist = item.get("subtitle")?.asString.orEmpty()
                            val durMs = item.get("duration")?.asLong ?: 210000L

                            val searchResults = innerTube.searchSongs("$tTitle $tArtist")
                            val matched = searchResults.firstOrNull() ?: Track(
                                id = "sp_$i",
                                videoId = "sp_$i",
                                title = tTitle,
                                artist = tArtist,
                                durationSec = durMs / 1000L,
                                durationString = "3:30",
                                isSong = true
                            )
                            database.addTrackToPlaylist(playlist.id, matched)
                        }

                        loadLibraryData()
                        withContext(Dispatchers.Main) {
                            onDone(true, "Imported '$title' (${trackList.size()} tracks)!")
                        }
                        return@launch
                    }
                }

                // 2. YouTube Playlist
                val ytRegex = Regex("[?&]list=([a-zA-Z0-9_-]+)", RegexOption.IGNORE_CASE)
                val ytMatch = ytRegex.find(cleanUrl)
                if (ytMatch != null) {
                    val listId = ytMatch.groupValues[1]
                    val browseId = if (listId.startsWith("VL")) listId else "VL$listId"

                    val postObj = JsonObject().apply {
                        val ctx = JsonObject().apply {
                            val client = JsonObject().apply {
                                addProperty("clientName", "WEB_REMIX")
                                addProperty("clientVersion", "1.20240101.01.00")
                                addProperty("hl", "en")
                                addProperty("gl", "US")
                            }
                            add("client", client)
                        }
                        add("context", ctx)
                        addProperty("browseId", browseId)
                    }

                    val req = Request.Builder()
                        .url("https://music.youtube.com/youtubei/v1/browse")
                        .post(postObj.toString().toRequestBody(jsonMedia))
                        .build()
                    val res = MeloPairNetwork.okHttpClient.newCall(req).execute()
                    val body = res.body?.string().orEmpty()
                    res.close()

                    if (body.isNotBlank()) {
                        val json = JsonParser.parseString(body).asJsonObject
                        val title = json.getAsJsonObject("microformat")
                            ?.getAsJsonObject("microformatDataRenderer")
                            ?.get("title")?.asString ?: "YouTube Music Playlist"

                        val playlist = database.createPlaylist(title)
                        fun extractTracks(element: com.google.gson.JsonElement, target: MutableList<Track>) {
                            if (element.isJsonObject) {
                                val obj = element.asJsonObject
                                if (obj.has("musicResponsiveListItemRenderer")) {
                                    val r = obj.getAsJsonObject("musicResponsiveListItemRenderer")
                                    val cols = r.getAsJsonArray("flexColumns")
                                    val tTitle = cols?.get(0)?.asJsonObject
                                        ?.getAsJsonObject("musicResponsiveListItemFlexColumnRenderer")
                                        ?.getAsJsonObject("text")
                                        ?.getAsJsonArray("runs")?.get(0)?.asJsonObject
                                        ?.get("text")?.asString
                                    val vid = r.getAsJsonObject("playlistItemData")?.get("videoId")?.asString
                                        ?: r.getAsJsonObject("navigationEndpoint")
                                            ?.getAsJsonObject("watchEndpoint")
                                            ?.get("videoId")?.asString

                                    if (!tTitle.isNullOrBlank() && !vid.isNullOrBlank()) {
                                        target.add(
                                            Track(
                                                id = vid,
                                                videoId = vid,
                                                title = tTitle,
                                                artist = "YouTube Music",
                                                durationSec = 210,
                                                durationString = "3:30",
                                                isSong = true
                                            )
                                        )
                                    }
                                }
                                for ((_, v) in obj.entrySet()) {
                                    extractTracks(v, target)
                                }
                            } else if (element.isJsonArray) {
                                for (sub in element.asJsonArray) {
                                    extractTracks(sub, target)
                                }
                            }
                        }

                        val tracks = mutableListOf<Track>()
                        extractTracks(json, tracks)
                        for (t in tracks) {
                            database.addTrackToPlaylist(playlist.id, t)
                        }

                        loadLibraryData()
                        withContext(Dispatchers.Main) {
                            onDone(true, "Imported '$title' (${tracks.size} tracks)!")
                        }
                        return@launch
                    }
                }

                withContext(Dispatchers.Main) {
                    onDone(false, "Unrecognized playlist link")
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    onDone(false, "Import failed: ${e.message}")
                }
            }
        }
    }

    // =========================================================================
    // MELO ROOMS (playback + listeners live in MeloPairPlaybackService)
    // =========================================================================

    private val _roomSyncState = MutableStateFlow(RoomSyncState())
    val roomSyncState: StateFlow<RoomSyncState> = _roomSyncState.asStateFlow()
    val roomNotice = MutableStateFlow<String?>(null)
    private var roomMirrorJob: Job? = null

    private fun mirrorRoomState(service: MeloPairPlaybackService) {
        roomMirrorJob?.cancel()
        roomMirrorJob = viewModelScope.launch {
            service.roomSyncState.collect { _roomSyncState.value = it }
        }
    }

    /**
     * Room hosting/joining needs the playback service. On a cold start (for example a QR
     * deep link) the bind is still in flight, so retry briefly instead of dropping the join.
     */
    private fun withService(block: (MeloPairPlaybackService) -> Unit) {
        val existing = MeloPairPlaybackService.instance
        if (existing != null) {
            block(existing)
            return
        }
        viewModelScope.launch {
            repeat(12) {
                delay(400L)
                val service = MeloPairPlaybackService.instance
                if (service != null) {
                    block(service)
                    return@launch
                }
            }
            roomNotice.value = "Start a track first, then open a room"
        }
    }

    fun startHostRoom() {
        val code = (100000..999999).random().toString()
        activeRoomCode.value = code
        isHostingRoom.value = true
        roomCodeInput.value = code
        roomNotice.value = null
        withService { service ->
            mirrorRoomState(service)
            service.startRoomHosting(code)
        }
    }

    fun joinRoom(code: String) {
        val target = RoomProtocol.parseJoinTarget(code)
        if (target == null) {
            roomNotice.value = "Enter a 6-digit code, melopair:// link or host:port"
            return
        }
        activeRoomCode.value = target.roomCode
        isHostingRoom.value = false
        roomCodeInput.value = target.roomCode
        roomNotice.value = null
        withService { service ->
            mirrorRoomState(service)
            service.joinRoom(target)
        }
    }

    fun setRoomLatencyNudge(nudgeMs: Long) {
        val service = MeloPairPlaybackService.instance ?: return
        service.roomSyncManager.setLatencyNudge(
            nudgeMs,
            service.audioEngine.getCurrentOutputDeviceKey()
        )
    }

    fun setRoomAutoSync(enabled: Boolean) {
        MeloPairPlaybackService.instance?.roomSyncManager?.setAutoSyncEnabled(enabled)
    }

    fun forceRoomResync() {
        MeloPairPlaybackService.instance?.roomSyncManager?.forceResync()
    }

    fun triggerRoomSyncBeep() {
        MeloPairPlaybackService.instance?.roomSyncManager?.triggerSyncBeep()
    }

    fun setRoomLowDataMode(enabled: Boolean) {
        MeloPairPlaybackService.instance?.roomSyncManager?.setLowDataGuestMode(enabled)
    }

    /** "Less like this" from Up Next: teaches the ranker and removes the track. */
    fun dislikeTrack(track: Track) {
        MeloPairPlaybackService.instance?.dislikeTrack(track)
    }

    fun sendRoomChat(text: String) {
        MeloPairPlaybackService.instance?.roomSyncManager?.sendChatMessage(text)
    }

    // =========================================================================
    // BRING YOUR TASTE
    // =========================================================================

    val tasteImportState = MutableStateFlow(TasteImportUiState())

    private val spotifyAuth by lazy {
        com.melopair.app.taste.SpotifyAuth(context, com.melopair.app.BuildConfig.SPOTIFY_CLIENT_ID)
    }

    // Opt-in YouTube Music connection (device-only cookies, behind a build flag).
    val isInnerTubeLoginVisible = MutableStateFlow(false)
    val isInnerTubeConnected = MutableStateFlow(false)
    private val innerTubeCookieStore by lazy {
        com.melopair.app.taste.InnerTubeCookieStore(context)
    }

    fun innerTubeAction() {
        if (innerTubeCookieStore.hasSession()) {
            runTasteImport(
                source = com.melopair.app.taste.InnerTubeTasteSource(
                    sessionProvider = { innerTubeCookieStore.session() }
                ),
                request = TasteImportRequest(TasteSourceId.YTM_INNERTUBE)
            )
        } else {
            isInnerTubeLoginVisible.value = true
        }
    }

    fun completeInnerTubeLogin(cookieHeader: String, visitorData: String) {
        isInnerTubeLoginVisible.value = false
        if (!innerTubeCookieStore.save(cookieHeader, visitorData)) {
            tasteImportState.update { it.copy(error = "YouTube Music sign-in was incomplete.") }
            return
        }
        isInnerTubeConnected.value = true
        innerTubeAction()
    }

    fun dismissInnerTubeLogin() {
        isInnerTubeLoginVisible.value = false
    }

    fun disconnectInnerTube() {
        innerTubeCookieStore.clear()
        isInnerTubeConnected.value = false
    }

    /** Opens the Spotify consent page in the browser (PKCE, no client secret). */
    fun connectSpotify() {
        val url = spotifyAuth.prepareAuthorization() ?: return
        val intent = Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(intent) }
    }

    /** Called from the melopair://spotify-callback redirect. */
    fun completeSpotifyConnect(callbackUri: String) {
        viewModelScope.launch {
            tasteImportState.update {
                it.copy(isSheetVisible = true, statusText = "Connecting Spotify…", error = null)
            }
            if (!spotifyAuth.completeAuthorization(callbackUri)) {
                tasteImportState.update {
                    it.copy(isImporting = false, error = "Spotify connection failed or was cancelled.")
                }
                return@launch
            }
            runTasteImport(
                source = com.melopair.app.taste.SpotifyTasteSource(
                    accessTokenProvider = { spotifyAuth.accessToken() }
                ),
                request = TasteImportRequest(TasteSourceId.SPOTIFY)
            )
        }
    }

    fun showTasteImport() {
        isInnerTubeConnected.value = innerTubeCookieStore.hasSession()
        // Errors are transient feedback from the previous attempt; don't let them stick.
        tasteImportState.update { it.copy(isSheetVisible = true, error = null) }
        refreshTasteProfile()
    }

    fun dismissTasteImport() {
        if (tasteImportState.value.isImporting) return
        tasteImportState.update { it.copy(isSheetVisible = false) }
    }

    fun refreshTasteProfile() {
        viewModelScope.launch(Dispatchers.IO) {
            val vector = runCatching {
                val store = TasteProfileStore(DatabaseTasteStore(database))
                store.load()
                store.vector.value
            }.getOrNull()
            val review = runCatching { database.getTasteReviewItems() }.getOrDefault(emptyList())
            withContext(Dispatchers.Main) {
                tasteImportState.update {
                    it.copy(
                        hasProfile = vector != null,
                        profileTracks = vector?.tracks?.size ?: 0,
                        reviewItems = review
                    )
                }
            }
        }
    }

    fun acceptTasteMatch(matchId: String) {
        decideTasteMatch(matchId, com.melopair.app.taste.TasteMatchStatus.AUTO)
    }

    fun rejectTasteMatch(matchId: String) {
        decideTasteMatch(matchId, com.melopair.app.taste.TasteMatchStatus.REJECTED)
    }

    private fun decideTasteMatch(matchId: String, status: com.melopair.app.taste.TasteMatchStatus) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                database.updateTasteMatchStatus(matchId, status)
                val vector = com.melopair.app.taste.TasteProfileBuilder.build(
                    database.getAcceptedTasteSignals()
                )
                TasteProfileStore(DatabaseTasteStore(database)).save(vector)
                MeloPairPlaybackService.instance?.tasteScoringEngine?.setTastePrior(vector)
                val review = database.getTasteReviewItems()
                withContext(Dispatchers.Main) {
                    tasteImportState.update {
                        it.copy(
                            reviewItems = review,
                            hasProfile = true,
                            profileTracks = vector.tracks.size
                        )
                    }
                    refreshHome()
                }
            }
        }
    }

    fun importTakeout(uri: String) {
        if (uri.isBlank()) return
        runTasteImport(
            source = TakeoutTasteSource(context),
            request = TasteImportRequest(TasteSourceId.YTM_TAKEOUT, takeoutUri = uri)
        )
    }

    fun importLastFm(username: String) {
        if (username.isBlank()) return
        runTasteImport(
            source = com.melopair.app.taste.LastFmTasteSource(com.melopair.app.BuildConfig.LASTFM_API_KEY),
            request = TasteImportRequest(TasteSourceId.LASTFM, username = username.trim())
        )
    }

    private fun runTasteImport(
        source: com.melopair.app.taste.TasteSource,
        request: TasteImportRequest
    ) {
        if (tasteImportState.value.isImporting) return
        viewModelScope.launch {
            tasteImportState.update {
                it.copy(
                    isImporting = true,
                    error = null,
                    statusText = "Reading your music…",
                    totalItems = 0,
                    matchedItems = 0
                )
            }

            val job = withContext(Dispatchers.Default) {
                TasteImportRunner(
                    store = DatabaseTasteStore(database),
                    candidateProvider = { item ->
                        val query = listOf(item.title, item.artist)
                            .filter { it.isNotBlank() }
                            .joinToString(" ")
                        innerTube.searchMusic(query)
                            .take(6)
                            .map { found ->
                                com.melopair.app.taste.MatchCandidate(
                                    trackId = found.effectiveId,
                                    title = found.title,
                                    artist = found.artist,
                                    durationMs = found.durationSec * 1000L
                                )
                            }
                    }
                ).import(source = source, request = request) { progress ->
                    tasteImportState.update {
                        it.copy(
                            statusText = statusLabel(progress.job.status),
                            totalItems = progress.job.totalItems,
                            matchedItems = progress.job.matchedItems
                        )
                    }
                }
            }

            val vector = runCatching {
                val store = TasteProfileStore(DatabaseTasteStore(database))
                store.load()
                store.vector.value
            }.getOrNull()
            MeloPairPlaybackService.instance?.tasteScoringEngine?.setTastePrior(vector)
            val review = withContext(Dispatchers.IO) {
                runCatching { database.getTasteReviewItems() }.getOrDefault(emptyList())
            }

            tasteImportState.update {
                it.copy(
                    isImporting = false,
                    hasProfile = vector != null,
                    profileTracks = vector?.tracks?.size ?: 0,
                    reviewItems = review,
                    statusText = if (job.status == TasteImportStatus.DONE) "Feed ready" else it.statusText,
                    error = if (job.status == TasteImportStatus.FAILED) {
                        job.errorMessage ?: "Import failed"
                    } else {
                        null
                    }
                )
            }
            if (job.status == TasteImportStatus.DONE) refreshHome()
        }
    }

    fun deleteImportedTaste() {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                TasteProfileStore(DatabaseTasteStore(database)).clear()
            }
            MeloPairPlaybackService.instance?.tasteScoringEngine?.setTastePrior(null)
            withContext(Dispatchers.Main) {
                tasteImportState.update {
                    it.copy(
                        hasProfile = false,
                        profileTracks = 0,
                        totalItems = 0,
                        matchedItems = 0,
                        statusText = "",
                        error = null
                    )
                }
            }
        }
    }

    private fun statusLabel(status: TasteImportStatus): String = when (status) {
        TasteImportStatus.QUEUED -> "Queued…"
        TasteImportStatus.FETCHING -> "Reading your music…"
        TasteImportStatus.MATCHING -> "Matching songs…"
        TasteImportStatus.PROFILE -> "Building your taste profile…"
        TasteImportStatus.DONE -> "Done"
        TasteImportStatus.FAILED -> "Import failed"
    }

    fun calibrateSpeakerOffset() {
        val service = MeloPairPlaybackService.instance ?: return
        com.melopair.app.rooms.SyncBeepSynthesizer.calibrateSpeakerOffsetMs(viewModelScope) { measuredMs ->
            if (measuredMs != null) {
                service.roomSyncManager.setLatencyNudge(measuredMs, "SPEAKER")
                roomNotice.value = "Speaker calibrated: +${measuredMs} ms"
            } else {
                roomNotice.value = "Could not detect chirp — try in a quieter room"
            }
        }
    }

    fun disconnectRoom() {
        MeloPairPlaybackService.instance?.leaveRoom()
        roomMirrorJob?.cancel()
        roomMirrorJob = null
        _roomSyncState.value = RoomSyncState()
        activeRoomCode.value = null
        isHostingRoom.value = false
        roomCodeInput.value = ""
    }

    fun setRoomKaraoke(enabled: Boolean) {
        MeloPairPlaybackService.instance?.setRoomKaraoke(enabled)
    }

    fun addCurrentTrackToRoomQueue() {
        val service = MeloPairPlaybackService.instance
        if (service == null) {
            roomNotice.value = "Playback service is not running"
            return
        }
        service.addCurrentTrackToRoomQueue()
        roomNotice.value = "Added to the room queue"
    }

    fun toggleRoomUpvote(itemId: String) {
        MeloPairPlaybackService.instance?.toggleRoomUpvote(itemId)
    }

    fun sendRoomReaction(emoji: String) {
        MeloPairPlaybackService.instance?.sendRoomReaction(emoji)
    }

    fun setRoomHostMode(mode: RoomTransport) {
        MeloPairPlaybackService.instance?.roomSyncManager?.setHostMode(mode)
    }

    fun setRoomPassTheAux(enabled: Boolean) {
        MeloPairPlaybackService.instance?.roomSyncManager?.setPassTheAuxEnabled(enabled)
    }

    fun addTrackToRoomQueue(track: Track) {
        MeloPairPlaybackService.instance?.roomSyncManager?.addToRoomQueue(track)
        roomNotice.value = "Added \"${track.title}\" to room queue"
    }

    fun sendRoomVibePrompt(text: String) {
        MeloPairPlaybackService.instance?.roomSyncManager?.sendVibePrompt(text)
    }

    fun transferRoomHost(targetUid: String) {
        MeloPairPlaybackService.instance?.roomSyncManager?.transferHost(targetUid)
    }

    fun kickRoomMember(targetUid: String) {
        MeloPairPlaybackService.instance?.roomSyncManager?.kickMember(targetUid)
    }

    fun dismissRoomNotice() {
        roomNotice.value = null
    }

    // -------------------------------------------------------------------------
    // Solo audio intelligence
    // -------------------------------------------------------------------------

    fun setPaceLockEnabled(enabled: Boolean) {
        settingsRepository.updatePaceLock(enabled)
        MeloPairPlaybackService.instance?.setPaceLockEnabled(enabled)
    }

    fun setHapticsStrength(percent: Int) {
        settingsRepository.updateHapticsStrength(percent)
        MeloPairPlaybackService.instance?.setHapticsStrength(percent)
    }

    private val hapticsTester by lazy {
        com.melopair.app.haptics.TactileHaptics(context)
    }

    /** One-shot vibration so users can check their motor/system independent of the music. */
    fun testHaptics() {
        val fired = hapticsTester.testVibrate()
        android.widget.Toast.makeText(
            context,
            if (fired) "Vibration sent" else "No working vibrator found on this device",
            android.widget.Toast.LENGTH_SHORT
        ).show()
    }

    fun setLyricLoop(startMs: Long, endMs: Long) {
        MeloPairPlaybackService.instance?.setLyricLoop(startMs, endMs)
    }

    fun clearLyricLoop() {
        MeloPairPlaybackService.instance?.clearLyricLoop()
    }

    fun switchToTrack(trackId: String) {
        MeloPairPlaybackService.instance?.switchToTrackById(trackId)
    }

    fun applyEnergyArc(mode: EnergyArcMode) {
        settingsRepository.updateEnergyArcMode(mode.name)
        MeloPairPlaybackService.instance?.applyEnergyArc(mode)
    }

    fun startLanRoomDiscovery() {
        if (nsdDiscoveryListener != null) return
        val manager = (getApplication<Application>().getSystemService(Context.NSD_SERVICE) as? NsdManager) ?: return
        nsdManager = manager
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(regType: String) {}
            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                if (!serviceInfo.serviceType.contains("_melopair._tcp")) return
                runCatching {
                    @Suppress("DEPRECATION")
                    manager.resolveService(serviceInfo, object : NsdManager.ResolveListener {
                        override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) {}
                        override fun onServiceResolved(info: NsdServiceInfo) {
                            @Suppress("DEPRECATION")
                            val host = info.host?.hostAddress ?: return
                            val port = info.port
                            val rawName = info.serviceName.orEmpty()
                            val code = Regex("""\d{6}""").find(rawName)?.value ?: rawName.take(6).uppercase()
                            val entry = DiscoveredLanRoom(
                                serviceName = rawName,
                                roomCode = code,
                                host = host,
                                port = port
                            )
                            _discoveredLanRooms.update { list ->
                                (list.filterNot { it.host == host && it.port == port } + entry)
                            }
                        }
                    })
                }
            }
            override fun onServiceLost(serviceInfo: NsdServiceInfo) {
                _discoveredLanRooms.update { list ->
                    list.filterNot { it.serviceName == serviceInfo.serviceName }
                }
            }
            override fun onDiscoveryStopped(serviceType: String) {}
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                runCatching { manager.stopServiceDiscovery(this) }
                nsdDiscoveryListener = null
            }
            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {
                runCatching { manager.stopServiceDiscovery(this) }
                nsdDiscoveryListener = null
            }
        }
        nsdDiscoveryListener = listener
        runCatching {
            manager.discoverServices("_melopair._tcp.", NsdManager.PROTOCOL_DNS_SD, listener)
        }.onFailure {
            nsdDiscoveryListener = null
        }
    }

    fun stopLanRoomDiscovery() {
        val listener = nsdDiscoveryListener ?: return
        nsdDiscoveryListener = null
        runCatching { nsdManager?.stopServiceDiscovery(listener) }
    }

    override fun onCleared() {
        stopLanRoomDiscovery()
        super.onCleared()
    }
}
