package com.melopair.app.stems

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * Sample-Locked 4-Stem Playback Engine using 4 synchronized Media3 [ExoPlayer] instances
 * (`playerVocals`, `playerDrums`, `playerBass`, `playerOther`) sharing a single [DefaultLoadControl].
 *
 * Runs a 50 ms master clock monitor locked to `playerVocals`:
 * - Drift > 12 ms: nudges playback speed (`0.99f` / `1.01f` relative to base speed) or seeks if > 60 ms.
 * - Practice A-B Loop: when `currentPosition >= loopEndMs`, seeks all 4 players back to `loopStartMs`.
 */
@UnstableApi
class MultiStemAudioEngine(
    private val context: Context,
    private val scope: CoroutineScope
) {
    companion object {
        private const val TAG = "MultiStemAudioEngine"
        private const val MONITOR_INTERVAL_MS = 50L
        private const val DRIFT_NUDGE_THRESHOLD_MS = 12L
        private const val DRIFT_HARD_SEEK_THRESHOLD_MS = 60L
        private const val DRIFT_SETTLE_THRESHOLD_MS = 5L
    }

    interface Listener {
        fun onProgress(positionMs: Long, durationMs: Long, isPlaying: Boolean)
        fun onPlaybackEnded()
        fun onError(message: String)
    }

    var listener: Listener? = null

    private val sharedLoadControl = DefaultLoadControl.Builder()
        .setBufferDurationsMs(15_000, 30_000, 500, 1_000)
        .build()

    private val audioAttributes = AudioAttributes.Builder()
        .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
        .setUsage(C.USAGE_MEDIA)
        .build()

    private val fileSourceFactory = DefaultDataSource.Factory(context.applicationContext)
    private val progressiveFactory = ProgressiveMediaSource.Factory(fileSourceFactory)

    val playerVocals: ExoPlayer = createStemPlayer("vocals")
    val playerDrums: ExoPlayer = createStemPlayer("drums")
    val playerBass: ExoPlayer = createStemPlayer("bass")
    val playerOther: ExoPlayer = createStemPlayer("other")

    private val allPlayers: List<ExoPlayer>
        get() = listOf(playerVocals, playerDrums, playerBass, playerOther)

    private val followerPlayers: List<ExoPlayer>
        get() = listOf(playerDrums, playerBass, playerOther)

    @Volatile
    var isPrepared: Boolean = false
        private set

    @Volatile
    var currentTrackId: String? = null
        private set

    @Volatile
    private var baseSpeed: Float = 1.0f

    @Volatile
    var loopStartMs: Long? = null
        private set

    @Volatile
    var loopEndMs: Long? = null
        private set

    private var monitorJob: Job? = null
    private var endedDispatched = false
    private val lastFollowerSeekMs = java.util.WeakHashMap<ExoPlayer, Long>()

    private fun createStemPlayer(name: String): ExoPlayer {
        return ExoPlayer.Builder(context.applicationContext)
            .setAudioAttributes(audioAttributes, false)
            .setHandleAudioBecomingNoisy(name == "vocals")
            .setLoadControl(sharedLoadControl)
            .build().apply {
                if (name == "vocals") {
                    addListener(object : Player.Listener {
                        override fun onPlaybackStateChanged(playbackState: Int) {
                            if (playbackState == Player.STATE_ENDED && !endedDispatched) {
                                endedDispatched = true
                                listener?.onPlaybackEnded()
                            }
                        }

                        override fun onPlayerError(error: PlaybackException) {
                            Log.e(TAG, "Stem player error ($name): ${error.message}", error)
                            listener?.onError(error.message ?: "Stem playback error")
                        }
                    })
                }
            }
    }

    fun loadStems(
        stemSet: StemFileSet,
        startPositionMs: Long = 0L,
        autoPlay: Boolean = true,
        speed: Float = 1.0f
    ) {
        currentTrackId = stemSet.trackId
        endedDispatched = false
        baseSpeed = speed.coerceIn(0.75f, 1.25f)

        val files = listOf(
            playerVocals to stemSet.vocalsFile,
            playerDrums to stemSet.drumsFile,
            playerBass to stemSet.bassFile,
            playerOther to stemSet.otherFile
        )

        val params = PlaybackParameters(baseSpeed, 1.0f) // pitch-locked 1.0f
        lastFollowerSeekMs.clear()
        for ((player, file) in files) {
            val mediaItem = MediaItem.fromUri(Uri.fromFile(file))
            player.setMediaSource(progressiveFactory.createMediaSource(mediaItem))
            player.playbackParameters = params
            player.volume = 1.0f
            player.prepare()
            if (startPositionMs > 0L) {
                player.seekTo(startPositionMs)
            }
            player.playWhenReady = autoPlay
        }
        Log.i(TAG, "loadStems(${stemSet.trackId}): pos=$startPositionMs autoPlay=$autoPlay files=${files.map { "${it.second.name}:${it.second.length()}" }}")

        isPrepared = true
        startClockMonitor()
    }

    fun play() {
        if (!isPrepared) return
        endedDispatched = false
        allPlayers.forEach { it.playWhenReady = true }
    }

    fun pause() {
        if (!isPrepared) return
        allPlayers.forEach { it.playWhenReady = false }
    }

    fun isPlaying(): Boolean = isPrepared && playerVocals.isPlaying

    fun seekTo(positionMs: Long) {
        if (!isPrepared) return
        val clamped = positionMs.coerceAtLeast(0L)
        endedDispatched = false
        allPlayers.forEach { it.seekTo(clamped) }
    }

    fun setPlaybackSpeed(speed: Float) {
        baseSpeed = speed.coerceIn(0.75f, 1.25f)
        if (!isPrepared) return
        val params = PlaybackParameters(baseSpeed, 1.0f)
        allPlayers.forEach { it.playbackParameters = params }
    }

    fun setStemGains(vocals: Float, drums: Float, bass: Float, other: Float) {
        val v = vocals.coerceIn(0f, 1f)
        val d = drums.coerceIn(0f, 1f)
        val b = bass.coerceIn(0f, 1f)
        val o = other.coerceIn(0f, 1f)
        playerVocals.volume = v
        playerDrums.volume = d
        playerBass.volume = b
        playerOther.volume = o
    }

    fun setStemVolumes(vocals: Float, drums: Float, bass: Float, other: Float) {
        setStemGains(vocals, drums, bass, other)
    }

    fun setAbLoop(startMs: Long?, endMs: Long?) {
        if (startMs != null && endMs != null && endMs > startMs && startMs >= 0L) {
            loopStartMs = startMs
            loopEndMs = endMs
        } else {
            loopStartMs = null
            loopEndMs = null
        }
    }

    fun clearAbLoop() {
        loopStartMs = null
        loopEndMs = null
    }

    fun getCurrentPositionMs(): Long = if (isPrepared) playerVocals.currentPosition.coerceAtLeast(0L) else 0L

    fun getDurationMs(): Long = if (isPrepared) playerVocals.duration.coerceAtLeast(0L) else 0L

    fun stopAndReset() {
        monitorJob?.cancel()
        monitorJob = null
        isPrepared = false
        currentTrackId = null
        clearAbLoop()
        allPlayers.forEach {
            it.playWhenReady = false
            it.stop()
            it.clearMediaItems()
        }
    }

    fun release() {
        monitorJob?.cancel()
        monitorJob = null
        isPrepared = false
        currentTrackId = null
        allPlayers.forEach { runCatching { it.release() } }
    }

    private fun startClockMonitor() {
        monitorJob?.cancel()
        monitorJob = scope.launch(Dispatchers.Main) {
            while (isActive && isPrepared) {
                val masterPos = playerVocals.currentPosition.coerceAtLeast(0L)
                val duration = playerVocals.duration.coerceAtLeast(0L)
                val playing = playerVocals.isPlaying

                // 1. Practice A-B Loop check
                val start = loopStartMs
                val end = loopEndMs
                if (playing && start != null && end != null && end > start && masterPos >= end) {
                    allPlayers.forEach { it.seekTo(start) }
                    listener?.onProgress(start, duration, true)
                    delay(MONITOR_INTERVAL_MS)
                    continue
                }

                // 2. 50 ms sample-lock drift check against playerVocals
                if (playing) {
                    val nowMs = android.os.SystemClock.elapsedRealtime()
                    for (follower in followerPlayers) {
                        if (follower.playbackState != Player.STATE_READY || !follower.isPlaying) {
                            continue
                        }
                        val followerPos = follower.currentPosition
                        val drift = masterPos - followerPos // positive => follower is behind
                        val absDrift = abs(drift)

                        if (absDrift > DRIFT_HARD_SEEK_THRESHOLD_MS) {
                            val lastSeek = lastFollowerSeekMs[follower] ?: 0L
                            if (nowMs - lastSeek >= 1_500L) {
                                lastFollowerSeekMs[follower] = nowMs
                                follower.seekTo(masterPos)
                                follower.playbackParameters = PlaybackParameters(baseSpeed, 1.0f)
                            }
                        } else if (absDrift > DRIFT_NUDGE_THRESHOLD_MS) {
                            val nudgeFactor = if (drift > 0) 1.01f else 0.99f
                            val nudgedSpeed = (baseSpeed * nudgeFactor).coerceIn(0.70f, 1.30f)
                            if (abs(follower.playbackParameters.speed - nudgedSpeed) > 0.002f) {
                                follower.playbackParameters = PlaybackParameters(nudgedSpeed, 1.0f)
                            }
                        } else if (absDrift <= DRIFT_SETTLE_THRESHOLD_MS) {
                            if (abs(follower.playbackParameters.speed - baseSpeed) > 0.002f) {
                                follower.playbackParameters = PlaybackParameters(baseSpeed, 1.0f)
                            }
                        }
                    }
                }

                listener?.onProgress(masterPos, duration, playing)
                delay(MONITOR_INTERVAL_MS)
            }
        }
    }
}
