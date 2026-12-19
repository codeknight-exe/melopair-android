package com.melopair.app.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Loop
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.melopair.app.model.PlayerUiState
import com.melopair.app.stems.ModelDownloadState
import com.melopair.app.stems.OnnxStemSeparator
import com.melopair.app.stems.StemJobState
import java.util.Locale
import kotlin.math.roundToInt

private val CoverAccent = Color(0xFFFF784E)
private val CoverBg = Color(0xFF0D0D0F)
private val CoverSurface = Color(0xB81C1C1E)
private val CoverBorder = Color(0x14FFFFFF)
private val AiReadyGreen = Color(0xFF34D399)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CoverStudioSheet(
    playerState: PlayerUiState,
    stemJobState: StemJobState,
    modelDownloadState: ModelDownloadState,
    isModelDownloaded: Boolean,
    onDismiss: () -> Unit,
    onStemGainsChanged: (vocals: Float, drums: Float, bass: Float, other: Float) -> Unit,
    onSpeedChanged: (Float) -> Unit,
    onSetLoopPointA: (Long) -> Unit,
    onSetLoopPointB: (Long) -> Unit,
    onClearLoop: () -> Unit,
    onDownloadModel: () -> Unit,
    onStartAiSeparation: () -> Unit,
    onCancelAiSeparation: () -> Unit,
    onActivateAiStems: () -> Unit,
    onSwitchToTrack: (String) -> Unit = {}
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val haptic = LocalHapticFeedback.current
    val track = playerState.currentTrack
    val trackId = track?.effectiveId.orEmpty()

    val isAiActive = playerState.coverStudioEngineMode == "AI_STEMS"
    val vGain = playerState.stemVocalGain
    val dGain = playerState.stemDrumGain
    val bGain = playerState.stemBassGain
    val oGain = playerState.stemOtherGain

    val isSeparatingThisTrack = (stemJobState is StemJobState.Preparing && stemJobState.trackId == trackId) ||
        (stemJobState is StemJobState.Separating && stemJobState.trackId == trackId)
    val isSeparatingOtherTrack = (stemJobState is StemJobState.Preparing && stemJobState.trackId != trackId) ||
        (stemJobState is StemJobState.Separating && stemJobState.trackId != trackId)
    val isCompletedOtherTrack = stemJobState is StemJobState.Completed && stemJobState.trackId != trackId

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = CoverBg,
        dragHandle = null
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // Header + Engine Badge
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "Cover Studio",
                            color = Color.White,
                            fontSize = 20.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = (-0.4).sp
                        )
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(
                                    if (isAiActive) AiReadyGreen.copy(alpha = 0.18f)
                                    else CoverAccent.copy(alpha = 0.18f)
                                )
                                .border(
                                    1.dp,
                                    if (isAiActive) AiReadyGreen.copy(alpha = 0.5f)
                                    else CoverAccent.copy(alpha = 0.5f),
                                    RoundedCornerShape(50)
                                )
                                .padding(horizontal = 10.dp, vertical = 4.dp)
                        ) {
                            Text(
                                text = if (isAiActive) "AI 4-Stem Studio" else "Live DSP Mode",
                                color = if (isAiActive) AiReadyGreen else CoverAccent,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                    if (track != null) {
                        Text(
                            text = "${track.title} • ${track.artist}",
                            color = Color.White.copy(alpha = 0.6f),
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(top = 2.dp)
                        )
                    }
                }
                IconButton(onClick = onDismiss) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "Close Cover Studio",
                        tint = Color.White.copy(alpha = 0.7f)
                    )
                }
            }

            // Tier 2 AI Stem Separation Card
            if (!isAiActive) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(CoverSurface)
                        .border(1.dp, CoverBorder, RoundedCornerShape(16.dp))
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    when {
                        isSeparatingThisTrack -> {
                            val pct = if (stemJobState is StemJobState.Separating) stemJobState.progressPercent else 0
                            val subtitle = when (stemJobState) {
                                is StemJobState.Preparing -> stemJobState.stage
                                is StemJobState.Separating ->
                                    "Cloud AI separation ($pct%)"
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "Rendering Studio AI Stems",
                                        color = Color.White,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    Text(
                                        text = subtitle,
                                        color = Color.White.copy(alpha = 0.65f),
                                        fontSize = 11.sp
                                    )
                                }
                                TextButton(onClick = onCancelAiSeparation) {
                                    Text("Cancel", color = CoverAccent, fontSize = 12.sp)
                                }
                            }
                            LinearProgressIndicator(
                                progress = { (pct / 100f).coerceIn(0f, 1f) },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(6.dp)
                                    .clip(RoundedCornerShape(3.dp)),
                                color = CoverAccent,
                                trackColor = Color.White.copy(alpha = 0.1f)
                            )
                        }
                        playerState.coverStudioHasAiStems -> {
                            Button(
                                onClick = {
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    onActivateAiStems()
                                },
                                modifier = Modifier.fillMaxWidth(),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = AiReadyGreen,
                                    contentColor = Color.Black
                                ),
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Icon(Icons.Default.AutoAwesome, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text("Switch to AI 4-Stem Studio", fontWeight = FontWeight.Bold)
                            }
                        }
                        else -> {
                            if (stemJobState is StemJobState.Failed && stemJobState.trackId == trackId) {
                                Text(
                                    text = stemJobState.message,
                                    color = Color(0xFFFF6B6B),
                                    fontSize = 11.sp
                                )
                            }
                            Button(
                                onClick = {
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    onStartAiSeparation()
                                },
                                modifier = Modifier.fillMaxWidth(),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = CoverAccent,
                                    contentColor = Color.Black
                                ),
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.AutoAwesome,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = "Split Studio AI Stems (~15s)",
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }

                    // Persistent background job banner when player auto-advances to another track
                    if (isSeparatingOtherTrack) {
                        val otherTitle = when (stemJobState) {
                            is StemJobState.Preparing -> stemJobState.trackTitle
                            is StemJobState.Separating -> stemJobState.trackTitle
                            else -> ""
                        }.ifBlank { "previous track" }
                        val otherPct = if (stemJobState is StemJobState.Separating) stemJobState.progressPercent else 10
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(Color.White.copy(alpha = 0.05f))
                                .border(1.dp, CoverAccent.copy(alpha = 0.35f), RoundedCornerShape(12.dp))
                                .padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = "Background Job: Separating \"$otherTitle\" ($otherPct%)",
                                color = Color.White.copy(alpha = 0.9f),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            LinearProgressIndicator(
                                progress = { (otherPct / 100f).coerceIn(0f, 1f) },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(4.dp)
                                    .clip(RoundedCornerShape(2.dp)),
                                color = CoverAccent,
                                trackColor = Color.White.copy(alpha = 0.1f)
                            )
                        }
                    } else if (isCompletedOtherTrack && stemJobState is StemJobState.Completed) {
                        val readyTitle = stemJobState.trackTitle.ifBlank { "Previous Track" }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(AiReadyGreen.copy(alpha = 0.12f))
                                .border(1.dp, AiReadyGreen.copy(alpha = 0.35f), RoundedCornerShape(12.dp))
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "AI Stems Ready",
                                    color = AiReadyGreen,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = readyTitle,
                                    color = Color.White.copy(alpha = 0.85f),
                                    fontSize = 11.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            TextButton(onClick = { onSwitchToTrack(stemJobState.trackId) }) {
                                Text("Switch to Track", color = AiReadyGreen, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }

            // 1-Tap Creator Presets
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Creator Presets",
                    color = Color.White.copy(alpha = 0.7f),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    PresetPill("Singer Cover", vGain == 0f && dGain == 1f && bGain == 1f && oGain == 1f) {
                        onStemGainsChanged(0f, 1f, 1f, 1f)
                    }
                    PresetPill("Guitar / Keys Cover", vGain == 1f && dGain == 1f && bGain == 1f && oGain == 0f) {
                        onStemGainsChanged(1f, 1f, 1f, 0f)
                    }
                    PresetPill("Drum Cover", vGain == 1f && dGain == 0f && bGain == 1f && oGain == 1f) {
                        onStemGainsChanged(1f, 0f, 1f, 1f)
                    }
                    PresetPill("Vocal Isolate", vGain == 1f && dGain == 0f && bGain == 0f && oGain == 0f) {
                        onStemGainsChanged(1f, 0f, 0f, 0f)
                    }
                    PresetPill("Reset All", vGain == 1f && dGain == 1f && bGain == 1f && oGain == 1f) {
                        onStemGainsChanged(1f, 1f, 1f, 1f)
                    }
                }
            }

            // 4 Stem Channel Strips
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(CoverSurface)
                    .border(1.dp, CoverBorder, RoundedCornerShape(16.dp))
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                StemChannelStrip(
                    label = "Vocals",
                    gain = vGain,
                    isSolo = vGain > 0f && dGain == 0f && bGain == 0f && oGain == 0f,
                    onGainChange = { onStemGainsChanged(it, dGain, bGain, oGain) },
                    onMuteToggle = {
                        onStemGainsChanged(if (vGain > 0f) 0f else 1f, dGain, bGain, oGain)
                    },
                    onSoloToggle = {
                        val alreadySolo = vGain > 0f && dGain == 0f && bGain == 0f && oGain == 0f
                        if (alreadySolo) onStemGainsChanged(1f, 1f, 1f, 1f)
                        else onStemGainsChanged(1f, 0f, 0f, 0f)
                    }
                )
                StemChannelStrip(
                    label = "Drums",
                    gain = dGain,
                    isSolo = dGain > 0f && vGain == 0f && bGain == 0f && oGain == 0f,
                    onGainChange = { onStemGainsChanged(vGain, it, bGain, oGain) },
                    onMuteToggle = {
                        onStemGainsChanged(vGain, if (dGain > 0f) 0f else 1f, bGain, oGain)
                    },
                    onSoloToggle = {
                        val alreadySolo = dGain > 0f && vGain == 0f && bGain == 0f && oGain == 0f
                        if (alreadySolo) onStemGainsChanged(1f, 1f, 1f, 1f)
                        else onStemGainsChanged(0f, 1f, 0f, 0f)
                    }
                )
                StemChannelStrip(
                    label = "Bass",
                    gain = bGain,
                    isSolo = bGain > 0f && vGain == 0f && dGain == 0f && oGain == 0f,
                    onGainChange = { onStemGainsChanged(vGain, dGain, it, oGain) },
                    onMuteToggle = {
                        onStemGainsChanged(vGain, dGain, if (bGain > 0f) 0f else 1f, oGain)
                    },
                    onSoloToggle = {
                        val alreadySolo = bGain > 0f && vGain == 0f && dGain == 0f && oGain == 0f
                        if (alreadySolo) onStemGainsChanged(1f, 1f, 1f, 1f)
                        else onStemGainsChanged(0f, 0f, 1f, 0f)
                    }
                )
                StemChannelStrip(
                    label = "Guitar / Other",
                    gain = oGain,
                    isSolo = oGain > 0f && vGain == 0f && dGain == 0f && bGain == 0f,
                    onGainChange = { onStemGainsChanged(vGain, dGain, bGain, it) },
                    onMuteToggle = {
                        onStemGainsChanged(vGain, dGain, bGain, if (oGain > 0f) 0f else 1f)
                    },
                    onSoloToggle = {
                        val alreadySolo = oGain > 0f && vGain == 0f && dGain == 0f && bGain == 0f
                        if (alreadySolo) onStemGainsChanged(1f, 1f, 1f, 1f)
                        else onStemGainsChanged(0f, 0f, 0f, 1f)
                    }
                )
            }

            // Practice Controls: Speed (0.75x, 0.85x, 1.0x) + A-B Loop
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(CoverSurface)
                    .border(1.dp, CoverBorder, RoundedCornerShape(16.dp))
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Speed,
                            contentDescription = null,
                            tint = CoverAccent,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = "Practice Tempo (Pitch-Locked)",
                            color = Color.White,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(0.75f, 0.85f, 1.0f).forEach { spd ->
                            val selected = kotlin.math.abs(playerState.coverStudioSpeed - spd) < 0.02f
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(if (selected) CoverAccent else Color.White.copy(alpha = 0.08f))
                                    .clickable {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        onSpeedChanged(spd)
                                    }
                                    .padding(horizontal = 10.dp, vertical = 6.dp)
                            ) {
                                Text(
                                    text = "${spd}x",
                                    color = if (selected) Color.Black else Color.White,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val hasA = playerState.loopStartMs >= 0L
                    val hasB = playerState.loopEndMs > playerState.loopStartMs && playerState.loopEndMs > 0L

                    OutlinedButton(
                        onClick = { onSetLoopPointA(playerState.currentPositionMs) },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(
                            1.dp,
                            if (hasA) CoverAccent else Color.White.copy(alpha = 0.16f)
                        ),
                        colors = ButtonDefaults.outlinedButtonColors(
                            contentColor = if (hasA) CoverAccent else Color.White
                        )
                    ) {
                        Icon(Icons.Default.Loop, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = if (hasA) "A: ${formatTimeMs(playerState.loopStartMs)}" else "Set A",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }

                    OutlinedButton(
                        onClick = { onSetLoopPointB(playerState.currentPositionMs) },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(
                            1.dp,
                            if (hasB) CoverAccent else Color.White.copy(alpha = 0.16f)
                        ),
                        colors = ButtonDefaults.outlinedButtonColors(
                            contentColor = if (hasB) CoverAccent else Color.White
                        )
                    ) {
                        Text(
                            text = if (hasB) "B: ${formatTimeMs(playerState.loopEndMs)}" else "Set B",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }

                    if (hasA || hasB) {
                        IconButton(
                            onClick = onClearLoop,
                            modifier = Modifier
                                .size(38.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(Color.White.copy(alpha = 0.08f))
                        ) {
                            Icon(
                                imageVector = Icons.Default.RestartAlt,
                                contentDescription = "Clear Loop",
                                tint = Color.White,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PresetPill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(if (selected) CoverAccent else Color.White.copy(alpha = 0.08f))
            .border(
                1.dp,
                if (selected) CoverAccent else Color.White.copy(alpha = 0.12f),
                RoundedCornerShape(50)
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp)
    ) {
        Text(
            text = label,
            color = if (selected) Color.Black else Color.White,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold
        )
    }
}

@Composable
private fun StemChannelStrip(
    label: String,
    gain: Float,
    isSolo: Boolean,
    onGainChange: (Float) -> Unit,
    onMuteToggle: () -> Unit,
    onSoloToggle: () -> Unit
) {
    val pct = (gain * 100f).roundToInt().coerceIn(0, 100)
    val isMuted = pct == 0

    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.GraphicEq,
                    contentDescription = null,
                    tint = if (isMuted) Color.White.copy(alpha = 0.3f) else CoverAccent,
                    modifier = Modifier.size(16.dp)
                )
                Text(
                    text = label,
                    color = if (isMuted) Color.White.copy(alpha = 0.45f) else Color.White,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = "$pct%",
                    color = Color.White.copy(alpha = 0.7f),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.width(38.dp)
                )
                ChannelToggleBadge(
                    letter = "M",
                    active = isMuted,
                    activeColor = Color(0xFFFF5252),
                    onClick = onMuteToggle
                )
                ChannelToggleBadge(
                    letter = "S",
                    active = isSolo,
                    activeColor = CoverAccent,
                    onClick = onSoloToggle
                )
            }
        }

        Slider(
            value = gain,
            onValueChange = onGainChange,
            valueRange = 0f..1f,
            colors = SliderDefaults.colors(
                thumbColor = CoverAccent,
                activeTrackColor = CoverAccent,
                inactiveTrackColor = Color.White.copy(alpha = 0.14f)
            ),
            modifier = Modifier
                .fillMaxWidth()
                .height(28.dp)
        )
    }
}

@Composable
private fun ChannelToggleBadge(
    letter: String,
    active: Boolean,
    activeColor: Color,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .size(28.dp)
            .clip(CircleShape)
            .background(if (active) activeColor else Color.White.copy(alpha = 0.08f))
            .border(1.dp, if (active) activeColor else Color.White.copy(alpha = 0.14f), CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = letter,
            color = if (active) Color.Black else Color.White,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold
        )
    }
}

private fun formatTimeMs(ms: Long): String {
    if (ms < 0L) return "0:00"
    val totalSec = ms / 1000L
    val min = totalSec / 60L
    val sec = totalSec % 60L
    return String.format(Locale.US, "%d:%02d", min, sec)
}
