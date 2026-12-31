package com.melopair.app.ui.components

import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Contrast
import androidx.compose.material.icons.filled.DirectionsRun
import androidx.compose.material.icons.filled.Equalizer
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Lyrics
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.QueueMusic
import androidx.compose.material.icons.filled.ThumbDown
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.zIndex
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.melopair.app.lyrics.EmojiMapper
import com.melopair.app.lyrics.LyricCardGenerator
import com.melopair.app.lyrics.LyricEmojiMapper
import com.melopair.app.lyrics.LyricsEmojiEngine
import com.melopair.app.model.PlayerUiState
import com.melopair.app.model.Track
import com.melopair.app.recommendation.EnergyArcMode
import kotlin.math.roundToInt
import androidx.compose.material3.MaterialTheme
import com.melopair.app.ui.theme.FloatingDockFill
import com.melopair.app.ui.theme.FloatingDockRimBrush
import com.melopair.app.ui.theme.GlassCardBorder
import com.melopair.app.ui.theme.GlassCardFill
import com.melopair.app.ui.theme.GlassSheetFill
import com.melopair.app.ui.theme.MultilingualTextStyle
import com.melopair.app.ui.theme.ObsidianBase
import com.melopair.app.ui.theme.ObsidianOled
import com.melopair.app.ui.theme.TabularNumStyle
import com.melopair.app.ui.theme.TextMuted
import com.melopair.app.ui.theme.TextPrimary
import com.melopair.app.ui.theme.TextSecondary
import com.melopair.app.ui.theme.pressScale
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

