package com.melopair.app.ui.screens

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CastConnected
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.MeetingRoom
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.ThumbUp
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.foundation.Image
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.melopair.app.rooms.RoomProtocol
import com.melopair.app.rooms.RoomQueueItem
import com.melopair.app.rooms.RoomReaction
import com.melopair.app.rooms.RoomTransport
import kotlinx.coroutines.delay
import com.melopair.app.ui.MeloPairViewModel
import com.melopair.app.ui.components.FrostedCard
import com.melopair.app.ui.components.SleekGlassSlider
import com.melopair.app.ui.theme.BorderSubtle
import com.melopair.app.ui.theme.TextMuted
import com.melopair.app.ui.theme.TextPrimary
import com.melopair.app.ui.theme.TextSecondary

@Composable
fun RoomsScreen(
    viewModel: MeloPairViewModel,
    modifier: Modifier = Modifier
) {
    val activeRoomCode by viewModel.activeRoomCode.collectAsState()
    val isHosting by viewModel.isHostingRoom.collectAsState()
    val roomCodeInput by viewModel.roomCodeInput.collectAsState()
    val playerState by viewModel.playerUiState.collectAsState()
    val syncState by viewModel.roomSyncState.collectAsState()
    val notice by viewModel.roomNotice.collectAsState()
    val discoveredRooms by viewModel.discoveredLanRooms.collectAsState()
    val searchResults by viewModel.searchResults.collectAsState()
    var showAdvancedJoin by remember { mutableStateOf(false) }
    var advancedJoinInput by remember { mutableStateOf("") }
    var showRoomSearchModal by remember { mutableStateOf(false) }
    var roomSearchQuery by remember { mutableStateOf("") }

    val primary = MaterialTheme.colorScheme.primary
    val onPrimary = MaterialTheme.colorScheme.onPrimary

    DisposableEffect(Unit) {
        viewModel.startLanRoomDiscovery()
        onDispose { viewModel.stopLanRoomDiscovery() }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(if (com.melopair.app.ui.theme.MeloTheme.isLite) Color(0xFF000000) else Color.Transparent)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)
            .padding(bottom = 156.dp)
    ) {
        Spacer(modifier = Modifier.height(16.dp))

        Text(
            text = "Melo Rooms",
            color = TextPrimary,
            fontSize = 24.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = (-0.5).sp
        )
        Text(
            text = "Silent Disco sync, shared voting queue and Karaoke Duel",
            color = TextMuted,
            fontSize = 13.sp
        )

        Spacer(modifier = Modifier.height(20.dp))

        if (activeRoomCode != null) {
            ActiveRoomCard(
                roomCode = activeRoomCode ?: "",
                isHosting = isHosting,
                transport = syncState.transport,
                connected = syncState.connected,
                hostAddress = syncState.hostAddress,
                clockOffsetMs = syncState.clockOffsetMs,
                driftMs = syncState.driftMs,
                driftDoubleMs = syncState.driftDoubleMs,
                jitterMs = syncState.jitterMs,
                pllLocked = syncState.pllLocked,
                autoSyncEnabled = syncState.autoSyncEnabled,
                rttMs = syncState.rttMs,
                membersCount = syncState.membersCount,
                roomMembers = syncState.members,
                nudgeMs = syncState.userLatencyNudgeMs,
                qrBitmap = syncState.qrBitmap,
                localJoinUrl = syncState.localJoinUrl,
                localBrowserQrBitmap = syncState.localBrowserQrBitmap,
                currentRoomLyrics = syncState.currentRoomLyrics,
                karaokeEnabled = syncState.karaokeMode,
                passTheAuxEnabled = syncState.passTheAuxEnabled,
                queue = syncState.queue,
                vibePrompts = syncState.vibePrompts,
                onNudge = { viewModel.setRoomLatencyNudge(it) },
                onAutoSyncToggle = { viewModel.setRoomAutoSync(!syncState.autoSyncEnabled) },
                onForceResync = { viewModel.forceRoomResync() },
                onSyncBeep = { viewModel.triggerRoomSyncBeep() },
                onCalibrateSpeaker = { viewModel.calibrateSpeakerOffset() },
                lowDataMode = syncState.lowDataGuestMode,
                onLowDataModeToggle = { viewModel.setRoomLowDataMode(!syncState.lowDataGuestMode) },
                cloudStatus = syncState.cloudStatus,
                chatMessages = syncState.chatMessages,
                onSendChat = { viewModel.sendRoomChat(it) },
                onDisconnect = { viewModel.disconnectRoom() },
                onKaraokeToggle = { viewModel.setRoomKaraoke(!syncState.karaokeMode) },
                onHostModeChange = { viewModel.setRoomHostMode(it) },
                onPassTheAuxToggle = { viewModel.setRoomPassTheAux(!syncState.passTheAuxEnabled) },
                onAddCurrent = { viewModel.addCurrentTrackToRoomQueue() },
                onOpenQueueSearch = { showRoomSearchModal = true },
                onVote = { viewModel.toggleRoomUpvote(it) },
                onReaction = { viewModel.sendRoomReaction(it) },
                onVibePrompt = { viewModel.sendRoomVibePrompt(it) },
                onTransferHost = { viewModel.transferRoomHost(it) },
                onKickMember = { viewModel.kickRoomMember(it) },
                reactions = syncState.reactions,
                currentTitle = playerState.currentTrack?.title
            )
            Spacer(modifier = Modifier.height(20.dp))
        }

        if (notice != null) {
            Text(
                text = notice ?: "",
                color = primary,
                fontSize = 12.sp,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { viewModel.dismissRoomNotice() }
                    .padding(vertical = 6.dp)
            )
            Spacer(modifier = Modifier.height(8.dp))
        }

        syncState.lastError?.let { message ->
            Text(
                text = message,
                color = primary,
                fontSize = 12.sp,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 6.dp)
            )
            Spacer(modifier = Modifier.height(8.dp))
        }

        // Host a Room
        FrostedCard(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(18.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(primary.copy(alpha = 0.18f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.CastConnected,
                            contentDescription = null,
                            tint = primary,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    Column {
                        Text("Host a Room", color = TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                        Text(
                            "Start a live synced room so friends can listen and vote together",
                            color = TextMuted,
                            fontSize = 12.sp
                        )
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(
                            androidx.compose.ui.graphics.Brush.verticalGradient(
                                colors = listOf(Color(0xFFFF8A65), Color(0xFFFF6B3D))
                            )
                        )
                        .border(1.dp, Color.White.copy(alpha = 0.22f), RoundedCornerShape(12.dp))
                        .clickable { viewModel.startHostRoom() },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "Start Hosting Room",
                        color = onPrimary,
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(16.dp))

        // Consumer-First Join Flow: 6-digit Room Code Hero Field + Expandable LAN/Invite Link
        FrostedCard(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(18.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(primary.copy(alpha = 0.18f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.MeetingRoom,
                            contentDescription = null,
                            tint = primary,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    Column {
                        Text("Join a Room", color = TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                        Text(
                            "Enter the 6-digit code shared by the host",
                            color = TextMuted,
                            fontSize = 12.sp
                        )
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = roomCodeInput,
                        onValueChange = { viewModel.roomCodeInput.value = it.filter { ch -> ch.isLetterOrDigit() }.take(6).uppercase() },
                        placeholder = { Text("Enter 6-digit room code", color = TextMuted, fontSize = 13.sp) },
                        trailingIcon = {
                            IconButton(onClick = { showAdvancedJoin = !showAdvancedJoin }) {
                                Icon(
                                    imageVector = Icons.Default.QrCodeScanner,
                                    contentDescription = "Scan or Paste Room Link",
                                    tint = primary,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(10.dp),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedTextColor = TextPrimary,
                            unfocusedTextColor = TextPrimary,
                            focusedBorderColor = primary,
                            unfocusedBorderColor = BorderSubtle
                        )
                    )

                    Spacer(modifier = Modifier.width(8.dp))

                    Button(
                        onClick = { viewModel.joinRoom(roomCodeInput) },
                        modifier = Modifier.height(52.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = primary,
                            contentColor = onPrimary
                        ),
                        shape = RoundedCornerShape(10.dp),
                        enabled = roomCodeInput.length >= 3
                    ) {
                        Text("Join", fontWeight = FontWeight.Bold)
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                // Expandable LAN IP or Invite Link disclosure
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { showAdvancedJoin = !showAdvancedJoin }
                        .padding(vertical = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Connect via LAN IP or Invite Link",
                        color = TextSecondary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium
                    )
                    Icon(
                        imageVector = if (showAdvancedJoin) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                        contentDescription = null,
                        tint = TextSecondary,
                        modifier = Modifier.size(18.dp)
                    )
                }

                AnimatedVisibility(visible = showAdvancedJoin) {
                    Column(modifier = Modifier.padding(top = 8.dp)) {
                        Text(
                            text = "Paste a melopair://room/CODE invite or LAN host:port (e.g. 192.168.1.5:38472 CODE)",
                            color = TextMuted,
                            fontSize = 11.sp
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            OutlinedTextField(
                                value = advancedJoinInput,
                                onValueChange = { advancedJoinInput = it },
                                placeholder = { Text("melopair://room/… or host:port", color = TextMuted, fontSize = 12.sp) },
                                singleLine = true,
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(10.dp),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedTextColor = TextPrimary,
                                    unfocusedTextColor = TextPrimary,
                                    focusedBorderColor = primary,
                                    unfocusedBorderColor = BorderSubtle
                                )
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Button(
                                onClick = { viewModel.joinRoom(advancedJoinInput) },
                                modifier = Modifier.height(52.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = primary,
                                    contentColor = onPrimary
                                ),
                                shape = RoundedCornerShape(10.dp),
                                enabled = advancedJoinInput.isNotBlank()
                            ) {
                                Text("Connect", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                            }
                        }
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(16.dp))

        // Balanced Lower Canvas 1: Nearby LAN Rooms
        FrostedCard(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(18.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "NEARBY LAN ROOMS",
                        color = primary,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.sp
                    )
                    Icon(
                        imageVector = Icons.Default.Wifi,
                        contentDescription = null,
                        tint = primary,
                        modifier = Modifier.size(16.dp)
                    )
                }

                Spacer(modifier = Modifier.height(12.dp))

                if (discoveredRooms.isEmpty()) {
                    val pulseTransition = rememberInfiniteTransition(label = "lan_radar_pulse")
                    val pulseScale by pulseTransition.animateFloat(
                        initialValue = 0.7f,
                        targetValue = 1.45f,
                        animationSpec = infiniteRepeatable(
                            animation = tween(durationMillis = 1500),
                            repeatMode = RepeatMode.Restart
                        ),
                        label = "pulse_scale"
                    )
                    val pulseAlpha by pulseTransition.animateFloat(
                        initialValue = 0.55f,
                        targetValue = 0f,
                        animationSpec = infiniteRepeatable(
                            animation = tween(durationMillis = 1500),
                            repeatMode = RepeatMode.Restart
                        ),
                        label = "pulse_alpha"
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier.size(36.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(28.dp)
                                    .scale(pulseScale)
                                    .alpha(pulseAlpha)
                                    .clip(CircleShape)
                                    .border(1.5.dp, primary, CircleShape)
                            )
                            Box(
                                modifier = Modifier
                                    .size(10.dp)
                                    .clip(CircleShape)
                                    .background(primary)
                            )
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        Text(
                            text = "Scanning local Wi-Fi for active rooms…",
                            color = TextSecondary,
                            fontSize = 13.sp
                        )
                    }
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        discoveredRooms.forEach { room ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(Color.White.copy(alpha = 0.06f))
                                    .border(1.dp, BorderSubtle, RoundedCornerShape(12.dp))
                                    .clickable { viewModel.joinRoom("${room.host}:${room.port} ${room.roomCode}") }
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column {
                                    Text(
                                        text = "Room ${room.roomCode}",
                                        color = TextPrimary,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Bold,
                                        fontFamily = FontFamily.Monospace
                                    )
                                    Text(
                                        text = "${room.host}:${room.port}",
                                        color = TextMuted,
                                        fontSize = 11.sp,
                                        fontFamily = FontFamily.Monospace
                                    )
                                }
                                Text(
                                    text = "Tap to Join",
                                    color = primary,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(16.dp))

        // Balanced Lower Canvas 2: How Melo Rooms Work (3-step glass card)
        FrostedCard(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(18.dp)) {
                Text(
                    text = "HOW MELO ROOMS WORK",
                    color = primary,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.sp
                )
                Spacer(modifier = Modifier.height(12.dp))
                val steps = listOf(
                    "1. Host or Enter Code" to "Start a room or join with a 6-digit code.",
                    "2. Sync Playback" to "Every device locks to the same beat in real time.",
                    "3. Vote & Sing Live" to "Upvote the shared queue and toggle Karaoke Duel."
                )
                steps.forEachIndexed { idx, (title, desc) ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = if (idx == 1) 8.dp else 0.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(24.dp)
                                .clip(CircleShape)
                                .background(primary.copy(alpha = 0.16f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "${idx + 1}",
                                color = primary,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        Spacer(modifier = Modifier.width(10.dp))
                        Column {
                            Text(text = title, color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                            Text(text = desc, color = TextMuted, fontSize = 11.sp)
                        }
                    }
                }
            }
        }
    }

    if (showRoomSearchModal) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { showRoomSearchModal = false },
            containerColor = Color(0xFF0D0D0F),
            title = {
                Text(
                    text = "Add Song to Room Queue",
                    color = TextPrimary,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = roomSearchQuery,
                        onValueChange = { q ->
                            roomSearchQuery = q
                            viewModel.onSearchQueryChanged(q)
                        },
                        singleLine = true,
                        placeholder = { Text("Search songs or artists...", color = TextMuted, fontSize = 13.sp) },
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = primary,
                            unfocusedBorderColor = BorderSubtle,
                            focusedTextColor = TextPrimary,
                            unfocusedTextColor = TextPrimary
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (searchResults.isEmpty()) {
                        Text(
                            text = if (roomSearchQuery.isBlank()) "Type a song or artist name to search." else "Searching...",
                            color = TextMuted,
                            fontSize = 12.sp
                        )
                    } else {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(260.dp)
                                .verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            searchResults.take(12).forEach { track ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(Color.White.copy(alpha = 0.06f))
                                        .clickable {
                                            viewModel.addTrackToRoomQueue(track)
                                            showRoomSearchModal = false
                                        }
                                        .padding(horizontal = 10.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = track.title,
                                            color = TextPrimary,
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = track.artist,
                                            color = TextMuted,
                                            fontSize = 11.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = "+ Add",
                                        color = primary,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = { showRoomSearchModal = false },
                    colors = ButtonDefaults.buttonColors(containerColor = Color.White.copy(alpha = 0.12f))
                ) {
                    Text("Close", color = TextPrimary)
                }
            }
        )
    }
}

@Composable
private fun ActiveRoomCard(
    roomCode: String,
    isHosting: Boolean,
    transport: RoomTransport,
    connected: Boolean,
    hostAddress: String,
    clockOffsetMs: Long,
    driftMs: Long,
    driftDoubleMs: Double,
    jitterMs: Double,
    pllLocked: Boolean,
    autoSyncEnabled: Boolean,
    rttMs: Long,
    membersCount: Int,
    roomMembers: List<com.melopair.app.rooms.RoomMember>,
    nudgeMs: Long,
    qrBitmap: android.graphics.Bitmap?,
    localJoinUrl: String?,
    localBrowserQrBitmap: android.graphics.Bitmap?,
    currentRoomLyrics: String?,
    karaokeEnabled: Boolean,
    passTheAuxEnabled: Boolean,
    queue: List<RoomQueueItem>,
    vibePrompts: List<com.melopair.app.rooms.RoomVibePrompt>,
    currentTitle: String?,
    reactions: List<RoomReaction>,
    onNudge: (Long) -> Unit,
    onAutoSyncToggle: () -> Unit,
    onForceResync: () -> Unit,
    onSyncBeep: () -> Unit,
    onCalibrateSpeaker: () -> Unit,
    lowDataMode: Boolean,
    onLowDataModeToggle: () -> Unit,
    cloudStatus: String,
    chatMessages: List<com.melopair.app.rooms.RoomVibePrompt>,
    onSendChat: (String) -> Unit,
    onDisconnect: () -> Unit,
    onKaraokeToggle: () -> Unit,
    onHostModeChange: (RoomTransport) -> Unit,
    onPassTheAuxToggle: () -> Unit,
    onAddCurrent: () -> Unit,
    onOpenQueueSearch: () -> Unit,
    onVote: (String) -> Unit,
    onReaction: (String) -> Unit,
    onVibePrompt: (String) -> Unit,
    onTransferHost: (String) -> Unit,
    onKickMember: (String) -> Unit
) {
    val primary = MaterialTheme.colorScheme.primary
    val clipboardManager = LocalClipboardManager.current
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    var showChatStrip by remember { mutableStateOf(false) }
    var chatInput by remember { mutableStateOf("") }
    val micPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) onCalibrateSpeaker()
    }
    val cloudShareUrl = "${RoomProtocol.CLOUD_JOIN_URL_PREFIX}$roomCode"
    val hasLocalUrl = !localJoinUrl.isNullOrBlank()
    var useLocalShareUrl by remember(roomCode, transport) {
        mutableStateOf(transport == RoomTransport.DESKTOP_HOST)
    }
    val activeShareUrl = if (useLocalShareUrl) (localJoinUrl ?: "Wi-Fi / Hotspot disconnected") else cloudShareUrl
    var copiedFeedback by remember { mutableStateOf(false) }
    LaunchedEffect(copiedFeedback) {
        if (copiedFeedback) {
            delay(2000L)
            copiedFeedback = false
        }
    }
    com.melopair.app.ui.components.LiquidGlassSurface(
        shape = RoundedCornerShape(24.dp),
        cornerRadiusDp = 24.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(10.dp)
                            .clip(CircleShape)
                            .background(if (connected) Color(0xFF34D399) else Color(0xFFF59E0B))
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = if (isHosting) "HOSTING ROOM" else "SYNCED SATELLITE",
                        color = primary,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.sp
                    )
                }

                IconButton(
                    onClick = onDisconnect,
                    modifier = Modifier.size(28.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "Disconnect",
                        tint = TextSecondary,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(6.dp))

            Text(
                text = roomCode,
                color = TextPrimary,
                fontSize = 28.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace,
                letterSpacing = 2.sp
            )

            Spacer(modifier = Modifier.height(4.dp))

            val protocol = when (transport) {
                RoomTransport.DESKTOP_HOST -> "Desktop LAN host ($hostAddress)"
                RoomTransport.CLOUD_RELAY -> "Cloudflare Room relay (orbit-57cd6 time)"
            }
            Text(
                text = "Protocol: $protocol\nClock offset: ${clockOffsetMs}ms - RTT ${rttMs}ms - Drift ${driftMs}ms\nMembers: $membersCount",
                color = TextMuted,
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace
            )

            if (roomMembers.isNotEmpty()) {
                Spacer(modifier = Modifier.height(8.dp))
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    roomMembers.forEach { member ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(Color.White.copy(alpha = 0.04f))
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                modifier = Modifier.weight(1f),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "${member.deviceName} (${member.platform})",
                                    color = TextSecondary,
                                    fontSize = 11.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(4.dp))
                                        .background(primary.copy(alpha = 0.14f))
                                        .padding(horizontal = 5.dp, vertical = 2.dp)
                                ) {
                                    Text(
                                        text = if (transport == RoomTransport.DESKTOP_HOST) "Local" else "Cloud",
                                        color = primary,
                                        fontSize = 9.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                            if (isHosting && roomMembers.size > 1) {
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text(
                                        text = "Make Host",
                                        color = primary,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier
                                            .clickable { onTransferHost(member.uid) }
                                            .padding(horizontal = 4.dp, vertical = 2.dp)
                                    )
                                    Text(
                                        text = "Remove",
                                        color = Color(0xFFFF6B6B),
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier
                                            .clickable { onKickMember(member.uid) }
                                            .padding(horizontal = 4.dp, vertical = 2.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }

            AnimatedVisibility(visible = vibePrompts.isNotEmpty()) {
                val latest = vibePrompts.lastOrNull()
                if (latest != null) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 8.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color(0x26FF784E))
                            .border(1.dp, Color(0x59FF784E), RoundedCornerShape(12.dp))
                            .padding(horizontal = 12.dp, vertical = 8.dp)
                    ) {
                        Text(
                            text = "${latest.senderName}: ${latest.text}",
                            color = Color.White,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }

            AnimatedVisibility(visible = reactions.isNotEmpty()) {
                ReactionBursts(reactions = reactions)
            }

            Spacer(modifier = Modifier.height(12.dp))

            // Share & Copy Link controls (visible to both Host and Guests)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color.White.copy(alpha = 0.04f))
                    .border(1.dp, BorderSubtle, RoundedCornerShape(16.dp))
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = if (hasLocalUrl && useLocalShareUrl) "LOCAL WI-FI LINK" else "INVITE LINK",
                        color = TextMuted,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.sp
                    )
                    if (isHosting || hasLocalUrl) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            ShareModeChip(
                                label = "Global",
                                selected = !useLocalShareUrl,
                                primary = primary,
                                onClick = {
                                    useLocalShareUrl = false
                                    if (isHosting) onHostModeChange(RoomTransport.CLOUD_RELAY)
                                }
                            )
                            ShareModeChip(
                                label = "Local",
                                selected = useLocalShareUrl,
                                primary = primary,
                                onClick = {
                                    useLocalShareUrl = true
                                    if (isHosting) onHostModeChange(RoomTransport.DESKTOP_HOST)
                                }
                            )
                        }
                    }
                }

                Text(
                    text = activeShareUrl,
                    color = if (useLocalShareUrl && !hasLocalUrl) Color(0xFFF59E0B) else TextSecondary,
                    fontSize = 12.sp,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (useLocalShareUrl && !hasLocalUrl) {
                    Text(
                        text = "Connect to Wi-Fi or turn on Hotspot to generate a Local LAN link.",
                        color = Color(0xFFF59E0B),
                        fontSize = 11.sp
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(12.dp))
                            .background(
                                if (copiedFeedback) Color(0xFF34D399).copy(alpha = 0.18f)
                                else Color.White.copy(alpha = 0.08f)
                            )
                            .clickable {
                                clipboardManager.setText(AnnotatedString(activeShareUrl))
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                copiedFeedback = true
                            }
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = if (copiedFeedback) Icons.Default.Check else Icons.Default.ContentCopy,
                            contentDescription = if (copiedFeedback) "Copied" else "Copy Link",
                            tint = if (copiedFeedback) Color(0xFF34D399) else TextPrimary,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = if (copiedFeedback) "Copied!" else "Copy Link",
                            color = if (copiedFeedback) Color(0xFF34D399) else TextPrimary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }

                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(12.dp))
                            .background(primary.copy(alpha = 0.20f))
                            .clickable {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                val sendIntent = Intent(Intent.ACTION_SEND).apply {
                                    type = "text/plain"
                                    putExtra(Intent.EXTRA_TITLE, "Join my MeloPair Melo Room")
                                    putExtra(
                                        Intent.EXTRA_TEXT,
                                        "Listen together with me on MeloPair! \uD83C\uDFA7\nRoom Code: $roomCode\nJoin here:$activeShareUrl"
                                    )
                                }
                                val chooser = Intent.createChooser(sendIntent, "Share Melo Room").apply {
                                    if (context !is Activity) {
                                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                    }
                                }
                                context.startActivity(chooser)
                            }
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.Share,
                            contentDescription = "Share",
                            tint = primary,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "Share",
                            color = primary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }

            // Pro PLL Sync Control Bar (Telemetry, Auto-Sync, Force Resync, 1 kHz Sync Beep, Hardware Nudge)
            Spacer(modifier = Modifier.height(14.dp))
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color(0xFF141418).copy(alpha = 0.85f))
                    .border(1.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(14.dp))
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val isLocked = isHosting || pllLocked || kotlin.math.abs(driftDoubleMs) <= 1.0
                    val statusColor = if (!connected) TextMuted else if (isLocked) Color(0xFF34D399) else Color(0xFFF59E0B)
                    val telemetryText = when {
                        !connected -> "Connecting..."
                        isHosting -> "Host Master Clock"
                        isLocked -> "Locked • ${"%.1f".format(kotlin.math.abs(driftDoubleMs))} ms"
                        else -> "Drift • ${"%+.1f".format(driftDoubleMs)} ms"
                    }
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(statusColor.copy(alpha = 0.14f))
                            .border(1.dp, statusColor.copy(alpha = 0.35f), RoundedCornerShape(50))
                            .padding(horizontal = 10.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(7.dp)
                                .clip(CircleShape)
                                .background(statusColor)
                        )
                        Text(
                            text = telemetryText,
                            color = statusColor,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            style = TextStyle(fontFeatureSettings = "tnum")
                        )
                    }
                    Text(
                        text = "$cloudStatus • RTT ${rttMs}ms • Jitter ${"%.1f".format(jitterMs)}ms",
                        color = if (cloudStatus.contains("Connected")) Color(0xFF34D399) else TextMuted,
                        fontSize = 11.sp,
                        style = TextStyle(fontFeatureSettings = "tnum")
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (!isHosting) {
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(
                                    if (autoSyncEnabled) primary.copy(alpha = 0.18f)
                                    else Color.White.copy(alpha = 0.06f)
                                )
                                .border(
                                    1.dp,
                                    if (autoSyncEnabled) primary.copy(alpha = 0.45f)
                                    else Color.White.copy(alpha = 0.08f),
                                    RoundedCornerShape(12.dp)
                                )
                                .clickable {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onAutoSyncToggle()
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = if (autoSyncEnabled) "Auto-Sync ON" else "Auto-Sync OFF",
                                color = if (autoSyncEnabled) primary else TextSecondary,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }

                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(Color.White.copy(alpha = 0.08f))
                                .border(1.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(12.dp))
                                .clickable {
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    onForceResync()
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "Force Resync",
                                color = TextPrimary,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }

                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color(0xFFFF784E).copy(alpha = 0.16f))
                            .border(1.dp, Color(0xFFFF784E).copy(alpha = 0.35f), RoundedCornerShape(12.dp))
                            .clickable {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                onSyncBeep()
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "Sync Beep",
                            color = Color(0xFFFF784E),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }

                // Auto-Calibrate Speaker + Low-Data Mode + Collapsible Chat toggle
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(44.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color.White.copy(alpha = 0.06f))
                            .border(1.dp, Color.White.copy(alpha = 0.10f), RoundedCornerShape(12.dp))
                            .clickable {
                                val granted = ContextCompat.checkSelfPermission(
                                    context,
                                    Manifest.permission.RECORD_AUDIO
                                ) == PackageManager.PERMISSION_GRANTED
                                if (granted) onCalibrateSpeaker()
                                else micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "Auto-Calibrate Speaker",
                            color = TextPrimary,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    if (!isHosting) {
                        Box(
                            modifier = Modifier
                                .height(44.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (lowDataMode) primary.copy(alpha = 0.18f) else Color.White.copy(alpha = 0.06f))
                                .border(1.dp, if (lowDataMode) primary.copy(alpha = 0.4f) else Color.White.copy(alpha = 0.10f), RoundedCornerShape(12.dp))
                                .clickable { onLowDataModeToggle() }
                                .padding(horizontal = 12.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = if (lowDataMode) "Low-Data ON" else "Low-Data",
                                color = if (lowDataMode) primary else TextSecondary,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }

                    Box(
                        modifier = Modifier
                            .height(44.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(if (showChatStrip) primary.copy(alpha = 0.18f) else Color.White.copy(alpha = 0.06f))
                            .border(1.dp, Color.White.copy(alpha = 0.10f), RoundedCornerShape(12.dp))
                            .clickable { showChatStrip = !showChatStrip }
                            .padding(horizontal = 12.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "Chat (${chatMessages.size})",
                            color = if (showChatStrip) primary else TextSecondary,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }

                AnimatedVisibility(visible = showChatStrip) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color.White.copy(alpha = 0.04f))
                            .border(1.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(12.dp))
                            .padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        if (chatMessages.isEmpty()) {
                            Text("No messages yet", color = TextMuted, fontSize = 11.sp)
                        } else {
                            chatMessages.takeLast(5).forEach { m ->
                                Text(
                                    text = "${m.senderName}: ${m.text}",
                                    color = TextSecondary,
                                    fontSize = 12.sp
                                )
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            OutlinedTextField(
                                value = chatInput,
                                onValueChange = { chatInput = it },
                                singleLine = true,
                                placeholder = { Text("Say something...", color = TextMuted, fontSize = 12.sp) },
                                modifier = Modifier.weight(1f),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = primary,
                                    unfocusedBorderColor = BorderSubtle,
                                    focusedTextColor = TextPrimary,
                                    unfocusedTextColor = TextPrimary
                                )
                            )
                            Button(
                                onClick = {
                                    if (chatInput.isNotBlank()) {
                                        onSendChat(chatInput)
                                        chatInput = ""
                                    }
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = primary)
                            ) {
                                Text("Send", color = Color.Black, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }

                if (!isHosting) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Hardware Latency Nudge: ${if (nudgeMs >= 0) "+$nudgeMs" else "$nudgeMs"} ms",
                            color = TextSecondary,
                            fontSize = 12.sp,
                            style = TextStyle(fontFeatureSettings = "tnum")
                        )
                        if (nudgeMs != 0L) {
                            Text(
                                text = "Reset 0ms",
                                color = primary,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable { onNudge(0L) }
                                    .padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                    }
                    SleekGlassSlider(
                        value = nudgeMs.toFloat(),
                        onValueChange = { onNudge(it.toLong()) },
                        valueRange = -250f..250f,
                        activeColor = primary
                    )
                }
            }

            if (isHosting && (qrBitmap != null || localBrowserQrBitmap != null)) {
                Spacer(modifier = Modifier.height(10.dp))
                val activeQr = localBrowserQrBitmap ?: qrBitmap
                if (activeQr != null) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color.White)
                            .padding(12.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Image(
                            bitmap = activeQr.asImageBitmap(),
                            contentDescription = "Room QR Code",
                            modifier = Modifier.size(150.dp)
                        )
                    }
                }
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = "App Code: melopair://room/$roomCode",
                    color = TextSecondary,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace
                )
                if (!localJoinUrl.isNullOrBlank()) {
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "Browser Join (No App): $localJoinUrl",
                        color = primary,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace
                    )
                }
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "Scan with the MeloPair camera or desktop app to join",
                    color = TextMuted,
                    fontSize = 11.sp,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth()
                )
            }

            Spacer(modifier = Modifier.height(14.dp))

            // Karaoke Duel toggle
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(if (karaokeEnabled) primary.copy(alpha = 0.16f) else Color.White.copy(alpha = 0.05f))
                    .clickable { onKaraokeToggle() }
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Karaoke Duel",
                        color = if (karaokeEnabled) primary else TextPrimary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Mid-Side vocal cut with sub-120Hz bass pass-through",
                        color = TextMuted,
                        fontSize = 11.sp
                    )
                }
                Text(
                    text = if (karaokeEnabled) "ON" else "OFF",
                    color = if (karaokeEnabled) primary else TextMuted,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold
                )
            }

            Spacer(modifier = Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("\uD83D\uDD25", "\u2764\uFE0F", "\uD83C\uDFA7", "\uD83C\uDFA4", "\u26A1").forEach { emoji ->
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(Color.White.copy(alpha = 0.08f))
                            .border(1.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(50))
                            .clickable {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onReaction(emoji)
                            }
                            .padding(horizontal = 12.dp, vertical = 8.dp)
                    ) {
                        Text(text = emoji, fontSize = 16.sp)
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            // Pass the Aux voting queue
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Pass the Aux (${queue.size})",
                    color = TextPrimary,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(Color.White.copy(alpha = 0.08f))
                            .border(1.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(50))
                            .clickable { onOpenQueueSearch() }
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.Search,
                            contentDescription = "Search song",
                            tint = TextPrimary,
                            modifier = Modifier.size(14.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Search", color = TextPrimary, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                    }
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(primary.copy(alpha = 0.14f))
                            .clickable { onAddCurrent() }
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.Add,
                            contentDescription = "Add current track",
                            tint = primary,
                            modifier = Modifier.size(14.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Add current", color = primary, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }

            Spacer(modifier = Modifier.height(6.dp))

            if (queue.isEmpty()) {
                Text(
                    text = "Queue is empty. Any member can add tracks and upvote; the host plays the highest-voted track when the current song ends.",
                    color = TextMuted,
                    fontSize = 11.sp
                )
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    queue.sortedByDescending { it.upvotes }.take(8).forEach { item ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(Color.White.copy(alpha = 0.05f))
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = item.title,
                                    color = TextPrimary,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "${item.artist} - added by ${item.addedBy}",
                                    color = TextMuted,
                                    fontSize = 11.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Row(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(50))
                                    .background(primary.copy(alpha = 0.12f))
                                    .clickable { onVote(item.id) }
                                    .padding(horizontal = 9.dp, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Default.ThumbUp,
                                    contentDescription = "Upvote",
                                    tint = primary,
                                    modifier = Modifier.size(12.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = "${item.upvotes}",
                                    color = primary,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                }
            }

            // Quick Vibe Prompts + Pass the Aux toggle
            Spacer(modifier = Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                listOf("Replay that!", "Next song?", "Vibe check 🔥").forEach { prompt ->
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(Color.White.copy(alpha = 0.06f))
                            .border(1.dp, BorderSubtle, RoundedCornerShape(50))
                            .clickable { onVibePrompt(prompt) }
                            .padding(horizontal = 10.dp, vertical = 6.dp)
                    ) {
                        Text(prompt, color = TextSecondary, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                    }
                }
            }
            if (isHosting) {
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = if (passTheAuxEnabled) "Pass the Aux: Open Queue" else "Pass the Aux: Host Only",
                        color = TextSecondary,
                        fontSize = 12.sp
                    )
                    ShareModeChip(
                        label = if (passTheAuxEnabled) "Open Queue" else "Host Only",
                        selected = passTheAuxEnabled,
                        primary = primary,
                        onClick = onPassTheAuxToggle
                    )
                }
            }

            if (isHosting && currentTitle != null) {
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = "Hosting: $currentTitle",
                    color = TextMuted,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun ReactionBursts(reactions: List<RoomReaction>) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        reactions.takeLast(8).forEach { reaction ->
            val fresh = System.currentTimeMillis() - reaction.atMs < 3_800L
            val alpha by animateFloatAsState(
                targetValue = if (fresh) 1f else 0f,
                animationSpec = tween(durationMillis = 700),
                label = "reactionAlpha"
            )
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.alpha(alpha)
            ) {
                Text(
                    text = reaction.emoji,
                    fontSize = 22.sp
                )
                if (reaction.senderName.isNotBlank()) {
                    Text(
                        text = reaction.senderName.take(10),
                        color = TextMuted,
                        fontSize = 9.sp,
                        maxLines = 1
                    )
                }
            }
        }
    }
}

@Composable
private fun ShareModeChip(
    label: String,
    selected: Boolean,
    primary: Color,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(if (selected) primary.copy(alpha = 0.22f) else Color.White.copy(alpha = 0.06f))
            .border(
                width = 1.dp,
                color = if (selected) primary.copy(alpha = 0.55f) else BorderSubtle,
                shape = RoundedCornerShape(8.dp)
            )
            .clickable { onClick() }
            .padding(horizontal = 8.dp, vertical = 4.dp)
    ) {
        Text(
            text = label,
            color = if (selected) primary else TextMuted,
            fontSize = 10.sp,
            fontWeight = FontWeight.SemiBold
        )
    }
}
