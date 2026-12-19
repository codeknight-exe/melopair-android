package com.melopair.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Devices
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.melopair.app.model.PlayerUiState
import com.melopair.app.ui.theme.FloatingDockFill
import com.melopair.app.ui.theme.FloatingDockRimBrush
import com.melopair.app.ui.theme.TextPrimary
import com.melopair.app.ui.theme.pressScale

@Composable
fun MiniPlayer(
    playerState: PlayerUiState,
    onExpandClick: () -> Unit,
    onPlayPauseClick: () -> Unit,
    onNextClick: () -> Unit,
    onPrevClick: () -> Unit = {},
    hasAvailableHandoff: Boolean = false,
    onHandoffClick: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val track = playerState.currentTrack ?: return
    val isLite = playerState.isLiteMode
    val haptic = LocalHapticFeedback.current
    val context = LocalContext.current

    val artModel = remember(track.effectiveArtwork) {
        ImageRequest.Builder(context)
            .data(track.effectiveArtwork)
            .size(144)
            .crossfade(true)
            .build()
    }

    val shape = RoundedCornerShape(18.dp)
    val liteBorderBrush = remember {
        Brush.linearGradient(listOf(Color(0xFF242429), Color(0xFF242429)))
    }

    var totalDrag by remember { mutableFloatStateOf(0f) }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .height(64.dp)
            .clip(shape)
            .background(if (isLite) Color(0xFF101013) else FloatingDockFill)
            .border(
                1.dp,
                if (isLite) liteBorderBrush else FloatingDockRimBrush,
                shape
            )
            .pressScale(pressedScale = 0.95f, isLiteMode = isLite) {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onExpandClick()
            }
            .pointerInput(Unit) {
                detectHorizontalDragGestures(
                    onDragStart = { totalDrag = 0f },
                    onDragEnd = {
                        if (totalDrag < -60f) {
                            onNextClick()
                        } else if (totalDrag > 60f) {
                            onPrevClick()
                        }
                        totalDrag = 0f
                    },
                    onHorizontalDrag = { _, dragAmount ->
                        totalDrag += dragAmount
                    }
                )
            }
    ) {
        // 2.dp #FF784E bottom hairline progress bar (replaces half-grey background fill)
        MiniPlayerProgressFill(
            progressProvider = {
                val dur = playerState.durationMs
                if (dur > 0L) (playerState.currentPositionMs.toFloat() / dur.toFloat()).coerceIn(0f, 1f) else 0f
            },
            isLite = isLite,
            modifier = Modifier.align(Alignment.BottomStart)
        )

        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // 40.dp Circular Album Art
            AsyncImage(
                model = artModel,
                contentDescription = track.title,
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .border(1.dp, Color.White.copy(alpha = 0.14f), CircleShape),
                contentScale = ContentScale.Crop
            )

            Spacer(modifier = Modifier.width(12.dp))

            // Track Title (Bold) + Artist (60% white) Column
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = track.title,
                    color = TextPrimary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = if (playerState.isCrossfading) "${track.artist} • Crossfading" else track.artist,
                    color = if (playerState.isCrossfading) MaterialTheme.colorScheme.primary else Color.White.copy(alpha = 0.60f),
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            if (hasAvailableHandoff) {
                IconButton(
                    onClick = onHandoffClick,
                    modifier = Modifier.size(48.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Devices,
                        contentDescription = "Handoff",
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            // Crisp Play/Pause Icon Button
            IconButton(
                onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onPlayPauseClick()
                },
                modifier = Modifier.size(48.dp)
            ) {
                Icon(
                    imageVector = if (playerState.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                    contentDescription = "Play/Pause",
                    tint = Color.White,
                    modifier = Modifier.size(24.dp)
                )
            }

            // Crisp Next Icon Button
            IconButton(
                onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onNextClick()
                },
                modifier = Modifier.size(48.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.SkipNext,
                    contentDescription = "Next Track",
                    tint = Color.White,
                    modifier = Modifier.size(24.dp)
                )
            }
        }
    }
}

@Composable
private fun MiniPlayerProgressFill(
    progressProvider: () -> Float,
    isLite: Boolean,
    modifier: Modifier = Modifier
) {
    val fraction = progressProvider()
    if (fraction > 0f) {
        Box(
            modifier = modifier
                .fillMaxWidth(fraction)
                .height(2.dp)
                .background(if (isLite) MaterialTheme.colorScheme.primary else Color(0xFFFF784E))
        )
    }
}