enum class NowPlayingSubTab { LYRICS, UP_NEXT, BOOM_3D }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NowPlayingSheet(
    playerState: PlayerUiState,
    isLiked: Boolean,
    onDismiss: () -> Unit,
    onPlayPauseClick: () -> Unit,
    onNextClick: () -> Unit,
    onPrevClick: () -> Unit,
    onShuffleToggle: () -> Unit = {},
    onRepeatToggle: () -> Unit = {},
    onAddToQueue: (Track) -> Unit = { _ -> },
    onSeek: (Long) -> Unit,
    onCrossfadeChanged: (Float) -> Unit,
    onPresetSelected: (String) -> Unit,
    onBassBoostChanged: (Int) -> Unit,
    onSurround3DChanged: (Int) -> Unit = {},
    on8DOrbitToggle: () -> Unit = {},
    onLiteModeToggle: () -> Unit,
    onLikeToggle: (Track) -> Unit,
    onDownloadToggle: (Track) -> Unit,
    onNudgeLyrics: (Double) -> Unit,
    onSeekToLyric: (Double) -> Unit,
    onQueueTrackClick: (Int) -> Unit,
    onQueueMove: (Int, Int) -> Unit = { _, _ -> },
    onDislikeTrack: (Track) -> Unit = {},
    onPaceLockToggle: () -> Unit = {},
    onLyricLoopSet: (Double, Double) -> Unit = { _, _ -> },
    onClearLoop: () -> Unit = {},
    onEnergyArcSort: (EnergyArcMode) -> Unit = {},
    onEqualizerBandChanged: (Int, Float) -> Unit = { _, _ -> },
    onFxEnabledChanged: (Boolean) -> Unit = {},
    onBoom3dToggle: (Boolean) -> Unit = {},
    onBoom3dWidthChange: (Float) -> Unit = {},
    onBoom3dElevationChange: (Float) -> Unit = {},
    onBoom3dSubBassToggle: (Boolean, Float) -> Unit = { _, _ -> },
    onBoom3dFidelityToggle: (Boolean, Float) -> Unit = { _, _ -> },
    onBoom3dRoomToggle: (Boolean, Float) -> Unit = { _, _ -> },
    onBoom3dNightModeToggle: (Boolean) -> Unit = {},
    onBoom3dProfileSelect: (String) -> Unit = {},
    lyricEmojisEnabled: Boolean = true,
    vinylSpinEnabled: Boolean = true,
    playlists: List<com.melopair.app.db.PlaylistEntity> = emptyList(),
    onAddToPlaylist: (String, Track) -> Unit = { _, _ -> }
) {
    val track = playerState.currentTrack ?: return
    val isLite = playerState.isLiteMode
    val haptic = LocalHapticFeedback.current
    val context = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    var showLyricsOverlay by remember { mutableStateOf(false) }
    var showQueueSheet by remember { mutableStateOf(false) }
    var showBoom3dSheet by remember { mutableStateOf(false) }
    var showOverflowMenu by remember { mutableStateOf(false) }
    var showAddToPlaylistDialog by remember { mutableStateOf(false) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = if (isLite) ObsidianOled else ObsidianBase,
        dragHandle = null
    ) {
        BackHandler(enabled = showLyricsOverlay) {
            showLyricsOverlay = false
        }
        Box(modifier = Modifier.fillMaxSize()) {
            // Shared Live Crossfading Blurred Album-Cover Photo Backdrop
            GlobalAlbumBackdrop(
                artworkUrl = track.effectiveArtwork,
                isLiteMode = isLite
            )

            // Top Gradient Scrim behind header, track title, and artist subtitle
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .height(160.dp)
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                Color.Black.copy(alpha = 0.48f),
                                Color.Transparent
                            )
                        )
                    )
            )

            // Main Now Playing Stage (hidden when Lyrics Sheet is active to guarantee zero overlap)
            if (!showLyricsOverlay) {
            val isCompactHeight = LocalConfiguration.current.screenHeightDp < 640
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .let { m -> if (isCompactHeight) m.verticalScroll(rememberScrollState()) else m }
                    .padding(bottom = 26.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                // 1. Top Bar: Centered drag pill + circular glass collapse chevron + Now Playing + Photo-Glass/OLED quick toggle & overflow
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 10.dp, bottom = 6.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        modifier = Modifier
                            .width(36.dp)
                            .height(4.dp)
                            .clip(RoundedCornerShape(50))
                            .background(Color.White.copy(alpha = 0.25f))
                    )
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // Circular glass collapse chevron
                    LiquidGlassSurface(
                        isLiteMode = isLite,
                        tier = GlassTier.Chrome,
                        shape = CircleShape,
                        cornerRadiusDp = 24.dp,
                        modifier = Modifier
                            .size(48.dp)
                            .pressScale(pressedScale = 0.95f, isLiteMode = isLite) {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onDismiss()
                            }
                    ) {
                        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Default.KeyboardArrowDown,
                                contentDescription = "Collapse",
                                tint = Color.White,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                    }

                    Text(
                        text = if (playerState.isCrossfading) "Crossfading" else "Now Playing",
                        color = if (playerState.isCrossfading) MaterialTheme.colorScheme.primary else Color.White.copy(alpha = 0.72f),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = 0.3.sp
                    )

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        // Photo-Glass / Pure OLED quick toggle
                        LiquidGlassSurface(
                            isLiteMode = isLite,
                            tier = GlassTier.Chrome,
                            shape = CircleShape,
                            cornerRadiusDp = 24.dp,
                            modifier = Modifier
                                .size(48.dp)
                                .pressScale(pressedScale = 0.95f, isLiteMode = isLite) {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onLiteModeToggle()
                                }
                        ) {
                            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = if (isLite) Icons.Default.Contrast else Icons.Default.AutoAwesome,
                                    contentDescription = if (isLite) "Pure OLED Mode" else "Photo-Glass Mode",
                                    tint = if (!isLite) MaterialTheme.colorScheme.primary else Color.White.copy(alpha = 0.85f),
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }

                        Box {
                            LiquidGlassSurface(
                                isLiteMode = isLite,
                                tier = GlassTier.Chrome,
                                shape = CircleShape,
                                cornerRadiusDp = 24.dp,
                                modifier = Modifier
                                    .size(48.dp)
                                    .pressScale(pressedScale = 0.95f, isLiteMode = isLite) {
                                        showOverflowMenu = true
                                    }
                            ) {
                                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = Icons.Default.MoreVert,
                                        contentDescription = "More options",
                                        tint = Color.White,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }

                            DropdownMenu(
                                expanded = showOverflowMenu,
                                onDismissRequest = { showOverflowMenu = false },
                                containerColor = if (isLite) Color(0xFF101013) else GlassSheetFill,
                                shape = RoundedCornerShape(18.dp),
                                border = androidx.compose.foundation.BorderStroke(
                                    1.dp,
                                    if (isLite) Color(0xFF242429) else Color.White.copy(alpha = 0.16f)
                                )
                            ) {
                                DropdownMenuItem(
                                    text = { Text("Add to Up Next") },
                                    onClick = {
                                        showOverflowMenu = false
                                        onAddToQueue(track)
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text("Add to Playlist") },
                                    onClick = {
                                        showOverflowMenu = false
                                        showAddToPlaylistDialog = true
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text(if (playerState.isDownloaded) "Remove Offline Download" else "Download Offline") },
                                    onClick = {
                                        showOverflowMenu = false
                                        onDownloadToggle(track)
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text(if (isLite) "Switch to Full Photo-Glass Mode" else "Switch to Pure OLED Lite Mode") },
                                    onClick = {
                                        showOverflowMenu = false
                                        onLiteModeToggle()
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text("Boom 3D Audio Engine") },
                                    onClick = {
                                        showOverflowMenu = false
                                        showBoom3dSheet = true
                                    }
                                )
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))

                // 2. Track Header: Left-aligned 24.sp Bold title + 14.sp 65% white artist; right-aligned circular glass Heart button
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = track.title,
                            color = TextPrimary,
                            fontSize = 24.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = (-0.5).sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = track.artist,
                            color = Color.White.copy(alpha = 0.65f),
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    Spacer(modifier = Modifier.width(12.dp))

                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                            .background(if (isLite) Color(0xFF101013) else GlassCardFill)
                            .border(
                                1.dp,
                                if (isLiked) MaterialTheme.colorScheme.primary.copy(alpha = 0.6f) else if (isLite) Color(0xFF242429) else GlassCardBorder,
                                CircleShape
                            )
                            .pressScale(pressedScale = 0.95f, isLiteMode = isLite) {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onLikeToggle(track)
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = if (isLiked) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                            contentDescription = "Favorite",
                            tint = if (isLiked) MaterialTheme.colorScheme.primary else Color.White,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }

                if (isCompactHeight) {
                    Spacer(modifier = Modifier.height(14.dp))
                } else {
                    Spacer(modifier = Modifier.weight(1f))
                }

                // 3. Centerpiece Circular Glass Vinyl Ring (256.dp outer ring + 192.dp rotating circular art + peeking 96.dp thumbs)
                val prevTrack = playerState.queue.getOrNull(playerState.currentIndex - 1)
                val nextTrack = playerState.queue.getOrNull(playerState.currentIndex + 1)
                val totalDurationMs = if (playerState.durationMs > 0L) playerState.durationMs else (track.durationSec * 1000L).coerceAtLeast(1L)

                var swipeOffsetX by remember { mutableFloatStateOf(0f) }
                val animatedSwipeX by animateFloatAsState(
                    targetValue = swipeOffsetX,
                    animationSpec = spring(dampingRatio = 0.72f, stiffness = 420f),
                    label = "disc_swipe_x"
                )
                val artScale by animateFloatAsState(
                    targetValue = if (playerState.isPlaying) 1.0f else 0.94f,
                    animationSpec = spring(dampingRatio = 0.65f, stiffness = 500f),
                    label = "vinyl_art_scale"
                )

                // Smoothly rotating vinyl artwork that pauses cleanly without snapping
                var vinylRotation by remember { mutableFloatStateOf(0f) }
                LaunchedEffect(playerState.isPlaying, isLite, vinylSpinEnabled) {
                    if (playerState.isPlaying && !isLite && vinylSpinEnabled) {
                        var lastNanos = 0L
                        while (true) {
                            withFrameNanos { frameNanos ->
                                if (lastNanos != 0L) {
                                    val dtSec = (frameNanos - lastNanos) / 1_000_000_000f
                                    vinylRotation = (vinylRotation + dtSec * 16f) % 360f
                                }
                                lastNanos = frameNanos
                            }
                        }
                    }
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(276.dp)
                        .pointerInput(track.effectiveId) {
                            detectHorizontalDragGestures(
                                onDragEnd = {
                                    if (swipeOffsetX < -90f) {
                                        onNextClick()
                                    } else if (swipeOffsetX > 90f) {
                                        onPrevClick()
                                    }
                                    swipeOffsetX = 0f
                                },
                                onDragCancel = { swipeOffsetX = 0f },
                                onHorizontalDrag = { _, dragAmount ->
                                    swipeOffsetX = (swipeOffsetX + dragAmount).coerceIn(-160f, 160f)
                                }
                            )
                        },
                    contentAlignment = Alignment.Center
                ) {
                    // Peeking Previous Track (96.dp circle, alpha = 0.6f)
                    if (prevTrack != null) {
                        AsyncImage(
                            model = ImageRequest.Builder(context)
                                .data(prevTrack.effectiveArtwork)
                                .size(200)
                                .crossfade(true)
                                .build(),
                            contentDescription = prevTrack.title,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .align(Alignment.CenterStart)
                                .offset(x = (-58).dp)
                                .size(96.dp)
                                .alpha(0.6f)
                                .clip(CircleShape)
                                .border(1.dp, Color.White.copy(alpha = 0.18f), CircleShape)
                                .pressScale(pressedScale = 0.95f, isLiteMode = isLite) { onPrevClick() }
                        )
                    }

                    // Peeking Next Track (96.dp circle, alpha = 0.6f)
                    if (nextTrack != null) {
                        AsyncImage(
                            model = ImageRequest.Builder(context)
                                .data(nextTrack.effectiveArtwork)
                                .size(200)
                                .crossfade(true)
                                .build(),
                            contentDescription = nextTrack.title,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .align(Alignment.CenterEnd)
                                .offset(x = 58.dp)
                                .size(96.dp)
                                .alpha(0.6f)
                                .clip(CircleShape)
                                .border(1.dp, Color.White.copy(alpha = 0.18f), CircleShape)
                                .pressScale(pressedScale = 0.95f, isLiteMode = isLite) { onNextClick() }
                        )
                    }

                    // 256.dp Outer Translucent Glass Ring + Circular Arc + 192.dp Rotating Artwork + Elapsed Timestamp Pill
                    Box(
                        modifier = Modifier
                            .offset { IntOffset(animatedSwipeX.roundToInt(), 0) }
                            .size(256.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        val ringSheen = remember {
                            Brush.radialGradient(
                                colors = listOf(
                                    Color.White.copy(alpha = 0.12f),
                                    Color(0xFF0C0D14).copy(alpha = 0.44f)
                                )
                            )
                        }

                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .clip(CircleShape)
                                .background(if (isLite) Color(0xFF101013) else GlassCardFill)
                                .then(if (!isLite) Modifier.background(ringSheen) else Modifier)
                                .border(
                                    1.dp,
                                    if (isLite) Color(0xFF242429) else Color.White.copy(alpha = 0.25f),
                                    CircleShape
                                )
                        )

                        // Subtle ambient/beat glow halo (avoids duplicating horizontal seek slider below)
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .clip(CircleShape)
                                .background(
                                    Brush.radialGradient(
                                        colors = listOf(
                                            if (playerState.isPlaying) MaterialTheme.colorScheme.primary.copy(alpha = 0.18f) else Color.Transparent,
                                            Color.Transparent
                                        )
                                    )
                                )
                        )

                        // 244.dp Rotating Circular Album Artwork
                        AsyncImage(
                            model = ImageRequest.Builder(context)
                                .data(track.effectiveArtwork)
                                .size(600)
                                .crossfade(true)
                                .build(),
                            contentDescription = track.title,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .size(244.dp)
                                .graphicsLayer {
                                    scaleX = artScale
                                    scaleY = artScale
                                    rotationZ = vinylRotation
                                    shape = CircleShape
                                    clip = true
                                }
                                .border(1.dp, Color.White.copy(alpha = 0.18f), CircleShape)
                        )
                    }
                }

                if (isCompactHeight) {
                    Spacer(modifier = Modifier.height(14.dp))
                } else {
                    Spacer(modifier = Modifier.weight(1f))
                }

                // 4. Sleek 5.dp Rounded Glass Scrubber Bar + tnum Elapsed/Total Timestamps
                NowPlayingSleekScrubber(
                    positionMs = playerState.currentPositionMs,
                    durationMs = totalDurationMs,
                    isLite = isLite,
                    onSeek = onSeek,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp)
                )

                Spacer(modifier = Modifier.height(18.dp))

                // 5. Unboxed Transport Row: Shuffle, Prev, 64.dp Coral-Gradient Play/Pause Circle, Next, Repeat
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .pressScale(pressedScale = 0.95f, isLiteMode = isLite) {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onShuffleToggle()
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.Shuffle,
                            contentDescription = "Shuffle",
                            tint = if (playerState.isShuffleEnabled) MaterialTheme.colorScheme.primary else Color.White.copy(alpha = 0.72f),
                            modifier = Modifier.size(21.dp)
                        )
                    }

                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .pressScale(pressedScale = 0.95f, isLiteMode = isLite) {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onPrevClick()
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.SkipPrevious,
                            contentDescription = "Previous",
                            tint = Color.White,
                            modifier = Modifier.size(30.dp)
                        )
                    }

                    // 64.dp Primary Accent Play/Pause Circle
                    Box(
                        modifier = Modifier
                            .size(64.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primary)
                            .pressScale(pressedScale = 0.95f, isLiteMode = isLite) {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onPlayPauseClick()
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = if (playerState.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                            contentDescription = "Play/Pause",
                            tint = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.size(32.dp)
                        )
                    }

                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .pressScale(pressedScale = 0.95f, isLiteMode = isLite) {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onNextClick()
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.SkipNext,
                            contentDescription = "Next",
                            tint = Color.White,
                            modifier = Modifier.size(30.dp)
                        )
                    }

                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .pressScale(pressedScale = 0.95f, isLiteMode = isLite) {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onRepeatToggle()
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = if (playerState.repeatMode == 1) Icons.Default.RepeatOne else Icons.Default.Repeat,
                            contentDescription = "Repeat",
                            tint = if (playerState.repeatMode > 0) MaterialTheme.colorScheme.primary else Color.White.copy(alpha = 0.72f),
                            modifier = Modifier.size(21.dp)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(18.dp))

                // 5b. Symmetric intelligence pills: Pace-Lock (left) + Clear A-B / EQ (right)
                val primary = MaterialTheme.colorScheme.primary
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val paceActive = playerState.paceLockEnabled
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(
                                if (paceActive) primary.copy(alpha = 0.18f)
                                else Color.White.copy(alpha = 0.06f)
                            )
                            .border(
                                1.dp,
                                if (paceActive) primary.copy(alpha = 0.55f) else Color.Transparent,
                                RoundedCornerShape(50)
                            )
                            .clickable {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onPaceLockToggle()
                            }
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.DirectionsRun,
                            contentDescription = "Pace-Lock",
                            tint = if (paceActive) primary else Color.White.copy(alpha = 0.68f),
                            modifier = Modifier.size(14.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = if (paceActive && playerState.cadenceSpm > 0) {
                                "Pace-Lock ${playerState.cadenceSpm} SPM"
                            } else {
                                "Pace-Lock"
                            },
                            color = if (paceActive) primary else Color.White.copy(alpha = 0.68f),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            style = TabularNumStyle
                        )
                    }

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (playerState.loopStartMs >= 0L && playerState.loopEndMs > playerState.loopStartMs) {
                            Row(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(50))
                                    .background(primary.copy(alpha = 0.16f))
                                    .border(1.dp, primary.copy(alpha = 0.5f), RoundedCornerShape(50))
                                    .clickable {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        onClearLoop()
                                    }
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "Clear A-B Loop",
                                    color = primary,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }

                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(Color.White.copy(alpha = 0.06f))
                                .border(1.dp, Color.White.copy(alpha = 0.10f), RoundedCornerShape(50))
                                .clickable {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    showBoom3dSheet = true
                                }
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Default.GraphicEq,
                                contentDescription = "EQ & Boom 3D",
                                tint = Color.White.copy(alpha = 0.78f),
                                modifier = Modifier.size(14.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "EQ / 3D",
                                color = Color.White.copy(alpha = 0.78f),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                // 6. Clean 3-Tab Bottom Drawer Pill (Lyrics | Up Next | Boom 3D)
                val drawerPillShape = RoundedCornerShape(28.dp)
                LiquidGlassSurface(
                    isLiteMode = isLite,
                    tier = GlassTier.Chrome,
                    shape = drawerPillShape,
                    cornerRadiusDp = 28.dp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp)
                        .height(56.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 6.dp),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                    DrawerPillTab(
                        icon = Icons.Default.Lyrics,
                        label = "Lyrics",
                        selected = showLyricsOverlay,
                        accentColor = primary,
                        isLite = isLite,
                        modifier = Modifier.weight(1f)
                    ) {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        showLyricsOverlay = true
                    }

                    DrawerPillTab(
                        icon = Icons.Default.QueueMusic,
                        label = "Up Next",
                        selected = showQueueSheet,
                        accentColor = primary,
                        isLite = isLite,
                        modifier = Modifier.weight(1f)
                    ) {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        showQueueSheet = true
                    }

                    DrawerPillTab(
                        icon = Icons.Default.GraphicEq,
                        label = "Audio Lab",
                        selected = showBoom3dSheet || playerState.boom3dActive,
                        accentColor = primary,
                        isLite = isLite,
                        modifier = Modifier.weight(1f)
                    ) {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        showBoom3dSheet = true
                    }
                    }
                }
            }
            }

            // Full-Screen Dark-Frosted Synced Lyrics Sheet (completely replaces Now Playing stage while open)
            androidx.compose.animation.AnimatedVisibility(
                visible = showLyricsOverlay,
                enter = fadeIn() + slideInVertically { it / 14 },
                exit = fadeOut() + slideOutVertically { it / 14 }
            ) {
                SyncedLyricsOverlay(
                    playerState = playerState,
                    track = track,
                    onClose = { showLyricsOverlay = false },
                    onPlayPauseClick = onPlayPauseClick,
                    onNudgeLyrics = onNudgeLyrics,
                    onSeekToLyric = onSeekToLyric,
                    onLyricLoopSet = onLyricLoopSet,
                    onClearLoop = onClearLoop,
                    lyricEmojisEnabled = lyricEmojisEnabled
                )
            }
        }
    }

    if (showAddToPlaylistDialog) {
        MeloGlassDialog(
            onDismissRequest = { showAddToPlaylistDialog = false },
            title = "Add to Playlist",
            confirmButton = {
                TextButton(onClick = { showAddToPlaylistDialog = false }) {
                    Text("Close", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
                }
            }
        ) {
            if (playlists.isEmpty()) {
                Text(
                    text = "No playlists yet. Create one in Library -> Playlists.",
                    color = Color.White.copy(alpha = 0.72f),
                    fontSize = 13.sp
                )
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    playlists.forEach { pl ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(Color.White.copy(alpha = 0.08f))
                                .border(1.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(12.dp))
                                .clickable {
                                    onAddToPlaylist(pl.id, track)
                                    showAddToPlaylistDialog = false
                                    android.widget.Toast.makeText(
                                        context,
                                        "Added to ${pl.name}",
                                        android.widget.Toast.LENGTH_SHORT
                                    ).show()
                                }
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(pl.name, color = Color.White, fontWeight = FontWeight.Medium)
                            Text("${pl.trackCount} tracks", color = Color.White.copy(alpha = 0.6f), fontSize = 12.sp)
                        }
                    }
                }
            }
        }
    }

    // Up Next Queue Modal Bottom Sheet
    if (showQueueSheet) {
        UpNextQueueSheet(
            playerState = playerState,
            onDismiss = { showQueueSheet = false },
            onQueueTrackClick = { idx ->
                onQueueTrackClick(idx)
                showQueueSheet = false
            },
            onQueueMove = onQueueMove,
            onEnergyArcSort = onEnergyArcSort,
            onDislikeTrack = onDislikeTrack
        )
    }

    // Boom 3D Audio Engine Modal Bottom Sheet (also contains Full Photo-Glass Mode toggle)
    if (showBoom3dSheet) {
        Boom3dAudioSheet(
            playerState = playerState,
            onDismiss = { showBoom3dSheet = false },
            onLiteModeToggle = onLiteModeToggle,
            on8DOrbitToggle = on8DOrbitToggle,
            onBoom3dToggle = onBoom3dToggle,
            onBoom3dWidthChange = onBoom3dWidthChange,
            onBoom3dElevationChange = onBoom3dElevationChange,
            onBoom3dSubBassToggle = onBoom3dSubBassToggle,
            onBoom3dFidelityToggle = onBoom3dFidelityToggle,
            onBoom3dRoomToggle = onBoom3dRoomToggle,
            onBoom3dNightModeToggle = onBoom3dNightModeToggle,
            onBoom3dProfileSelect = onBoom3dProfileSelect,
            onPresetSelected = onPresetSelected,
            onEqualizerBandChanged = onEqualizerBandChanged,
            onFxEnabledChanged = onFxEnabledChanged,
            onCrossfadeChanged = onCrossfadeChanged
        )
    }
}

