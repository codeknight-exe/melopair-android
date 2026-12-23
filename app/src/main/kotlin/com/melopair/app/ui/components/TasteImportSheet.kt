package com.melopair.app.ui.components

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.melopair.app.ui.TasteImportUiState
import com.melopair.app.ui.theme.GlassCardBorder
import com.melopair.app.ui.theme.GlassCardFill
import com.melopair.app.ui.theme.TextMuted
import com.melopair.app.ui.theme.TextPrimary
import com.melopair.app.ui.theme.TextSecondary

/**
 * "Bring your taste" import sheet: sources, progress and the imported-profile summary.
 * Only Google Takeout is enabled until the other adapters ship.
 */
@Composable
fun TasteImportSheet(
    state: TasteImportUiState,
    lastFmAvailable: Boolean,
    onDismiss: () -> Unit,
    onPickTakeout: (String) -> Unit,
    onImportLastFm: (String) -> Unit,
    spotifyAvailable: Boolean,
    onConnectSpotify: () -> Unit,
    innerTubeEnabled: Boolean,
    innerTubeConnected: Boolean,
    onInnerTubeAction: () -> Unit,
    onDisconnectInnerTube: () -> Unit,
    onAcceptMatch: (String) -> Unit,
    onRejectMatch: (String) -> Unit,
    onDelete: () -> Unit
) {
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) onPickTakeout(uri.toString())
    }
    val accent = MaterialTheme.colorScheme.primary
    var lastFmUser by remember { mutableStateOf("") }
    var showLastFmInput by remember { mutableStateOf(false) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.65f)),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp)
                .clip(RoundedCornerShape(24.dp))
                .background(Color(0xFF131315))
                .border(1.dp, GlassCardBorder, RoundedCornerShape(24.dp))
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Bring your taste",
                        color = TextPrimary,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Import your music history so your feed is yours from day one.",
                        color = TextSecondary,
                        fontSize = 12.sp
                    )
                }
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Default.Close, contentDescription = "Close", tint = TextSecondary)
                }
            }

            SourceRow(
                title = "Google Takeout",
                subtitle = "YouTube Music history + playlists (.zip)",
                actionLabel = "Choose .zip",
                enabled = !state.isImporting
            ) {
                picker.launch(arrayOf("application/zip", "application/octet-stream", "*/*"))
            }
            SourceRow(
                title = "Last.fm",
                subtitle = "Scrobbles from any service",
                actionLabel = if (lastFmAvailable) "Import" else "Soon",
                enabled = lastFmAvailable && !state.isImporting
            ) { showLastFmInput = !showLastFmInput }
            if (showLastFmInput && lastFmAvailable) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = lastFmUser,
                        onValueChange = { lastFmUser = it },
                        placeholder = { Text("Last.fm username", fontSize = 12.sp) },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(
                        onClick = { onImportLastFm(lastFmUser) },
                        enabled = lastFmUser.isNotBlank() && !state.isImporting
                    ) {
                        Text("Go", color = accent, fontSize = 12.sp)
                    }
                }
            }
            SourceRow(
                title = "Spotify",
                subtitle = "Liked songs, top tracks and history",
                actionLabel = if (spotifyAvailable) "Connect" else "Soon",
                enabled = spotifyAvailable && !state.isImporting
            ) { onConnectSpotify() }
            SourceRow(
                title = "YouTube Music account",
                subtitle = if (innerTubeConnected) {
                    "Connected - import liked songs and history"
                } else {
                    "Unofficial sign-in, opt-in"
                },
                actionLabel = when {
                    !innerTubeEnabled -> "Soon"
                    innerTubeConnected -> "Import"
                    else -> "Sign in"
                },
                enabled = innerTubeEnabled && !state.isImporting
            ) { onInnerTubeAction() }
            if (innerTubeConnected) {
                TextButton(
                    onClick = onDisconnectInnerTube,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Sign out of YouTube Music", color = TextMuted, fontSize = 11.sp)
                }
            }

            if (state.isImporting) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(GlassCardFill)
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = accent
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(state.statusText, color = TextPrimary, fontSize = 13.sp)
                    }
                    Text(
                        text = "${state.totalItems} items • ${state.matchedItems} matched",
                        color = TextMuted,
                        fontSize = 11.sp
                    )
                }
            }

            state.error?.let { message ->
                Text(message, color = Color(0xFFFF6B6B), fontSize = 12.sp)
            }

            if (state.hasProfile && !state.isImporting) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(GlassCardFill)
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.CheckCircle,
                        contentDescription = null,
                        tint = Color(0xFF4ADE80),
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "${state.profileTracks} tracks shaping your feed",
                        color = TextPrimary,
                        fontSize = 12.sp,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = onDelete) {
                        Text("Delete", color = Color(0xFFFF6B6B), fontSize = 12.sp)
                    }
                }
            }

            if (state.reviewItems.isNotEmpty() && !state.isImporting) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(GlassCardFill)
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "${state.reviewItems.size} matches need a check",
                        color = TextPrimary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    state.reviewItems.take(5).forEach { item ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = item.title,
                                    color = TextPrimary,
                                    fontSize = 12.sp,
                                    maxLines = 1
                                )
                                Text(text = item.artist, color = TextMuted, fontSize = 10.sp, maxLines = 1)
                            }
                            IconButton(onClick = { onAcceptMatch(item.matchId) }) {
                                Icon(
                                    imageVector = Icons.Default.Check,
                                    contentDescription = "Accept match",
                                    tint = Color(0xFF4ADE80),
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                            IconButton(onClick = { onRejectMatch(item.matchId) }) {
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = "Reject match",
                                    tint = Color(0xFFFF6B6B),
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(2.dp))
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Not now", color = TextMuted, fontSize = 12.sp)
            }
        }
    }
}

@Composable
private fun SourceRow(
    title: String,
    subtitle: String,
    actionLabel: String,
    enabled: Boolean,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(GlassCardFill)
            .border(1.dp, GlassCardBorder, RoundedCornerShape(14.dp))
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                color = if (enabled) TextPrimary else TextSecondary,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold
            )
            Text(text = subtitle, color = TextMuted, fontSize = 11.sp)
        }
        TextButton(onClick = onClick, enabled = enabled) {
            Text(
                text = actionLabel,
                color = if (enabled) MaterialTheme.colorScheme.primary else TextMuted,
                fontSize = 12.sp
            )
        }
    }
}
