package com.melopair.app.engine

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import com.melopair.app.cache.MeloPairAudioCache
import com.melopair.app.model.PlaybackProgress
import com.melopair.app.model.Track
import com.melopair.app.network.MeloPairNetwork
import com.melopair.app.offline.OfflineDownloadManager
import com.melopair.app.sponsorblock.SkipSegment
import com.melopair.app.sponsorblock.SponsorBlockManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * MeloPair DualDeckAudioEngine v3.0.0
 * 
 * Critical Architecture & Fixes:
 * - PlaybackRequestId Atomic Guard: Prevents async race-condition where an older song's audio plays under a newer title.
 * - Explicit activeDeck vs standbyDeck tracking: All player bindings and metrics always reference the real audible deck.
 * - Hardware Audio FX Separation: Separate Equalizer & BassBoost instances for deckA & deckB wrapped in runCatching.
 * - Studio-grade Equal-Power Sinusoidal DJ Crossfade: Constant acoustic energy without volume dips.
 */
@UnstableApi
class DualDeckAudioEngine(
    private val context: Context,
    private val scope: CoroutineScope
) {
    companion object {
        const val HOT_CUE_COUNT = 8
        private const val TAG = "DualDeckAudioEngine"
        private const val DEFAULT_UA = "com.google.android.youtube/20.10.38 (Linux; U; Android 14; en_US) gzip"
    }

    interface Listener {
        fun onProgressUpdate(progress: PlaybackProgress)
        fun onTrackChanged(track: Track?)
        fun onPrebufferNeeded(currentTrack: Track?, epoch: Long)
        fun onAutoAdvanceNeeded(isCrossfadeReady: Boolean, epoch: Long)
        fun onPlaybackError(track: Track?, message: String, isRetryable: Boolean, isHttp403: Boolean)
        fun onSponsorBlockSkipped(category: String, startSec: Float, endSec: Float)
        fun onActiveDeckPromoted(newActiveDeckId: String)

        /** The active deck claims to be playing but the position stopped moving. */
        fun onPlaybackStalled(track: Track?, positionMs: Long) {}
    }

    var listener: Listener? = null

    val offlineDownloadManager = OfflineDownloadManager(context)
    val sponsorBlockManager = SponsorBlockManager(context)
    val studioFxManager = StudioFxManager(context)

    // Monotonic Transition Epoch to prevent stale async URL fetches & double-skip races
    val transitionEpoch = AtomicLong(0L)
    private val handledEndForEpoch = AtomicLong(-1L)
    private val preloadedEpoch = AtomicLong(-1L)

    // Audiophile 3D Spatial Audio & 8D Orbit Processors for Deck A & Deck B
    val spatialProcessorA = Spatial3DAudioProcessor()
    val spatialProcessorB = Spatial3DAudioProcessor()

    // Phase 1 Mixer Panel DSP Processors (EQ, Filter, Crossfader, Ring Buffer)
    val mixerProcessorA = MixerAudioProcessor("deckA")
    val mixerProcessorB = MixerAudioProcessor("deckB")

    // Phase 2 Tempo & Key Lock Processors (Media3 SonicAudioProcessor)
    val sonicProcessorA = androidx.media3.common.audio.SonicAudioProcessor()
    val sonicProcessorB = androidx.media3.common.audio.SonicAudioProcessor()

    // Melo Room Karaoke Duel vocal cut, tactile haptics detector and analysis tap
    val karaokeProcessorA = KaraokeVocalCutProcessor()
    val karaokeProcessorB = KaraokeVocalCutProcessor()
    val hapticsProcessorA = SubBassHapticsProcessor()
    val hapticsProcessorB = SubBassHapticsProcessor()
    val captureProcessorA = PcmCaptureProcessor()
    val captureProcessorB = PcmCaptureProcessor()
    val liveTapA = LiveRoomAudioTap("deckA")
    val liveTapB = LiveRoomAudioTap("deckB")

    // Phase 1 Core DSP: Warm Sleep Fade, LUFS Loudness Guard, Dead-Air Silence Trimmer
    val sleepFadeProcessorA = SleepFadeProcessor()
    val sleepFadeProcessorB = SleepFadeProcessor()
    val loudnessGuardProcessorA = LoudnessGuardProcessor()
    val loudnessGuardProcessorB = LoudnessGuardProcessor()
    val silenceTrimProcessorA = SilenceTrimProcessor()
    val silenceTrimProcessorB = SilenceTrimProcessor()

    enum class AutoTransitionStyle { SMOOTH_BLEND, BASS_SWAP, ECHO_OUT, QUICK_CUT }

    private var autoTransitionJob: Job? = null

    @Volatile
    var is8DOrbitEnabled: Boolean = false
        private set

    // Dual ExoPlayer Decks for Studio Crossfading
    val deckA: ExoPlayer = createExoPlayer("deckA")
    val deckB: ExoPlayer = createExoPlayer("deckB")

    val activeDeckId = AtomicReference<String>("deckA")
    val transitionInProgress = AtomicBoolean(false)

    fun resetTransitionInProgress(reason: String) {
        if (transitionInProgress.getAndSet(false)) {
            Log.d(TAG, "transitionInProgress reset to false: $reason")
        }
    }

    val activeDeckIdString: String get() = activeDeckId.get()
    val activeDeck: ExoPlayer get() = if (activeDeckId.get() == "deckA") deckA else deckB
    val standbyDeck: ExoPlayer get() = if (activeDeckId.get() == "deckA") deckB else deckA

    fun nextTransitionEpoch(): Long = transitionEpoch.incrementAndGet()

    /**
     * A standby deck that is READY for the exact track we are about to play is
     * sufficient: the track id already guards against a stale preload, and requiring
     * an epoch match made the engine fall back to a late, short crossfade.
     */
    fun isStandbyReadyFor(trackId: String, epoch: Long): Boolean {
        return preloadedTrackId == trackId &&
            standbyDeck.playbackState == Player.STATE_READY
    }

    @Volatile
    var currentTrack: Track? = null
        private set

    var crossfadeSeconds: Float = 6f
    @Volatile
    var djTransitionSweepEnabled: Boolean = false
    @Volatile
    var isCrossfading: Boolean = false
        private set

    @Volatile
    var preloadedTrackId: String? = null

    var isLiteMode: Boolean = false
        set(value) {
            field = value
            MeloPairAudioCache.setLiteMode(value)
            sponsorBlockManager.isLiteMode = value
            Log.d(TAG, "DualDeckAudioEngine Lite Mode updated: $value")
        }

    private var crossfadeJob: Job? = null
    private var progressJob: Job? = null
    private var prebufferTriggeredForCurrent = false
    private var autoAdvanceTriggeredForCurrent = false

    // SponsorBlock state for active track
    @Volatile
    private var activeSkipSegments: List<SkipSegment> = emptyList()
    private var lastSkippedSegment: SkipSegment? = null

    var skipSilenceEnabled: Boolean = false
        set(value) {
            field = value
            deckA.skipSilenceEnabled = value
            deckB.skipSilenceEnabled = value
            Log.d(TAG, "Silence trimming updated: $value")
        }

    // Experimental speaker + earpiece mirror. Both decks feed one buffer.
    val mirrorBuffer = DualOutputBuffer()
    private val earpieceMirror by lazy { EarpieceMirror(context) }

    @Volatile
    var earpieceMirrorEnabled: Boolean = false
        set(value) {
            field = value
            applyEarpieceMirror()
        }

    private fun applyEarpieceMirror() {
        if (earpieceMirrorEnabled) {
            captureProcessorA.mirrorBuffer = mirrorBuffer
            captureProcessorB.mirrorBuffer = mirrorBuffer
            setAnalysisCaptureEnabled(true)
            mirrorBuffer.reset()
            earpieceMirror.start(mirrorBuffer)
        } else {
            earpieceMirror.stop()
            captureProcessorA.mirrorBuffer = null
            captureProcessorB.mirrorBuffer = null
        }
    }

    init {
        setupPlayerListeners(deckA, "deckA")
        setupPlayerListeners(deckB, "deckB")
        applySavedBoom3DSettings()
        rebindAudioEffects()
        startProgressMonitor()
    }

    private fun applySavedBoom3DSettings() {
        val active = studioFxManager.boom3dActive
        val width = studioFxManager.boom3dWidth
        val elevation = studioFxManager.boom3dElevation
        val subBassOn = studioFxManager.boom3dSubBassEnabled
        val subBassGain = studioFxManager.boom3dSubBassGainDb
        val fidelityOn = studioFxManager.boom3dFidelityEnabled
        val fidelityGain = studioFxManager.boom3dFidelityGainDb
        val roomOn = studioFxManager.boom3dRoomEnabled
        val roomMix = studioFxManager.boom3dRoomMixPercent
        val nightOn = studioFxManager.boom3dNightModeEnabled

        listOf(spatialProcessorA, spatialProcessorB).forEach { p ->
            p.enabled = active
            p.widthPercent = width
            p.elevationDeg = elevation
            p.subBassEnabled = subBassOn
            p.subBassGainDb = subBassGain
            p.fidelityEnabled = fidelityOn
            p.fidelityGainDb = fidelityGain
            p.roomEnabled = roomOn
            p.roomMixPercent = roomMix
            p.nightModeEnabled = nightOn
        }
    }

    private fun createExoPlayer(name: String): ExoPlayer {
        val audioAttributes = AudioAttributes.Builder()
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .setUsage(C.USAGE_MEDIA)
            .build()

        val cacheDataSourceFactory = MeloPairAudioCache.createCacheDataSourceFactory(context)
        val mediaSourceFactory = DefaultMediaSourceFactory(context)
            .setDataSourceFactory(cacheDataSourceFactory)

        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                /* minBufferMs = */ 30_000,
                /* maxBufferMs = */ 60_000,
                /* bufferForPlaybackMs = */ 1_500,
                /* bufferForPlaybackAfterRebufferMs = */ 3_000
            )
            .build()

        val spatialProcessor = if (name == "deckA") spatialProcessorA else spatialProcessorB
        val mixerProcessor = if (name == "deckA") mixerProcessorA else mixerProcessorB
        val sonicProcessor = if (name == "deckA") sonicProcessorA else sonicProcessorB
        val karaokeProcessor = if (name == "deckA") karaokeProcessorA else karaokeProcessorB
        val hapticsProcessor = if (name == "deckA") hapticsProcessorA else hapticsProcessorB
        val captureProcessor = if (name == "deckA") captureProcessorA else captureProcessorB
        val sleepFadeProcessor = if (name == "deckA") sleepFadeProcessorA else sleepFadeProcessorB
        val loudnessGuardProcessor = if (name == "deckA") loudnessGuardProcessorA else loudnessGuardProcessorB
        val silenceTrimProcessor = if (name == "deckA") silenceTrimProcessorA else silenceTrimProcessorB
        val liveTap = if (name == "deckA") liveTapA else liveTapB
        val renderersFactory = object : DefaultRenderersFactory(context) {
            override fun buildAudioSink(
                context: Context,
                enableFloatOutput: Boolean,
                enableAudioTrackPlaybackParams: Boolean
            ): AudioSink? {
                return DefaultAudioSink.Builder(context)
                    .setAudioProcessors(
                        arrayOf(
                            sonicProcessor,
                            mixerProcessor,
                            karaokeProcessor,
                            spatialProcessor,
                            loudnessGuardProcessor,
                            sleepFadeProcessor,
                            silenceTrimProcessor,
                            hapticsProcessor,
                            captureProcessor,
                            liveTap
                        )
                    )
                    .setEnableFloatOutput(enableFloatOutput)
                    .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
                    .build()
            }
        }

        return ExoPlayer.Builder(context, renderersFactory)
            .setAudioAttributes(audioAttributes, false) // Centralized AudioFocus managed in MeloPairPlaybackService
            .setHandleAudioBecomingNoisy(true) // Pauses on headphone disconnect / Bluetooth loss
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .setLoadControl(loadControl)
            .setMediaSourceFactory(mediaSourceFactory)
            .build()
    }

    private fun buildMediaSource(mediaItem: MediaItem, userAgent: String?, streamUrl: String? = null): MediaSource {
        val targetUrl = streamUrl ?: mediaItem.localConfiguration?.uri?.toString().orEmpty()

        if (targetUrl.startsWith("file://") || targetUrl.startsWith("/")) {
            val fileSourceFactory = DefaultDataSource.Factory(context)
            return ProgressiveMediaSource.Factory(fileSourceFactory).createMediaSource(mediaItem)
        }

        val cacheDataSourceFactory = MeloPairAudioCache.createCacheDataSourceFactory(
            context = context,
            userAgent = userAgent,
            streamUrl = targetUrl
        )

        return ProgressiveMediaSource.Factory(cacheDataSourceFactory)
            .createMediaSource(mediaItem)
    }

    private fun is403Error(error: PlaybackException): Boolean {
        var cause: Throwable? = error
        while (cause != null) {
            if (cause is androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException) {
                if (cause.responseCode == 403 || cause.responseCode == 410) return true
            }
            val msg = cause.message
            if (msg?.contains("403") == true || msg?.contains("410") == true) return true
            cause = cause.cause
        }
        return false
    }

    private fun setupPlayerListeners(player: ExoPlayer, name: String) {
        player.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                // Strict Single Active-Deck Guard: Ignore any events from non-active decks
                if (player !== activeDeck || name != activeDeckId.get()) return

                if (playbackState == Player.STATE_ENDED) {
                    val epoch = transitionEpoch.get()
                    if (isCrossfading || transitionInProgress.get()) {
                        Log.d(TAG, "[$name] STATE_ENDED ignored during active crossfade/transition (epoch=$epoch).")
                        return
                    }
                    if (handledEndForEpoch.getAndSet(epoch) == epoch) {
                        Log.d(TAG, "[$name] STATE_ENDED already handled for epoch=$epoch; ignoring.")
                        return
                    }
                    Log.i(TAG, "[$name] Active deck track ended naturally (epoch=$epoch). Advancing next track.")
                    listener?.onAutoAdvanceNeeded(isCrossfadeReady = false, epoch = epoch)
                }
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (name != activeDeckId.get() && !isCrossfading) return
                emitProgress()
            }

            override fun onPlayerError(error: PlaybackException) {
                val errorCodeName = error.errorCodeName
                val errorCode = error.errorCode
                val causeMsg = error.cause?.localizedMessage ?: error.message ?: errorCodeName
                val is403 = is403Error(error)

                val isHttpOrSourceError = is403 ||
                        error.errorCode == PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS ||
                        error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED ||
                        error.errorCode == PlaybackException.ERROR_CODE_IO_INVALID_HTTP_CONTENT_TYPE ||
                        error.errorCode == PlaybackException.ERROR_CODE_IO_CLEARTEXT_NOT_PERMITTED ||
                        error.errorCode == PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED ||
                        error.errorCode == PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED ||
                        error.errorCode == PlaybackException.ERROR_CODE_IO_UNSPECIFIED

                if (name != activeDeckId.get()) {
                    Log.w(TAG, "[$name] Standby deck error: $errorCodeName ($errorCode), cause: $causeMsg, is403=$is403")
                    preloadedTrackId = null
                    preloadedEpoch.set(-1L)
                    val failedTrack = mixerDeckTrack(name)
                    stopDeckCleanly(player)
                    if (isCrossfading || transitionInProgress.get()) {
                        crossfadeJob?.cancel()
                        crossfadeJob = null
                        isCrossfading = false
                        resetTransitionInProgress("standby deck error on $name")
                        activeDeck.volume = 1f
                        listener?.onPlaybackError(failedTrack ?: currentTrack, causeMsg, isHttpOrSourceError, is403)
                    }
                    return
                }

                Log.e(TAG, "[$name] Source error: $errorCodeName ($errorCode), cause: $causeMsg, is403=$is403")
                listener?.onPlaybackError(currentTrack, causeMsg, isHttpOrSourceError, is403)
            }
        })
    }

    private fun stopDeckCleanly(deck: ExoPlayer) {
        deck.pause()
        deck.stop()
        deck.clearMediaItems()
        deck.volume = 0f
        applyMixerGains()
    }

    private fun buildTrackMediaSource(
        track: Track,
        streamUrl: String,
        userAgent: String?
    ): MediaSource {
        val downloadedFile = offlineDownloadManager.getDownloadedFile(track.effectiveId)
        val effectiveUriString = if (downloadedFile != null && downloadedFile.exists()) {
            Log.i(TAG, "⚡ Routing ${track.title} to 100% offline file: ${downloadedFile.absolutePath}")
            Uri.fromFile(downloadedFile).toString()
        } else {
            streamUrl
        }

        val metadata = MediaMetadata.Builder()
            .setTitle(track.title)
            .setArtist(track.artist)
            .setAlbumTitle(track.album)
            .setArtworkUri(if (track.effectiveArtwork.isNotBlank()) Uri.parse(track.effectiveArtwork) else null)
            .build()

        val mediaItem = MediaItem.Builder()
            .setUri(effectiveUriString)
            .setMediaId(track.effectiveId)
            .setMediaMetadata(metadata)
            .build()

        return buildMediaSource(mediaItem, userAgent, effectiveUriString)
    }

    fun playWithCrossfade(
        track: Track,
        streamUrl: String?,
        userAgent: String? = null,
        isManualTransition: Boolean,
        crossfadeSec: Float = crossfadeSeconds,
        epoch: Long = transitionEpoch.get()
    ) {
        commitTrackTransition(
            track = track,
            streamUrl = streamUrl,
            userAgent = userAgent,
            crossfadeSec = crossfadeSec,
            isManual = isManualTransition,
            epoch = epoch
        )
    }

    /**
     * Commit a track transition on the active or standby deck.
     * Enforces monotonic transitionEpoch so stale async URL fetches are discarded.
     */
    fun commitTrackTransition(
        track: Track,
        streamUrl: String?,
        userAgent: String? = null,
        crossfadeSec: Float = crossfadeSeconds,
        isManual: Boolean = false,
        epoch: Long = transitionEpoch.get()
    ) {
        scope.launch(Dispatchers.Main) {
            if (epoch != transitionEpoch.get()) {
                Log.w(TAG, "Discarding stale commitTrackTransition epoch #$epoch for ${track.title} (current is #${transitionEpoch.get()})")
                resetTransitionInProgress("commitTrackTransition stale epoch #$epoch (current=#${transitionEpoch.get()})")
                return@launch
            }

            val wasPlaying = activeDeck.isPlaying && currentTrack != null
            val usePreloadedStandby = preloadedTrackId == track.effectiveId &&
                standbyDeck.playbackState == Player.STATE_READY

            val configuredCrossfadeSec = when {
                crossfadeSec <= 0f || !wasPlaying || !gaplessEnabled -> 0f
                isManual -> min(crossfadeSec, 4.0f) // Audible equal-power crossfade on manual skips
                track.durationSec in 1..150 -> min(crossfadeSec, 4.0f)
                else -> crossfadeSec
            }
            // Never fade past the end of the outgoing song: a late start used to spend
            // most of the fade on silence, which sounded like a ~3 s crossfade.
            val remainingSec = run {
                val duration = activeDeck.duration
                val position = activeDeck.currentPosition
                if (duration > 0L && duration != C.TIME_UNSET) {
                    (duration - position).coerceAtLeast(0L) / 1000f
                } else {
                    configuredCrossfadeSec
                }
            }
            val effectiveCrossfadeSec = min(configuredCrossfadeSec, remainingSec)

            // Instant switch (crossfade == 0 or player paused)
            if (effectiveCrossfadeSec <= 0f) {
                crossfadeJob?.cancel()
                crossfadeJob = null
                mixerProcessorA.clearTransition()
                mixerProcessorB.clearTransition()
                isCrossfading = false
                resetTransitionInProgress("commitTrackTransition instant switch")

                val outgoingDeck = activeDeck
                val incomingDeck = standbyDeck
                val incomingDeckName = if (activeDeckId.get() == "deckA") "deckB" else "deckA"

                if (usePreloadedStandby) {
                    stopDeckCleanly(outgoingDeck)
                    incomingDeck.volume = 1f
                    incomingDeck.playWhenReady = true
                    incomingDeck.play()
                    activeDeckId.set(incomingDeckName)
                    rebindAudioEffects()
                    listener?.onActiveDeckPromoted(incomingDeckName)
                    setDeckTrack(incomingDeckName, track)
                    markTrackCommitted(track, epoch)
                } else {
                    val url = streamUrl ?: run {
                        resetTransitionInProgress("commitTrackTransition instant switch null streamUrl")
                        return@launch
                    }
                    stopDeckCleanly(incomingDeck)
                    stopDeckCleanly(outgoingDeck)
                    val mediaSource = buildTrackMediaSource(track, url, userAgent)
                    activeDeck.volume = 1f
                    activeDeck.setMediaSource(mediaSource)
                    activeDeck.prepare()
                    activeDeck.playWhenReady = true
                    activeDeck.play()
                    rebindAudioEffects()
                    setDeckTrack(activeDeckId.get(), track)
                    markTrackCommitted(track, epoch)
                }
                listener?.onTrackChanged(track)
                emitProgress()
                listener?.onPrebufferNeeded(null, epoch)
                return@launch
            }

            // Rapid-skip re-entrancy guard: if a crossfade is already running, immediately stop
            // the old outgoing deck (currently standbyDeck) and reset mixers so only 2 decks ever play.
            if (isCrossfading || crossfadeJob?.isActive == true) {
                crossfadeJob?.cancel()
                crossfadeJob = null
                mixerProcessorA.clearTransition()
                mixerProcessorB.clearTransition()
                stopDeckCleanly(standbyDeck)
                activeDeck.volume = 1f
                isCrossfading = false
            }

            // Equal-Power Dual-Deck Crossfade
            transitionInProgress.set(true)
            val outgoingDeck = activeDeck
            val incomingDeck = standbyDeck
            val incomingDeckName = if (activeDeckId.get() == "deckA") "deckB" else "deckA"

            // Pre-mute incoming deck BEFORE setMediaSource / prepare / play to prevent first-ms loudness spike
            incomingDeck.volume = 0f

            if (!usePreloadedStandby) {
                val url = streamUrl ?: run {
                    resetTransitionInProgress("commitTrackTransition crossfade null streamUrl")
                    return@launch
                }
                stopDeckCleanly(incomingDeck)
                incomingDeck.volume = 0f
                val mediaSource = buildTrackMediaSource(track, url, userAgent)
                incomingDeck.setMediaSource(mediaSource)
                incomingDeck.prepare()
            }

            val durationMs = (effectiveCrossfadeSec * 1000L).toLong()
            val activeDuration = outgoingDeck.duration
            val isTooShort = activeDuration > 0 && activeDuration != C.TIME_UNSET && activeDuration < durationMs
            if (isTooShort) {
                Log.w(TAG, "Track too short for crossfade (${activeDuration}ms < ${durationMs}ms). Performing clean instant switch.")
                stopDeckCleanly(outgoingDeck)
                incomingDeck.volume = 1f
                incomingDeck.playWhenReady = true
                incomingDeck.play()
                activeDeckId.set(incomingDeckName)
                rebindAudioEffects()
                listener?.onActiveDeckPromoted(incomingDeckName)
                setDeckTrack(incomingDeckName, track)
                markTrackCommitted(track, epoch)
                listener?.onTrackChanged(track)
                isCrossfading = false
                resetTransitionInProgress("commitTrackTransition track too short for crossfade")
                emitProgress()
                return@launch
            }

            isCrossfading = true
            val outgoingDeckId = activeDeckId.get()
            val outgoingMixer = mixerFor(outgoingDeckId)
            val incomingMixer = mixerFor(incomingDeckName)
            crossfadeJob = scope.launch(Dispatchers.Main) {
                var promotedIncoming = false
                try {
                    // Await incoming deck STATE_READY while outgoing deck keeps playing uninterrupted
                    awaitDeckReady(incomingDeck, timeoutMs = 8000L, epoch = epoch)

                    if (epoch != transitionEpoch.get()) {
                        stopDeckCleanly(incomingDeck)
                        return@launch
                    }

                    if (incomingDeck.playbackState != Player.STATE_READY) {
                        Log.w(TAG, "Incoming deck failed to reach STATE_READY (state=${incomingDeck.playbackState}); triggering failover instead of promoting dead deck.")
                        stopDeckCleanly(incomingDeck)
                        listener?.onPlaybackError(
                            track,
                            "Standby deck failed to prepare (state=${incomingDeck.playbackState})",
                            true,
                            false
                        )
                        return@launch
                    }

                    // Drive ExoPlayer AudioTrack gain directly with an equal-power sinusoidal curve
                    // so pre-buffered AudioSink frames and non-16bit PCM formats always crossfade smoothly.
                    outgoingDeck.volume = 1f
                    incomingDeck.volume = 0f
                    outgoingMixer.clearTransition()
                    incomingMixer.clearTransition()

                    // Atomically swap activeDeck and start incoming playback
                    incomingDeck.playWhenReady = true
                    incomingDeck.play()
                    activeDeckId.set(incomingDeckName)
                    promotedIncoming = true
                    rebindAudioEffects()
                    listener?.onActiveDeckPromoted(incomingDeckName)
                    setDeckTrack(incomingDeckName, track)
                    markTrackCommitted(track, epoch)
                    listener?.onTrackChanged(track)
                    emitProgress()

                    val stepMs = 25L
                    val steps = (durationMs / stepMs).coerceAtLeast(1L)
                    for (step in 1..steps) {
                        if (epoch != transitionEpoch.get()) break
                        val p = (step.toFloat() / steps.toFloat()).coerceIn(0f, 1f)
                        val angle = p * (Math.PI / 2.0)
                        outgoingDeck.volume = cos(angle).toFloat()
                        incomingDeck.volume = sin(angle).toFloat()
                        delay(stepMs)
                    }
                } finally {
                    outgoingMixer.clearTransition()
                    incomingMixer.clearTransition()
                    if (promotedIncoming) {
                        stopDeckCleanly(outgoingDeck)
                        if (epoch == transitionEpoch.get()) {
                            incomingDeck.volume = 1f
                        }
                    } else {
                        if (epoch == transitionEpoch.get()) {
                            stopDeckCleanly(incomingDeck)
                            if (activeDeck === outgoingDeck) {
                                outgoingDeck.volume = 1f
                            }
                        } else {
                            Log.d(TAG, "Skipping stopDeckCleanly(incomingDeck) in stale crossfade finally (epoch=$epoch != ${transitionEpoch.get()})")
                        }
                    }
                    isCrossfading = false
                    resetTransitionInProgress("crossfade finally (promoted=$promotedIncoming, epoch=$epoch)")
                    emitProgress()
                    if (promotedIncoming && epoch == transitionEpoch.get()) {
                        listener?.onPrebufferNeeded(null, epoch)
                    }
                    Log.d(TAG, "Sample-accurate Equal-Power Crossfade complete (promoted=$promotedIncoming). Active deck: ${activeDeckId.get()} (${effectiveCrossfadeSec}s)")
                }
            }
        }
    }

    private fun markTrackCommitted(track: Track, epoch: Long) {
        currentTrack = track
        prebufferTriggeredForCurrent = false
        autoAdvanceTriggeredForCurrent = false
        handledEndForEpoch.set(-1L)
        activeSkipSegments = emptyList()
        lastSkippedSegment = null
        preloadedTrackId = null
        preloadedEpoch.set(-1L)
        scope.launch(Dispatchers.IO) {
            val segments = sponsorBlockManager.getSkipSegments(track.effectiveId)
            if (epoch == transitionEpoch.get()) {
                activeSkipSegments = segments
            }
        }
    }

    /**
     * Pre-load next track on standbyDeck ONLY (playWhenReady = false).
     * Never mutates currentTrack, currentIndex, or MediaSession metadata.
     */
    fun preloadNextTrack(
        track: Track,
        streamUrl: String,
        userAgent: String? = null,
        epoch: Long = transitionEpoch.get()
    ) {
        scope.launch(Dispatchers.Main) {
            if (epoch != transitionEpoch.get()) {
                Log.d(TAG, "Discarding stale preload for ${track.title} (epoch=$epoch != ${transitionEpoch.get()})")
                return@launch
            }
            if (isCrossfading || transitionInProgress.get()) {
                Log.d(TAG, "Skipping preload for ${track.title} while crossfade/transition is active (epoch=$epoch)")
                return@launch
            }
            try {
                val targetDeck = standbyDeck
                stopDeckCleanly(targetDeck)
                val mediaSource = buildTrackMediaSource(track, streamUrl, userAgent)
                targetDeck.setMediaSource(mediaSource)
                targetDeck.volume = 0f
                targetDeck.playWhenReady = false
                targetDeck.prepare()
                preloadedTrackId = track.effectiveId
                preloadedEpoch.set(epoch)
                setDeckTrack(if (activeDeckId.get() == "deckA") "deckB" else "deckA", track)
                Log.d(TAG, "Pre-buffered next track on standby deck: ${track.title} (epoch=$epoch)")
            } catch (e: Exception) {
                preloadedTrackId = null
                preloadedEpoch.set(-1L)
                Log.w(TAG, "Preload failed: ${e.message}")
            }
        }
    }

    fun getCurrentPositionMs(): Long = activeDeck.currentPosition
    fun getDurationMs(): Long = activeDeck.duration
    fun isPlaying(): Boolean = activeDeck.isPlaying || (isCrossfading && standbyDeck.isPlaying)
    fun isActiveDeckReady(): Boolean =
        activeDeck.playbackState == Player.STATE_READY || (isCrossfading && standbyDeck.playbackState == Player.STATE_READY)

    fun pause() {
        scope.launch(Dispatchers.Main) {
            activeDeck.pause()
            if (isCrossfading) standbyDeck.pause()
            emitProgress()
        }
    }

    fun resume() {
        scope.launch(Dispatchers.Main) {
            activeDeck.play()
            if (isCrossfading) standbyDeck.play()
            emitProgress()
        }
    }

    fun seekTo(positionMs: Long, onApplied: (() -> Unit)? = null) {
        scope.launch(Dispatchers.Main) {
            activeDeck.seekTo(positionMs)
            emitProgress()
            onApplied?.invoke()
        }
    }

    /**
     * Applies a playback rate to both decks with pitch locked at 1.0 (Media3 key lock),
     * used by Silent Disco drift nudges and Pace-Lock running mode.
     */
    /** When false, speeding up also raises the pitch (tape-style) instead of key-locking. */
    @Volatile
    var pitchLockEnabled: Boolean = true

    /** When false, track changes are hard cuts even if a crossfade is configured. */
    @Volatile
    var gaplessEnabled: Boolean = true

    @Volatile
    private var lastPlaybackSpeed: Float = 1f

    fun updatePitchLock(enabled: Boolean) {
        pitchLockEnabled = enabled
        setPlaybackSpeed(lastPlaybackSpeed)
    }

    fun setPlaybackSpeed(speed: Float) {
        val clamped = speed.coerceIn(0.5f, 2f)
        lastPlaybackSpeed = clamped
        scope.launch(Dispatchers.Main) {
            runCatching {
                val pitch = if (pitchLockEnabled) 1f else clamped
                val params = androidx.media3.common.PlaybackParameters(clamped, pitch)
                deckA.playbackParameters = params
                deckB.playbackParameters = params
            }
        }
    }

    fun currentPlaybackSpeed(): Float = runCatching { activeDeck.playbackParameters.speed }.getOrDefault(1f)

    // =========================================================================
    // MELO ROOM KARAOKE / TACTILE HAPTICS / ANALYSIS TAP
    // =========================================================================

    fun setKaraokeEnabled(enabled: Boolean, vocalGain: Float = 0.18f, sideGain: Float = 1.12f) {
        listOf(karaokeProcessorA, karaokeProcessorB).forEach {
            it.vocalGain = vocalGain
            it.sideGain = sideGain
            it.enabled = enabled
        }
    }

    fun setHapticsEnabled(enabled: Boolean, threshold: Float = 0.16f) {
        listOf(hapticsProcessorA, hapticsProcessorB).forEach {
            it.threshold = threshold
            it.enabled = enabled
        }
    }

    fun setHapticsKickListener(callback: ((Float) -> Unit)?) {
        hapticsProcessorA.onKick = callback
        hapticsProcessorB.onKick = callback
    }

    fun setAnalysisCaptureEnabled(enabled: Boolean) {
        captureProcessorA.captureEnabled = enabled
        captureProcessorB.captureEnabled = enabled
        if (enabled) {
            captureProcessorA.ringBuffer.clear()
            captureProcessorB.ringBuffer.clear()
        }
    }

    fun analysisRing(deckId: String): PcmRingBuffer =
        if (deckId == "deckB") captureProcessorB.ringBuffer else captureProcessorA.ringBuffer

    // =========================================================================
    // TAP-A-LYRIC A-B LOOP
    // =========================================================================

    @Volatile
    private var abLoopStartMs: Long = -1L

    @Volatile
    private var abLoopEndMs: Long = -1L

    fun setAbLoop(startMs: Long, endMs: Long) {
        if (startMs < 0L || endMs <= startMs + 500L) return
        abLoopStartMs = startMs
        abLoopEndMs = endMs
    }

    fun clearAbLoop() {
        abLoopStartMs = -1L
        abLoopEndMs = -1L
    }

    fun abLoopRange(): Pair<Long, Long>? =
        if (abLoopStartMs >= 0L && abLoopEndMs > abLoopStartMs) abLoopStartMs to abLoopEndMs else null

    private fun enforceAbLoop() {
        val start = abLoopStartMs
        val end = abLoopEndMs
        if (start < 0L || end <= start) return
        if (!activeDeck.isPlaying) return
        if (activeDeck.currentPosition >= end) {
            activeDeck.seekTo(start)
        }
    }

    private fun startProgressMonitor() {
        progressJob?.cancel()
        progressJob = scope.launch(Dispatchers.Main) {
            var wasActive = false
            // Stall watchdog: a "playing" deck whose position never moves is dead
            // (expired stream, dropped network) even though ExoPlayer reports READY.
            var lastWatchedPos = -1L
            var lastWatchedTrackId = ""
            var stalledTicks = 0
            var stallReportedForTrack = ""
            while (isActive) {
                delay(100L)
                enforceAbLoop()
                enforceDeckLoops()
                val curPos = activeDeck.currentPosition
                val dur = activeDeck.duration

                if (activeDeck.isPlaying && activeDeck.playbackState == Player.STATE_READY && dur > 0) {
                    val watchedTrackId = currentTrack?.effectiveId.orEmpty()
                    if (watchedTrackId == lastWatchedTrackId && curPos == lastWatchedPos) {
                        stalledTicks++
                    } else {
                        stalledTicks = 0
                        stallReportedForTrack = ""
                    }
                    lastWatchedTrackId = watchedTrackId
                    lastWatchedPos = curPos
                    if (stalledTicks >= 150 && stallReportedForTrack != watchedTrackId) {
                        stallReportedForTrack = watchedTrackId
                        Log.w(TAG, "Playback stalled at ${curPos}ms for ${currentTrack?.title}; notifying listener")
                        listener?.onPlaybackStalled(currentTrack, curPos)
                    }
                } else {
                    stalledTicks = 0
                    lastWatchedPos = -1L
                    lastWatchedTrackId = ""
                }

                if (activeDeck.isPlaying && dur > 0 && dur != C.TIME_UNSET) {
                    val remainingMs = dur - curPos
                    val curPosSec = curPos.toFloat() / 1000f

                    // 1. SponsorBlock Non-Music Segment Skipping
                    val skipSeg = sponsorBlockManager.findSkipTarget(activeSkipSegments, curPosSec)
                    if (skipSeg != null && skipSeg != lastSkippedSegment) {
                        lastSkippedSegment = skipSeg
                        val seekTargetMs = (skipSeg.endSec * 1000L).toLong()
                        Log.i(TAG, "⏩ SponsorBlock skipped ${skipSeg.category}: ${skipSeg.startSec}s -> ${skipSeg.endSec}s")
                        activeDeck.seekTo(seekTargetMs)
                        listener?.onSponsorBlockSkipped(skipSeg.category, skipSeg.startSec, skipSeg.endSec)
                    }

                    // While the Mixer Panel owns both decks, auto pre-buffering would
                    // overwrite a manually loaded deck, so leave the queue untouched.
                    if (mixerEngaged) {
                        emitProgress()
                        wasActive = true
                        continue
                    }

                    // 2. Pre-buffering next track: remaining <= max(crossfadeDurationSec + 8, 12) seconds
                    val epoch = transitionEpoch.get()
                    val fadeSec = crossfadeSeconds.coerceIn(0f, 12f)
                    val fadeMs = (fadeSec * 1000L).toLong()
                    // Enough lead time for the next stream to resolve and buffer before
                    // the crossfade window opens.
                    val prebufferWindowMs = if (fadeSec > 0f) {
                        max((fadeSec + 15f) * 1000f, 25_000f).toLong()
                    } else {
                        12_000L
                    }
                    if (remainingMs <= prebufferWindowMs && !prebufferTriggeredForCurrent) {
                        prebufferTriggeredForCurrent = true
                        listener?.onPrebufferNeeded(currentTrack, epoch)
                    }

                    // 3. Trigger crossfade when remaining <= crossfadeDurationSec.
                    // If standbyDeck is already STATE_READY, crossfade starts with 0ms wait;
                    // otherwise trigger resolve+crossfade immediately while outgoingDeck is still playing.
                    if (fadeMs > 0L && remainingMs <= fadeMs && !autoAdvanceTriggeredForCurrent && !isCrossfading) {
                        val expectedNextId = preloadedTrackId
                        val standbyReady = expectedNextId != null && isStandbyReadyFor(expectedNextId, epoch)
                        if (standbyReady || remainingMs <= min(fadeMs, 3500L)) {
                            if (transitionInProgress.compareAndSet(false, true)) {
                                autoAdvanceTriggeredForCurrent = true
                                handledEndForEpoch.set(epoch)
                                try {
                                    listener?.onAutoAdvanceNeeded(isCrossfadeReady = standbyReady, epoch = epoch)
                                } catch (t: Throwable) {
                                    resetTransitionInProgress("startProgressMonitor onAutoAdvanceNeeded threw ${t.message}")
                                    throw t
                                }
                            }
                        }
                    }
                }

                val isRunning = activeDeck.isPlaying || isCrossfading
                if (isRunning || wasActive) {
                    emitProgress()
                }
                wasActive = isRunning
            }
        }
    }

    private fun emitProgress() {
        val player = activeDeck
        val progress = PlaybackProgress(
            trackId = currentTrack?.effectiveId ?: "",
            currentPositionMs = max(0L, player.currentPosition),
            durationMs = if (player.duration > 0) player.duration else (currentTrack?.durationSec ?: 0L) * 1000L,
            isPlaying = isPlaying(),
            activeDeck = activeDeckId.get(),
            isCrossfading = isCrossfading
        )
        listener?.onProgressUpdate(progress)
    }

    fun rebindAudioEffects() {
        val sessionId = activeDeck.audioSessionId
        if (sessionId != C.AUDIO_SESSION_ID_UNSET && sessionId != 0) {
            studioFxManager.attachToAudioSession(sessionId)
        }
    }

    fun setEqualizerBand(bandIndex: Int, gainDb: Float) {
        studioFxManager.setEqualizerBand(bandIndex, gainDb)
    }

    fun setBassBoostStrength(strength: Int) {
        studioFxManager.setBassBoostStrength(strength)
    }

    fun setSurround3DStrength(strength: Int) {
        studioFxManager.setSurround3DStrength(strength)
        val widthRatio = (strength / 1000f).coerceIn(0f, 1f)
        val enabled = (strength > 0)
        val widthPercent = widthRatio * 200f
        setBoom3dActive(enabled)
        setBoom3dWidth(widthPercent)
        Log.d("Spatial3D", "3D enabled=$enabled width=$widthRatio 8D=$is8DOrbitEnabled")
    }

    fun set8DOrbitEnabled(enabled: Boolean) {
        is8DOrbitEnabled = enabled
        spatialProcessorA.mode8DEnabled = enabled
        spatialProcessorB.mode8DEnabled = enabled
        Log.d("Spatial3D", "3D enabled=${spatialProcessorA.enabled} width=${spatialProcessorA.widthPercent} 8D=$enabled")
    }

    // =========================================================================
    // BOOM 3D MULTI-MODULE DISPATCHERS (IN LOCKSTEP TO DECK A & DECK B)
    // =========================================================================

    fun setBoom3dActive(active: Boolean) {
        studioFxManager.setBoom3dActive(active)
        spatialProcessorA.enabled = active
        spatialProcessorB.enabled = active
        Log.d("Spatial3D", "Boom 3D active=$active")
    }

    fun setBoom3dWidth(width: Float) {
        studioFxManager.setBoom3dWidth(width)
        spatialProcessorA.widthPercent = width
        spatialProcessorB.widthPercent = width
        Log.d("Spatial3D", "Boom 3D width=$width")
    }

    fun setBoom3dElevation(elevation: Float) {
        studioFxManager.setBoom3dElevation(elevation)
        spatialProcessorA.elevationDeg = elevation
        spatialProcessorB.elevationDeg = elevation
        Log.d("Spatial3D", "Boom 3D elevation=$elevation")
    }

    fun setBoom3dSubBass(enabled: Boolean, gainDb: Float) {
        studioFxManager.setBoom3dSubBass(enabled, gainDb)
        spatialProcessorA.subBassEnabled = enabled
        spatialProcessorB.subBassEnabled = enabled
        spatialProcessorA.subBassGainDb = gainDb
        spatialProcessorB.subBassGainDb = gainDb
        Log.d("Spatial3D", "Boom 3D subBass=$enabled gain=$gainDb")
    }

    fun setBoom3dFidelity(enabled: Boolean, gainDb: Float) {
        studioFxManager.setBoom3dFidelity(enabled, gainDb)
        spatialProcessorA.fidelityEnabled = enabled
        spatialProcessorB.fidelityEnabled = enabled
        spatialProcessorA.fidelityGainDb = gainDb
        spatialProcessorB.fidelityGainDb = gainDb
        Log.d("Spatial3D", "Boom 3D fidelity=$enabled gain=$gainDb")
    }

    fun setBoom3dRoom(enabled: Boolean, mixPercent: Float) {
        studioFxManager.setBoom3dRoom(enabled, mixPercent)
        spatialProcessorA.roomEnabled = enabled
        spatialProcessorB.roomEnabled = enabled
        spatialProcessorA.roomMixPercent = mixPercent
        spatialProcessorB.roomMixPercent = mixPercent
        Log.d("Spatial3D", "Boom 3D room=$enabled mix=$mixPercent")
    }

    fun setBoom3dNightMode(enabled: Boolean) {
        studioFxManager.setBoom3dNightMode(enabled)
        spatialProcessorA.nightModeEnabled = enabled
        spatialProcessorB.nightModeEnabled = enabled
        Log.d("Spatial3D", "Boom 3D nightMode=$enabled")
    }

    fun setBoom3dProfile(profileName: String) {
        studioFxManager.setBoom3dPreset(profileName)
        when (profileName.lowercase()) {
            "3d holographic" -> {
                setBoom3dActive(true)
                setBoom3dWidth(150f)
                setBoom3dElevation(35f)
                setBoom3dSubBass(true, 4.5f)
                setBoom3dFidelity(true, 3.0f)
                setBoom3dRoom(true, 25f)
                setBoom3dNightMode(false)
            }
            "concert hall" -> {
                setBoom3dActive(true)
                setBoom3dWidth(180f)
                setBoom3dElevation(20f)
                setBoom3dSubBass(true, 3.0f)
                setBoom3dFidelity(true, 4.0f)
                setBoom3dRoom(true, 55f)
                setBoom3dNightMode(false)
            }
            "subwoofer thump" -> {
                setBoom3dActive(true)
                setBoom3dWidth(110f)
                setBoom3dElevation(0f)
                setBoom3dSubBass(true, 9.0f)
                setBoom3dFidelity(true, 1.5f)
                setBoom3dRoom(true, 10f)
                setBoom3dNightMode(false)
            }
            "acoustic & vocal air", "acoustic & vocal", "vocal air" -> {
                setBoom3dActive(true)
                setBoom3dWidth(130f)
                setBoom3dElevation(45f)
                setBoom3dSubBass(false, 0f)
                setBoom3dFidelity(true, 6.0f)
                setBoom3dRoom(true, 20f)
                setBoom3dNightMode(false)
            }
            "night relaxation", "night comfort" -> {
                setBoom3dActive(true)
                setBoom3dWidth(100f)
                setBoom3dElevation(0f)
                setBoom3dSubBass(true, 2.0f)
                setBoom3dFidelity(false, 0f)
                setBoom3dRoom(true, 15f)
                setBoom3dNightMode(true)
            }
            "pure direct (bypass)", "pure direct" -> {
                setBoom3dActive(false)
                setBoom3dWidth(100f)
                setBoom3dElevation(0f)
                setBoom3dSubBass(false, 0f)
                setBoom3dFidelity(false, 0f)
                setBoom3dRoom(false, 0f)
                setBoom3dNightMode(false)
            }
        }
    }

    fun setPreset(name: String) {
        studioFxManager.setPreset(name)
        val strength = studioFxManager.surroundStrength
        val widthRatio = (strength / 1000f).coerceIn(0f, 1f)
        val enabled = (strength > 0)
        spatialProcessorA.width = widthRatio
        spatialProcessorB.width = widthRatio
        spatialProcessorA.enabled = enabled
        spatialProcessorB.enabled = enabled
        Log.d("Spatial3D", "Preset $name: 3D enabled=$enabled width=$widthRatio 8D=$is8DOrbitEnabled")
    }

    private suspend fun awaitDeckReady(player: ExoPlayer, timeoutMs: Long, epoch: Long) {
        if (player.playbackState == Player.STATE_READY || epoch != transitionEpoch.get()) return
        withTimeoutOrNull(timeoutMs) {
            suspendCancellableCoroutine<Unit> { cont ->
                val readyListener = object : Player.Listener {
                    override fun onPlaybackStateChanged(playbackState: Int) {
                        if (playbackState == Player.STATE_READY || playbackState == Player.STATE_IDLE || epoch != transitionEpoch.get()) {
                            player.removeListener(this)
                            if (cont.isActive) cont.resume(Unit)
                        }
                    }
                }
                player.addListener(readyListener)
                cont.invokeOnCancellation { player.removeListener(readyListener) }
                if (player.playbackState == Player.STATE_READY) {
                    player.removeListener(readyListener)
                    if (cont.isActive) cont.resume(Unit)
                }
            }
        }
    }

    fun cancelCrossfadeAndReset(stopStandby: Boolean = true, stopActive: Boolean = false) {
        crossfadeJob?.cancel()
        crossfadeJob = null
        isCrossfading = false
        resetTransitionInProgress("cancelCrossfadeAndReset")
        mixerProcessorA.clearTransition()
        mixerProcessorB.clearTransition()
        if (stopStandby) {
            stopDeckCleanly(standbyDeck)
            preloadedTrackId = null
            preloadedEpoch.set(-1L)
        }
        if (stopActive) {
            stopDeckCleanly(activeDeck)
        }
    }

    /**
     * Phase 2: Sets deck tempo with optional Key Lock (pitch-independent time stretching).
     */
    fun setDeckTempo(deckId: String, speedRatio: Float, keyLock: Boolean) {
        val clamped = speedRatio.coerceIn(0.5f, 2.0f)
        val sonic = if (deckId == "deckA") sonicProcessorA else sonicProcessorB
        sonic.setSpeed(clamped)
        sonic.setPitch(if (keyLock) 1.0f else clamped)
    }

    // =========================================================================
    // MIXER PANEL CONTROL SURFACE
    //
    // Every control in the Mixer Panel lands here, so a slider actually changes
    // the PCM going to the speaker instead of only repainting Compose state.
    // =========================================================================

    @Volatile
    var mixerEngaged: Boolean = false
        private set

    @Volatile
    private var mixerCrossfader: Float = 0.5f

    @Volatile
    private var mixerCurve: MixerAudioProcessor.CrossfaderCurve =
        MixerAudioProcessor.CrossfaderCurve.SMOOTH

    @Volatile
    private var mixerVolumeA: Float = 1f

    @Volatile
    private var mixerVolumeB: Float = 1f

    @Volatile
    private var mixerDeckTrackA: Track? = null

    @Volatile
    private var mixerDeckTrackB: Track? = null

    private fun setDeckTrack(deckId: String, track: Track?) {
        if (deckId == "deckB") mixerDeckTrackB = track else mixerDeckTrackA = track
    }

    /** The track sitting on a deck, so the panel can show real titles. */
    fun mixerDeckTrack(deckId: String): Track? =
        if (deckId == "deckB") mixerDeckTrackB else mixerDeckTrackA

    fun mixerFor(deckId: String): MixerAudioProcessor =
        if (deckId == "deckB") mixerProcessorB else mixerProcessorA

    fun isDeckLoaded(deckId: String): Boolean =
        deckHasAudio(if (deckId == "deckB") deckB else deckA)

    fun isDeckPlaying(deckId: String): Boolean =
        (if (deckId == "deckB") deckB else deckA).isPlaying

    private fun deckHasAudio(player: ExoPlayer): Boolean =
        player.mediaItemCount > 0 && player.playbackState != Player.STATE_IDLE

    private fun ensureMixerEngaged() {
        if (!mixerEngaged) {
            mixerEngaged = true
            mixerProcessorA.enabled = true
            mixerProcessorB.enabled = true
        }
    }

    fun setMixerEngaged(engaged: Boolean) {
        val wasEngaged = mixerEngaged
        mixerEngaged = engaged
        mixerProcessorA.enabled = engaged
        mixerProcessorB.enabled = engaged
        applyMixerGains()
        if (engaged && !wasEngaged) {
            scheduleBpmAnalysis("deckA")
            scheduleBpmAnalysis("deckB")
        }
    }

    fun setMixerCrossfader(position: Float) {
        mixerCrossfader = position.coerceIn(0f, 1f)
        ensureMixerEngaged()
        applyMixerGains()
    }

    fun setMixerCurve(curve: MixerAudioProcessor.CrossfaderCurve) {
        mixerCurve = curve
        ensureMixerEngaged()
        applyMixerGains()
    }

    fun setMixerChannelVolume(deckId: String, volume: Float) {
        val v = volume.coerceIn(0f, 1f)
        if (deckId == "deckB") mixerVolumeB = v else mixerVolumeA = v
        ensureMixerEngaged()
        applyMixerGains()
    }

    fun setMixerEq(deckId: String, lowDb: Float, midDb: Float, highDb: Float) {
        val p = mixerFor(deckId)
        p.eqLowDb = lowDb.coerceIn(-48f, 12f)
        p.eqMidDb = midDb.coerceIn(-48f, 12f)
        p.eqHighDb = highDb.coerceIn(-48f, 12f)
        ensureMixerEngaged()
    }

    fun setMixerFilter(deckId: String, amount: Float) {
        mixerFor(deckId).filterAmount = amount.coerceIn(-1f, 1f)
        ensureMixerEngaged()
    }

    fun setMixerTrim(deckId: String, trimDb: Float) {
        mixerFor(deckId).trimDb = trimDb.coerceIn(-12f, 12f)
        ensureMixerEngaged()
    }

    fun setMixerKeyLock(deckId: String, tempoRatio: Float, keyLock: Boolean) {
        setDeckTempo(deckId, tempoRatio, keyLock)
        ensureMixerEngaged()
    }

    fun mixerVuLevel(deckId: String): Float {
        val p = mixerFor(deckId)
        return max(p.vuLeft, p.vuRight)
    }

    /**
     * Equal-power gains for the two decks. A crossfader with an empty channel never
     * mutes the deck that is actually audible, so dragging towards an unloaded deck
     * cannot accidentally silence playback.
     */
    private fun crossfadeGains(): Pair<Float, Float> {
        val x = mixerCrossfader.coerceIn(0f, 1f)
        val aHas = deckHasAudio(deckA)
        val bHas = deckHasAudio(deckB)
        if (!aHas && !bHas) return 1f to 1f
        if (!bHas) return 1f to 0f
        if (!aHas) return 0f to 1f
        return when (mixerCurve) {
            MixerAudioProcessor.CrossfaderCurve.SMOOTH -> {
                val angle = x * (Math.PI / 2.0)
                cos(angle).toFloat() to sin(angle).toFloat()
            }
            MixerAudioProcessor.CrossfaderCurve.CUT -> {
                val a = if (x <= 0.95f) 1f else ((1f - x) / 0.05f).coerceIn(0f, 1f)
                val b = if (x >= 0.05f) 1f else (x / 0.05f).coerceIn(0f, 1f)
                a to b
            }
        }
    }

    private fun applyMixerGains() {
        if (!mixerEngaged) return
        val (gainA, gainB) = crossfadeGains()
        // Feed unity into each processor's own crossfader stage; the engine owns the
        // crossfader so it can account for decks that hold no audio.
        mixerProcessorA.crossfaderPosition = 0f
        mixerProcessorB.crossfaderPosition = 1f
        mixerProcessorA.channelFader = (mixerVolumeA * gainA).coerceIn(0f, 1f)
        mixerProcessorB.channelFader = (mixerVolumeB * gainB).coerceIn(0f, 1f)
    }

    /**
     * Loads a track straight onto a chosen deck (manual dual-deck mixing).
     */
    /** True when the track can start from disk without resolving a stream URL. */
    fun hasLocalCopy(track: Track): Boolean {
        if (!track.localUri.isNullOrBlank()) return true
        val file = offlineDownloadManager.getDownloadedFile(track.effectiveId)
        return file != null && file.exists()
    }

    /**
     * Loads a track straight onto a chosen deck (manual dual-deck mixing).
     * [streamUrl] may be null for an offline track: the downloaded file is used instead.
     * Returns false when there is nothing playable to load.
     */
    fun loadMixerDeck(
        deckId: String,
        track: Track,
        streamUrl: String?,
        userAgent: String? = null,
        autoPlay: Boolean = true
    ): Boolean {
        val downloaded = offlineDownloadManager.getDownloadedFile(track.effectiveId)
        val localFile = downloaded?.takeIf { it.exists() }?.let { Uri.fromFile(it).toString() }
            ?: track.localUri?.takeIf { it.isNotBlank() }
        val sourceUrl = streamUrl?.takeIf { it.isNotBlank() } ?: localFile ?: return false

        scope.launch(Dispatchers.Main) {
            val player = playerFor(deckId)
            // A fresh track starts fully dry: no stale loop anchor from the previous one.
            perfFor(deckId).loopActive = false
            player.setMediaSource(buildTrackMediaSource(track, sourceUrl, userAgent))
            player.volume = 1f
            player.playWhenReady = autoPlay
            player.prepare()
            setDeckTrack(deckId, track)
            if (deckId == activeDeckId.get()) {
                currentTrack = track
                listener?.onTrackChanged(track)
            }
            ensureMixerEngaged()
            applyMixerGains()
            scheduleBpmAnalysis(deckId)
            Log.i(TAG, "Mixer deck $deckId loaded: ${track.title} (autoplay=$autoPlay)")
        }
        return true
    }

    fun toggleMixerDeck(deckId: String): Boolean {
        val player = playerFor(deckId)
        if (player.mediaItemCount == 0) return false
        if (player.isPlaying) {
            player.pause()
        } else {
            if (player.playbackState == Player.STATE_IDLE) player.prepare()
            player.playWhenReady = true
            player.play()
        }
        return true
    }

    // ------------------------------------------------------------------ transport

    fun mixerDeckPositionMs(deckId: String): Long =
        playerFor(deckId).currentPosition.coerceAtLeast(0L)

    fun mixerDeckDurationMs(deckId: String): Long {
        val duration = playerFor(deckId).duration
        if (duration > 0 && duration != C.TIME_UNSET) return duration
        return (mixerDeckTrack(deckId)?.durationSec ?: 0L) * 1000L
    }

    /**
     * Scrubs a deck like a jog wheel. An armed loop follows the new position so the
     * playhead does not immediately snap back to the old loop point.
     */
    fun seekMixerDeck(deckId: String, positionMs: Long) {
        val player = playerFor(deckId)
        if (player.mediaItemCount == 0) return
        val duration = mixerDeckDurationMs(deckId)
        val target = if (duration > 0) positionMs.coerceIn(0L, duration) else positionMs.coerceAtLeast(0L)
        player.seekTo(target)
        val perf = perfFor(deckId)
        if (perf.loopActive) {
            val length = (perf.loopOutMs - perf.loopInMs).coerceAtLeast(1L)
            perf.loopInMs = target
            perf.loopOutMs = target + length
        }
    }

    /** Skips a deck forward or backward by a fixed time (negative = backward). */
    fun skipMixerDeck(deckId: String, deltaMs: Long) {
        seekMixerDeck(deckId, mixerDeckPositionMs(deckId) + deltaMs)
    }

    fun restartMixerDeck(deckId: String) {
        seekMixerDeck(deckId, 0L)
    }

    /**
     * Hands-free transition from the audible deck to the other one using the
     * selected style. Returns false when the other deck has nothing loaded.
     */
    fun autoMixTransition(style: AutoTransitionStyle, durationMs: Long = 6000L): Boolean {
        val fromDeckId = activeDeckId.get()
        val toDeckId = if (fromDeckId == "deckA") "deckB" else "deckA"
        if (!isDeckLoaded(toDeckId)) return false

        ensureMixerEngaged()
        // Start the sweep fully on the outgoing deck.
        mixerCrossfader = if (toDeckId == "deckB") 0f else 1f
        applyMixerGains()

        autoTransitionJob?.cancel()
        autoTransitionJob = scope.launch(Dispatchers.Main) {
            val incoming = if (toDeckId == "deckB") deckB else deckA
            val outgoing = if (fromDeckId == "deckB") deckB else deckA
            val incomingMixer = mixerFor(toDeckId)
            val outgoingMixer = mixerFor(fromDeckId)

            incoming.volume = 1f
            incoming.playWhenReady = true
            incoming.play()

            val steps = 60
            val stepDelay = (durationMs / steps).coerceAtLeast(16L)

            for (i in 1..steps) {
                val t = i.toFloat() / steps
                val eased = when (style) {
                    AutoTransitionStyle.QUICK_CUT -> if (t < 0.5f) 0f else 1f
                    AutoTransitionStyle.ECHO_OUT -> t * t
                    else -> t
                }
                mixerCrossfader = if (toDeckId == "deckB") eased else 1f - eased

                if (style == AutoTransitionStyle.BASS_SWAP) {
                    incomingMixer.eqLowDb = -48f + 48f * eased
                    outgoingMixer.eqLowDb = -48f * eased
                }

                applyMixerGains()
                delay(stepDelay)
            }

            // Promote the incoming deck and leave the mixer in a neutral, audible state.
            activeDeckId.set(toDeckId)
            rebindAudioEffects()
            listener?.onActiveDeckPromoted(toDeckId)
            stopDeckCleanly(outgoing)
            incoming.volume = 1f
            incomingMixer.eqLowDb = 0f
            outgoingMixer.eqLowDb = 0f
            mixerCrossfader = 0.5f
            applyMixerGains()
            emitProgress()
            Log.i(TAG, "Auto-transition ($style) complete. Active deck: $toDeckId")
        }
        return true
    }

    /**
     * Phase 2: Executes an automated transition between Deck A and Deck B.
     */
    fun startAutoTransition(
        style: AutoTransitionStyle,
        toDeckB: Boolean,
        durationMs: Long = 4000L
    ) {
        autoTransitionJob?.cancel()
        mixerProcessorA.enabled = true
        mixerProcessorB.enabled = true
        autoTransitionJob = scope.launch(Dispatchers.Main) {
            val steps = 40
            val stepDelay = (durationMs / steps).coerceAtLeast(16L)
            val startPos = if (toDeckB) 0f else 1f
            val endPos = if (toDeckB) 1f else 0f

            for (i in 0..steps) {
                val t = i.toFloat() / steps
                val xf = startPos + (endPos - startPos) * t
                mixerProcessorA.crossfaderPosition = xf
                mixerProcessorB.crossfaderPosition = xf

                when (style) {
                    AutoTransitionStyle.BASS_SWAP -> {
                        val outgoingLow = -48f * t
                        val incomingLow = -48f * (1f - t)
                        if (toDeckB) {
                            mixerProcessorA.eqLowDb = outgoingLow
                            mixerProcessorB.eqLowDb = incomingLow
                        } else {
                            mixerProcessorB.eqLowDb = outgoingLow
                            mixerProcessorA.eqLowDb = incomingLow
                        }
                    }
                    AutoTransitionStyle.QUICK_CUT -> {
                        if (i == steps / 2) {
                            mixerProcessorA.crossfaderPosition = endPos
                            mixerProcessorB.crossfaderPosition = endPos
                        }
                    }
                    AutoTransitionStyle.SMOOTH_BLEND, AutoTransitionStyle.ECHO_OUT -> {
                        // Equal-power crossfade curve handled by MixerAudioProcessor
                    }
                }
                delay(stepDelay)
            }
            mixerProcessorA.eqLowDb = 0f
            mixerProcessorB.eqLowDb = 0f
        }
    }

    // =========================================================================
    // MIXER PERFORMANCE TOOLS: loops, beat jump, hot cues, BPM analysis
    // =========================================================================

    private class DeckPerformanceState {
        @Volatile var loopActive = false
        @Volatile var loopInMs = 0L
        @Volatile var loopOutMs = 0L
        @Volatile var loopBeats = 8
        @Volatile var analyzedBpm = 0f
        val hotCues = LongArray(HOT_CUE_COUNT) { -1L }
    }

    private val perfDeckA = DeckPerformanceState()
    private val perfDeckB = DeckPerformanceState()
    private var bpmJobA: Job? = null
    private var bpmJobB: Job? = null

    private fun perfFor(deckId: String): DeckPerformanceState =
        if (deckId == "deckB") perfDeckB else perfDeckA

    private fun playerFor(deckId: String): ExoPlayer =
        if (deckId == "deckB") deckB else deckA

    fun deckBpm(deckId: String): Float {
        val analyzed = perfFor(deckId).analyzedBpm
        return if (analyzed in 50f..200f) analyzed else 120f
    }

    private fun beatMs(deckId: String): Float = 60_000f / deckBpm(deckId)

    fun isLoopActive(deckId: String): Boolean = perfFor(deckId).loopActive
    fun loopBeats(deckId: String): Int = perfFor(deckId).loopBeats
    fun hotCuesFilled(deckId: String): List<Boolean> =
        perfFor(deckId).hotCues.map { it >= 0L }

    fun startMixerLoop(deckId: String, beats: Int = 8) {
        val player = playerFor(deckId)
        if (player.mediaItemCount == 0) return
        val state = perfFor(deckId)
        val inMs = player.currentPosition
        state.loopBeats = beats.coerceIn(1, 32)
        state.loopInMs = inMs
        state.loopOutMs = inMs + (beatMs(deckId) * state.loopBeats).toLong()
        state.loopActive = true
        Log.d(TAG, "Loop [$deckId] on: ${state.loopBeats} beats from ${inMs}ms")
    }

    fun clearMixerLoop(deckId: String) {
        perfFor(deckId).loopActive = false
    }

    fun toggleMixerLoop(deckId: String, beats: Int) {
        if (perfFor(deckId).loopActive) clearMixerLoop(deckId) else startMixerLoop(deckId, beats)
    }

    /** Halves (0.5f) or doubles (2f) the active loop length. */
    fun scaleMixerLoop(deckId: String, factor: Float) {
        val state = perfFor(deckId)
        if (!state.loopActive) return
        val current = (state.loopOutMs - state.loopInMs).toFloat()
        val beat = beatMs(deckId)
        val target = (current * factor).toLong().coerceAtLeast(beat.toLong())
        state.loopOutMs = state.loopInMs + target
        state.loopBeats = (target / beat).toInt().coerceIn(1, 32)
    }

    fun beatJump(deckId: String, beats: Int) {
        val player = playerFor(deckId)
        if (player.mediaItemCount == 0) return
        val delta = (beatMs(deckId) * beats).toLong()
        val raw = player.currentPosition + delta
        val duration = player.duration
        val target = if (duration > 0 && duration != C.TIME_UNSET) {
            raw.coerceIn(0L, duration)
        } else {
            raw.coerceAtLeast(0L)
        }
        player.seekTo(target)
        val state = perfFor(deckId)
        if (state.loopActive) {
            val length = state.loopOutMs - state.loopInMs
            state.loopInMs = target
            state.loopOutMs = target + length
        }
    }

    fun setHotCue(deckId: String, index: Int) {
        if (index !in 0 until HOT_CUE_COUNT) return
        val player = playerFor(deckId)
        if (player.mediaItemCount == 0) return
        perfFor(deckId).hotCues[index] = player.currentPosition
    }

    fun jumpToHotCue(deckId: String, index: Int): Boolean {
        if (index !in 0 until HOT_CUE_COUNT) return false
        val state = perfFor(deckId)
        val target = state.hotCues[index]
        if (target < 0L) {
            // Empty pad: capture the current position instead of doing nothing.
            setHotCue(deckId, index)
            return false
        }
        playerFor(deckId).seekTo(target)
        if (state.loopActive) {
            val length = state.loopOutMs - state.loopInMs
            state.loopInMs = target
            state.loopOutMs = target + length
        }
        return true
    }

    fun clearHotCue(deckId: String, index: Int) {
        if (index !in 0 until HOT_CUE_COUNT) return
        perfFor(deckId).hotCues[index] = -1L
    }

    fun setMixerBeatFx(
        deckId: String,
        type: BeatFxEngine.FxType,
        wet: Float,
        division: Float
    ) {
        val processor = mixerFor(deckId)
        processor.fxType = type
        processor.fxWet = wet.coerceIn(0f, 1f)
        processor.fxDivision = division.coerceIn(0.125f, 4f)
        processor.fxBpm = deckBpm(deckId)
        ensureMixerEngaged()
    }

    fun getCurrentOutputDeviceKey(): String {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? android.media.AudioManager ?: return "SPEAKER"
        val outputs = am.getDevices(android.media.AudioManager.GET_DEVICES_OUTPUTS)
        val bt = outputs.firstOrNull {
            it.type == android.media.AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                it.type == android.media.AudioDeviceInfo.TYPE_BLE_HEADSET ||
                it.type == android.media.AudioDeviceInfo.TYPE_BLE_SPEAKER
        }
        if (bt != null) {
            // AudioDeviceInfo.getAddress() is API 28+; older devices fall back to the name.
            val address = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
                bt.address
            } else {
                null
            }
            val rawId = address?.takeIf { it.isNotBlank() && it != "00:00:00:00:00:00" }
                ?: bt.productName?.toString()?.takeIf { it.isNotBlank() }
                ?: "DEFAULT"
            val safe = rawId.replace(Regex("[^A-Za-z0-9_-]"), "_")
            return "BT_$safe"
        }
        val wired = outputs.firstOrNull {
            it.type == android.media.AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                it.type == android.media.AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
                it.type == android.media.AudioDeviceInfo.TYPE_USB_HEADSET
        }
        if (wired != null) return "WIRED"
        return "SPEAKER"
    }

    /**
     * Computes output pipeline latency from AudioManager buffer frame properties
     * plus Bluetooth A2DP / wired / speaker route compensation.
     */
    fun getOutputPipelineLatencyMs(): Double {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? android.media.AudioManager
        val frames = am?.getProperty(android.media.AudioManager.PROPERTY_OUTPUT_FRAMES_PER_BUFFER)?.toDoubleOrNull() ?: 256.0
        val rate = am?.getProperty(android.media.AudioManager.PROPERTY_OUTPUT_SAMPLE_RATE)?.toDoubleOrNull() ?: 48000.0
        val bufferPeriodMs = (frames / rate.coerceAtLeast(8000.0)) * 1000.0
        val routeKey = getCurrentOutputDeviceKey()
        return when {
            routeKey.startsWith("BT_") -> 120.0 + bufferPeriodMs
            routeKey == "WIRED" -> 12.0 + bufferPeriodMs
            else -> 16.0 + bufferPeriodMs
        }
    }

    fun setMixerTempoRatio(deckId: String, ratio: Float, keyLock: Boolean) {
        setDeckTempo(deckId, ratio, keyLock)
    }

    private fun enforceDeckLoops() {
        if (!mixerEngaged) return
        listOf("deckA" to deckA, "deckB" to deckB).forEach { (deckId, player) ->
            val state = perfFor(deckId)
            if (!state.loopActive) return@forEach
            if (player.mediaItemCount == 0) return@forEach
            val out = state.loopOutMs
            if (out <= state.loopInMs) return@forEach
            if (player.currentPosition >= out) {
                player.seekTo(state.loopInMs)
            }
        }
    }

    /**
     * Analyzes the deck's decoded PCM for a BPM estimate once enough audio exists.
     * The Mixer Panel only shows a real number once the mixer has decoded a few seconds.
     */
    private fun scheduleBpmAnalysis(deckId: String) {
        if (deckId == "deckB") bpmJobB?.cancel() else bpmJobA?.cancel()
        val job = scope.launch(Dispatchers.Default) {
            delay(15_000L)
            val ring = mixerFor(deckId).ringBuffer
            if (ring.availableFrames() < ring.sampleRate * 8) return@launch
            val result = runCatching { BpmAnalyzer.analyze(ring) }.getOrNull() ?: return@launch
            if (result.bpm in 50f..200f && result.confidence > 0.12f) {
                perfFor(deckId).analyzedBpm = result.bpm
                mixerFor(deckId).fxBpm = result.bpm
                Log.d(TAG, "BPM [$deckId] = ${result.bpm} (confidence=${result.confidence})")
            }
        }
        if (deckId == "deckB") bpmJobB = job else bpmJobA = job
    }

    fun setSleepFadeState(enabled: Boolean, progress: Float) {
        sleepFadeProcessorA.enabled = enabled
        sleepFadeProcessorB.enabled = enabled
        sleepFadeProcessorA.fadeProgress = progress
        sleepFadeProcessorB.fadeProgress = progress
    }

    fun setLoudnessGuardEnabled(enabled: Boolean) {
        loudnessGuardProcessorA.enabled = enabled
        loudnessGuardProcessorB.enabled = enabled
    }

    fun setTrackLoudnessDb(deckId: String, loudnessDb: Float) {
        val proc = if (deckId == "deckB") loudnessGuardProcessorB else loudnessGuardProcessorA
        proc.metadataGainDb = loudnessDb
    }

    fun setSilenceTrimEnabled(enabled: Boolean, onSilenceDetected: (() -> Unit)? = null) {
        silenceTrimProcessorA.enabled = enabled
        silenceTrimProcessorB.enabled = enabled
        silenceTrimProcessorA.onSustainedSilence = onSilenceDetected
        silenceTrimProcessorB.onSustainedSilence = onSilenceDetected
    }

    fun release() {
        earpieceMirror.stop()
        bpmJobA?.cancel()
        bpmJobB?.cancel()
        progressJob?.cancel()
        cancelCrossfadeAndReset(stopStandby = true)
        runCatching {
            studioFxManager.release()
            deckA.release()
            deckB.release()
        }
    }
}