@Composable
private fun DrawerPillTab(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    selected: Boolean,
    accentColor: Color,
    isLite: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(22.dp))
            .background(if (selected) accentColor.copy(alpha = 0.16f) else Color.Transparent)
            .pressScale(pressedScale = 0.95f, isLiteMode = isLite, onClick = onClick)
            .padding(vertical = 10.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = if (selected) accentColor else Color.White.copy(alpha = 0.72f),
            modifier = Modifier.size(16.dp)
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = label,
            color = if (selected) accentColor else Color.White.copy(alpha = 0.80f),
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1
        )
    }
}

@Composable
private fun NowPlayingSleekScrubber(
    positionMs: Long,
    durationMs: Long,
    isLite: Boolean,
    onSeek: (Long) -> Unit,
    modifier: Modifier = Modifier
) {
    val safeDur = durationMs.coerceAtLeast(1L)
    var dragFraction by remember { mutableStateOf<Float?>(null) }
    val currentFraction = dragFraction ?: (positionMs.toFloat() / safeDur.toFloat()).coerceIn(0f, 1f)
    val displayPosMs = if (dragFraction != null) (dragFraction!! * safeDur).toLong() else positionMs

    Column(modifier = modifier) {
        SleekGlassSlider(
            value = currentFraction,
            valueRange = 0f..1f,
            activeColor = MaterialTheme.colorScheme.primary,
            enabled = true,
            onValueChange = { f -> dragFraction = f },
            onValueChangeFinished = {
                dragFraction?.let { f -> onSeek((f * safeDur).toLong()) }
                dragFraction = null
            }
        )
        Spacer(modifier = Modifier.height(6.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = formatSeconds((displayPosMs / 1000L).coerceAtLeast(0L)),
                color = Color.White.copy(alpha = 0.70f),
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                style = TabularNumStyle
            )
            Text(
                text = formatSeconds((safeDur / 1000L).coerceAtLeast(0L)),
                color = Color.White.copy(alpha = 0.55f),
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                style = TabularNumStyle
            )
        }
    }
}

/**
 * Sleek custom 4.dp rounded glass slider with zero dots/ticks and a crisp 16.dp white circular thumb.
 */
