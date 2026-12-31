package com.melopair.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.PlaylistPlay
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.QueueMusic
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.TabRowDefaults
import androidx.compose.material3.TabRowDefaults.tabIndicatorOffset
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.melopair.app.ui.MeloPairViewModel
import com.melopair.app.ui.components.FrostedCard
import com.melopair.app.ui.components.GlassTier
import com.melopair.app.ui.components.LiquidGlassSurface
import com.melopair.app.ui.components.MeloGlassDialog
import com.melopair.app.ui.components.TrackItemRow
import com.melopair.app.ui.theme.BorderSubtle
import com.melopair.app.ui.theme.SurfaceCard
import com.melopair.app.ui.theme.SurfaceDark
import com.melopair.app.ui.theme.TextMuted
import com.melopair.app.ui.theme.TextPrimary
import com.melopair.app.ui.theme.TextSecondary

@Composable
fun LibraryScreen(
    viewModel: MeloPairViewModel,
    modifier: Modifier = Modifier
) {
    var selectedTab by remember { mutableIntStateOf(0) } // 0: Liked, 1: History, 2: Downloads, 3: Playlists
    val likedTracks by viewModel.likedTracks.collectAsState()
    val historyTracks by viewModel.historyTracks.collectAsState()
    val downloadedTracks by viewModel.downloadedTracks.collectAsState()
    val downloadedItems by viewModel.downloadedItems.collectAsState()
    val downloadStorageBytes by viewModel.downloadStorageBytes.collectAsState()
    val isImportingLocal by viewModel.isImportingLocal.collectAsState()
    val playlists by viewModel.playlists.collectAsState()

    val localFilePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) viewModel.importLocalFiles(uris)
    }
    val playerState by viewModel.playerUiState.collectAsState()

    val likedIds = remember(likedTracks) { likedTracks.map { it.effectiveId }.toSet() }
    val downloadedIds = remember(downloadedTracks) { downloadedTracks.map { it.effectiveId }.toSet() }

    var showNewPlaylistDialog by remember { mutableStateOf(false) }
    var newPlaylistName by remember { mutableStateOf("") }
    var showImportPlaylistDialog by remember { mutableStateOf(false) }
    var importUrl by remember { mutableStateOf("") }
    var importStatusMessage by remember { mutableStateOf<String?>(null) }
    var isImporting by remember { mutableStateOf(false) }

    val isLite = com.melopair.app.ui.theme.MeloTheme.isLite
    val primary = MaterialTheme.colorScheme.primary
    val onPrimary = MaterialTheme.colorScheme.onPrimary
    Column(
        modifier = modifier
            .fillMaxSize()
            .background(if (isLite) Color(0xFF000000) else Color.Transparent)
    ) {
        // Library Header
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 14.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Library",
                color = TextPrimary,
                fontSize = 24.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = (-0.5).sp
            )

            if (selectedTab == 3) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(
                        onClick = {
                            importStatusMessage = null
                            showImportPlaylistDialog = true
                        },
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(SurfaceCard)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Download,
                            contentDescription = "Import Playlist",
                            tint = TextPrimary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    IconButton(
                        onClick = { showNewPlaylistDialog = true },
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(primary)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Add,
                            contentDescription = "New Playlist",
                            tint = onPrimary,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }
        }

        // Liquid Glass Segmented Sub-Tabs Pill
        val tabTitles = listOf("Liked", "Recent", "Offline", "Playlists")
        LiquidGlassSurface(
            isLiteMode = isLite,
            tier = GlassTier.Chrome,
            shape = RoundedCornerShape(24.dp),
            cornerRadiusDp = 24.dp,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 4.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(4.dp),
                horizontalArrangement = Arrangement.SpaceEvenly
            ) {
                tabTitles.forEachIndexed { index, title ->
                    val isSelected = selectedTab == index
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(20.dp))
                            .background(if (isSelected) Color.White.copy(alpha = 0.14f) else Color.Transparent)
                            .border(
                                width = if (isSelected) 1.dp else 0.dp,
                                color = if (isSelected) primary.copy(alpha = 0.55f) else Color.Transparent,
                                shape = RoundedCornerShape(20.dp)
                            )
                            .clickable { selectedTab = index }
                            .padding(vertical = 10.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = title,
                            color = if (isSelected) Color.White else TextSecondary,
                            fontSize = 12.sp,
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
                        )
                    }
                }
            }
        }

        // Tab Content
        when (selectedTab) {
            0 -> {
                // Liked Songs
                if (likedTracks.isEmpty()) {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 24.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        item(key = "liked_empty_card") {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(22.dp))
                                    .background(Color.White.copy(alpha = 0.06f))
                                    .border(1.dp, Color.White.copy(alpha = 0.10f), RoundedCornerShape(22.dp))
                                    .padding(24.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(64.dp)
                                        .clip(CircleShape)
                                        .background(
                                            androidx.compose.ui.graphics.Brush.radialGradient(
                                                colors = listOf(
                                                    Color(0xFFFF784E).copy(alpha = 0.30f),
                                                    Color.Transparent
                                                )
                                            )
                                        ),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.FavoriteBorder,
                                        contentDescription = null,
                                        tint = Color(0xFFFF784E),
                                        modifier = Modifier.size(30.dp)
                                    )
                                }
                                Spacer(modifier = Modifier.height(12.dp))
                                Text(
                                    text = "No Liked Tracks Yet",
                                    color = Color.White,
                                    fontSize = 16.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = "Tap the heart on any song to save it here.",
                                    color = TextMuted,
                                    fontSize = 12.sp
                                )
                            }
                        }
                        if (historyTracks.isNotEmpty()) {
                            item(key = "quick_picks_header") {
                                Text(
                                    text = "QUICK PICKS TO LIKE",
                                    color = TextMuted,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    letterSpacing = 1.sp,
                                    modifier = Modifier.padding(top = 8.dp)
                                )
                            }
                            items(
                                items = historyTracks.take(3),
                                key = { "quick_pick_${it.effectiveId.ifBlank { it.title }}" }
                            ) { track ->
                                TrackItemRow(
                                    track = track,
                                    isPlaying = track.effectiveId == playerState.currentTrack?.effectiveId && playerState.isPlaying,
                                    isLiked = false,
                                    isDownloaded = downloadedIds.contains(track.effectiveId),
                                    onClick = { viewModel.playTrack(track) },
                                    onLikeClick = { viewModel.toggleLike(track) },
                                    onDownloadClick = { viewModel.toggleDownload(track) },
                                    onQueueAddClick = { viewModel.addToUpNext(track) },
                                    onPlayNextClick = { viewModel.playNext(track) }
                                )
                            }
                        }
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(top = 8.dp, bottom = 156.dp)
                    ) {
                        items(
                            items = likedTracks,
                            key = { "liked_${it.effectiveId.ifBlank { it.title }}" },
                            contentType = { "track_row" }
                        ) { track ->
                            TrackItemRow(
                                track = track,
                                isPlaying = track.effectiveId == playerState.currentTrack?.effectiveId && playerState.isPlaying,
                                isLiked = true,
                                isDownloaded = downloadedIds.contains(track.effectiveId),
                                onClick = { viewModel.playTrack(track) },
                                onLikeClick = { viewModel.toggleLike(track) },
                                onDownloadClick = { viewModel.toggleDownload(track) },
                                onQueueAddClick = { viewModel.addToUpNext(track) },
                                onPlayNextClick = { viewModel.playNext(track) }
                            )
                        }
                    }
                }
            }

            1 -> {
                // History
                if (historyTracks.isEmpty()) {
                    EmptyStateView(
                        icon = Icons.Rounded.History,
                        message = "No playback history yet.\nSongs you play will appear here.",
                        onExploreClick = { viewModel.currentTab.value = 0 }
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(top = 8.dp, bottom = 156.dp)
                    ) {
                        items(
                            items = historyTracks,
                            key = { "hist_${it.effectiveId.ifBlank { it.title }}" },
                            contentType = { "track_row" }
                        ) { track ->
                            TrackItemRow(
                                track = track,
                                isPlaying = track.effectiveId == playerState.currentTrack?.effectiveId && playerState.isPlaying,
                                isLiked = likedIds.contains(track.effectiveId),
                                isDownloaded = downloadedIds.contains(track.effectiveId),
                                onClick = { viewModel.playTrack(track) },
                                onLikeClick = { viewModel.toggleLike(track) },
                                onQueueAddClick = { viewModel.addToUpNext(track) },
                                onPlayNextClick = { viewModel.playNext(track) }
                            )
                        }
                    }
                }
            }

            2 -> {
                // Offline Downloads — managed here: storage used, local import, delete
                Column(modifier = Modifier.fillMaxSize()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "${downloadedItems.size} track(s) • ${formatBytes(downloadStorageBytes)}",
                            color = TextSecondary,
                            fontSize = 12.sp
                        )
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            TextButton(
                                onClick = { localFilePicker.launch(arrayOf("audio/*")) },
                                enabled = !isImportingLocal
                            ) {
                                if (isImportingLocal) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(14.dp),
                                        color = primary,
                                        strokeWidth = 2.dp
                                    )
                                } else {
                                    Icon(
                                        imageVector = Icons.Default.LibraryMusic,
                                        contentDescription = null,
                                        tint = primary,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = if (isImportingLocal) "Importing…" else "Import",
                                    color = primary,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                            if (downloadedItems.isNotEmpty()) {
                                TextButton(onClick = { viewModel.deleteAllDownloads() }) {
                                    Text("Clear all", color = Color(0xFFF87171), fontSize = 12.sp)
                                }
                            }
                        }
                    }

                    if (downloadedItems.isEmpty()) {
                        EmptyStateView(
                            icon = Icons.Rounded.CloudDownload,
                            message = "No offline downloads on this device.\nDownload a song or tap Import to add local audio.",
                            onExploreClick = { viewModel.currentTab.value = 0 }
                        )
                    } else {
                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(top = 4.dp, bottom = 156.dp)
                        ) {
                            items(
                                items = downloadedItems,
                                key = { "dl_${it.id}" },
                                contentType = { "download_row" }
                            ) { item ->
                                val track = item.toTrack()
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { viewModel.playTrack(track) }
                                        .padding(horizontal = 20.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(44.dp)
                                            .clip(RoundedCornerShape(10.dp))
                                            .background(SurfaceCard),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Download,
                                            contentDescription = null,
                                            tint = primary,
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                    Spacer(modifier = Modifier.width(12.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = item.title,
                                            color = if (track.effectiveId == playerState.currentTrack?.effectiveId) primary else TextPrimary,
                                            fontSize = 14.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1
                                        )
                                        Text(
                                            text = "${item.artist} • ${item.durationString} • ${formatBytes(item.fileSize)}",
                                            color = TextMuted,
                                            fontSize = 11.sp,
                                            maxLines = 1
                                        )
                                    }
                                    IconButton(onClick = { viewModel.deleteDownloadById(item.id) }) {
                                        Icon(
                                            imageVector = Icons.Default.Delete,
                                            contentDescription = "Delete download",
                                            tint = Color(0xFFF87171),
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            3 -> {
                // Playlists
                if (playlists.isEmpty()) {
                    EmptyStateView(
                        icon = Icons.Rounded.QueueMusic,
                        message = "No custom playlists yet.\nTap + above to create one, or explore trending tracks.",
                        onExploreClick = { viewModel.currentTab.value = 0 }
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        items(
                            items = playlists,
                            key = { "pl_${it.id}" },
                            contentType = { "playlist_row" }
                        ) { pl ->
                            FrostedCard(
                                modifier = Modifier.fillMaxWidth().clickable { /* Open playlist */ }
                            ) {
                                Row(
                                    modifier = Modifier.padding(16.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(48.dp)
                                            .clip(RoundedCornerShape(8.dp))
                                            .background(primary.copy(alpha = 0.16f)),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.PlaylistPlay,
                                            contentDescription = null,
                                            tint = primary,
                                            modifier = Modifier.size(28.dp)
                                        )
                                    }

                                    Spacer(modifier = Modifier.width(14.dp))

                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = pl.name,
                                            color = TextPrimary,
                                            fontSize = 16.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                        Spacer(modifier = Modifier.height(2.dp))
                                        Text(
                                            text = "${pl.trackCount} tracks • Created locally",
                                            color = TextSecondary,
                                            fontSize = 12.sp
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // Create Playlist Dialog
    if (showNewPlaylistDialog) {
        MeloGlassDialog(
            onDismissRequest = {
                newPlaylistName = ""
                showNewPlaylistDialog = false
            },
            title = "New Playlist",
            confirmButton = {
                TextButton(
                    onClick = {
                        if (newPlaylistName.isNotBlank()) {
                            viewModel.createPlaylist(newPlaylistName)
                            newPlaylistName = ""
                            showNewPlaylistDialog = false
                        }
                    }
                ) {
                    Text("Create", color = primary, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    newPlaylistName = ""
                    showNewPlaylistDialog = false
                }) {
                    Text("Cancel", color = TextSecondary)
                }
            }
        ) {
            OutlinedTextField(
                value = newPlaylistName,
                onValueChange = { newPlaylistName = it },
                placeholder = { Text("Playlist name...", color = TextMuted) },
                singleLine = true,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = TextPrimary,
                    unfocusedTextColor = TextPrimary,
                    focusedBorderColor = primary,
                    unfocusedBorderColor = BorderSubtle
                ),
                modifier = Modifier.fillMaxWidth()
            )
        }
    }

    if (showImportPlaylistDialog) {
        MeloGlassDialog(
            onDismissRequest = { if (!isImporting) showImportPlaylistDialog = false },
            title = "Import Playlist URL",
            confirmButton = {
                TextButton(
                    onClick = {
                        if (importUrl.isNotBlank() && !isImporting) {
                            isImporting = true
                            importStatusMessage = "Importing playlist..."
                            viewModel.importPlaylistFromUrl(importUrl) { success, msg ->
                                isImporting = false
                                importStatusMessage = msg
                                if (success) {
                                    importUrl = ""
                                    showImportPlaylistDialog = false
                                }
                            }
                        }
                    },
                    enabled = !isImporting && importUrl.isNotBlank()
                ) {
                    Text(if (isImporting) "Importing..." else "Import", color = primary, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showImportPlaylistDialog = false },
                    enabled = !isImporting
                ) {
                    Text("Cancel", color = TextSecondary)
                }
            }
        ) {
            Column {
                Text(
                    "Paste a public Spotify or YouTube Music playlist link:",
                    color = TextSecondary,
                    fontSize = 13.sp
                )
                Spacer(modifier = Modifier.height(10.dp))
                OutlinedTextField(
                    value = importUrl,
                    onValueChange = { importUrl = it },
                    placeholder = { Text("https://open.spotify.com/playlist/...", color = TextMuted, fontSize = 12.sp) },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = TextPrimary,
                        unfocusedTextColor = TextPrimary,
                        focusedBorderColor = primary,
                        unfocusedBorderColor = BorderSubtle
                    ),
                    modifier = Modifier.fillMaxWidth()
                )
                if (importStatusMessage != null) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = importStatusMessage.orEmpty(),
                        color = primary,
                        fontSize = 12.sp
                    )
                }
            }
        }
    }
}

private fun formatBytes(bytes: Long): String = when {
    bytes <= 0L -> "0 MB"
    bytes < 1024L * 1024L -> String.format("%.0f KB", bytes / 1024f)
    bytes < 1024L * 1024L * 1024L -> String.format("%.1f MB", bytes / (1024f * 1024f))
    else -> String.format("%.2f GB", bytes / (1024f * 1024f * 1024f))
}

@Composable
fun EmptyStateView(
    icon: ImageVector,
    message: String,
    onExploreClick: () -> Unit
) {
    val primary = MaterialTheme.colorScheme.primary
    val onPrimary = MaterialTheme.colorScheme.onPrimary
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 32.dp, vertical = 48.dp)
            .padding(bottom = 96.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = TextMuted.copy(alpha = 0.65f),
                modifier = Modifier.size(48.dp)
            )
            Spacer(modifier = Modifier.height(14.dp))
            Text(
                text = message,
                color = TextMuted,
                fontSize = 14.sp,
                textAlign = TextAlign.Center,
                lineHeight = 20.sp
            )
            Spacer(modifier = Modifier.height(18.dp))
            Button(
                onClick = onExploreClick,
                colors = ButtonDefaults.buttonColors(
                    containerColor = primary,
                    contentColor = onPrimary
                ),
                shape = RoundedCornerShape(50),
                contentPadding = PaddingValues(horizontal = 22.dp, vertical = 10.dp)
            ) {
                Text(
                    text = "Explore Trending",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}
