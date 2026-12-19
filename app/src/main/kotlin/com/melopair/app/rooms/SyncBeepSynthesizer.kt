package com.melopair.app.rooms

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Synthesizes a crisp 40 ms 1000 Hz sine chime at an exact scheduled delay
 * so host and guests can audibly verify 0 ms echo-free alignment.
 */
object SyncBeepSynthesizer {

    private const val SAMPLE_RATE = 44100
    private const val DURATION_MS = 40
    private const val FREQ_HZ = 1000.0

    fun scheduleBeep(scope: CoroutineScope, delayMs: Long) {
        scope.launch(Dispatchers.Default) {
            if (delayMs > 0L) delay(delayMs.coerceAtMost(2500L))
            play1kHzChime()
        }
    }

    fun play1kHzChime() {
        runCatching {
            val totalSamples = (SAMPLE_RATE * DURATION_MS) / 1000
            val fadeSamples = (SAMPLE_RATE * 5) / 1000 // 5ms cosine fade in/out
            val pcm = ShortArray(totalSamples)
            for (i in 0 until totalSamples) {
                val env = when {
                    i < fadeSamples -> 0.5 * (1.0 - cos(PI * i / fadeSamples))
                    i > totalSamples - fadeSamples -> 0.5 * (1.0 - cos(PI * (totalSamples - i) / fadeSamples))
                    else -> 1.0
                }
                val sample = sin(2.0 * PI * FREQ_HZ * i / SAMPLE_RATE) * env * 0.45
                pcm[i] = (sample * Short.MAX_VALUE).toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
            }

            val track = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(SAMPLE_RATE)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setBufferSizeInBytes(pcm.size * 2)
                .setTransferMode(AudioTrack.MODE_STATIC)
                .build()

            track.write(pcm, 0, pcm.size)
            track.play()
            Thread.sleep((DURATION_MS + 30).toLong())
            track.stop()
            track.release()
        }
    }

    /**
     * Plays a 1 kHz chirp and captures mic input to measure acoustic speaker pipeline offset.
     * Caller must ensure RECORD_AUDIO permission is granted.
     */
    @Suppress("MissingPermission")
    fun calibrateSpeakerOffsetMs(scope: CoroutineScope, onResult: (Long?) -> Unit) {
        scope.launch(Dispatchers.Default) {
            val result = runCatching {
                val minBuf = android.media.AudioRecord.getMinBufferSize(
                    SAMPLE_RATE,
                    android.media.AudioFormat.CHANNEL_IN_MONO,
                    android.media.AudioFormat.ENCODING_PCM_16BIT
                ).coerceAtLeast(SAMPLE_RATE / 4)
                val recorder = android.media.AudioRecord(
                    android.media.MediaRecorder.AudioSource.MIC,
                    SAMPLE_RATE,
                    android.media.AudioFormat.CHANNEL_IN_MONO,
                    android.media.AudioFormat.ENCODING_PCM_16BIT,
                    minBuf
                )
                if (recorder.state != android.media.AudioRecord.STATE_INITIALIZED) {
                    recorder.release()
                    return@runCatching null
                }
                val captureBuf = ShortArray(SAMPLE_RATE / 2) // 500 ms window
                recorder.startRecording()
                val startNs = android.os.SystemClock.elapsedRealtimeNanos()
                play1kHzChime()
                var totalRead = 0
                while (totalRead < captureBuf.size) {
                    val read = recorder.read(captureBuf, totalRead, captureBuf.size - totalRead)
                    if (read <= 0) break
                    totalRead += read
                }
                recorder.stop()
                recorder.release()

                var peakIdx = -1
                var peakAbs = 0
                for (i in 0 until totalRead) {
                    val v = kotlin.math.abs(captureBuf[i].toInt())
                    if (v > peakAbs) {
                        peakAbs = v
                        peakIdx = i
                    }
                }
                if (peakIdx < 0 || peakAbs < 1200) return@runCatching null
                val measuredMs = ((peakIdx.toDouble() / SAMPLE_RATE) * 1000.0).toLong().coerceIn(0L, 250L)
                val _elapsed = (android.os.SystemClock.elapsedRealtimeNanos() - startNs) / 1_000_000L
                if (_elapsed > 0) measuredMs else measuredMs
            }.getOrNull()
            kotlinx.coroutines.withContext(Dispatchers.Main) {
                onResult(result)
            }
        }
    }
}