@Composable
fun SleekGlassSlider(
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    activeColor: Color = MaterialTheme.colorScheme.primary,
    enabled: Boolean = true,
    onValueChange: (Float) -> Unit,
    onValueChangeFinished: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val span = (valueRange.endInclusive - valueRange.start).coerceAtLeast(1e-5f)
    val fraction = ((value - valueRange.start) / span).coerceIn(0f, 1f)

    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(28.dp)
            .pointerInput(enabled, valueRange) {
                if (!enabled) return@pointerInput
                detectTapGestures { offset ->
                    val f = (offset.x / size.width.toFloat().coerceAtLeast(1f)).coerceIn(0f, 1f)
                    onValueChange(valueRange.start + f * span)
                    onValueChangeFinished()
                }
            }
            .pointerInput(enabled, valueRange) {
                if (!enabled) return@pointerInput
                detectDragGestures(
                    onDragStart = { offset ->
                        val f = (offset.x / size.width.toFloat().coerceAtLeast(1f)).coerceIn(0f, 1f)
                        onValueChange(valueRange.start + f * span)
                    },
                    onDrag = { change, _ ->
                        change.consume()
                        val f = (change.position.x / size.width.toFloat().coerceAtLeast(1f)).coerceIn(0f, 1f)
                        onValueChange(valueRange.start + f * span)
                    },
                    onDragEnd = { onValueChangeFinished() },
                    onDragCancel = { onValueChangeFinished() }
                )
            }
    ) {
        val trackHeight = 4.dp.toPx()
        val thumbRadius = 8.dp.toPx() // 16.dp diameter
        val centerY = size.height / 2f
        val usableWidth = (size.width - thumbRadius * 2f).coerceAtLeast(1f)
        val thumbX = thumbRadius + usableWidth * fraction
        val corner = CornerRadius(trackHeight / 2f, trackHeight / 2f)

        // Inactive rounded track
        drawRoundRect(
            color = Color.White.copy(alpha = 0.16f),
            topLeft = Offset(thumbRadius, centerY - trackHeight / 2f),
            size = Size(usableWidth, trackHeight),
            cornerRadius = corner
        )

        // Active rounded fill (zero dots/ticks)
        val fillColor = if (enabled) activeColor else Color.White.copy(alpha = 0.30f)
        drawRoundRect(
            color = fillColor,
            topLeft = Offset(thumbRadius, centerY - trackHeight / 2f),
            size = Size((usableWidth * fraction).coerceAtLeast(0f), trackHeight),
            cornerRadius = corner
        )

        // Crisp 16.dp white circular thumb
        drawCircle(
            color = if (enabled) Color.White else Color.White.copy(alpha = 0.45f),
            radius = thumbRadius,
            center = Offset(thumbX, centerY)
        )
    }
}

/**
 * Clean, Non-Overlapping Full-Screen Synced Lyrics Sheet.
 * - Dedicated full-screen Box with solid dark-frosted backdrop Color(0xFF07080E).copy(alpha = 0.88f)
 *   over the blurred album cover photo (or #000000 in Pure OLED Lite mode).
 * - 3-Zone Layout:
 *   1. Top Header: Compact 40.dp rounded artwork + Title/Artist + circular glass Close (X) button.
 *   2. Middle Scrolling Lyrics: Left-aligned LazyColumn, 22.sp Bold #FFFFFF active, 20.sp SemiBold 34% white inactive, zero emojis.
 *   3. Sleek Bottom Bar: One glass pill dock with compact sync-nudge (-0.5s, offset, Reset, +0.5s), Share icon, and mini Play/Pause.
 */
