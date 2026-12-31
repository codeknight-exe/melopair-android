package com.melopair.app

import android.Manifest
import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.util.Log
import android.view.WindowInsetsController
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.core.content.ContextCompat
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.Groups
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.LibraryMusic
import androidx.compose.material.icons.outlined.Search
import androidx.compose.ui.graphics.Brush
import com.melopair.app.ui.theme.ObsidianDockFill
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewModelScope
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import coil.compose.AsyncImage
import com.melopair.app.service.MeloPairPlaybackService
import com.melopair.app.ui.MeloPairViewModel
import com.melopair.app.ui.components.Boom3dAudioSheet
import com.melopair.app.ui.components.GlobalAlbumBackdrop
import com.melopair.app.ui.components.InnerTubeLoginSheet
import com.melopair.app.ui.components.GlassTier
import com.melopair.app.ui.components.LiquidGlassSurface
import com.melopair.app.ui.components.LocalBackdropGraphicsLayer
import com.melopair.app.ui.components.MiniPlayer
import com.melopair.app.ui.components.NowPlayingSheet
import com.melopair.app.ui.components.SplashOverlay
import com.melopair.app.ui.components.TasteImportSheet
import com.melopair.app.ui.screens.HomeScreen
import com.melopair.app.ui.screens.LibraryScreen
import com.melopair.app.ui.screens.RoomsScreen
import com.melopair.app.ui.screens.SearchScreen
import com.melopair.app.ui.theme.FloatingDockFill
import com.melopair.app.ui.theme.FloatingDockRimBrush
import com.melopair.app.ui.theme.MeloPairTheme
import com.melopair.app.ui.theme.ObsidianBase
import com.melopair.app.ui.theme.ObsidianOled
import com.melopair.app.ui.theme.pressScale
import com.melopair.app.ui.theme.rememberAlbumAccentColor
import com.melopair.app.ui.theme.tactilePress
import kotlinx.coroutines.delay
import androidx.compose.material3.MaterialTheme

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class MainActivity : ComponentActivity() {

    private val viewModel: MeloPairViewModel by viewModels()
    private var isServiceBound = false
    private var mediaControllerFuture: ListenableFuture<MediaController>? = null
    private var playbackServiceRequested = false

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        if (isGranted) {
            Log.i("MainActivity", "POST_NOTIFICATIONS granted.")
        } else {
            Log.w("MainActivity", "POST_NOTIFICATIONS denied by user.")
        }
    }

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            isServiceBound = true
            Log.d("MainActivity", "MeloPairPlaybackService bound successfully.")
            viewModel.loadLibraryData()
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            isServiceBound = false
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        )
        super.onCreate(savedInstanceState)

        if (!handleSpotifyCallback(intent)) handleRoomDeepLink(intent)
        handleUpdateNotificationIntent(intent)

        // First-launch gate for the splash animation. Read synchronously (tiny
        // pref) so the mode is known before the first frame — no async race.
        val splashPrefs = getSharedPreferences("splash_gate", MODE_PRIVATE)
        val isFirstLaunch = !splashPrefs.getBoolean("splash_seen_v1", false)
        if (isFirstLaunch) {
            splashPrefs.edit().putBoolean("splash_seen_v1", true).apply()
        }

        setContent {
            val playerState by viewModel.playerUiState.collectAsState()
            val appSettings by viewModel.settings.collectAsState()
            val homeFeed by viewModel.homeFeedState.collectAsState()
            val splashHomeReady = homeFeed.quickPicks.isNotEmpty() ||
                homeFeed.trendingNow.isNotEmpty() ||
                homeFeed.newReleases.isNotEmpty()

            // Cold-start launch animation; rememberSaveable so rotation doesn't replay it.
            var showSplash by rememberSaveable { mutableStateOf(true) }
            // Exact on-screen bounds of the home header logo (the splash logo's fly-to target).
            var headerIconRect by remember { mutableStateOf<androidx.compose.ui.geometry.Rect?>(null) }

            // Notification permission only after the splash has finished and
            // the logo has landed, so the system dialog never covers the animation.
            LaunchedEffect(showSplash) {
                if (!showSplash) {
                    delay(350)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                        ContextCompat.checkSelfPermission(
                            this@MainActivity,
                            Manifest.permission.POST_NOTIFICATIONS
                        ) != PackageManager.PERMISSION_GRANTED
                    ) {
                        notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    }
                }
            }
            LaunchedEffect(appSettings.keepScreenOn) {
                if (appSettings.keepScreenOn) {
                    window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                } else {
                    window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                }
            }
            val dynamicPrimary = rememberAlbumAccentColor(playerState.currentTrack?.effectiveArtwork)
            MeloPairTheme(
                isLiteMode = playerState.isLiteMode,
                dynamicPrimary = dynamicPrimary
            ) {
                Box(modifier = Modifier.fillMaxSize()) {
                    MainContent(
                        viewModel,
                        onHeaderIconBounds = { headerIconRect = it }
                    )
                    if (showSplash) {
                        SplashOverlay(
                            isFirstLaunch = isFirstLaunch,
                            homeReady = splashHomeReady,
                            headerIconRect = headerIconRect,
                            onFinished = { showSplash = false }
                        )
                    }
                }
            }
        }
    }

    /** Returns true when the intent was the Spotify OAuth redirect. */
    private fun handleSpotifyCallback(intent: Intent?): Boolean {
        val uri = intent?.data ?: return false
        if (!uri.scheme.equals("melopair", ignoreCase = true) ||
            !uri.host.equals("spotify-callback", ignoreCase = true)
        ) {
            return false
        }
        viewModel.completeSpotifyConnect(uri.toString())
        return true
    }

    private fun handleRoomDeepLink(intent: Intent?) {
        val uri = intent?.data ?: return
        val raw = uri.toString()
        val isMeloPairScheme = uri.scheme.equals("melopair", ignoreCase = true) &&
            uri.host.equals("room", ignoreCase = true)
        val isCloudJoinUrl = uri.scheme.equals("https", ignoreCase = true) &&
            (uri.host.equals("melopair-cloudflare.melopair.workers.dev", ignoreCase = true) ||
                uri.host.equals("melopair-rooms.pages.dev", ignoreCase = true)) &&
            (uri.path?.startsWith("/join/") == true)
        if (!isMeloPairScheme && !isCloudJoinUrl) return
        val target = com.melopair.app.rooms.RoomProtocol.parseJoinTarget(raw) ?: return
        viewModel.currentTab.value = 3
        viewModel.roomCodeInput.value = target.roomCode
        viewModel.joinRoom(target.roomCode)
    }

    override fun onResume() {
        super.onResume()
        // Bind only after the first frame: constructing the dual-deck engine in the
        // service used to block the UI for seconds on every cold start.
        if (!playbackServiceRequested) {
            playbackServiceRequested = true
            android.view.Choreographer.getInstance().postFrameCallback {
                bindPlaybackService()
            }
        }
    }

    private fun bindPlaybackService() {
        val serviceIntent = Intent(this, MeloPairPlaybackService::class.java)
        bindService(serviceIntent, serviceConnection, Context.BIND_AUTO_CREATE)
        isServiceBound = true

        val sessionToken = SessionToken(this, ComponentName(this, MeloPairPlaybackService::class.java))
        val controllerFuture = MediaController.Builder(this, sessionToken).buildAsync()
        controllerFuture.addListener({
            runCatching {
                val controller = controllerFuture.get()
                Log.d("MeloPairNotif", "MediaController connected: session=${controller.connectedToken?.packageName}")
            }.onFailure { e ->
                Log.e("MeloPairNotif", "MediaController failed to connect", e)
            }
        }, ContextCompat.getMainExecutor(this))
        mediaControllerFuture = controllerFuture
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (!handleSpotifyCallback(intent)) handleRoomDeepLink(intent)
        handleUpdateNotificationIntent(intent)
    }

    private fun handleUpdateNotificationIntent(intent: Intent?) {
        if (intent?.getBooleanExtra(com.melopair.app.update.GitHubUpdateManager.EXTRA_OPEN_UPDATE_SHEET, false) == true) {
            viewModel.showUpdateSheetFromNotification()
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        mediaControllerFuture?.let { MediaController.releaseFuture(it) }
        mediaControllerFuture = null
        if (isServiceBound) {
            unbindService(serviceConnection)
            isServiceBound = false
        }
    }
}

