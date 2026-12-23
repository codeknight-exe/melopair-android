package com.melopair.app.engine

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.util.Log
import kotlin.math.max

/**
 * Experimental second output: mirrors the playing audio to the earpiece while the
 * loudspeaker keeps playing normally.
 *
 * Android has no official multi-output API, so this opens a second [AudioTrack] and
 * asks routing to send it to the built-in earpiece. Device-dependent and mono/quiet
 * by nature - it is a toggle, never the default.
 */
class EarpieceMirror(private val context: Context) {

    private companion object {
        const val TAG = "EarpieceMirror"
    }

    @Volatile
    private var running = false

    @Volatile
    private var track: AudioTrack? = null

    private var worker: Thread? = null

    fun start(buffer: DualOutputBuffer): Boolean {
        stop()
        val earpiece = (context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager)
            ?.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            ?.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_EARPIECE }
            ?: run {
                Log.w(TAG, "No earpiece output on this device")
                return false
            }

        val minBuffer = AudioTrack.getMinBufferSize(
            buffer.sampleRate,
            AudioFormat.CHANNEL_OUT_STEREO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        val audioTrack = runCatching {
            AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(buffer.sampleRate)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                        .build()
                )
                .setTransferMode(AudioTrack.MODE_STREAM)
                .setBufferSizeInBytes(max(minBuffer, 8192))
                .build()
        }.getOrElse {
            Log.w(TAG, "Could not create earpiece AudioTrack: ${it.message}")
            return false
        }

        audioTrack.setPreferredDevice(earpiece)
        audioTrack.play()
        track = audioTrack
        running = true

        worker = Thread({
            val scratch = FloatArray(2048)
            val pcm = ShortArray(2048)
            while (running) {
                val samples = buffer.read(scratch, scratch.size)
                if (samples <= 0) {
                    Thread.sleep(4L)
                    continue
                }
                var frames = 0
                while (frames < samples) {
                    pcm[frames] = (scratch[frames] * 32767f).toInt().toShort()
                    frames++
                }
                audioTrack.write(pcm, 0, samples)
            }
        }, "EarpieceMirror").apply {
            priority = Thread.NORM_PRIORITY
            start()
        }
        Log.i(TAG, "Earpiece mirror started on ${earpiece.productName}")
        return true
    }

    fun stop() {
        running = false
        worker?.join(500)
        worker = null
        track?.let { audioTrack ->
            runCatching { audioTrack.pause() }
            runCatching { audioTrack.flush() }
            runCatching { audioTrack.release() }
        }
        track = null
    }
}