@Composable
private fun SyncedLyricsOverlay(
    playerState: PlayerUiState,
    track: Track,
    onClose: () -> Unit,
    onPlayPauseClick: () -> Unit,
    onNudgeLyrics: (Double) -> Unit,
    onSeekToLyric: (Double) -> Unit,
    onLyricLoopSet: (Double, Double) -> Unit,
    onClearLoop: () -> Unit,
    lyricEmojisEnabled: Boolean
) {
    val isLite = playerState.isLiteMode
    val lyrics = playerState.lyrics
    val activeIdx = playerState.currentLyricIndex
    val listState = rememberLazyListState()
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val coroutineScope = rememberCoroutineScope()
    val prefs = remember { context.getSharedPreferences("melopair_lyrics_prefs", android.content.Context.MODE_PRIVATE) }
    var localEmojisEnabled by remember(lyricEmojisEnabled) {
        mutableStateOf(prefs.getBoolean("cinema_emojis", lyricEmojisEnabled))
    }
    var starsEnabled by remember {
        mutableStateOf(prefs.getBoolean("cinema_stars", true))
    }
    var isCinemaMode by remember { mutableStateOf(true) }
    var lastSeekTapMs by remember { mutableLongStateOf(0L) }
    // 0 = normal seek, 1 = waiting for the A line, 2 = waiting for the B line
    var loopArmStage by remember { mutableStateOf(0) }
    var pendingLoopStartSec by remember { mutableStateOf(-1.0) }

    LaunchedEffect(activeIdx, isCinemaMode) {
        if (!isCinemaMode && lyrics != null && activeIdx in lyrics.lines.indices) {
            listState.animateScrollToItem(index = (activeIdx - 1).coerceAtLeast(0))
        }
    }

    val stars = remember {
        List(42) { i ->
            val h1 = ((i * 73 + 19) % 100) / 100f
            val h2 = ((i * 41 + 37) % 100) / 100f
            val layer = when {
                i < 18 -> 0 // Far
                i < 34 -> 1 // Mid
                else -> 2   // Near warm halo
            }
            val r = when (layer) {
                0 -> if (i % 2 == 0) 0.85f else 1.15f
                1 -> if (i % 2 == 0) 1.45f else 1.9f
                else -> 2.2f
            }
            val speed = when (layer) {
                0 -> 6f
                1 -> 14f
                else -> 24f
            }
            val phase = i * 0.65f
            ParallaxStar(h1, h2, r, phase, speed, layer)
        }
    }
    val infiniteTransition = rememberInfiniteTransition(label = "cinemaStars")
    val starSec by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 60f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 60_000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "starSec"
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF070709))
    ) {
        // Pre-downscaled blurred album cover backdrop (64px request -> 56.dp GPU blur, 0 per-frame allocation)
        if (!isLite && track.effectiveArtwork.isNotBlank()) {
            AsyncImage(
                model = ImageRequest.Builder(context)
                    .data(track.effectiveArtwork)
                    .size(64)
                    .crossfade(true)
                    .build(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .blur(56.dp)
            )
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    if (isLite) {
                        Brush.verticalGradient(listOf(ObsidianOled, ObsidianOled))
                    } else {
                        Brush.radialGradient(
                            colors = listOf(
                                Color(0xFF070709).copy(alpha = 0.70f),
                                Color(0xFF070709).copy(alpha = 0.90f)
                            )
                        )
                    }
                )
        )

        if (!isLite && starsEnabled) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val w = size.width.coerceAtLeast(1f)
                val h = size.height.coerceAtLeast(1f)
                for (i in stars.indices) {
                    val s = stars[i]
                    val drift = s.speedPxPerSec * starSec
                    val cx = ((s.x0 * w + drift) % w + w) % w
                    val cy = ((s.y0 * h - drift) % h + h) % h
                    val center = Offset(cx, cy)
                    val rPx = s.radiusDp.dp.toPx()
                    val wave = 0.5f + 0.5f * kotlin.math.sin(starSec * 1.4f + s.phase)
                    val alpha = if (s.layer == 0) 0.18f + 0.25f * wave else 0.15f + 0.60f * wave
                    val baseColor = if (s.layer == 2) Color(0xFFFFE3D6) else Color.White
                    if (s.layer == 2) {
                        drawCircle(
                            color = baseColor.copy(alpha = alpha * 0.28f),
                            radius = rPx * 2.5f,
                            center = center
                        )
                    }
                    drawCircle(
                        color = baseColor.copy(alpha = alpha),
                        radius = rPx,
                        center = center
                    )
                }
            }
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
        ) {
            // 1. Top Header: Compact 40.dp rounded artwork + Title & Artist + Circular glass Close button
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                AsyncImage(
                    model = ImageRequest.Builder(context)
                        .data(track.effectiveArtwork)
                        .size(128)
                        .crossfade(true)
                        .build(),
                    contentDescription = track.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(40.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .border(1.dp, Color.White.copy(alpha = 0.16f), RoundedCornerShape(10.dp))
                )
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = track.title,
                        color = Color.White,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = track.artist,
                        color = Color.White.copy(alpha = 0.65f),
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Spacer(modifier = Modifier.width(12.dp))

                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(if (isLite) Color(0xFF101013) else GlassCardFill)
                        .border(1.dp, if (isLite) Color(0xFF242429) else GlassCardBorder, CircleShape)
                        .pressScale(pressedScale = 0.95f, isLiteMode = isLite) {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onClose()
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "Close Lyrics",
                        tint = Color.White,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            // 2. Cinema 3-Line Stage or Full-Scroll Lyrics
            val handleLyricTap: (Double) -> Unit = { lineTime ->
                val now = System.currentTimeMillis()
                if (now - lastSeekTapMs > 150L) {
                    lastSeekTapMs = now
                    when (loopArmStage) {
                        0 -> onSeekToLyric(lineTime)
                        1 -> {
                            pendingLoopStartSec = lineTime
                            loopArmStage = 2
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        }
                        else -> {
                            val start = pendingLoopStartSec
                            if (start >= 0.0 && lineTime > start) {
                                onLyricLoopSet(start, lineTime)
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            }
                            loopArmStage = 0
                            pendingLoopStartSec = -1.0
                        }
                    }
                }
            }

            if (lyrics != null && lyrics.lines.isNotEmpty()) {
                if (isCinemaMode) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .padding(horizontal = 24.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        AnimatedContent(
                            targetState = activeIdx.coerceIn(0, lyrics.lines.lastIndex),
                            transitionSpec = {
                                (slideInVertically { it / 4 } + fadeIn(tween(240)))
                                    .togetherWith(slideOutVertically { -it / 4 } + fadeOut(tween(180)))
                            },
                            label = "cinemaLyricLine"
                        ) { idx ->
                            val prevLine = lyrics.lines.getOrNull(idx - 1)
                            val currLine = lyrics.lines.getOrNull(idx)
                            val nextLine = lyrics.lines.getOrNull(idx + 1)
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(22.dp)
                            ) {
                                if (prevLine != null) {
                                    val prevClean = remember(prevLine.text) { stripLyricsEmojis(prevLine.text) }
                                    Text(
                                        text = prevClean,
                                        color = Color.White.copy(alpha = 0.35f),
                                        style = MultilingualTextStyle.copy(
                                            fontSize = 17.sp,
                                            lineHeight = 24.sp,
                                            fontWeight = FontWeight.Medium
                                        ),
                                        textAlign = TextAlign.Center,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable { handleLyricTap(prevLine.time) }
                                    )
                                }
                                if (currLine != null) {
                                    val currClean = remember(currLine.text) { stripLyricsEmojis(currLine.text) }
                                    val styled = remember(currClean, idx, localEmojisEnabled) {
                                        EmojiMapper.buildStyledActiveLine(currClean, idx, localEmojisEnabled)
                                    }
                                    Text(
                                        text = styled,
                                        color = Color.White,
                                        style = MultilingualTextStyle.copy(
                                            fontSize = 27.sp,
                                            lineHeight = 35.sp,
                                            fontWeight = FontWeight.ExtraBold,
                                            shadow = Shadow(
                                                color = Color.White.copy(alpha = 0.35f),
                                                blurRadius = 18f
                                            )
                                        ),
                                        textAlign = TextAlign.Center,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable { handleLyricTap(currLine.time) }
                                    )
                                }
                                if (nextLine != null) {
                                    val nextClean = remember(nextLine.text) { stripLyricsEmojis(nextLine.text) }
                                    Text(
                                        text = nextClean,
                                        color = Color.White.copy(alpha = 0.35f),
                                        style = MultilingualTextStyle.copy(
                                            fontSize = 17.sp,
                                            lineHeight = 24.sp,
                                            fontWeight = FontWeight.Medium
                                        ),
                                        textAlign = TextAlign.Center,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable { handleLyricTap(nextLine.time) }
                                    )
                                }
                            }
                        }
                    }
                } else {
                    LazyColumn(
                        state = listState,
                        contentPadding = PaddingValues(vertical = 32.dp, horizontal = 24.dp),
                        verticalArrangement = Arrangement.spacedBy(20.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        itemsIndexed(
                            items = lyrics.lines,
                            key = { idx, line -> "${idx}_${line.time}" }
                        ) { idx, line ->
                            val isActive = idx == activeIdx
                            val cleanText = remember(line.text) { stripLyricsEmojis(line.text) }
                            val styled = remember(cleanText, idx, isActive, localEmojisEnabled) {
                                if (isActive) {
                                    EmojiMapper.buildStyledActiveLine(cleanText, idx, localEmojisEnabled)
                                } else {
                                    androidx.compose.ui.text.AnnotatedString(cleanText)
                                }
                            }
                            Text(
                                text = styled,
                                color = if (isActive) Color.White else Color.White.copy(alpha = 0.35f),
                                style = MultilingualTextStyle.copy(
                                    fontSize = if (isActive) 24.sp else 18.sp,
                                    lineHeight = if (isActive) 32.sp else 26.sp,
                                    fontWeight = if (isActive) FontWeight.ExtraBold else FontWeight.Medium,
                                    shadow = if (isActive) Shadow(Color.White.copy(alpha = 0.35f), blurRadius = 18f) else null
                                ),
                                textAlign = TextAlign.Center,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { handleLyricTap(line.time) }
                                    .padding(vertical = 2.dp)
                            )
                        }
                    }
                }
            } else {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "No synchronized lyrics available for this track.",
                        color = TextMuted,
                        fontSize = 14.sp
                    )
                }
            }

            // Floating Glass Pill Bar (Emoji, Stars, 3-Line/Scroll, Share Card)
            Row(
                modifier = Modifier
                    .align(Alignment.CenterHorizontally)
                    .padding(horizontal = 20.dp)
                    .clip(RoundedCornerShape(50))
                    .background(Color(0xFF141418).copy(alpha = 0.65f))
                    .border(1.dp, Color.White.copy(alpha = 0.10f), RoundedCornerShape(50))
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 8.dp, vertical = 5.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                val pillItems = listOf(
                    Triple("✨ Emoji", localEmojisEnabled) {
                        val next = !localEmojisEnabled
                        localEmojisEnabled = next
                        prefs.edit().putBoolean("cinema_emojis", next).apply()
                    },
                    Triple("✨ Stars", starsEnabled) {
                        val next = !starsEnabled
                        starsEnabled = next
                        prefs.edit().putBoolean("cinema_stars", next).apply()
                    },
                    Triple(if (isCinemaMode) "3-Line" else "Scroll", !isCinemaMode) {
                        isCinemaMode = !isCinemaMode
                    },
                    Triple("Share Card", false) {
                        val currLine = lyrics?.lines?.getOrNull(activeIdx)
                        val nextLine = lyrics?.lines?.getOrNull(activeIdx + 1)
                        val shareLines = listOfNotNull(currLine, nextLine)
                            .ifEmpty { listOfNotNull(lyrics?.lines?.firstOrNull()) }
                        if (shareLines.isNotEmpty()) {
                            coroutineScope.launch {
                                LyricCardGenerator.shareCard(context, track, shareLines)
                            }
                        }
                    }
                )
                pillItems.forEach { (label, active, onClick) ->
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(if (active) Color(0xFFFF784E).copy(alpha = 0.22f) else Color.White.copy(alpha = 0.06f))
                            .border(
                                1.dp,
                                if (active) Color(0xFFFF784E).copy(alpha = 0.45f) else Color.White.copy(alpha = 0.08f),
                                RoundedCornerShape(50)
                            )
                            .pressScale(pressedScale = 0.95f, isLiteMode = isLite) { onClick() }
                            .padding(horizontal = 10.dp, vertical = 5.dp)
                    ) {
                        Text(
                            text = label,
                            color = if (active) Color(0xFFFF784E) else Color.White.copy(alpha = 0.85f),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1
                        )
                    }
                }
            }

            // 3. Sleek Bottom Bar: Glass pill dock with 2.dp #FF784E progress hairline, sync-nudge, A-B, Share, and Play/Pause
            val bottomPillShape = RoundedCornerShape(28.dp)
            val liteBorderBrush = remember {
                Brush.linearGradient(listOf(Color(0xFF242429), Color(0xFF242429)))
            }
            val trackProgress = (playerState.currentPositionMs.toFloat() / playerState.durationMs.coerceAtLeast(1L).toFloat()).coerceIn(0f, 1f)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 12.dp)
                    .clip(bottomPillShape)
                    .background(if (isLite) Color(0xFF101013) else FloatingDockFill)
                    .border(
                        1.dp,
                        if (isLite) liteBorderBrush else FloatingDockRimBrush,
                        bottomPillShape
                    )
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(2.dp)
                        .background(Color.White.copy(alpha = 0.08f))
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(trackProgress)
                            .height(2.dp)
                            .background(Color(0xFFFF784E))
                    )
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                // Left: Compact sync-nudge controls (-0.5s, offset, Reset, +0.5s)
                Row(
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val offsetText = "${if (playerState.lyricsOffsetSec >= 0) "+" else ""}${String.format(java.util.Locale.US, "%.1f", playerState.lyricsOffsetSec)}s"
                    listOf("-0.5s" to -0.5, "Reset" to 0.0, "+0.5s" to 0.5).forEachIndexed { i, (label, delta) ->
                        if (i == 1) {
                            Text(
                                text = offsetText,
                                color = MaterialTheme.colorScheme.primary,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                style = TabularNumStyle,
                                modifier = Modifier.padding(horizontal = 2.dp)
                            )
                        }
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(Color.White.copy(alpha = 0.08f))
                                .clickable { onNudgeLyrics(delta) }
                                .padding(horizontal = 8.dp, vertical = 5.dp)
                        ) {
                            Text(
                                text = label,
                                color = Color.White.copy(alpha = 0.88f),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1
                            )
                        }
                    }
                }

                // Right: A-B loop arm pill + Share icon + Mini Play/Pause
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val primary = MaterialTheme.colorScheme.primary
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(
                                if (loopArmStage > 0) primary.copy(alpha = 0.22f)
                                else Color.White.copy(alpha = 0.08f)
                            )
                            .clickable {
                                val loopActive = playerState.loopStartMs >= 0L &&
                                    playerState.loopEndMs > playerState.loopStartMs
                                if (loopActive && loopArmStage == 0) {
                                    onClearLoop()
                                } else {
                                    loopArmStage = if (loopArmStage == 0) 1 else 0
                                    pendingLoopStartSec = -1.0
                                }
                            }
                            .padding(horizontal = 9.dp, vertical = 6.dp)
                    ) {
                        val loopActive = playerState.loopStartMs >= 0L &&
                            playerState.loopEndMs > playerState.loopStartMs
                        Text(
                            text = when {
                                loopArmStage == 1 -> "Tap A"
                                loopArmStage == 2 -> "Tap B"
                                loopActive -> "Clear A-B"
                                else -> "A-B"
                            },
                            color = if (loopArmStage > 0 || loopActive) primary else Color.White.copy(alpha = 0.8f),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1
                        )
                    }

                    val currLine = lyrics?.lines?.getOrNull(activeIdx)
                    val nextLine = lyrics?.lines?.getOrNull(activeIdx + 1)
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = 0.08f))
                            .pressScale(pressedScale = 0.95f, isLiteMode = isLite) {
                                val shareLines = listOfNotNull(currLine, nextLine)
                                    .ifEmpty { listOfNotNull(lyrics?.lines?.firstOrNull()) }
                                if (shareLines.isNotEmpty()) {
                                    coroutineScope.launch {
                                        LyricCardGenerator.shareCard(context, track, shareLines)
                                    }
                                }
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.Share,
                            contentDescription = "Share Lyric Card",
                            tint = Color.White,
                            modifier = Modifier.size(16.dp)
                        )
                    }

                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primary)
                            .pressScale(pressedScale = 0.95f, isLiteMode = isLite) {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onPlayPauseClick()
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = if (playerState.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                            contentDescription = "Play/Pause",
                            tint = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
                }
            }
        }
    }
}

