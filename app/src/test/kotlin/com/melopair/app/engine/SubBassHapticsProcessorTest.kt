package com.melopair.app.engine

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

/**
 * Feeds synthetic kick drums through the real sub-bass detector. This is the only way
 * to tune haptics without a phone in hand: if the envelope never crosses the threshold
 * here, it will never fire on a speaker in the wild either.
 */
class SubBassHapticsProcessorTest {

    private val format = AudioProcessor.AudioFormat(44_100, 2, C.ENCODING_PCM_16BIT)

    /** Feeds one second of 60 Hz kicks the way ExoPlayer does: in ~20 ms buffers. */
    private fun feedKickTrack(processor: SubBassHapticsProcessor, amplitude: Float) {
        fakeNowMs = 0L
        processor.clockMs = { fakeNowMs }
        val totalFrames = 44_100 // 1 second
        val pcm = ShortArray(totalFrames * 2)
        for (frame in 0 until totalFrames) {
            val t = frame / 44_100.0
            val beat = t % 0.25
            val sample = if (beat < 0.08) {
                val env = exp(-beat / 0.03)
                (sin(2 * PI * 60.0 * t) * env).toFloat()
            } else {
                0f
            }
            val value = (sample * amplitude * 32767f).toInt().coerceIn(-32768, 32767).toShort()
            pcm[frame * 2] = value
            pcm[frame * 2 + 1] = value
        }

        val framesPerChunk = 1024
        var offset = 0
        while (offset < totalFrames) {
            val frames = minOf(framesPerChunk, totalFrames - offset)
            val buffer = ByteBuffer.allocateDirect(frames * 4).order(ByteOrder.nativeOrder())
            for (i in 0 until frames * 2) {
                buffer.putShort(pcm[offset * 2 + i])
            }
            buffer.flip()
            processor.queueInput(buffer)
            processor.getOutput()
            offset += frames
            fakeNowMs += frames * 1000L / 44_100L
        }
    }

    private var fakeNowMs = 0L

    @Test
    fun `detects kicks in synthetic bass music`() {
        val processor = SubBassHapticsProcessor()
        processor.enabled = true
        processor.threshold = 0.04f
        // configure() only records the pending format; flush() applies it to onConfigure.
        processor.configure(format)
        processor.flush()
        assertTrue("processor must accept 16-bit stereo", processor.isActive())

        var kicks = 0
        var peak = 0f
        processor.onKick = { strength ->
            kicks++
            peak = maxOf(peak, strength)
        }

        feedKickTrack(processor, amplitude = 0.6f)

        assertTrue("expected at least 2 kicks, got $kicks", kicks >= 2)
        assertTrue("strength must be reported in (0,1]: $peak", peak in 0.15f..1f)
    }

    @Test
    fun `stays silent when disabled`() {
        val processor = SubBassHapticsProcessor()
        processor.enabled = false
        processor.configure(format)
        processor.flush()
        var kicks = 0
        processor.onKick = { kicks++ }
        feedKickTrack(processor, amplitude = 0.6f)
        assertEquals(0, kicks)
    }

    @Test
    fun `low amplitude kicks still fire at the club threshold`() {
        val processor = SubBassHapticsProcessor()
        processor.enabled = true
        processor.threshold = 0.04f
        processor.configure(format)
        processor.flush()
        var kicks = 0
        processor.onKick = { kicks++ }
        feedKickTrack(processor, amplitude = 0.12f)
        assertTrue("phone-speaker level kicks should still register, got $kicks", kicks >= 1)
    }

    @Test
    fun `quiet audio stays below the club threshold`() {
        val processor = SubBassHapticsProcessor()
        processor.enabled = true
        processor.threshold = 0.04f
        processor.configure(format)
        processor.flush()
        var kicks = 0
        processor.onKick = { kicks++ }
        feedKickTrack(processor, amplitude = 0.02f)
        assertEquals(0, kicks)
    }
}
