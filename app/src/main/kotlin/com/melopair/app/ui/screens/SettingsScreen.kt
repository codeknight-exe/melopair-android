package com.melopair.app.ui.screens


import android.app.Activity
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.melopair.app.BuildConfig
import com.melopair.app.R
import com.melopair.app.settings.*
import com.melopair.app.sync.SyncStatus
import com.melopair.app.ui.MeloPairViewModel
import com.melopair.app.ui.components.SleekGlassSlider
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

@Composable
fun SettingsScreen(
    viewModel: MeloPairViewModel,
    onClose: () -> Unit
) {
    val context = LocalContext.current
    val activity = context as? Activity
    val settings by viewModel.settings.collectAsState()
    val currentUser by viewModel.currentUser.collectAsState()
    val syncStatus by viewModel.syncStatus.collectAsState()
    val sleepTimerRemaining by viewModel.sleepTimerRemainingSec.collectAsState()
    val audioCacheMb by viewModel.audioCacheSizeMb.collectAsState()
    val imageCacheMb by viewModel.imageCacheSizeMb.collectAsState()
    var showResetOffsetsDialog by remember { mutableStateOf(false) }
    var showScrobbleDialog by remember { mutableStateOf(false) }
    var showPairDialog by remember { mutableStateOf(false) }
    var generatedPairCode by remember { mutableStateOf<String?>(null) }
    var claimCodeInput by remember { mutableStateOf("") }
    val zeroLoginMsg by viewModel.zeroLoginProfileManager.syncMessage.collectAsState()
    val coroutineScope = rememberCoroutineScope()
    val exportBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri != null) {
            coroutineScope.launch {
                val json = viewModel.zeroLoginProfileManager.exportBackupJson()
                val ok = runCatching {
                    context.contentResolver.openOutputStream(uri)?.use { out ->
                        out.write(json.toByteArray(Charsets.UTF_8))
                    }
                    true
                }.getOrDefault(false)
                Toast.makeText(context, if (ok) "Backup exported (.melo)" else "Export failed", Toast.LENGTH_SHORT).show()
            }
        }
    }
    val importBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            coroutineScope.launch {
                val text = runCatching {
                    context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                }.getOrNull()
                val ok = !text.isNullOrBlank() && viewModel.zeroLoginProfileManager.importBackupJson(text)
                Toast.makeText(context, if (ok) "Backup restored" else "Invalid .melo backup", Toast.LENGTH_SHORT).show()
            }
        }
    }
    var scrobbleToken by remember { mutableStateOf(com.melopair.app.scrobble.ListenBrainzScrobbler.getToken(context)) }
    var scrobbleEnabled by remember { mutableStateOf(com.melopair.app.scrobble.ListenBrainzScrobbler.isEnabled(context)) }

    LaunchedEffect(Unit) {
        viewModel.refreshCacheStats()
    }

    val cyan = MaterialTheme.colorScheme.primary
    val cardBg = Color(0xB81C1C1E)
    val border = Color(0x14FFFFFF)
    val authState by viewModel.authState.collectAsState()
    val playerState by viewModel.playerUiState.collectAsState()

    Box(modifier = Modifier.fillMaxSize().background(Color(0xFF070709))) {
        com.melopair.app.ui.components.GlobalAlbumBackdrop(
            artworkUrl = playerState.currentTrack?.effectiveArtwork,
            isLiteMode = playerState.isLiteMode
        )
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    androidx.compose.ui.graphics.Brush.radialGradient(
                        colors = listOf(
                            Color(0xFF070709).copy(alpha = 0.46f),
                            Color(0xFF070709).copy(alpha = 0.68f)
                        )
                    )
                )
        )
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
        ) {
        // Top Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 14.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Settings",
                color = Color.White,
                fontSize = 24.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = (-0.5).sp
            )
            com.melopair.app.ui.components.LiquidGlassSurface(
                isLiteMode = playerState.isLiteMode,
                tier = com.melopair.app.ui.components.GlassTier.Chrome,
                shape = CircleShape,
                cornerRadiusDp = 24.dp,
                modifier = Modifier.size(48.dp)
            ) {
                IconButton(
                    onClick = onClose,
                    modifier = Modifier.fillMaxSize()
                ) {
                    Icon(Icons.Default.Close, contentDescription = "Close Settings", tint = Color.White)
                }
            }
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // 1. Sync & Handoff
            item {
                SettingsSectionCard(title = "CLOUD SYNC & HANDOFF", cardBg = cardBg, border = border, accent = cyan) {
                    SettingsToggleRow(
                        title = "Sync over Mobile Data",
                        subtitle = "Allow library & lyric offset sync on cellular",
                        checked = settings.syncOverMobileData,
                        accent = cyan,
                        onCheckedChange = { viewModel.settingsRepository.updateSyncOverMobileData(it) }
                    )
                    SettingsToggleRow(
                        title = "Cross-Device Handoff",
                        subtitle = "Continue listening between Desktop & Phone",
                        checked = settings.crossDeviceHandoff,
                        accent = cyan,
                        onCheckedChange = { viewModel.settingsRepository.updateCrossDeviceHandoff(it) }
                    )
                }
            }

            // 1b. Zero-Login Sync & Backup
            item {
                SettingsSectionCard(title = "SYNC & BACKUP (ZERO-LOGIN)", cardBg = cardBg, border = border, accent = cyan) {
                    Text(
                        text = "Cloud Profile Status: $zeroLoginMsg",
                        color = Color.White.copy(alpha = 0.7f),
                        fontSize = 12.sp
                    )
                    Spacer(Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = { viewModel.syncNow() },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Sync Now", color = cyan, fontSize = 12.sp)
                        }
                        OutlinedButton(
                            onClick = {
                                generatedPairCode = null
                                showPairDialog = true
                                coroutineScope.launch {
                                    generatedPairCode = viewModel.zeroLoginProfileManager.generatePairCode()
                                }
                            },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Link Device", color = Color.White, fontSize = 12.sp)
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = { exportBackupLauncher.launch("melopair-backup.melo") },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Export .melo", color = Color.White, fontSize = 12.sp)
                        }
                        OutlinedButton(
                            onClick = { importBackupLauncher.launch(arrayOf("*/*")) },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Import .melo", color = Color.White, fontSize = 12.sp)
                        }
                    }
                }
            }

            // 1c. Bring Your Taste
            item {
                SettingsSectionCard(title = "BRING YOUR TASTE", cardBg = cardBg, border = border, accent = cyan) {
                    Text(
                        text = "Import your music history to personalize your feed from day one.",
                        color = Color.White.copy(alpha = 0.7f),
                        fontSize = 12.sp
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(
                        onClick = { viewModel.showTasteImport() },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Import your music taste", color = cyan, fontSize = 12.sp)
                    }
                }
            }

            // 2. Audio Engine & Equalizer
            item {
                SettingsSectionCard(title = "AUDIO ENGINE & EQUALIZER", cardBg = cardBg, border = border, accent = cyan) {
                    val crossfadeSec = settings.crossfadeSeconds.roundToInt()
                    SettingsSliderRow(
                        title = "Dual-Deck Crossfade",
                        valueLabel = if (crossfadeSec == 0) "Off" else "${crossfadeSec}s",
                        value = settings.crossfadeSeconds,
                        range = 0f..12f,
                        accent = cyan,
                        onValueChange = { viewModel.setCrossfadeSeconds(it) }
                    )
                    SettingsToggleRow(
                        title = "Gapless Playback",
                        subtitle = "Seamless transitions between tracks",
                        checked = settings.gaplessPlayback,
                        accent = cyan,
                        onCheckedChange = { viewModel.settingsRepository.updateGaplessPlayback(it) }
                    )
                    SettingsToggleRow(
                        title = "Audio Normalization",
                        subtitle = "LoudnessEnhancer volume leveling",
                        checked = settings.audioNormalization,
                        accent = cyan,
                        onCheckedChange = { viewModel.settingsRepository.updateAudioNormalization(it) }
                    )
                    SettingsToggleRow(
                        title = "Skip Silence",
                        subtitle = "Trim silent gaps in audio streams",
                        checked = settings.skipSilence,
                        accent = cyan,
                        onCheckedChange = { viewModel.settingsRepository.updateSkipSilence(it) }
                    )
                    SettingsSliderRow(
                        title = "Playback Speed",
                        valueLabel = String.format("%.2fx", settings.playbackSpeed),
                        value = settings.playbackSpeed,
                        range = 0.5f..2.0f,
                        accent = cyan,
                        onValueChange = { viewModel.settingsRepository.updatePlaybackSpeed(it) }
                    )
                    SettingsToggleRow(
                        title = "Pitch Lock",
                        subtitle = "Preserve original pitch when changing speed",
                        checked = settings.pitchLock,
                        accent = cyan,
                        onCheckedChange = { viewModel.settingsRepository.updatePitchLock(it) }
                    )
                    SettingsSliderRow(
                        title = "Tactile Sub-Bass Haptics",
                        valueLabel = if (settings.hapticsStrength == 0) "Off" else "${settings.hapticsStrength}%",
                        value = settings.hapticsStrength.toFloat(),
                        range = 0f..100f,
                        accent = cyan,
                        onValueChange = { viewModel.setHapticsStrength(it.toInt()) }
                    )
                    androidx.compose.material3.TextButton(
                        onClick = { viewModel.testHaptics() },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Test vibration", color = cyan, fontSize = 12.sp)
                    }

                    SettingsToggleRow(
                        title = "Pace-Lock Running Mode",
                        subtitle = "Match playback speed to your running cadence with pitch lock",
                        checked = settings.paceLockEnabled,
                        accent = cyan,
                        onCheckedChange = { viewModel.setPaceLockEnabled(it) }
                    )
                    SettingsToggleRow(
                        title = "Equalizer & Sub-Bass",
                        subtitle = "Preset: ${settings.eqPreset}",
                        checked = settings.eqEnabled,
                        accent = cyan,
                        onCheckedChange = { viewModel.settingsRepository.updateEqEnabled(it) }
                    )
                    if (settings.eqEnabled) {
                        val presets = listOf("Flat", "Deep Bass", "Phonk", "Vocal Clarity", "Studio")
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            presets.take(3).forEach { preset ->
                                FilterChip(
                                    selected = settings.eqPreset == preset,
                                    onClick = {
                                        val bands = when (preset) {
                                            "Deep Bass" -> listOf(600, 400, 0, 100, 200)
                                            "Phonk" -> listOf(800, 500, -200, 300, 600)
                                            else -> listOf(0, 0, 0, 0, 0)
                                        }
                                        viewModel.settingsRepository.updateEqPreset(preset, bands, if (preset == "Flat") 0 else 650)
                                    },
                                    label = { Text(preset, fontSize = 11.sp) }
                                )
                            }
                        }
                        SettingsSliderRow(
                            title = "Sub-Bass Boost",
                            valueLabel = "${settings.bassBoostStrength / 10}%",
                            value = settings.bassBoostStrength.toFloat(),
                            range = 0f..1000f,
                            accent = cyan,
                            onValueChange = { viewModel.settingsRepository.updateBassBoost(it.roundToInt()) }
                        )
                    }
                }
            }

            // 3. Streaming & Network Quality
            item {
                SettingsSectionCard(title = "STREAMING & NETWORK", cardBg = cardBg, border = border, accent = cyan) {
                    SettingsOptionSelector(
                        title = "Wi-Fi Streaming Quality",
                        options = StreamQuality.entries.map { it.label },
                        selectedIndex = StreamQuality.entries.indexOf(settings.wifiQuality),
                        accent = cyan,
                        onSelect = { viewModel.settingsRepository.updateWifiQuality(StreamQuality.entries[it]) }
                    )
                    Spacer(Modifier.height(8.dp))
                    SettingsOptionSelector(
                        title = "Mobile Data Quality",
                        options = StreamQuality.entries.map { it.label },
                        selectedIndex = StreamQuality.entries.indexOf(settings.mobileQuality),
                        accent = cyan,
                        onSelect = { viewModel.settingsRepository.updateMobileQuality(StreamQuality.entries[it]) }
                    )
                    Spacer(Modifier.height(8.dp))
                    SettingsOptionSelector(
                        title = "Preferred Audio Source",
                        options = AudioSourcePref.entries.map { it.label },
                        selectedIndex = AudioSourcePref.entries.indexOf(settings.preferredSource),
                        accent = cyan,
                        onSelect = { viewModel.settingsRepository.updatePreferredSource(AudioSourcePref.entries[it]) }
                    )
                }
            }

            // 4. Lyrics & Appearance
            item {
                SettingsSectionCard(title = "LYRICS & APPEARANCE", cardBg = cardBg, border = border, accent = cyan) {
                    SettingsToggleRow(
                        title = "Kinetic Synced Lyrics",
                        subtitle = "Word/line kinetic animation in Now Playing",
                        checked = settings.kineticLyrics,
                        accent = cyan,
                        onCheckedChange = { viewModel.settingsRepository.updateKineticLyrics(it) }
                    )
                    SettingsToggleRow(
                        title = "Lyric Mood Emojis",
                        subtitle = "Show contextual mood emojis on synced lines",
                        checked = settings.lyricMoodEmojis,
                        accent = cyan,
                        onCheckedChange = { viewModel.settingsRepository.updateLyricMoodEmojis(it) }
                    )
                    SettingsSliderRow(
                        title = "Global Lyric Offset",
                        valueLabel = "${settings.globalLyricOffsetMs}ms",
                        value = settings.globalLyricOffsetMs.toFloat(),
                        range = -2000f..2000f,
                        accent = cyan,
                        onValueChange = { viewModel.settingsRepository.updateGlobalLyricOffset(it.roundToInt().toLong()) }
                    )
                    TextButton(onClick = { showResetOffsetsDialog = true }) {
                        Text("Reset All Per-Track Offsets", color = Color(0xFFFF4769), fontSize = 13.sp)
                    }
                    SettingsToggleRow(
                        title = "Vinyl Disc Spin Animation",
                        subtitle = "60fps disc rotation on Now Playing",
                        checked = settings.vinylSpinAnimation,
                        accent = cyan,
                        onCheckedChange = { viewModel.settingsRepository.updateVinylSpinAnimation(it) }
                    )
                    SettingsOptionSelector(
                        title = "Backdrop Mode",
                        options = BackdropMode.entries.map { it.label },
                        selectedIndex = BackdropMode.entries.indexOf(settings.backdropMode),
                        accent = cyan,
                        onSelect = { viewModel.settingsRepository.updateBackdropMode(BackdropMode.entries[it]) }
                    )
                    Spacer(Modifier.height(8.dp))
                    SettingsOptionSelector(
                        title = "Theme Accent",
                        options = ThemeAccent.entries.map { it.label },
                        selectedIndex = ThemeAccent.entries.indexOf(settings.themeAccent),
                        accent = cyan,
                        onSelect = { viewModel.settingsRepository.updateThemeAccent(ThemeAccent.entries[it]) }
                    )
                }
            }

            // 5. Downloads, Offline Cache & Storage
            item {
                SettingsSectionCard(title = "CACHE & STORAGE", cardBg = cardBg, border = border, accent = cyan) {
                    val cacheSizes = listOf(500, 1024, 3072, 5120)
                    val cacheLabels = listOf("500 MB", "1 GB", "3 GB", "5 GB")
                    SettingsOptionSelector(
                        title = "Max Audio Cache Size",
                        options = cacheLabels,
                        selectedIndex = cacheSizes.indexOf(settings.maxCacheSizeMb).coerceAtLeast(1),
                        accent = cyan,
                        onSelect = { viewModel.settingsRepository.updateMaxCacheSizeMb(cacheSizes[it]) }
                    )
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = String.format("Audio Cache: %.1f MB  •  Image Cache: %.1f MB", audioCacheMb, imageCacheMb),
                        color = Color.White.copy(alpha = 0.7f),
                        fontSize = 12.sp
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedButton(
                            onClick = { viewModel.clearAudioCache() },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Clear Audio", fontSize = 12.sp, color = Color.White)
                        }
                        OutlinedButton(
                            onClick = { viewModel.clearImageCache() },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Clear Images", fontSize = 12.sp, color = Color.White)
                        }
                    }
                }
            }

            // 6. Playback Behavior & System
            item {
                SettingsSectionCard(title = "PLAYBACK & SYSTEM", cardBg = cardBg, border = border, accent = cyan) {
                    val timerLabel = when {
                        sleepTimerRemaining == null -> "Off"
                        sleepTimerRemaining == -1 -> "End of Track"
                        else -> "${(sleepTimerRemaining ?: 0) / 60}m ${(sleepTimerRemaining ?: 0) % 60}s"
                    }
                    Text(
                        text = "Sleep Timer ($timerLabel)",
                        color = Color.White,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium
                    )
                    Spacer(Modifier.height(6.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        listOf(SleepTimerOption.OFF, SleepTimerOption.MIN_15, SleepTimerOption.MIN_30, SleepTimerOption.MIN_60).forEach { opt ->
                            FilterChip(
                                selected = sleepTimerRemaining != null && opt != SleepTimerOption.OFF && (sleepTimerRemaining ?: 0) > 0,
                                onClick = { viewModel.startSleepTimer(opt) },
                                label = { Text(opt.label, fontSize = 11.sp) }
                            )
                        }
                    }
                    SettingsToggleRow(
                        title = "Bluetooth / Earbuds Auto-Resume",
                        subtitle = "Resume playback when earbuds connect",
                        checked = settings.bluetoothAutoResume,
                        accent = cyan,
                        onCheckedChange = { viewModel.settingsRepository.updateBluetoothAutoResume(it) }
                    )
                    SettingsToggleRow(
                        title = "Keep Screen On",
                        subtitle = "Prevent sleep on Now Playing & Lyrics",
                        checked = settings.keepScreenOn,
                        accent = cyan,
                        onCheckedChange = { viewModel.settingsRepository.updateKeepScreenOn(it) }
                    )
                }
            }

            // Scrobbling
            item {
                SettingsSectionCard(title = "SCROBBLING", cardBg = cardBg, border = border, accent = cyan) {
                    SettingsToggleRow(
                        title = "Scrobble to ListenBrainz",
                        subtitle = if (scrobbleToken.isBlank()) {
                            "Add your ListenBrainz token to track your listening"
                        } else {
                            "Played tracks appear on your ListenBrainz profile"
                        },
                        checked = scrobbleEnabled,
                        accent = cyan,
                        onCheckedChange = { enabled ->
                            scrobbleEnabled = enabled
                            com.melopair.app.scrobble.ListenBrainzScrobbler.setEnabled(context, enabled)
                            if (enabled && scrobbleToken.isBlank()) showScrobbleDialog = true
                        }
                    )
                    TextButton(onClick = { showScrobbleDialog = true }) {
                        Text(
                            text = if (scrobbleToken.isBlank()) "Add token" else "Change token",
                            color = cyan,
                            fontSize = 13.sp
                        )
                    }
                }
            }

            // About MeloPair & In-App Updates Card
            item {
                val updateState by viewModel.updateState.collectAsState()
                val upToDateNotice by viewModel.upToDateNotice.collectAsState()
                LaunchedEffect(upToDateNotice) {
                    val msg = upToDateNotice ?: return@LaunchedEffect
                    android.widget.Toast.makeText(context, msg, android.widget.Toast.LENGTH_SHORT).show()
                    viewModel.clearUpToDateNotice()
                }
                SettingsSectionCard(title = "ABOUT MELOPAIR", cardBg = cardBg, border = border, accent = cyan) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Image(
                            painter = painterResource(id = R.drawable.ic_melopair_logo),
                            contentDescription = "MeloPair Logo",
                            modifier = Modifier
                                .size(48.dp)
                                .clip(RoundedCornerShape(12.dp))
                        )
                        Spacer(Modifier.width(12.dp))
                        Column {
                            Text("MeloPair Android", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                            Text(
                                "v${BuildConfig.VERSION_NAME} • Paired with MeloPair Desktop",
                                color = Color.White.copy(alpha = 0.6f),
                                fontSize = 12.sp
                            )
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    OutlinedButton(
                        onClick = { viewModel.checkForUpdates(forceManual = true) },
                        enabled = !updateState.isChecking,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = if (updateState.isChecking) {
                                "Checking for updates…"
                            } else {
                                "Check for Updates (v${BuildConfig.VERSION_NAME})"
                            },
                            fontSize = 13.sp,
                            color = Color.White
                        )
                    }
                }
            }
            item { Spacer(Modifier.height(96.dp)) }
        }
        }
    }

    if (showScrobbleDialog) {
        com.melopair.app.ui.components.MeloGlassDialog(
            onDismissRequest = { showScrobbleDialog = false },
            title = "ListenBrainz token",
            confirmButton = {
                TextButton(onClick = {
                    com.melopair.app.scrobble.ListenBrainzScrobbler.setToken(context, scrobbleToken)
                    if (scrobbleToken.isNotBlank()) {
                        scrobbleEnabled = true
                        com.melopair.app.scrobble.ListenBrainzScrobbler.setEnabled(context, true)
                    }
                    showScrobbleDialog = false
                }) { Text("Save", color = cyan, fontWeight = FontWeight.Bold) }
            },
            dismissButton = {
                TextButton(onClick = { showScrobbleDialog = false }) { Text("Cancel", color = Color.White.copy(alpha = 0.72f)) }
            }
        ) {
            Column {
                Text(
                    "Copy your user token from listenbrainz.org/settings and paste it here.",
                    fontSize = 13.sp,
                    color = Color.White.copy(alpha = 0.78f)
                )
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = scrobbleToken,
                    onValueChange = { scrobbleToken = it },
                    placeholder = { Text("Token", fontSize = 12.sp) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }

    if (showResetOffsetsDialog) {
        com.melopair.app.ui.components.MeloGlassDialog(
            onDismissRequest = { showResetOffsetsDialog = false },
            title = "Reset Per-Track Offsets?",
            confirmButton = {
                TextButton(onClick = {
                    viewModel.cloudSyncRepository.resetAllLyricOffsets()
                    showResetOffsetsDialog = false
                }) { Text("Reset", color = Color(0xFFFF4769), fontWeight = FontWeight.Bold) }
            },
            dismissButton = {
                TextButton(onClick = { showResetOffsetsDialog = false }) { Text("Cancel", color = Color.White.copy(alpha = 0.72f)) }
            }
        ) {
            Text(
                "This will clear all saved LRCLIB lyric sync offsets locally and in your cloud account.",
                color = Color.White.copy(alpha = 0.78f),
                fontSize = 13.sp
            )
        }
    }

    if (showPairDialog) {
        com.melopair.app.ui.components.MeloGlassDialog(
            onDismissRequest = { showPairDialog = false },
            title = "Link Another Device",
            confirmButton = {
                TextButton(onClick = {
                    val code = claimCodeInput
                    if (code.length == 6) {
                        coroutineScope.launch {
                            val ok = viewModel.zeroLoginProfileManager.claimPairCode(code)
                            Toast.makeText(
                                context,
                                if (ok) "Device linked & feed hydrated!" else "Invalid or expired code",
                                Toast.LENGTH_SHORT
                            ).show()
                            if (ok) {
                                claimCodeInput = ""
                                showPairDialog = false
                            }
                        }
                    } else {
                        showPairDialog = false
                    }
                }) { Text(if (claimCodeInput.length == 6) "Claim Code" else "Done", color = cyan, fontWeight = FontWeight.Bold) }
            },
            dismissButton = {
                TextButton(onClick = { showPairDialog = false }) { Text("Close", color = Color.White.copy(alpha = 0.72f)) }
            }
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Your 6-digit Pair Code (expires in 10 min):",
                    fontSize = 12.sp,
                    color = Color.White.copy(alpha = 0.7f)
                )
                Text(
                    text = generatedPairCode ?: "Generating…",
                    fontSize = 24.sp,
                    fontWeight = FontWeight.Bold,
                    color = cyan,
                    letterSpacing = 4.sp,
                    style = com.melopair.app.ui.theme.TabularNumStyle
                )
                OutlinedTextField(
                    value = claimCodeInput,
                    onValueChange = { claimCodeInput = it.filter { ch -> ch.isDigit() }.take(6) },
                    label = { Text("Or enter code from Desktop/Phone") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }
}

@Composable
private fun SettingsSectionCard(
    title: String,
    cardBg: Color,
    border: Color,
    accent: Color,
    content: @Composable ColumnScope.() -> Unit
) {
    com.melopair.app.ui.components.LiquidGlassSurface(
        tier = com.melopair.app.ui.components.GlassTier.Card,
        shape = RoundedCornerShape(20.dp),
        cornerRadiusDp = 20.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = title,
                color = accent,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 1.sp
            )
            Spacer(Modifier.height(10.dp))
            content()
        }
    }
}

@Composable
private fun SettingsToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    accent: Color,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            Text(subtitle, color = Color.White.copy(alpha = 0.55f), fontSize = 12.sp)
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = MaterialTheme.colorScheme.onPrimary,
                checkedTrackColor = accent
            )
        )
    }
}

@Composable
private fun SettingsSliderRow(
    title: String,
    valueLabel: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    accent: Color,
    onValueChange: (Float) -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(title, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            Text(valueLabel, color = accent, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        }
        SleekGlassSlider(
            value = value,
            valueRange = range,
            activeColor = accent,
            onValueChange = onValueChange
        )
    }
}

@Composable
private fun SettingsOptionSelector(
    title: String,
    options: List<String>,
    selectedIndex: Int,
    accent: Color,
    onSelect: (Int) -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(title, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Medium)
        Spacer(Modifier.height(6.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            options.forEachIndexed { index, label ->
                val selected = index == selectedIndex
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (selected) accent.copy(alpha = 0.2f) else Color(0x14FFFFFF))
                        .border(1.dp, if (selected) accent else Color.Transparent, RoundedCornerShape(10.dp))
                        .clickable { onSelect(index) }
                        .padding(vertical = 8.dp, horizontal = 6.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = label,
                        color = if (selected) accent else Color.White.copy(alpha = 0.75f),
                        fontSize = 11.sp,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                        maxLines = 1
                    )
                }
            }
        }
    }
}