private data class ParallaxStar(
    val x0: Float,
    val y0: Float,
    val radiusDp: Float,
    val phase: Float,
    val speedPxPerSec: Float,
    val layer: Int
)

/**
 * Strips emoji and pictograph characters from lyric lines so only pure, clean text is rendered.
 */
private fun stripLyricsEmojis(input: String): String {
    val sb = StringBuilder(input.length)
    var i = 0
    while (i < input.length) {
        val cp = Character.codePointAt(input, i)
        val count = Character.charCount(cp)
        val isEmoji = (cp in 0x1F300..0x1FAFF) ||
            (cp in 0x2600..0x27BF) ||
            (cp in 0xFE00..0xFE0F) ||
            cp == 0x200D
        if (!isEmoji) {
            sb.appendCodePoint(cp)
        }
        i += count
    }
    return sb.toString().replace(Regex("\\s{2,}"), " ").trim()
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun UpNextQueueSheet(
    playerState: PlayerUiState,
    onDismiss: () -> Unit,
    onQueueTrackClick: (Int) -> Unit,
    onQueueMove: (Int, Int) -> Unit = { _, _ -> },
    onEnergyArcSort: (EnergyArcMode) -> Unit = {},
    onDislikeTrack: (Track) -> Unit = {}
) {
    val isLite = playerState.isLiteMode
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val context = LocalContext.current
    val hapticQueue = LocalHapticFeedback.current
    var draggingIndex by remember { mutableStateOf<Int?>(null) }
    var dragOffsetY by remember { mutableFloatStateOf(0f) }
    val rowHeightPx = with(LocalDensity.current) { 68.dp.toPx() }

    val sheetShape = RoundedCornerShape(topStart = 32.dp, topEnd = 32.dp)
    val primary = MaterialTheme.colorScheme.primary

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = sheetShape,
        containerColor = if (isLite) Color(0xFF101013) else GlassSheetFill,
        scrimColor = Color.Black.copy(alpha = 0.58f),
        dragHandle = null
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .border(
                    1.dp,
                    if (isLite) Color(0xFF242429) else Color.White.copy(alpha = 0.14f),
                    sheetShape
                )
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 14.dp)
        ) {
            Box(
                modifier = Modifier
                    .align(Alignment.CenterHorizontally)
                    .width(36.dp)
                    .height(4.dp)
                    .clip(RoundedCornerShape(50))
                    .background(Color.White.copy(alpha = 0.25f))
            )
            Spacer(modifier = Modifier.height(14.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Up Next (${playerState.queue.size})",
                    color = TextPrimary,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold
                )
                if (playerState.isBuildingRadioMix) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(14.dp),
                            color = primary,
                            strokeWidth = 2.dp
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Building mix...", color = primary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            // Harmonic Energy-Arc ordering for the RDAMVM Up Next queue
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                EnergyArcMode.entries.forEach { arcMode ->
                    val selected = playerState.energyArcMode == arcMode.name
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(if (selected) primary.copy(alpha = 0.18f) else Color.White.copy(alpha = 0.06f))
                            .border(
                                1.dp,
                                if (selected) primary.copy(alpha = 0.55f) else Color.Transparent,
                                RoundedCornerShape(50)
                            )
                            .clickable {
                                hapticQueue.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onEnergyArcSort(arcMode)
                            }
                            .padding(horizontal = 11.dp, vertical = 6.dp)
                    ) {
                        Text(
                            text = if (arcMode == EnergyArcMode.WARM_UP_PEAK_COOL_DOWN) "Energy-Arc" else "High Energy",
                            color = if (selected) primary else Color.White.copy(alpha = 0.7f),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(420.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                itemsIndexed(
                    items = playerState.queue,
                    key = { idx, track -> "q_${track.effectiveId}_$idx" }
                ) { idx, qTrack ->
                    val isCurrent = idx == playerState.currentIndex
                    val isDragging = draggingIndex == idx
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .zIndex(if (isDragging) 1f else 0f)
                            .graphicsLayer {
                                translationY = if (isDragging) dragOffsetY else 0f
                                alpha = if (isDragging) 0.92f else 1f
                            }
                            .pointerInput(idx, playerState.queue.size) {
                                detectDragGesturesAfterLongPress(
                                    onDragStart = {
                                        draggingIndex = idx
                                        dragOffsetY = 0f
                                        hapticQueue.performHapticFeedback(HapticFeedbackType.LongPress)
                                    },
                                    onDragEnd = {
                                        val steps = (dragOffsetY / rowHeightPx).roundToInt()
                                        val dest = (idx + steps).coerceIn(0, (playerState.queue.size - 1).coerceAtLeast(0))
                                        if (dest != idx) onQueueMove(idx, dest)
                                        draggingIndex = null
                                        dragOffsetY = 0f
                                    },
                                    onDragCancel = {
                                        draggingIndex = null
                                        dragOffsetY = 0f
                                    },
                                    onDrag = { change, amount ->
                                        change.consume()
                                        dragOffsetY += amount.y
                                    }
                                )
                            }
                            .clip(RoundedCornerShape(14.dp))
                            .background(if (isCurrent) primary.copy(alpha = 0.14f) else Color.Transparent)
                            .border(
                                1.dp,
                                if (isCurrent) primary.copy(alpha = 0.45f) else Color.Transparent,
                                RoundedCornerShape(14.dp)
                            )
                            .pressScale(pressedScale = 0.95f, isLiteMode = isLite) { onQueueTrackClick(idx) }
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        AsyncImage(
                            model = ImageRequest.Builder(context)
                                .data(qTrack.effectiveArtwork)
                                .size(144)
                                .crossfade(true)
                                .build(),
                            contentDescription = qTrack.title,
                            modifier = Modifier
                                .size(44.dp)
                                .clip(RoundedCornerShape(10.dp)),
                            contentScale = ContentScale.Crop
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = qTrack.title,
                                color = if (isCurrent) primary else Color.White,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = qTrack.artist,
                                color = Color.White.copy(alpha = 0.65f),
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = qTrack.durationString.ifBlank { formatSeconds(qTrack.durationSec.toLong()) },
                            color = Color.White.copy(alpha = 0.60f),
                            fontSize = 12.sp,
                            style = TabularNumStyle
                        )
                        IconButton(
                            onClick = { onDislikeTrack(qTrack) },
                            modifier = Modifier.size(32.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.ThumbDown,
                                contentDescription = "Less like this",
                                tint = Color.White.copy(alpha = 0.55f),
                                modifier = Modifier.size(17.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Redesigned Boom 3D Audio Engine Modal Bottom Sheet.
 * - RoundedCornerShape(topStart = 32.dp, topEnd = 32.dp), Floating Dock Fill.
 * - Top glass card: Full Photo-Glass Mode toggle switch (#FA2D48 active track).
 * - Surround Soundstage glass card: Interactive circular radar with glowing #38BDF8 draggable sound orb + 8D Orbit pill + ON/BYPASS pill.
 * - Sleek custom 5.dp rounded sliders (no dots/ticks) with 16.dp white circular thumb.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Boom3dAudioSheet(
    playerState: PlayerUiState,
    onDismiss: () -> Unit,
    onLiteModeToggle: () -> Unit,
    on8DOrbitToggle: () -> Unit,
    onBoom3dToggle: (Boolean) -> Unit,
    onBoom3dWidthChange: (Float) -> Unit,
    onBoom3dElevationChange: (Float) -> Unit,
    onBoom3dSubBassToggle: (Boolean, Float) -> Unit,
    onBoom3dFidelityToggle: (Boolean, Float) -> Unit,
    onBoom3dRoomToggle: (Boolean, Float) -> Unit,
    onBoom3dNightModeToggle: (Boolean) -> Unit,
    onBoom3dProfileSelect: (String) -> Unit,
    onPresetSelected: (String) -> Unit,
    onEqualizerBandChanged: (Int, Float) -> Unit,
    onFxEnabledChanged: (Boolean) -> Unit,
    onCrossfadeChanged: (Float) -> Unit
) {
    val isLite = playerState.isLiteMode
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val sheetShape = RoundedCornerShape(topStart = 32.dp, topEnd = 32.dp)
    val primary = MaterialTheme.colorScheme.primary
    val onPrimary = MaterialTheme.colorScheme.onPrimary

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = sheetShape,
        containerColor = if (isLite) Color(0xFF101013) else GlassSheetFill,
        scrimColor = Color.Black.copy(alpha = 0.58f),
        dragHandle = null
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .border(
                    1.dp,
                    if (isLite) Color(0xFF242429) else Color.White.copy(alpha = 0.14f),
                    sheetShape
                )
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .align(Alignment.CenterHorizontally)
                    .width(36.dp)
                    .height(4.dp)
                    .clip(RoundedCornerShape(50))
                    .background(Color.White.copy(alpha = 0.25f))
            )

            // Top Glass Card: Full Photo-Glass Mode Toggle Switch (#FA2D48 active track)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(20.dp))
                    .background(if (isLite) Color(0xFF16161C) else GlassCardFill)
                    .border(1.dp, if (isLite) Color(0xFF242429) else GlassCardBorder, RoundedCornerShape(20.dp))
                    .padding(horizontal = 16.dp, vertical = 12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Full Photo-Glass Mode",
                            color = TextPrimary,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = if (isLite) "Pure OLED Lite Mode active (#000000)" else "Live blurred album backdrop & frosted glass",
                            color = Color.White.copy(alpha = 0.60f),
                            fontSize = 11.sp
                        )
                    }
                    Switch(
                        checked = !isLite,
                        onCheckedChange = { onLiteModeToggle() },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = onPrimary,
                            checkedTrackColor = primary,
                            uncheckedThumbColor = TextMuted,
                            uncheckedTrackColor = Color(0x26FFFFFF)
                        )
                    )
                }
            }

            // Surround Soundstage Glass Card
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(22.dp))
                    .background(if (isLite) Color(0xFF16161C) else GlassCardFill)
                    .border(1.dp, if (isLite) Color(0xFF242429) else GlassCardBorder, RoundedCornerShape(22.dp))
                    .padding(16.dp)
            ) {
                Column {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text(
                                text = "Boom 3D Audio Engine",
                                color = TextPrimary,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "Spatial Soundstage & DSP",
                                color = Color.White.copy(alpha = 0.60f),
                                fontSize = 11.sp
                            )
                        }

                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            // 8D Orbit Pill
                            Box(
                                modifier = Modifier
                                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                    .clip(RoundedCornerShape(50))
                                    .background(if (playerState.is8DOrbitEnabled) primary.copy(alpha = 0.20f) else Color.White.copy(alpha = 0.08f))
                                    .border(
                                        1.dp,
                                        if (playerState.is8DOrbitEnabled) primary else Color.White.copy(alpha = 0.16f),
                                        RoundedCornerShape(50)
                                    )
                                    .pressScale(pressedScale = 0.95f, isLiteMode = isLite) { on8DOrbitToggle() }
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = "8D Orbit",
                                    color = if (playerState.is8DOrbitEnabled) primary else Color.White.copy(alpha = 0.75f),
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }

                            // ON / BYPASS Pill
                            Box(
                                modifier = Modifier
                                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                    .clip(RoundedCornerShape(50))
                                    .background(if (playerState.boom3dActive) primary else Color.White.copy(alpha = 0.10f))
                                    .pressScale(pressedScale = 0.95f, isLiteMode = isLite) { onBoom3dToggle(!playerState.boom3dActive) }
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = if (playerState.boom3dActive) "ON" else "BYPASS",
                                    color = if (playerState.boom3dActive) onPrimary else Color.White.copy(alpha = 0.70f),
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(14.dp))

                    // Interactive Circular Radar with Glowing Draggable Sound Orb
                    BoomRadarStage(
                        widthPercent = playerState.boom3dWidth,
                        elevationDeg = playerState.boom3dElevation,
                        active = playerState.boom3dActive,
                        is8DOrbit = playerState.is8DOrbitEnabled,
                        onPositionDrag = { newWidth, newElev ->
                            onBoom3dWidthChange(newWidth)
                            onBoom3dElevationChange(newElev)
                        }
                    )

                    Spacer(modifier = Modifier.height(16.dp))

                    // 3D Soundstage Width
                    SliderHeaderRow(
                        label = "3D Soundstage Width",
                        valueText = "${playerState.boom3dWidth.toInt()}%",
                        valueColor = if (playerState.boom3dActive) primary else TextMuted
                    )
                    SleekGlassSlider(
                        value = playerState.boom3dWidth,
                        valueRange = 0f..200f,
                        activeColor = primary,
                        enabled = playerState.boom3dActive,
                        onValueChange = onBoom3dWidthChange
                    )

                    Spacer(modifier = Modifier.height(10.dp))

                    // Overhead Elevation
                    SliderHeaderRow(
                        label = "Overhead Elevation",
                        valueText = "${if (playerState.boom3dElevation > 0) "+" else ""}${playerState.boom3dElevation.toInt()}°",
                        valueColor = if (playerState.boom3dActive) primary else TextMuted
                    )
                    SleekGlassSlider(
                        value = playerState.boom3dElevation,
                        valueRange = -90f..90f,
                        activeColor = primary,
                        enabled = playerState.boom3dActive,
                        onValueChange = onBoom3dElevationChange
                    )

                    Spacer(modifier = Modifier.height(10.dp))

                    // Sub-Woofer Bass Boost
                    SliderHeaderRow(
                        label = "Sub-Woofer Bass Boost",
                        valueText = if (playerState.boom3dSubBassEnabled) "+${playerState.boom3dSubBassGainDb.toInt()} dB" else "OFF",
                        valueColor = if (playerState.boom3dActive && playerState.boom3dSubBassEnabled) primary else TextMuted
                    )
                    SleekGlassSlider(
                        value = playerState.boom3dSubBassGainDb,
                        valueRange = 0f..12f,
                        activeColor = primary,
                        enabled = playerState.boom3dActive,
                        onValueChange = { onBoom3dSubBassToggle(it > 0.2f, it) }
                    )

                    Spacer(modifier = Modifier.height(10.dp))

                    // Fidelity Clarity & Room Ambience
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        ModuleCard(
                            title = "FIDELITY",
                            enabled = playerState.boom3dActive && playerState.boom3dFidelityEnabled,
                            valueText = "+${playerState.boom3dFidelityGainDb.toInt()} dB",
                            onToggle = {
                                onBoom3dFidelityToggle(!playerState.boom3dFidelityEnabled, playerState.boom3dFidelityGainDb)
                            },
                            modifier = Modifier.weight(1f)
                        ) {
                            SleekGlassSlider(
                                value = playerState.boom3dFidelityGainDb,
                                valueRange = 0f..12f,
                                activeColor = primary,
                                enabled = playerState.boom3dActive && playerState.boom3dFidelityEnabled,
                                onValueChange = { onBoom3dFidelityToggle(true, it) }
                            )
                        }

                        ModuleCard(
                            title = "ROOM MIX",
                            enabled = playerState.boom3dActive && playerState.boom3dRoomEnabled,
                            valueText = "${playerState.boom3dRoomMixPercent.toInt()}%",
                            onToggle = {
                                onBoom3dRoomToggle(!playerState.boom3dRoomEnabled, playerState.boom3dRoomMixPercent)
                            },
                            modifier = Modifier.weight(1f)
                        ) {
                            SleekGlassSlider(
                                value = playerState.boom3dRoomMixPercent,
                                valueRange = 0f..100f,
                                activeColor = primary,
                                enabled = playerState.boom3dActive && playerState.boom3dRoomEnabled,
                                onValueChange = { onBoom3dRoomToggle(true, it) }
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    // Night Mode + Sound Profiles
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "SOUND PROFILES",
                            color = Color.White.copy(alpha = 0.60f),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 0.8.sp
                        )
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(if (playerState.boom3dNightModeEnabled) primary.copy(alpha = 0.18f) else Color.White.copy(alpha = 0.08f))
                                .border(
                                    1.dp,
                                    if (playerState.boom3dNightModeEnabled) primary else Color.White.copy(alpha = 0.14f),
                                    RoundedCornerShape(50)
                                )
                                .clickable { onBoom3dNightModeToggle(!playerState.boom3dNightModeEnabled) }
                                .padding(horizontal = 10.dp, vertical = 4.dp)
                        ) {
                            Text(
                                text = if (playerState.boom3dNightModeEnabled) "Night Mode ON" else "Night Mode",
                                color = if (playerState.boom3dNightModeEnabled) primary else Color.White.copy(alpha = 0.72f),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    val profiles = listOf(
                        "3D Holographic",
                        "Concert Hall",
                        "Subwoofer Thump",
                        "Vocal Air",
                        "Night Relaxation",
                        "Pure Direct (Bypass)"
                    )
                    LazyRow(
                        modifier = Modifier.fillMaxWidth(),
                        contentPadding = PaddingValues(horizontal = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(profiles) { profile ->
                            val selected = playerState.boom3dPreset.equals(profile, ignoreCase = true) ||
                                (profile == "Vocal Air" && playerState.boom3dPreset.equals("Acoustic & Vocal Air", ignoreCase = true))
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(50))
                                    .background(if (selected) primary else Color.White.copy(alpha = 0.08f))
                                    .clickable { onBoom3dProfileSelect(profile) }
                                    .padding(horizontal = 12.dp, vertical = 7.dp)
                            ) {
                                Text(
                                    text = profile,
                                    color = if (selected) onPrimary else Color.White.copy(alpha = 0.80f),
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }
            }

            // 5-Band Studio Equalizer & DJ Crossfade Glass Card
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(22.dp))
                    .background(if (isLite) Color(0xFF16161C) else GlassCardFill)
                    .border(1.dp, if (isLite) Color(0xFF242429) else GlassCardBorder, RoundedCornerShape(22.dp))
                    .padding(16.dp)
            ) {
                Column {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "5-Band Studio Equalizer",
                            color = TextPrimary,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Switch(
                            checked = playerState.eqEnabled,
                            onCheckedChange = onFxEnabledChanged,
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = onPrimary,
                                checkedTrackColor = primary,
                                uncheckedThumbColor = TextMuted,
                                uncheckedTrackColor = Color(0x26FFFFFF)
                            )
                        )
                    }

                    val eqPresets = listOf("Flat", "Bass Boost", "Vocal", "Studio", "Late Night", "Custom")
                    LazyRow(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(eqPresets) { preset ->
                            val isSelected = playerState.currentPreset.equals(preset, ignoreCase = true)
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(50))
                                    .background(if (isSelected) primary else Color.White.copy(alpha = 0.08f))
                                    .clickable { onPresetSelected(preset) }
                                    .padding(horizontal = 12.dp, vertical = 6.dp)
                            ) {
                                Text(
                                    text = preset,
                                    color = if (isSelected) onPrimary else Color.White.copy(alpha = 0.80f),
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    }

                    val bands = listOf("60 Hz", "230 Hz", "910 Hz", "3.6 kHz", "14 kHz")
                    bands.forEachIndexed { index, freq ->
                        val currentGain = playerState.eqBandsDb.getOrElse(index) { 0f }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = freq,
                                color = if (playerState.eqEnabled) Color.White else TextMuted,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.width(54.dp)
                            )
                            SleekGlassSlider(
                                value = currentGain,
                                valueRange = -12f..12f,
                                activeColor = primary,
                                enabled = playerState.eqEnabled,
                                onValueChange = { onEqualizerBandChanged(index, it) },
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                text = "${if (currentGain > 0f) "+" else ""}${String.format(java.util.Locale.US, "%.1f", currentGain)} dB",
                                color = if (playerState.eqEnabled && currentGain != 0f) primary else TextMuted,
                                fontSize = 11.sp,
                                style = TabularNumStyle,
                                textAlign = TextAlign.End,
                                modifier = Modifier.width(52.dp)
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    val crossfadeSec = playerState.crossfadeSeconds.roundToInt()
                    SliderHeaderRow(
                        label = "DJ Crossfade",
                        valueText = if (crossfadeSec == 0) "Off" else "${crossfadeSec}s",
                        valueColor = primary
                    )
                    SleekGlassSlider(
                        value = playerState.crossfadeSeconds,
                        valueRange = 0f..12f,
                        activeColor = primary,
                        enabled = true,
                        onValueChange = onCrossfadeChanged
                    )
                }
            }

            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}

@Composable
private fun SliderHeaderRow(
    label: String,
    valueText: String,
    valueColor: Color
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            color = Color.White.copy(alpha = 0.85f),
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium
        )
        Text(
            text = valueText,
            color = valueColor,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            style = TabularNumStyle
        )
    }
}

/**
 * Interactive Circular Radar with Glowing #38BDF8 Draggable Sound Orb.
 */
@Composable
private fun BoomRadarStage(
    widthPercent: Float,
    elevationDeg: Float,
    active: Boolean,
    is8DOrbit: Boolean,
    onPositionDrag: (Float, Float) -> Unit,
    modifier: Modifier = Modifier
) {
    val animWidth by animateFloatAsState(targetValue = widthPercent, label = "radar_width")
    val animElev by animateFloatAsState(targetValue = elevationDeg, label = "radar_elev")
    val primary = MaterialTheme.colorScheme.primary

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(168.dp),
        contentAlignment = Alignment.Center
    ) {
        Canvas(
            modifier = Modifier
                .size(168.dp)
                .pointerInput(active) {
                    if (!active) return@pointerInput
                    fun updateFromOffset(offset: Offset) {
                        val cx = size.width / 2f
                        val cy = size.height / 2f
                        val maxR = (size.width / 2f) * 0.82f
                        val dx = offset.x - cx
                        val dy = offset.y - cy
                        val dist = sqrt(dx * dx + dy * dy).coerceIn(0f, maxR)
                        val newWidth = ((dist / maxR) * 200f).coerceIn(0f, 200f)
                        val newElev = ((-dy / maxR) * 90f).coerceIn(-90f, 90f)
                        onPositionDrag(newWidth, newElev)
                    }
                    detectTapGestures { offset -> updateFromOffset(offset) }
                }
                .pointerInput(active) {
                    if (!active) return@pointerInput
                    detectDragGestures { change, _ ->
                        change.consume()
                        val cx = size.width / 2f
                        val cy = size.height / 2f
                        val maxR = (size.width / 2f) * 0.82f
                        val dx = change.position.x - cx
                        val dy = change.position.y - cy
                        val dist = sqrt(dx * dx + dy * dy).coerceIn(0f, maxR)
                        val newWidth = ((dist / maxR) * 200f).coerceIn(0f, 200f)
                        val newElev = ((-dy / maxR) * 90f).coerceIn(-90f, 90f)
                        onPositionDrag(newWidth, newElev)
                    }
                }
        ) {
            val cx = size.width / 2f
            val cy = size.height / 2f
            val outerR = (size.minDimension / 2f) * 0.86f

            // Concentric radar rings
            listOf(1.0f, 0.66f, 0.33f).forEach { factor ->
                drawCircle(
                    color = if (active) primary.copy(alpha = 0.22f) else Color.White.copy(alpha = 0.10f),
                    radius = outerR * factor,
                    center = Offset(cx, cy),
                    style = Stroke(width = 1.dp.toPx())
                )
            }

            // Crosshair axes
            drawLine(
                color = Color.White.copy(alpha = 0.08f),
                start = Offset(cx - outerR, cy),
                end = Offset(cx + outerR, cy),
                strokeWidth = 1.dp.toPx()
            )
            drawLine(
                color = Color.White.copy(alpha = 0.08f),
                start = Offset(cx, cy - outerR),
                end = Offset(cx, cy + outerR),
                strokeWidth = 1.dp.toPx()
            )

            // Listener center dot
            drawCircle(
                color = Color.White.copy(alpha = 0.75f),
                radius = 4.dp.toPx(),
                center = Offset(cx, cy)
            )

            // Glowing #38BDF8 draggable sound orb
            val radialNorm = (animWidth / 200f).coerceIn(0.1f, 1f)
            val elevNorm = (animElev / 90f).coerceIn(-1f, 1f)
            val orbY = cy - elevNorm * outerR * 0.72f
            val horizSpan = sqrt((1f - (elevNorm * 0.72f) * (elevNorm * 0.72f)).coerceAtLeast(0.05f))
            val orbX = cx + (radialNorm - 0.5f) * 2f * outerR * 0.45f * horizSpan
            val orbCenter = Offset(orbX, orbY)

            val orbColor = if (active) primary else Color.White.copy(alpha = 0.40f)
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(orbColor.copy(alpha = 0.45f), Color.Transparent),
                    center = orbCenter,
                    radius = 28.dp.toPx()
                ),
                radius = 28.dp.toPx(),
                center = orbCenter
            )
            drawCircle(
                color = orbColor,
                radius = 9.dp.toPx(),
                center = orbCenter
            )
            drawCircle(
                color = Color.White,
                radius = 4.dp.toPx(),
                center = orbCenter
            )
        }
    }
}