@Composable
fun MainContent(
    viewModel: MeloPairViewModel,
    onHeaderIconBounds: (androidx.compose.ui.geometry.Rect) -> Unit = {}
) {
    val selectedTab by viewModel.currentTab.collectAsState()
    val playerState by viewModel.playerUiState.collectAsState()
    val isExpanded by viewModel.isNowPlayingExpanded.collectAsState()
    val isBoom3dSheetOpen by viewModel.isBoom3dSheetVisible.collectAsState()
    val isSettingsVisible by viewModel.isSettingsSheetVisible.collectAsState()
    val isBoom3dVisible by viewModel.isBoom3dSheetVisible.collectAsState()

    BackHandler(
        enabled = isSettingsVisible || isBoom3dVisible || isExpanded || selectedTab != 0
    ) {
        when {
            isSettingsVisible -> viewModel.isSettingsSheetVisible.value = false
            isBoom3dVisible -> viewModel.isBoom3dSheetVisible.value = false
            isExpanded -> viewModel.isNowPlayingExpanded.value = false
            selectedTab != 0 -> viewModel.currentTab.value = 0
        }
    }
    val likedTracks by viewModel.likedTracks.collectAsState()
    val likedIds = remember(likedTracks) { likedTracks.map { it.effectiveId }.toSet() }

    val availableDevices by viewModel.availableHandoffDevices.collectAsState()
    val handoffNotice by viewModel.handoffNotice.collectAsState()
    val roomSyncState by viewModel.roomSyncState.collectAsState()
    val isBottomDockCollapsed by viewModel.isBottomDockCollapsed.collectAsState()
    val haptic = LocalHapticFeedback.current

    val context = LocalContext.current
    val activity = context as? Activity

    // Download progress/failure feedback (previously silent, so downloads looked dead).
    val downloadMessage by viewModel.downloadMessage.collectAsState()
    LaunchedEffect(downloadMessage) {
        val msg = downloadMessage
        if (msg != null) {
            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
            viewModel.clearDownloadMessage()
        }
    }

    val isCurrentLiked = playerState.currentTrack?.let { likedIds.contains(it.effectiveId) } ?: false
    val isLite = playerState.isLiteMode
    val backdropGraphicsLayer = rememberGraphicsLayer()
    val chromeBackdropGraphicsLayer = rememberGraphicsLayer()

    CompositionLocalProvider(LocalBackdropGraphicsLayer provides backdropGraphicsLayer) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(if (isLite) ObsidianOled else ObsidianBase)
        ) {
            // Capture Layer: GlobalAlbumBackdrop + Screen Content (captured into chromeBackdropGraphicsLayer
            // so the floating MiniPlayer & Navigation Dock refract live scrolling content without RenderNode cycles)
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .drawWithContent {
                        if (!isLite && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && size.width > 0f && size.height > 0f) {
                            chromeBackdropGraphicsLayer.record {
                                this@drawWithContent.drawContent()
                            }
                            drawLayer(chromeBackdropGraphicsLayer)
                        } else {
                            drawContent()
                        }
                    }
            ) {
                // Layer 1: Shared Global Album Backdrop ONLY (captured into backdropGraphicsLayer for in-screen glass cards)
                GlobalAlbumBackdrop(
                    artworkUrl = playerState.currentTrack?.effectiveArtwork,
                    isLiteMode = isLite,
                    modifier = Modifier.drawWithContent {
                        if (!isLite && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && size.width > 0f && size.height > 0f) {
                            backdropGraphicsLayer.record {
                                this@drawWithContent.drawContent()
                            }
                            drawLayer(backdropGraphicsLayer)
                        } else {
                            drawContent()
                        }
                    }
                )

                // Screen Content (scrolls edge-to-edge behind the floating Liquid Glass bottom dock)
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .statusBarsPadding()
                ) {
                    AnimatedContent(
                        targetState = selectedTab,
                        transitionSpec = { fadeIn() togetherWith fadeOut() },
                        label = "tab_animation"
                    ) { tab ->
                        when (tab) {
                            0 -> HomeScreen(viewModel, onHeaderIconBounds = onHeaderIconBounds)
                            1 -> SearchScreen(viewModel)
                            2 -> LibraryScreen(viewModel)
                            3 -> RoomsScreen(viewModel)
                        }
                    }
                }
            }

            // Subtle bottom edge scrim behind floating glass dock (preserves live refraction of scrolling content)
            val dockFadeBase = if (isLite) ObsidianOled else ObsidianBase
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .height(148.dp)
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                Color.Transparent,
                                dockFadeBase.copy(alpha = 0.52f),
                                dockFadeBase.copy(alpha = 0.84f)
                            )
                        )
                    )
            )

            // Layer 2: Floating Liquid Glass Bottom Chrome (sits above captured backdrop & fade scrim)
            Column(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .navigationBarsPadding(),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                    // Melo Rooms Live Floating Pill with 6-digit code, listener count & sync status
                    if (roomSyncState.connected && roomSyncState.roomId.isNotBlank()) {
                        val primary = MaterialTheme.colorScheme.primary
                        LiquidGlassSurface(
                            isLiteMode = isLite,
                            tier = GlassTier.Chrome,
                            shape = RoundedCornerShape(20.dp),
                            cornerRadiusDp = 20.dp,
                            backdropGraphicsLayer = chromeBackdropGraphicsLayer,
                            modifier = Modifier
                                .padding(bottom = 8.dp)
                                .tactilePress(isLiteMode = isLite) {
                                    viewModel.currentTab.value = 3
                                }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(7.dp)
                                        .clip(CircleShape)
                                        .background(primary)
                                )
                                Spacer(modifier = Modifier.width(7.dp))
                                Text(
                                    text = "ROOM ${roomSyncState.roomId} • ${roomSyncState.membersCount} LISTENERS • ${if (roomSyncState.isHost) "HOSTING" else "SYNCED"}",
                                    color = primary,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    style = com.melopair.app.ui.theme.TabularNumStyle
                                )
                            }
                        }
                    }

                    // Liquid Glass Morph Bottom Chrome
                    AnimatedContent(
                        targetState = isBottomDockCollapsed && playerState.currentTrack != null,
                        transitionSpec = {
                            fadeIn(spring(dampingRatio = 0.78f, stiffness = Spring.StiffnessMediumLow)) togetherWith
                            fadeOut(spring(dampingRatio = 0.78f, stiffness = Spring.StiffnessMediumLow))
                        },
                        label = "dock_morph_transition"
                    ) { isCollapsed ->
                        if (isCollapsed) {
                            // Single compact floating bottom row: [Home Orb] [Compact Mini-Player Pill] [Search Orb]
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 8.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                // 1. [Home Orb]
                                LiquidGlassSurface(
                                    isLiteMode = isLite,
                                    tier = GlassTier.Chrome,
                                    shape = CircleShape,
                                    cornerRadiusDp = 24.dp,
                                    backdropGraphicsLayer = chromeBackdropGraphicsLayer,
                                    modifier = Modifier
                                        .size(48.dp)
                                        .tactilePress(isLiteMode = isLite) {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            viewModel.currentTab.value = 0
                                        }
                                ) {
                                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                        Icon(
                                            imageVector = Icons.Default.Home,
                                            contentDescription = "Home",
                                            tint = if (selectedTab == 0) MaterialTheme.colorScheme.primary else Color.White.copy(alpha = 0.85f),
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                }

                                // 2. [Compact Mini-Player Pill]
                                val track = playerState.currentTrack
                                LiquidGlassSurface(
                                    isLiteMode = isLite,
                                    tier = GlassTier.Chrome,
                                    shape = RoundedCornerShape(24.dp),
                                    cornerRadiusDp = 24.dp,
                                    backdropGraphicsLayer = chromeBackdropGraphicsLayer,
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(48.dp)
                                        .clickable {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            viewModel.isNowPlayingExpanded.value = true
                                        }
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .padding(horizontal = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        AsyncImage(
                                            model = track?.effectiveArtwork,
                                            contentDescription = track?.title,
                                            modifier = Modifier
                                                .size(32.dp)
                                                .clip(RoundedCornerShape(8.dp)),
                                            contentScale = ContentScale.Crop
                                        )
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = track?.title.orEmpty(),
                                                color = Color.White,
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Text(
                                                text = track?.artist.orEmpty(),
                                                color = Color(0xFFA1A1AA),
                                                fontSize = 10.sp,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        IconButton(
                                            onClick = {
                                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                viewModel.togglePlayPause()
                                            },
                                            modifier = Modifier.size(40.dp)
                                        ) {
                                            Icon(
                                                imageVector = if (playerState.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                                                contentDescription = "Play/Pause",
                                                tint = Color.White,
                                                modifier = Modifier.size(20.dp)
                                            )
                                        }
                                    }
                                }

                                // 3. [Search Orb]
                                LiquidGlassSurface(
                                    isLiteMode = isLite,
                                    tier = GlassTier.Chrome,
                                    shape = CircleShape,
                                    cornerRadiusDp = 24.dp,
                                    backdropGraphicsLayer = chromeBackdropGraphicsLayer,
                                    modifier = Modifier
                                        .size(48.dp)
                                        .tactilePress(isLiteMode = isLite) {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            viewModel.currentTab.value = 1
                                        }
                                ) {
                                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                        Icon(
                                            imageVector = Icons.Default.Search,
                                            contentDescription = "Search",
                                            tint = if (selectedTab == 1) MaterialTheme.colorScheme.primary else Color.White.copy(alpha = 0.85f),
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                }
                            }
                        } else {
                            // At rest / scrolling up: Floating Glass MiniPlayer + Floating Pill Bottom Nav
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                if (playerState.currentTrack != null) {
                                    MiniPlayer(
                                        playerState = playerState,
                                        onExpandClick = { viewModel.isNowPlayingExpanded.value = true },
                                        onPlayPauseClick = { viewModel.togglePlayPause() },
                                        onNextClick = { viewModel.nextTrack() },
                                        onPrevClick = { viewModel.previousTrack() },
                                        hasAvailableHandoff = availableDevices.isNotEmpty(),
                                        onHandoffClick = {
                                            val target = availableDevices.firstOrNull()?.deviceId
                                            if (target != null) {
                                                viewModel.handoffPlaybackTo(target)
                                            }
                                        },
                                        backdropGraphicsLayer = chromeBackdropGraphicsLayer
                                    )
                                    Spacer(modifier = Modifier.height(10.dp))
                                }

                                // 5. Floating Pill Bottom Navigation Dock (height = 62.dp, RoundedCornerShape(31.dp))
                                val dockShape = RoundedCornerShape(31.dp)
                                LiquidGlassSurface(
                                    isLiteMode = isLite,
                                    tier = GlassTier.Chrome,
                                    shape = dockShape,
                                    cornerRadiusDp = 31.dp,
                                    backdropGraphicsLayer = chromeBackdropGraphicsLayer,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(start = 20.dp, end = 20.dp, bottom = 12.dp)
                                        .height(62.dp)
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .padding(horizontal = 10.dp),
                                        horizontalArrangement = Arrangement.SpaceEvenly,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                    // Slot 1: Home
                                    Box(
                                        modifier = Modifier
                                            .size(48.dp)
                                            .clip(CircleShape)
                                            .background(if (selectedTab == 0) Color.White.copy(alpha = 0.10f) else Color.Transparent)
                                            .pressScale(pressedScale = 0.95f, isLiteMode = isLite) {
                                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                viewModel.currentTab.value = 0
                                            },
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                            Icon(
                                                imageVector = if (selectedTab == 0) Icons.Filled.Home else Icons.Outlined.Home,
                                                contentDescription = "Home",
                                                tint = if (selectedTab == 0) MaterialTheme.colorScheme.primary else Color.White.copy(alpha = 0.72f),
                                                modifier = Modifier.size(21.dp)
                                            )
                                            Text(
                                                text = "Home",
                                                color = if (selectedTab == 0) MaterialTheme.colorScheme.primary else Color.White.copy(alpha = 0.60f),
                                                fontSize = 9.sp,
                                                fontWeight = if (selectedTab == 0) FontWeight.SemiBold else FontWeight.Medium
                                            )
                                        }
                                    }

                                    // Slot 2: Search
                                    Box(
                                        modifier = Modifier
                                            .size(48.dp)
                                            .clip(CircleShape)
                                            .background(if (selectedTab == 1) Color.White.copy(alpha = 0.10f) else Color.Transparent)
                                            .pressScale(pressedScale = 0.95f, isLiteMode = isLite) {
                                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                viewModel.currentTab.value = 1
                                            },
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                            Icon(
                                                imageVector = if (selectedTab == 1) Icons.Filled.Search else Icons.Outlined.Search,
                                                contentDescription = "Search",
                                                tint = if (selectedTab == 1) MaterialTheme.colorScheme.primary else Color.White.copy(alpha = 0.72f),
                                                modifier = Modifier.size(21.dp)
                                            )
                                            Text(
                                                text = "Search",
                                                color = if (selectedTab == 1) MaterialTheme.colorScheme.primary else Color.White.copy(alpha = 0.60f),
                                                fontSize = 9.sp,
                                                fontWeight = if (selectedTab == 1) FontWeight.SemiBold else FontWeight.Medium
                                            )
                                        }
                                    }

                                    // Slot 3: Centered 46.dp Circular Album-Art Orb
                                    val orbBorderColor = if (playerState.currentTrack != null) MaterialTheme.colorScheme.primary else Color.White.copy(alpha = 0.30f)
                                    Box(
                                        modifier = Modifier
                                            .size(46.dp)
                                            .clip(CircleShape)
                                            .border(1.5.dp, orbBorderColor, CircleShape)
                                            .background(Color(0xFF14151E))
                                            .pressScale(pressedScale = 0.95f, isLiteMode = isLite) {
                                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                if (playerState.currentTrack != null) {
                                                    viewModel.isNowPlayingExpanded.value = true
                                                } else {
                                                    android.widget.Toast.makeText(
                                                        context,
                                                        "Tap any song to start playing",
                                                        android.widget.Toast.LENGTH_SHORT
                                                    ).show()
                                                }
                                            },
                                        contentAlignment = Alignment.Center
                                    ) {
                                        val orbArt = playerState.currentTrack?.effectiveArtwork
                                        if (!orbArt.isNullOrBlank()) {
                                            AsyncImage(
                                                model = coil.request.ImageRequest.Builder(context)
                                                    .data(orbArt)
                                                    .size(128)
                                                    .crossfade(true)
                                                    .build(),
                                                contentDescription = "Now Playing",
                                                contentScale = ContentScale.Crop,
                                                modifier = Modifier
                                                    .fillMaxSize()
                                                    .clip(CircleShape)
                                            )
                                        } else {
                                            Icon(
                                                imageVector = Icons.Default.MusicNote,
                                                contentDescription = "Now Playing",
                                                tint = Color.White.copy(alpha = 0.72f),
                                                modifier = Modifier.size(20.dp)
                                            )
                                        }
                                    }

                                    // Slot 4: Studio FX / Library
                                    Box(
                                        modifier = Modifier
                                            .size(48.dp)
                                            .clip(CircleShape)
                                            .background(if (selectedTab == 2) Color.White.copy(alpha = 0.10f) else Color.Transparent)
                                            .pressScale(pressedScale = 0.95f, isLiteMode = isLite) {
                                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                viewModel.currentTab.value = 2
                                            },
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                            Icon(
                                                imageVector = if (selectedTab == 2) Icons.Filled.LibraryMusic else Icons.Outlined.LibraryMusic,
                                                contentDescription = "Library",
                                                tint = if (selectedTab == 2) MaterialTheme.colorScheme.primary else Color.White.copy(alpha = 0.72f),
                                                modifier = Modifier.size(21.dp)
                                            )
                                            Text(
                                                text = "Library",
                                                color = if (selectedTab == 2) MaterialTheme.colorScheme.primary else Color.White.copy(alpha = 0.60f),
                                                fontSize = 9.sp,
                                                fontWeight = if (selectedTab == 2) FontWeight.SemiBold else FontWeight.Medium
                                            )
                                        }
                                    }

                                    // Slot 5: Melo Rooms
                                    Box(
                                        modifier = Modifier
                                            .size(48.dp)
                                            .clip(CircleShape)
                                            .background(if (selectedTab == 3) Color.White.copy(alpha = 0.10f) else Color.Transparent)
                                            .pressScale(pressedScale = 0.95f, isLiteMode = isLite) {
                                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                viewModel.currentTab.value = 3
                                            },
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                            Icon(
                                                imageVector = if (selectedTab == 3) Icons.Filled.Groups else Icons.Outlined.Groups,
                                                contentDescription = "Rooms",
                                                tint = if (selectedTab == 3) MaterialTheme.colorScheme.primary else Color.White.copy(alpha = 0.72f),
                                                modifier = Modifier.size(21.dp)
                                            )
                                            Text(
                                                text = "Rooms",
                                                color = if (selectedTab == 3) MaterialTheme.colorScheme.primary else Color.White.copy(alpha = 0.60f),
                                                fontSize = 9.sp,
                                                fontWeight = if (selectedTab == 3) FontWeight.SemiBold else FontWeight.Medium
                                            )
                                        }
                                    }
                                    }
                                }
                            }
                        }
                    }
            }

        // Full Screen Now Playing Sheet
        if (isExpanded && playerState.currentTrack != null) {
            val lyricSettings by viewModel.settingsRepository.settings.collectAsState()
            val playlists by viewModel.playlists.collectAsState()
            NowPlayingSheet(
                playerState = playerState,
                isLiked = isCurrentLiked,
                onDismiss = { viewModel.isNowPlayingExpanded.value = false },
                onPlayPauseClick = { viewModel.togglePlayPause() },
                onNextClick = { viewModel.nextTrack() },
                onPrevClick = { viewModel.previousTrack() },
                onShuffleToggle = { viewModel.toggleQueueShuffle() },
                onRepeatToggle = { viewModel.toggleRepeatMode() },
                onAddToQueue = { viewModel.addToUpNext(it) },
                onSeek = { viewModel.seekTo(it) },
                onCrossfadeChanged = { viewModel.setCrossfadeSeconds(it) },
                onPresetSelected = { viewModel.setPreset(it) },
                onBassBoostChanged = { viewModel.setBassBoost(it) },
                onSurround3DChanged = { viewModel.setSurround3D(it) },
                on8DOrbitToggle = { viewModel.toggle8DOrbit() },
                onBoom3dToggle = { viewModel.setBoom3dActive(it) },
                onBoom3dWidthChange = { viewModel.setBoom3dWidth(it) },
                onBoom3dElevationChange = { viewModel.setBoom3dElevation(it) },
                onBoom3dSubBassToggle = { enabled, gain -> viewModel.setBoom3dSubBass(enabled, gain) },
                onBoom3dFidelityToggle = { enabled, gain -> viewModel.setBoom3dFidelity(enabled, gain) },
                onBoom3dRoomToggle = { enabled, mix -> viewModel.setBoom3dRoom(enabled, mix) },
                onBoom3dNightModeToggle = { viewModel.setBoom3dNightMode(it) },
                onBoom3dProfileSelect = { viewModel.setBoom3dProfile(it) },
                onLiteModeToggle = { viewModel.toggleLiteMode() },
                onLikeToggle = { viewModel.toggleLike(it) },
                onDownloadToggle = { viewModel.toggleDownload(it) },
                onNudgeLyrics = { viewModel.nudgeLyrics(it) },
                onSeekToLyric = { viewModel.seekToLyric(it) },
                onQueueTrackClick = { viewModel.playFromQueueIndex(it) },
                onQueueMove = { from, to -> viewModel.moveQueueItem(from, to) },
                onDislikeTrack = { viewModel.dislikeTrack(it) },
                onPaceLockToggle = {
                    viewModel.setPaceLockEnabled(!playerState.paceLockEnabled)
                },
                onLyricLoopSet = { startSec, endSec ->
                    viewModel.setLyricLoop((startSec * 1000).toLong(), (endSec * 1000).toLong())
                },
                onClearLoop = { viewModel.clearLyricLoop() },
                onEnergyArcSort = { viewModel.applyEnergyArc(it) },
                onEqualizerBandChanged = { band, gain -> viewModel.setEqualizerBand(band, gain) },
                onFxEnabledChanged = { viewModel.setFxEnabled(it) },
                lyricEmojisEnabled = lyricSettings.lyricMoodEmojis,
                vinylSpinEnabled = lyricSettings.vinylSpinAnimation,
                playlists = playlists,
                onAddToPlaylist = { playlistId, t -> viewModel.addTrackToPlaylist(playlistId, t) }
            )
        }

        // Boom 3D Audio Engine Modal Bottom Sheet (accessible from Home header shortcut)
        if (isBoom3dSheetOpen) {
            Boom3dAudioSheet(
                playerState = playerState,
                onDismiss = { viewModel.isBoom3dSheetVisible.value = false },
                onLiteModeToggle = { viewModel.toggleLiteMode() },
                on8DOrbitToggle = { viewModel.toggle8DOrbit() },
                onBoom3dToggle = { viewModel.setBoom3dActive(it) },
                onBoom3dWidthChange = { viewModel.setBoom3dWidth(it) },
                onBoom3dElevationChange = { viewModel.setBoom3dElevation(it) },
                onBoom3dSubBassToggle = { enabled, gain -> viewModel.setBoom3dSubBass(enabled, gain) },
                onBoom3dFidelityToggle = { enabled, gain -> viewModel.setBoom3dFidelity(enabled, gain) },
                onBoom3dRoomToggle = { enabled, mix -> viewModel.setBoom3dRoom(enabled, mix) },
                onBoom3dNightModeToggle = { viewModel.setBoom3dNightMode(it) },
                onBoom3dProfileSelect = { viewModel.setBoom3dProfile(it) },
                onPresetSelected = { viewModel.setPreset(it) },
                onEqualizerBandChanged = { band, gain -> viewModel.setEqualizerBand(band, gain) },
                onFxEnabledChanged = { viewModel.setFxEnabled(it) },
                onCrossfadeChanged = { viewModel.setCrossfadeSeconds(it) }
            )
        }

        if (isSettingsVisible) {
            com.melopair.app.ui.screens.SettingsScreen(
                viewModel = viewModel,
                onClose = { viewModel.isSettingsSheetVisible.value = false }
            )
        }

        // Bring Your Taste import sheet
        val tasteState by viewModel.tasteImportState.collectAsState()
        val innerTubeConnected by viewModel.isInnerTubeConnected.collectAsState()
        val showInnerTubeLogin by viewModel.isInnerTubeLoginVisible.collectAsState()
        if (tasteState.isSheetVisible) {
            TasteImportSheet(
                state = tasteState,
                lastFmAvailable = BuildConfig.LASTFM_API_KEY.isNotBlank(),
                onDismiss = { viewModel.dismissTasteImport() },
                onPickTakeout = { viewModel.importTakeout(it) },
                onImportLastFm = { viewModel.importLastFm(it) },
                spotifyAvailable = BuildConfig.SPOTIFY_CLIENT_ID.isNotBlank(),
                onConnectSpotify = { viewModel.connectSpotify() },
                innerTubeEnabled = BuildConfig.ENABLE_INNERTUBE_IMPORT,
                innerTubeConnected = innerTubeConnected,
                onInnerTubeAction = { viewModel.innerTubeAction() },
                onDisconnectInnerTube = { viewModel.disconnectInnerTube() },
                onAcceptMatch = { viewModel.acceptTasteMatch(it) },
                onRejectMatch = { viewModel.rejectTasteMatch(it) },
                onDelete = { viewModel.deleteImportedTaste() }
            )
        }

        if (showInnerTubeLogin) {
            InnerTubeLoginSheet(
                onDismiss = { viewModel.dismissInnerTubeLogin() },
                onConnected = { cookie, visitor -> viewModel.completeInnerTubeLogin(cookie, visitor) }
            )
        }

        val updateState by viewModel.updateState.collectAsState()
        val isForceUpdate by viewModel.isForceUpdate.collectAsState()
        val downloadSizeText by viewModel.downloadSizeText.collectAsState()
        if (updateState.hasUpdate && (!updateState.isDismissed || isForceUpdate)) {
            com.melopair.app.ui.components.UpdateBottomSheet(
                updateState = updateState,
                isForceUpdate = isForceUpdate,
                downloadSizeText = downloadSizeText,
                onUpdateNow = { viewModel.downloadAndInstallUpdate() },
                onDismiss = { viewModel.dismissUpdateBanner() }
            )
        }
        }
    }
}
