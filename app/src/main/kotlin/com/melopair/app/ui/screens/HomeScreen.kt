package com.melopair.app.ui.screens

import android.graphics.drawable.BitmapDrawable
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Casino
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Contrast
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.palette.graphics.Palette
import coil.Coil
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.melopair.app.model.Track
import com.melopair.app.ui.MeloPairViewModel
import com.melopair.app.ui.components.TrackItemRow
import com.melopair.app.ui.components.formatTrackTitle
import com.melopair.app.ui.theme.GlassCardBorder
import com.melopair.app.ui.theme.GlassCardFill
import com.melopair.app.ui.components.GlassTier
import com.melopair.app.ui.components.LiquidGlassSurface
import com.melopair.app.ui.theme.meloGlassSurface
import com.melopair.app.ui.theme.pressScale
import com.melopair.app.ui.theme.tactilePress
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    viewModel: MeloPairViewModel,
    modifier: Modifier = Modifier,
    onHeaderIconBounds: (androidx.compose.ui.geometry.Rect) -> Unit = {}
) {
    val pickedTracks by viewModel.homePicked.collectAsState()
    val trendingTracks by viewModel.homeTrending.collectAsState()
    val newReleases by viewModel.homeNewReleases.collectAsState()
    val homeFeedState by viewModel.homeFeedState.collectAsState()
    val historyTracks by viewModel.historyTracks.collectAsState()
    val playerState by viewModel.playerUiState.collectAsState()
    val likedTracks by viewModel.likedTracks.collectAsState()
    val downloadedTracks by viewModel.downloadedTracks.collectAsState()
    val updateState by viewModel.updateState.collectAsState()
    val selectedMood by viewModel.selectedMoodChip.collectAsState()
    val isRefreshing by viewModel.isHomeRefreshing.collectAsState()

    val isLite = playerState.isLiteMode
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current

    val likedIds = remember(likedTracks) { likedTracks.map { it.effectiveId }.toSet() }
    val downloadedIds = remember(downloadedTracks) { downloadedTracks.map { it.effectiveId }.toSet() }

    // Dynamic Ambient Glow extraction via AndroidX Palette
    var dominantColor by remember { mutableStateOf(Color(0xFFFA2D48)) }
    LaunchedEffect(playerState.currentTrack?.effectiveArtwork) {
        val artUrl = playerState.currentTrack?.effectiveArtwork
        if (!artUrl.isNullOrBlank()) {
            withContext(Dispatchers.IO) {
                runCatching {
                    val loader = Coil.imageLoader(context)
                    val req = ImageRequest.Builder(context)
                        .data(artUrl)
                        .allowHardware(false)
                        .size(120, 120)
                        .build()
                    val result = loader.execute(req)
                    val bitmap = (result.drawable as? BitmapDrawable)?.bitmap
                    if (bitmap != null) {
                        val palette = Palette.from(bitmap).generate()
                        val rgb = palette.dominantSwatch?.rgb
                            ?: palette.vibrantSwatch?.rgb
                            ?: palette.mutedSwatch?.rgb
                        if (rgb != null) {
                            withContext(Dispatchers.Main) {
                                dominantColor = Color(rgb)
                            }
                        }
                    }
                }
            }
        }
    }

    val ambientColor by animateColorAsState(
        targetValue = dominantColor,
        animationSpec = tween(durationMillis = 700),
        label = "ambient_glow_anim"
    )

    // Scroll collapse morph controller for floating bottom dock
    val nestedScrollConnection = remember {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (available.y < -12f) {
                    viewModel.isBottomDockCollapsed.value = true
                } else if (available.y > 12f) {
                    viewModel.isBottomDockCollapsed.value = false
                }
                return Offset.Zero
            }
        }
    }

    val primary = MaterialTheme.colorScheme.primary
    val onPrimary = MaterialTheme.colorScheme.onPrimary

    // Snapshot historyTracks for Home shelves so tapping a song to play does not immediately
    // reshuffle or remove items from the feed under the user's finger.
    var feedHistorySnapshot by remember { mutableStateOf(historyTracks) }
    LaunchedEffect(isRefreshing) {
        if (!isRefreshing && historyTracks.isNotEmpty()) {
            feedHistorySnapshot = historyTracks
        }
    }
    LaunchedEffect(historyTracks) {
        if (feedHistorySnapshot.isEmpty() && historyTracks.isNotEmpty()) {
            feedHistorySnapshot = historyTracks
        }
    }

    // Shelf 1: Quick Picks / Hero carousel
    val heroTracks = remember(homeFeedState, feedHistorySnapshot, pickedTracks, trendingTracks) {
        homeFeedState.quickPicks.ifEmpty {
            (feedHistorySnapshot.take(4) + pickedTracks.take(4) + trendingTracks.take(4))
                .distinctBy { it.effectiveId }
                .ifEmpty { trendingTracks.take(6) }
        }
    }
    val heroIds = remember(heroTracks) { heroTracks.map { it.effectiveId }.toSet() }

    // Shelf 2: Speed Dial / Listen Again (17 tracks for 2x 3x3 pages + Surprise tile), deduplicated against Shelf 1
    val speedDialTracks = remember(homeFeedState, feedHistorySnapshot, pickedTracks, trendingTracks, heroIds) {
        if (homeFeedState.speedDial.isNotEmpty()) {
            homeFeedState.speedDial.filter { it.effectiveId !in heroIds }
        } else {
            (feedHistorySnapshot + pickedTracks + trendingTracks)
                .distinctBy { it.effectiveId }
                .filter { it.effectiveId !in heroIds }
                .take(17)
        }
    }
    val speedDialIds = remember(speedDialTracks) { speedDialTracks.map { it.effectiveId }.toSet() }
    val mixAndDiscoverIds = remember(homeFeedState) {
        (homeFeedState.dailyMixes.flatMap { it.tracks } + homeFeedState.discoverWeekly)
            .map { it.effectiveId }
            .toSet()
    }

    // Shelf 5: Trending Now, deduplicated against all personalized shelves above
    val dedupedTrendingTracks = remember(homeFeedState, trendingTracks, pickedTracks, heroIds, speedDialIds, mixAndDiscoverIds) {
        val base = (homeFeedState.trendingNow + trendingTracks).distinctBy { it.effectiveId }
        val filtered = base.filter {
            val id = it.effectiveId
            id !in heroIds && id !in speedDialIds && id !in mixAndDiscoverIds
        }
        if (filtered.isNotEmpty()) filtered
        else base.ifEmpty { pickedTracks }
    }

    // Long-press target for hero / Quick Picks cards; one shared queue sheet for the feed.
    var queueSheetTrack by remember { mutableStateOf<Track?>(null) }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(if (isLite) Color(0xFF000000) else Color.Transparent)
    ) {
        // Subtle Dynamic Radial Ambient Glow at top of Home Screen
        if (!isLite) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(260.dp)
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                ambientColor.copy(alpha = 0.18f),
                                Color.Transparent
                            ),
                            startY = 0f,
                            endY = 700f
                        )
                    )
            )
        }

        PullToRefreshBox(
            isRefreshing = isRefreshing,
            onRefresh = { viewModel.refreshHome() },
            modifier = Modifier.fillMaxSize()
        ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .nestedScroll(nestedScrollConnection),
            contentPadding = PaddingValues(top = 10.dp, bottom = 224.dp)
        ) {
            // 1. Floating Glass Top Header Pill
            item {
                val headerShape = RoundedCornerShape(28.dp)
                LiquidGlassSurface(
                    isLiteMode = isLite,
                    tier = GlassTier.Chrome,
                    shape = headerShape,
                    cornerRadiusDp = 28.dp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        // Coral-Crimson M badge + bold MeloPair title
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.pressScale(pressedScale = 0.95f, isLiteMode = isLite) {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            }
                        ) {
                            androidx.compose.foundation.Image(
                                painter = androidx.compose.ui.res.painterResource(com.melopair.app.R.drawable.ic_melopair_logo),
                                contentDescription = "MeloPair",
                                modifier = Modifier
                                    .size(30.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .onGloballyPositioned { onHeaderIconBounds(it.boundsInRoot()) }
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Text(
                                text = "MeloPair",
                                color = Color.White,
                                fontSize = 19.sp,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = (-0.5).sp
                            )
                        }

                        // 4 clean circular glass icon buttons on the right
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            // 1. Photo-Glass / Pure OLED Quick Toggle
                            Box(
                                modifier = Modifier
                                    .size(36.dp)
                                    .clip(CircleShape)
                                    .background(if (isLite) Color(0xFF1A1A20) else Color.White.copy(alpha = 0.08f))
                                    .border(1.dp, if (isLite) Color(0xFF242429) else Color.White.copy(alpha = 0.14f), CircleShape)
                                    .pressScale(pressedScale = 0.95f, isLiteMode = isLite) {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        viewModel.toggleLiteMode()
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = if (isLite) Icons.Default.Contrast else Icons.Default.AutoAwesome,
                                    contentDescription = if (isLite) "Pure OLED Mode" else "Photo-Glass Mode",
                                    tint = if (!isLite) primary else Color.White.copy(alpha = 0.85f),
                                    modifier = Modifier.size(17.dp)
                                )
                            }

                            // 2. Boom 3D FX Shortcut
                            Box(
                                modifier = Modifier
                                    .size(36.dp)
                                    .clip(CircleShape)
                                    .background(if (isLite) Color(0xFF1A1A20) else Color.White.copy(alpha = 0.08f))
                                    .border(
                                        1.dp,
                                        if (playerState.boom3dActive) primary.copy(alpha = 0.55f) else if (isLite) Color(0xFF242429) else Color.White.copy(alpha = 0.14f),
                                        CircleShape
                                    )
                                    .pressScale(pressedScale = 0.95f, isLiteMode = isLite) {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        viewModel.isBoom3dSheetVisible.value = true
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.GraphicEq,
                                    contentDescription = "Boom 3D FX",
                                    tint = if (playerState.boom3dActive) primary else Color.White.copy(alpha = 0.85f),
                                    modifier = Modifier.size(17.dp)
                                )
                            }

                            // 3. Melo Rooms
                            Box(
                                modifier = Modifier
                                    .size(36.dp)
                                    .clip(CircleShape)
                                    .background(if (isLite) Color(0xFF1A1A20) else Color.White.copy(alpha = 0.08f))
                                    .border(1.dp, if (isLite) Color(0xFF242429) else Color.White.copy(alpha = 0.14f), CircleShape)
                                    .pressScale(pressedScale = 0.95f, isLiteMode = isLite) {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        viewModel.currentTab.value = 3
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Groups,
                                    contentDescription = "Melo Rooms",
                                    tint = Color.White.copy(alpha = 0.85f),
                                    modifier = Modifier.size(17.dp)
                                )
                            }

                            // 4. Settings
                            val hasUpdate = updateState.hasUpdate
                            Box(
                                modifier = Modifier
                                    .size(36.dp)
                                    .clip(CircleShape)
                                    .background(if (isLite) Color(0xFF1A1A20) else Color.White.copy(alpha = 0.08f))
                                    .border(
                                        if (hasUpdate) 1.5.dp else 1.dp,
                                        if (hasUpdate) primary else if (isLite) Color(0xFF242429) else Color.White.copy(alpha = 0.14f),
                                        CircleShape
                                    )
                                    .pressScale(pressedScale = 0.95f, isLiteMode = isLite) {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        viewModel.isSettingsSheetVisible.value = true
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Settings,
                                    contentDescription = "Settings",
                                    tint = if (hasUpdate) primary else Color.White.copy(alpha = 0.85f),
                                    modifier = Modifier.size(17.dp)
                                )
                            }
                        }
                    }
                }
            }

            // Dismissible In-App GitHub Releases Update Banner
            if (updateState.hasUpdate && !updateState.isDismissed) {
                item {
                    LiquidGlassSurface(
                        isLiteMode = isLite,
                        tier = GlassTier.Card,
                        shape = RoundedCornerShape(20.dp),
                        cornerRadiusDp = 20.dp,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 6.dp)
                    ) {
                        Column(modifier = Modifier.padding(14.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Box(
                                        modifier = Modifier
                                            .size(8.dp)
                                            .clip(CircleShape)
                                            .background(primary)
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = "UPDATE AVAILABLE • ${updateState.latestVersion}",
                                        color = primary,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        fontFamily = FontFamily.Monospace
                                    )
                                }
                                IconButton(
                                    onClick = { viewModel.dismissUpdateBanner() },
                                    modifier = Modifier.size(24.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Close,
                                        contentDescription = "Dismiss",
                                        tint = Color(0xFFA1A1AA),
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = updateState.releaseTitle.ifBlank { "New MeloPair update with studio audio engine & UI enhancements." },
                                color = Color.White,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium
                            )

                            if (updateState.isDownloading) {
                                Spacer(modifier = Modifier.height(8.dp))
                                LinearProgressIndicator(
                                    progress = { updateState.downloadProgress },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(4.dp)
                                        .clip(RoundedCornerShape(2.dp)),
                                    color = primary,
                                    trackColor = Color(0x33FFFFFF)
                                )
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = "Downloading update: ${(updateState.downloadProgress * 100).toInt()}%",
                                    color = Color(0xFFA1A1AA),
                                    fontSize = 11.sp
                                )
                            }

                            Spacer(modifier = Modifier.height(10.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(primary)
                                        .tactilePress(isLiteMode = isLite) {
                                            viewModel.downloadAndInstallUpdate()
                                        }
                                        .padding(horizontal = 14.dp, vertical = 7.dp)
                                ) {
                                    Text(
                                        text = if (updateState.isDownloading) "Downloading..." else "Update Now",
                                        color = onPrimary,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }

                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(Color.White.copy(alpha = 0.08f))
                                        .tactilePress(isLiteMode = isLite) {
                                            viewModel.openUpdateUrl()
                                        }
                                        .padding(horizontal = 14.dp, vertical = 7.dp)
                                ) {
                                    Text("Download Link", color = Color.White.copy(alpha = 0.85f), fontSize = 12.sp)
                                }
                            }
                        }
                    }
                }
            }

            // 2. Continue Listening - one tap back into the last (or current) track
            val continueTrack = playerState.currentTrack ?: feedHistorySnapshot.firstOrNull()
            if (continueTrack != null) {
                item(key = "continue_listening") {
                    com.melopair.app.ui.components.LiquidGlassSurface(
                        isLiteMode = isLite,
                        shape = RoundedCornerShape(18.dp),
                        cornerRadiusDp = 18.dp,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 6.dp)
                            .combinedClickable(
                                onClick = {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    viewModel.playTrack(continueTrack)
                                },
                                onLongClick = { queueSheetTrack = continueTrack }
                            )
                    ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        AsyncImage(
                            model = continueTrack.effectiveArtwork,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .size(52.dp)
                                .clip(RoundedCornerShape(12.dp))
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "CONTINUE LISTENING",
                                color = Color(0xFF71717A),
                                fontSize = 9.sp,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 1.sp
                            )
                            Text(
                                text = continueTrack.title,
                                color = Color.White,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = continueTrack.artist,
                                color = Color(0xFFA1A1AA),
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .clip(CircleShape)
                                .background(primary),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.PlayArrow,
                                contentDescription = "Resume",
                                tint = onPrimary,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                    }
                }
            }

            // 3. Mood Filter Pills (active: primary + onPrimary SemiBold; inactive: LiquidGlassSurface Subtle)
            item {
                val moodChips = listOf("Energize", "Relax", "Workout", "Commute", "Focus", "Party")
                Spacer(modifier = Modifier.height(10.dp))
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 20.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(moodChips, key = { it }, contentType = { "mood_chip" }) { mood ->
                        val isSelected = selectedMood == mood
                        if (isSelected) {
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(50))
                                    .background(primary)
                                    .border(1.dp, primary, RoundedCornerShape(50))
                                    .pressScale(pressedScale = 0.95f, isLiteMode = isLite) {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        viewModel.onMoodChipSelected(null)
                                    }
                                    .padding(horizontal = 16.dp, vertical = 8.dp)
                            ) {
                                Text(
                                    text = mood,
                                    color = onPrimary,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        } else {
                            LiquidGlassSurface(
                                isLiteMode = isLite,
                                tier = GlassTier.Subtle,
                                shape = RoundedCornerShape(50),
                                cornerRadiusDp = 20.dp,
                                modifier = Modifier.pressScale(pressedScale = 0.95f, isLiteMode = isLite) {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    viewModel.onMoodChipSelected(mood)
                                }
                            ) {
                                Text(
                                    text = mood,
                                    color = Color.White.copy(alpha = 0.85f),
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                                )
                            }
                        }
                    }
                }
            }

            // 3. Featured Hero Card (176.dp height, RoundedCornerShape(24.dp), 1.dp white@15% border)
            if (heroTracks.isNotEmpty()) {
                item {
                    Spacer(modifier = Modifier.height(18.dp))
                    val heroPagerState = rememberPagerState(pageCount = { heroTracks.size })

                    HorizontalPager(
                        state = heroPagerState,
                        contentPadding = PaddingValues(start = 20.dp, end = 64.dp),
                        pageSpacing = 12.dp,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(176.dp)
                    ) { page ->
                        val track = heroTracks[page]
                        val (cleanHeroTitle, _) = remember(track.title) { formatTrackTitle(track.title) }
                        val isTrackPlaying = track.effectiveId == playerState.currentTrack?.effectiveId && playerState.isPlaying

                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .clip(RoundedCornerShape(16.dp))
                                .background(if (isLite) Color(0xFF101013) else GlassCardFill)
                                .border(
                                    1.dp,
                                    if (isLite) Color(0xFF242429) else Color.White.copy(alpha = 0.15f),
                                    RoundedCornerShape(16.dp)
                                )
                                .pressScale(pressedScale = 0.95f, isLiteMode = isLite, onLongClick = { queueSheetTrack = track }) {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    viewModel.playTrack(track)
                                }
                        ) {
                            AsyncImage(
                                model = ImageRequest.Builder(context)
                                    .data(track.effectiveArtwork)
                                    .size(512)
                                    .crossfade(true)
                                    .build(),
                                contentDescription = track.title,
                                modifier = Modifier.fillMaxSize(),
                                contentScale = ContentScale.Crop
                            )

                            // Bottom dark gradient scrim
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(
                                        Brush.verticalGradient(
                                            colors = listOf(
                                                Color.Transparent,
                                                Color.Black.copy(alpha = 0.30f),
                                                Color.Black.copy(alpha = 0.86f)
                                            )
                                        )
                                    )
                            )

                            // "FEATURED PICK" glass badge top-left
                            Box(
                                modifier = Modifier
                                    .align(Alignment.TopStart)
                                    .padding(14.dp)
                                    .clip(RoundedCornerShape(50))
                                    .background(if (isLite) Color(0xCC101013) else GlassCardFill)
                                    .border(1.dp, Color.White.copy(alpha = 0.18f), RoundedCornerShape(50))
                                    .padding(horizontal = 10.dp, vertical = 4.dp)
                            ) {
                                Text(
                                    text = "FEATURED PICK",
                                    color = Color.White,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    letterSpacing = 0.8.sp
                                )
                            }

                            // Crisp Title & Artist bottom-left
                            Column(
                                modifier = Modifier
                                    .align(Alignment.BottomStart)
                                    .padding(start = 16.dp, end = 68.dp, bottom = 14.dp)
                            ) {
                                Text(
                                    text = cleanHeroTitle,
                                    color = Color.White,
                                    fontSize = 17.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(
                                    text = track.artist,
                                    color = Color.White.copy(alpha = 0.72f),
                                    fontSize = 13.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }

                            // 40.dp primary circular Play button bottom-right
                            Box(
                                modifier = Modifier
                                    .align(Alignment.BottomEnd)
                                    .padding(14.dp)
                                    .size(40.dp)
                                    .clip(CircleShape)
                                    .background(primary),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = if (isTrackPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                                    contentDescription = if (isTrackPlaying) "Pause" else "Play",
                                    tint = onPrimary,
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                        }
                    }
                }
            }

            // 4. Section: 3x3 Speed Dial Quick-Play Grid
            if (speedDialTracks.isNotEmpty()) {
                item {
                    Spacer(modifier = Modifier.height(28.dp))
                    Text(
                        text = "QUICK PICKS",
                        color = Color(0xFFA1A1AA),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.2.sp,
                        modifier = Modifier.padding(horizontal = 20.dp)
                    )
                    Spacer(modifier = Modifier.height(12.dp))

                    val speedDialPagerState = rememberPagerState(pageCount = { 2 })

                    HorizontalPager(
                        state = speedDialPagerState,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp)
                    ) { page ->
                        // 9 items per page (3 rows x 3 columns)
                        val pageOffset = page * 9
                        Column(
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            for (row in 0 until 3) {
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    for (col in 0 until 3) {
                                        val slotIndex = row * 3 + col
                                        val trackIndex = pageOffset + slotIndex

                                        // Slot 8 (Tile 9) on Page 0 is the Surprise Dice Tile
                                        if (page == 0 && slotIndex == 8) {
                                            Box(
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .aspectRatio(1f)
                                                    .clip(RoundedCornerShape(12.dp))
                                                    .background(Color.White.copy(alpha = 0.06f))
                                                    .background(
                                                        Brush.radialGradient(
                                                            colors = listOf(
                                                                Color(0xFFFF784E).copy(alpha = 0.28f),
                                                                Color.Transparent
                                                            )
                                                        )
                                                    )
                                                    .border(1.dp, Color.White.copy(alpha = 0.10f), RoundedCornerShape(12.dp))
                                                    .pressScale(pressedScale = 0.95f, isLiteMode = isLite) {
                                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                        viewModel.playSurpriseShuffle()
                                                    },
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Column(
                                                    horizontalAlignment = Alignment.CenterHorizontally,
                                                    verticalArrangement = Arrangement.Center
                                                ) {
                                                    Icon(
                                                        imageVector = Icons.Default.Casino,
                                                        contentDescription = "Surprise Shuffle",
                                                        tint = Color(0xFFFF784E),
                                                        modifier = Modifier.size(26.dp)
                                                    )
                                                    Spacer(modifier = Modifier.height(4.dp))
                                                    Text(
                                                        text = "Surprise",
                                                        color = Color.White,
                                                        fontSize = 11.sp,
                                                        fontWeight = FontWeight.Bold
                                                    )
                                                }
                                            }
                                        } else {
                                            val track = speedDialTracks.getOrNull(trackIndex)
                                            if (track != null) {
                                                val (cleanTileTitle, _) = remember(track.title) { formatTrackTitle(track.title) }
                                                val isActiveTrack = track.effectiveId == playerState.currentTrack?.effectiveId
                                                val tileShape = RoundedCornerShape(12.dp)
                                                Box(
                                                    modifier = Modifier
                                                        .weight(1f)
                                                        .aspectRatio(1f)
                                                        .clip(tileShape)
                                                        .background(if (isLite) Color(0xFF101013) else GlassCardFill)
                                                        .border(
                                                            if (isActiveTrack) 1.5.dp else 1.dp,
                                                            if (isActiveTrack) primary
                                                            else if (isLite) Color(0xFF242429)
                                                            else GlassCardBorder,
                                                            tileShape
                                                        )
                                                        .pressScale(pressedScale = 0.95f, isLiteMode = isLite, onLongClick = { queueSheetTrack = track }) {
                                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                            viewModel.playTrack(track)
                                                        }
                                                ) {
                                                    AsyncImage(
                                                        model = ImageRequest.Builder(context)
                                                            .data(track.effectiveArtwork)
                                                            .size(256)
                                                            .crossfade(true)
                                                            .build(),
                                                        contentDescription = cleanTileTitle,
                                                        modifier = Modifier.fillMaxSize(),
                                                        contentScale = ContentScale.Crop
                                                    )

                                                    // Clean bottom scrim + 11.sp Bold title
                                                    Box(
                                                        modifier = Modifier
                                                            .fillMaxSize()
                                                            .background(
                                                                Brush.verticalGradient(
                                                                    0.40f to Color.Transparent,
                                                                    1.0f to Color.Black.copy(alpha = 0.80f)
                                                                )
                                                            )
                                                    )

                                                    Text(
                                                        text = cleanTileTitle,
                                                        color = Color.White,
                                                        fontSize = 11.sp,
                                                        fontWeight = FontWeight.Bold,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis,
                                                        modifier = Modifier
                                                            .align(Alignment.BottomStart)
                                                            .padding(horizontal = 8.dp, vertical = 7.dp)
                                                    )
                                                }
                                            } else {
                                                Spacer(modifier = Modifier.weight(1f))
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // Pagination dots below 3x3 grid
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        repeat(2) { dotIndex ->
                            val isCurrentPage = speedDialPagerState.currentPage == dotIndex
                            Box(
                                modifier = Modifier
                                    .padding(horizontal = 3.dp)
                                    .height(5.dp)
                                    .width(if (isCurrentPage) 16.dp else 5.dp)
                                    .clip(CircleShape)
                                    .background(if (isCurrentPage) Color.White else Color.White.copy(alpha = 0.25f))
                            )
                        }
                    }
                }
            }

            // 5. Section: New Releases Row (Borderless 16dp rounded square covers + Marquee)
            if (newReleases.isNotEmpty()) {
                item {
                    Spacer(modifier = Modifier.height(28.dp))
                    Text(
                        text = "NEW RELEASES",
                        color = Color(0xFFA1A1AA),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.2.sp,
                        modifier = Modifier.padding(horizontal = 20.dp)
                    )
                    Spacer(modifier = Modifier.height(12.dp))

                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 20.dp),
                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        items(
                            items = newReleases.take(12),
                            key = { "nr_${it.effectiveId.ifBlank { it.title }}" },
                            contentType = { "release_card" }
                        ) { track ->
                            val isTrackPlaying = track.effectiveId == playerState.currentTrack?.effectiveId && playerState.isPlaying
                            Column(
                                modifier = Modifier
                                    .width(136.dp)
                                    .combinedClickable(
                                        onClick = {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            viewModel.playTrack(track)
                                        },
                                        onLongClick = { queueSheetTrack = track }
                                    )
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(136.dp)
                                        .clip(RoundedCornerShape(16.dp))
                                        .background(if (isLite) Color(0xFF101013) else Color.White.copy(alpha = 0.06f))
                                        .border(
                                            1.dp,
                                            if (isLite) Color(0xFF242429) else Color.White.copy(alpha = 0.12f),
                                            RoundedCornerShape(16.dp)
                                        )
                                ) {
                                    AsyncImage(
                                        model = ImageRequest.Builder(context)
                                            .data(track.effectiveArtwork)
                                            .size(272)
                                            .crossfade(true)
                                            .build(),
                                        contentDescription = track.title,
                                        modifier = Modifier.fillMaxSize(),
                                        contentScale = ContentScale.Crop
                                    )

                                    // Small translucent dark circular Play badge in bottom-right corner
                                    Box(
                                        modifier = Modifier
                                            .align(Alignment.BottomEnd)
                                            .padding(8.dp)
                                            .size(28.dp)
                                            .clip(CircleShape)
                                            .background(
                                                if (isTrackPlaying) primary else Color.Black.copy(alpha = 0.6f)
                                            ),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.PlayArrow,
                                            contentDescription = null,
                                            tint = if (isTrackPlaying) onPrimary else Color.White,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                }

                                Spacer(modifier = Modifier.height(8.dp))
                                val (cleanReleaseTitle, _) = remember(track.title) { formatTrackTitle(track.title) }
                                Text(
                                    text = cleanReleaseTitle,
                                    color = Color.White,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    modifier = Modifier.basicMarquee()
                                )
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(
                                    text = track.artist,
                                    color = Color(0xFFA1A1AA),
                                    fontSize = 11.sp,
                                    maxLines = 1,
                                    modifier = Modifier.basicMarquee()
                                )
                            }
                        }
                    }
                }
            }

            // 5b. Section: Discover Weekly / New For You (100% Unseen Discovery Engine)
            if (homeFeedState.discoverWeekly.isNotEmpty()) {
                item(key = "discover_weekly_shelf") {
                    Spacer(modifier = Modifier.height(28.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "DISCOVER NEW FOR YOU",
                                color = Color(0xFFFF784E),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 1.2.sp
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = homeFeedState.discoverSubtitle,
                                color = Color(0xFFA1A1AA),
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(Color(0x26FF784E))
                                .border(1.dp, Color(0x59FF784E), RoundedCornerShape(50))
                                .padding(horizontal = 9.dp, vertical = 4.dp)
                        ) {
                            Text(
                                text = "UNSEEN",
                                color = Color(0xFFFF784E),
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 0.6.sp
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(12.dp))

                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 20.dp),
                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        items(
                            items = homeFeedState.discoverWeekly,
                            key = { "dw_${it.effectiveId}" },
                            contentType = { "discover_card" }
                        ) { track ->
                            HomeSquareTrackCard(
                                track = track,
                                isPlaying = track.effectiveId == playerState.currentTrack?.effectiveId && playerState.isPlaying,
                                isLite = isLite,
                                accentColor = Color(0xFFFF784E),
                                onPrimary = Color.Black,
                                onClick = {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    viewModel.playTrack(track)
                                },
                                onAddToQueue = { viewModel.addToUpNext(track) },
                                onPlayNext = { viewModel.playNext(track) }
                            )
                        }
                    }
                }
            }

            // 5c. Section: Clustered Daily Mixes (Daily Mix 1–3)
            homeFeedState.dailyMixes.forEach { mix ->
                item(key = mix.id) {
                    Spacer(modifier = Modifier.height(28.dp))
                    Column(modifier = Modifier.padding(horizontal = 20.dp)) {
                        Text(
                            text = mix.title.uppercase(),
                            color = Color.White,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 1.0.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = mix.subtitle,
                            color = Color(0xFFA1A1AA),
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Spacer(modifier = Modifier.height(12.dp))

                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 20.dp),
                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        items(
                            items = mix.tracks,
                            key = { "${mix.id}_${it.effectiveId}" },
                            contentType = { "mix_card" }
                        ) { track ->
                            HomeSquareTrackCard(
                                track = track,
                                isPlaying = track.effectiveId == playerState.currentTrack?.effectiveId && playerState.isPlaying,
                                isLite = isLite,
                                accentColor = primary,
                                onPrimary = onPrimary,
                                onClick = {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    viewModel.playTrack(track)
                                },
                                onAddToQueue = { viewModel.addToUpNext(track) },
                                onPlayNext = { viewModel.playNext(track) }
                            )
                        }
                    }
                }
            }

            // 6. Section: Top Trending Songs
            item {
                Spacer(modifier = Modifier.height(28.dp))
                Text(
                    text = "TRENDING NOW",
                    color = Color(0xFFA1A1AA),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.2.sp,
                    modifier = Modifier.padding(horizontal = 20.dp)
                )
                Spacer(modifier = Modifier.height(10.dp))
            }

            items(
                items = dedupedTrendingTracks,
                key = { "tr_${it.effectiveId.ifBlank { it.title }}" },
                contentType = { "track_row" }
            ) { track ->
                TrackItemRow(
                    track = track,
                    isPlaying = track.effectiveId == playerState.currentTrack?.effectiveId,
                    isLiked = likedIds.contains(track.effectiveId),
                    isDownloaded = downloadedIds.contains(track.effectiveId),
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        viewModel.playTrack(track)
                    },
                    onLikeClick = { viewModel.toggleLike(track) },
                    onDownloadClick = { viewModel.toggleDownload(track) },
                    onQueueAddClick = { viewModel.addToUpNext(track) },
                    onPlayNextClick = { viewModel.playNext(track) }
                )
            }

            // Feed keeps growing: this footer composes when the user reaches the end and
            // asks the ViewModel for another page, so scrolling does not dead-end.
            item(key = "home_load_more") {
                // Triggers when footer is visible and trendingTracks updates so the list never stalls.
                LaunchedEffect(trendingTracks.size) {
                    if (trendingTracks.isNotEmpty()) viewModel.loadMoreHome()
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 22.dp),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator(
                        color = primary,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }
        }

        queueSheetTrack?.let { queuedTrack ->
            com.melopair.app.ui.components.TrackQueueActionsSheet(
                track = queuedTrack,
                onDismiss = { queueSheetTrack = null },
                onAddToQueue = {
                    queueSheetTrack = null
                    viewModel.addToUpNext(queuedTrack)
                },
                onPlayNext = {
                    queueSheetTrack = null
                    viewModel.playNext(queuedTrack)
                }
            )
        }
    }
}

@Composable
private fun HomeSquareTrackCard(
    track: Track,
    isPlaying: Boolean,
    isLite: Boolean,
    accentColor: Color,
    onPrimary: Color,
    onClick: () -> Unit,
    onAddToQueue: (() -> Unit)? = null,
    onPlayNext: (() -> Unit)? = null
) {
    val context = LocalContext.current
    var showQueueSheet by remember { mutableStateOf(false) }
    Column(
        modifier = Modifier
            .width(136.dp)
            .combinedClickable(
                onClick = onClick,
                onLongClick = {
                    if (onAddToQueue != null || onPlayNext != null) showQueueSheet = true
                }
            )
    ) {
        Box(
            modifier = Modifier
                .size(136.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(if (isLite) Color(0xFF101013) else Color.White.copy(alpha = 0.06f))
                .border(
                    1.dp,
                    if (isPlaying) accentColor else if (isLite) Color(0xFF242429) else Color.White.copy(alpha = 0.12f),
                    RoundedCornerShape(16.dp)
                )
        ) {
            AsyncImage(
                model = ImageRequest.Builder(context)
                    .data(track.effectiveArtwork)
                    .size(272)
                    .crossfade(true)
                    .build(),
                contentDescription = track.title,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop
            )
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(8.dp)
                    .size(28.dp)
                    .clip(CircleShape)
                    .background(if (isPlaying) accentColor else Color.Black.copy(alpha = 0.6f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.PlayArrow,
                    contentDescription = null,
                    tint = if (isPlaying) onPrimary else Color.White,
                    modifier = Modifier.size(16.dp)
                )
            }
        }
        Spacer(modifier = Modifier.height(8.dp))
        val (cleanTitle, _) = remember(track.title) { formatTrackTitle(track.title) }
        Text(
            text = cleanTitle,
            color = Color.White,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            modifier = Modifier.basicMarquee()
        )
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = track.artist,
            color = Color(0xFFA1A1AA),
            fontSize = 11.sp,
            maxLines = 1,
            modifier = Modifier.basicMarquee()
        )
    }

    if (showQueueSheet) {
        com.melopair.app.ui.components.TrackQueueActionsSheet(
            track = track,
            onDismiss = { showQueueSheet = false },
            onAddToQueue = {
                showQueueSheet = false
                onAddToQueue?.invoke()
            },
            onPlayNext = {
                showQueueSheet = false
                onPlayNext?.invoke()
            }
        )
    }
}