@Composable
private fun CircularArcScrubber(
    positionProvider: () -> Long,
    totalDurationMs: Long,
    onSeek: (Long) -> Unit,
    modifier: Modifier = Modifier
) {
    var dragFraction by remember { mutableStateOf<Float?>(null) }

    fun offsetToFraction(offset: Offset, size: androidx.compose.ui.unit.IntSize): Float {
        val cx = size.width / 2f
        val cy = size.height / 2f
        val angleRad = atan2((offset.y - cy).toDouble(), (offset.x - cx).toDouble())
        var deg = Math.toDegrees(angleRad).toFloat() + 90f
        if (deg < 0f) deg += 360f
        return (deg / 360f).coerceIn(0f, 1f)
    }

    val primary = MaterialTheme.colorScheme.primary
    val arcBrush = remember(primary) {
        Brush.linearGradient(
            colors = listOf(Color.White, primary)
        )
    }

    Canvas(
        modifier = modifier
            .pointerInput(totalDurationMs) {
                detectTapGestures { pos ->
                    val f = offsetToFraction(pos, size)
                    onSeek((f * totalDurationMs).toLong())
                }
            }
            .pointerInput(totalDurationMs) {
                detectDragGestures(
                    onDragStart = { pos -> dragFraction = offsetToFraction(pos, size) },
                    onDrag = { change, _ ->
                        change.consume()
                        dragFraction = offsetToFraction(change.position, size)
                    },
                    onDragEnd = {
                        dragFraction?.let { f -> onSeek((f * totalDurationMs).toLong()) }
                        dragFraction = null
                    },
                    onDragCancel = { dragFraction = null }
                )
            }
    ) {
        val strokePx = 3.dp.toPx()
        val inset = strokePx / 2f + 2.dp.toPx()
        val arcSize = Size(size.width - inset * 2f, size.height - inset * 2f)
        val topLeft = Offset(inset, inset)

        drawArc(
            color = Color.White.copy(alpha = 0.14f),
            startAngle = -90f,
            sweepAngle = 360f,
            useCenter = false,
            topLeft = topLeft,
            size = arcSize,
            style = Stroke(width = strokePx, cap = StrokeCap.Round)
        )

        val progress = dragFraction
            ?: (positionProvider().toFloat() / totalDurationMs.coerceAtLeast(1L).toFloat()).coerceIn(0f, 1f)
        drawArc(
            brush = arcBrush,
            startAngle = -90f,
            sweepAngle = 360f * progress,
            useCenter = false,
            topLeft = topLeft,
            size = arcSize,
            style = Stroke(width = strokePx, cap = StrokeCap.Round)
        )
    }
}

private fun formatSeconds(sec: Long): String {
    val m = sec / 60
    val s = sec % 60
    return String.format(java.util.Locale.US, "%d:%02d", m, s)
}

@Composable
private fun ModuleCard(
    title: String,
    enabled: Boolean,
    valueText: String,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .background(if (enabled) Color.White.copy(alpha = 0.08f) else Color.White.copy(alpha = 0.03f))
            .border(
                1.dp,
                if (enabled) Color.White.copy(alpha = 0.18f) else Color.White.copy(alpha = 0.08f),
                RoundedCornerShape(16.dp)
            )
            .padding(10.dp)
    ) {
        Column {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = title,
                    color = if (enabled) TextPrimary else TextMuted,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 0.5.sp
                )
                val primary = MaterialTheme.colorScheme.primary
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(if (enabled) primary.copy(alpha = 0.22f) else Color.White.copy(alpha = 0.08f))
                        .clickable { onToggle() }
                        .padding(horizontal = 7.dp, vertical = 2.dp)
                ) {
                    Text(
                        text = if (enabled) valueText else "OFF",
                        color = if (enabled) primary else TextMuted,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        style = TabularNumStyle
                    )
                }
            }
            Spacer(modifier = Modifier.height(4.dp))
            content()
        }
    }
}
