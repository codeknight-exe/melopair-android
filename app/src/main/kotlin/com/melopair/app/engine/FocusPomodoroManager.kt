package com.melopair.app.engine

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

enum class PomodoroPhase { IDLE, FOCUS, BREAK }

data class PomodoroState(
    val phase: PomodoroPhase = PomodoroPhase.IDLE,
    val remainingSeconds: Int = 25 * 60,
    val focusMinutes: Int = 25,
    val breakMinutes: Int = 5,
    val autoDuckVocals: Boolean = true
)

/**
 * Built-in Focus / Pomodoro Mode.
 * Syncs 25m Focus / 5m Break timer with playback, optionally ducks vocals (-6 dB)
 * during Focus, and plays a soft synthesized chime on Break.
 */
class FocusPomodoroManager(
    private val onPhaseChanged: (PomodoroPhase, Boolean) -> Unit
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var timerJob: Job? = null

    private val _state = MutableStateFlow(PomodoroState())
    val state: StateFlow<PomodoroState> = _state

    fun startFocus(focusMinutes: Int = 25, breakMinutes: Int = 5, autoDuckVocals: Boolean = true) {
        timerJob?.cancel()
        _state.value = PomodoroState(
            phase = PomodoroPhase.FOCUS,
            remainingSeconds = focusMinutes * 60,
            focusMinutes = focusMinutes,
            breakMinutes = breakMinutes,
            autoDuckVocals = autoDuckVocals
        )
        onPhaseChanged(PomodoroPhase.FOCUS, autoDuckVocals)
        runTimer()
    }

    fun stop() {
        timerJob?.cancel()
        timerJob = null
        _state.value = _state.value.copy(phase = PomodoroPhase.IDLE, remainingSeconds = _state.value.focusMinutes * 60)
        onPhaseChanged(PomodoroPhase.IDLE, false)
    }

    private fun runTimer() {
        timerJob = scope.launch {
            while (isActive) {
                delay(1000L)
                val cur = _state.value
                if (cur.phase == PomodoroPhase.IDLE) break
                val nextSec = cur.remainingSeconds - 1
                if (nextSec > 0) {
                    _state.value = cur.copy(remainingSeconds = nextSec)
                } else {
                    val nextPhase = if (cur.phase == PomodoroPhase.FOCUS) PomodoroPhase.BREAK else PomodoroPhase.FOCUS
                    val nextDuration = if (nextPhase == PomodoroPhase.BREAK) cur.breakMinutes * 60 else cur.focusMinutes * 60
                    _state.value = cur.copy(phase = nextPhase, remainingSeconds = nextDuration)
                    playSoftChime()
                    onPhaseChanged(nextPhase, nextPhase == PomodoroPhase.FOCUS && cur.autoDuckVocals)
                }
            }
        }
    }

    private fun playSoftChime() {
        runCatching {
            val sampleRate = 44100
            val durationSamples = (sampleRate * 0.6).toInt()
            val pcm = ShortArray(durationSamples)
            for (i in 0 until durationSamples) {
                val t = i.toDouble() / sampleRate
                val env = exp(-t * 5.0)
                val tone = sin(2.0 * PI * 528.0 * t) * 0.25 + sin(2.0 * PI * 792.0 * t) * 0.12
                pcm[i] = (tone * env * 32767.0).toInt().coerceIn(-32768, 32767).toShort()
            }
            val track = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(sampleRate)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setBufferSizeInBytes(pcm.size * 2)
                .setTransferMode(AudioTrack.MODE_STATIC)
                .build()
            track.write(pcm, 0, pcm.size)
            track.play()
        }
    }
}
