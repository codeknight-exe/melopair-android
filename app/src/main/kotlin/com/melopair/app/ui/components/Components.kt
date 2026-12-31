package com.melopair.app.ui.components

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.PlaylistAdd
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import coil.compose.AsyncImagePainter
import coil.request.ImageRequest
import com.melopair.app.model.Track
import com.melopair.app.ui.theme.GlassSheetFill
import com.melopair.app.ui.theme.MeloTheme
import com.melopair.app.ui.theme.TextMuted
import com.melopair.app.ui.theme.TextPrimary
import com.melopair.app.ui.theme.TextSecondary

@Composable
fun TrackItemRow(
    track: Track,
    isPlaying: Boolean = false,
    isLiked: Boolean = false,
    isDownloaded: Boolean = false,
    onClick: () -> Unit,
    onLikeClick: () -> Unit = {},
    onDownloadClick: (() -> Unit)? = null,
    onQueueAddClick: (() -> Unit)? = null,
    onPlayNextClick: (() -> Unit)? = null
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (isPressed) 0.97f else 1f,
        animationSpec = spring(stiffness = 500f),
        label = "press_scale"
    )
    var showQueueSheet by remember { mutableStateOf(false) }

    val primary = MaterialTheme.colorScheme.primary
    val (cleanTitle, _) = remember(track.title) { formatTrackTitle(track.title) }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .scale(scale)
            .combinedClickable(
                interactionSource = interactionSource,
                indication = ripple(),
                onClick = onClick,
                onLongClick = {
                    if (onQueueAddClick != null || onPlayNextClick != null) showQueueSheet = true
                }
            )
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        val thumbShape = RoundedCornerShape(12.dp)
        Box(
            modifier = Modifier
                .size(48.dp)
                .clip(thumbShape)
                .background(Color(0xFF1E1E24)),
            contentAlignment = Alignment.Center
        ) {
            val artUrl = track.effectiveArtwork
            if (artUrl.isNotBlank()) {
                val context = LocalContext.current
                val imageReq = remember(artUrl) {
                    ImageRequest.Builder(context)
                        .data(artUrl)
                        .size(144)
                        .crossfade(true)
                        .build()
                }
                var imageState by remember(artUrl) { mutableStateOf<AsyncImagePainter.State>(AsyncImagePainter.State.Empty) }
                AsyncImage(
                    model = imageReq,
                    contentDescription = cleanTitle,
                    onState = { imageState = it },
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop
                )
                when (imageState) {
                    is AsyncImagePainter.State.Loading,
                    is AsyncImagePainter.State.Empty -> {
                        ShimmerBox(modifier = Modifier.fillMaxSize())
                    }
                    is AsyncImagePainter.State.Error -> {
                        Icon(
                            imageVector = Icons.Rounded.MusicNote,
                            contentDescription = null,
                            tint = TextMuted,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                    else -> Unit
                }
            } else {
                Icon(
                    imageVector = Icons.Rounded.MusicNote,
                    contentDescription = null,
                    tint = TextMuted,
                    modifier = Modifier.size(22.dp)
                )
            }
        }

        Spacer(modifier = Modifier.width(12.dp))

        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = cleanTitle,
                color = if (isPlaying) primary else TextPrimary,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(modifier = Modifier.height(2.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (isDownloaded) {
                    Icon(
                        imageVector = Icons.Default.CheckCircle,
                        contentDescription = "Offline",
                        tint = primary,
                        modifier = Modifier.size(12.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                }
                Text(
                    text = track.artist,
                    color = TextSecondary,
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                Text(
                    text = " • ${track.durationString.ifBlank { "3:30" }}",
                    color = TextSecondary,
                    fontSize = 13.sp,
                    maxLines = 1,
                    softWrap = false
                )
            }
        }

        if (onDownloadClick != null) {
            IconButton(onClick = onDownloadClick, modifier = Modifier.size(48.dp)) {
                Icon(
                    imageVector = if (isDownloaded) Icons.Default.CheckCircle else Icons.Default.ArrowDownward,
                    contentDescription = "Download",
                    tint = if (isDownloaded) primary else TextMuted,
                    modifier = Modifier.size(18.dp)
                )
            }
        }

        IconButton(onClick = onLikeClick, modifier = Modifier.size(48.dp)) {
            Icon(
                imageVector = if (isLiked) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                contentDescription = "Like",
                tint = if (isLiked) primary else TextMuted,
                modifier = Modifier.size(20.dp)
            )
        }

        if (onQueueAddClick != null) {
            IconButton(onClick = onQueueAddClick, modifier = Modifier.size(48.dp)) {
                Icon(
                    imageVector = Icons.Default.PlaylistAdd,
                    contentDescription = "Add to Up Next",
                    tint = TextMuted,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }

    if (showQueueSheet) {
        TrackQueueActionsSheet(
            track = track,
            onDismiss = { showQueueSheet = false },
            onAddToQueue = {
                showQueueSheet = false
                onQueueAddClick?.invoke()
            },
            onPlayNext = {
                showQueueSheet = false
                onPlayNextClick?.invoke()
            }
        )
    }
}

/**
 * Long-press actions for a song: append it to the end of Up Next ("Add to queue")
 * or slot it in right after the current track ("Play next").
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TrackQueueActionsSheet(
    track: Track,
    onDismiss: () -> Unit,
    onAddToQueue: () -> Unit,
    onPlayNext: () -> Unit
) {
    val isLite = MeloTheme.isLite
    val (cleanTitle, _) = remember(track.title) { formatTrackTitle(track.title) }
    val sheetShape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        shape = sheetShape,
        containerColor = if (isLite) Color(0xFF101013) else GlassSheetFill,
        scrimColor = Color.Black.copy(alpha = 0.56f),
        contentColor = Color.White,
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
                .padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 32.dp)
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
            Text(
                text = cleanTitle,
                color = TextPrimary,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = track.artist,
                color = TextMuted,
                fontSize = 13.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(modifier = Modifier.height(12.dp))
            SheetActionRow(
                icon = Icons.Default.PlaylistAdd,
                label = "Add to queue",
                onClick = onAddToQueue
            )
            SheetActionRow(
                icon = Icons.Default.SkipNext,
                label = "Play next",
                onClick = onPlayNext
            )
        }
    }
}

@Composable
private fun SheetActionRow(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = TextPrimary,
            modifier = Modifier.size(22.dp)
        )
        Spacer(modifier = Modifier.width(14.dp))
        Text(
            text = label,
            color = TextPrimary,
            fontSize = 15.sp,
            fontWeight = FontWeight.Medium
        )
    }
}

@Composable
fun ShimmerBox(modifier: Modifier = Modifier) {
    val transition = rememberInfiniteTransition(label = "thumb_shimmer")
    val progress by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1050),
            repeatMode = RepeatMode.Restart
        ),
        label = "shimmer_offset"
    )
    val startX = -120f + 360f * progress
    val brush = Brush.linearGradient(
        colors = listOf(
            Color(0xFF1E1E24),
            Color(0xFF2B2B34),
            Color(0xFF1E1E24)
        ),
        start = Offset(startX, 0f),
        end = Offset(startX + 120f, 120f)
    )
    Box(modifier = modifier.background(brush))
}

@Composable
fun FrostedCard(
    modifier: Modifier = Modifier,
    tier: GlassTier = GlassTier.Card,
    cornerRadiusDp: Dp = 20.dp,
    onClick: (() -> Unit)? = null,
    content: @Composable () -> Unit
) {
    val clickModifier = if (onClick != null) {
        Modifier.clickable(onClick = onClick)
    } else {
        Modifier
    }

    LiquidGlassSurface(
        tier = tier,
        shape = RoundedCornerShape(cornerRadiusDp),
        cornerRadiusDp = cornerRadiusDp,
        modifier = modifier.then(clickModifier)
    ) {
        content()
    }
}

/**
 * Unified Liquid Glass Dialog used across Settings, Library, Rooms, and Now Playing.
 */
@Composable
fun MeloGlassDialog(
    onDismissRequest: () -> Unit,
    title: String,
    confirmButton: @Composable () -> Unit,
    dismissButton: (@Composable () -> Unit)? = null,
    content: @Composable () -> Unit
) {
    Dialog(
        onDismissRequest = onDismissRequest,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        LiquidGlassSurface(
            tier = GlassTier.Sheet,
            shape = RoundedCornerShape(28.dp),
            cornerRadiusDp = 28.dp,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(22.dp)
            ) {
                Text(
                    text = title,
                    color = TextPrimary,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold
                )
                Spacer(modifier = Modifier.height(12.dp))
                content()
                Spacer(modifier = Modifier.height(18.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (dismissButton != null) {
                        dismissButton()
                        Spacer(modifier = Modifier.width(8.dp))
                    }
                    confirmButton()
                }
            }
        }
    }
}
