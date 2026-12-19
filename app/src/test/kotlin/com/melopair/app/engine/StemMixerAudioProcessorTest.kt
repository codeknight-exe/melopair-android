package com.melopair.app.engine

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

class StemMixerAudioProcessorTest {

    @Test
    fun `bypass mode is bit-exact pass-through when all gains equal 1f`() {
        val processor = StemMixerAudioProcessor()
        processor.configure(AudioFormat(44100, 2, C.ENCODING_PCM_16BIT))
        processor.flush()

        assertTrue(processor.isBypassed())

        val inputBytes = ByteArray(1024)
        val bb = ByteBuffer.wrap(inputBytes).order(ByteOrder.nativeOrder())
        for (i in 0 until 256) {
            val sample = (sin(2.0 * PI * 440.0 * i / 44100.0) * 16000.0).toInt().toShort()
            bb.putShort(sample)
            bb.putShort((-sample).toShort())
        }

        val inBuf = ByteBuffer.wrap(inputBytes).order(ByteOrder.nativeOrder())
        processor.queueInput(inBuf)
        val outBuf = processor.output
        val outBytes = ByteArray(outBuf.remaining())
        outBuf.get(outBytes)

        assertArrayEquals(inputBytes, outBytes)
    }

    @Test
    fun `muting all stems produces near-silent output after gain smoothing`() {
        val processor = StemMixerAudioProcessor()
        processor.configure(AudioFormat(44100, 2, C.ENCODING_PCM_16BIT))
        processor.flush()
        processor.setStemGains(0f, 0f, 0f, 0f)
        processor.flush() // snap smoothed gains to 0f

        assertFalse(processor.isBypassed())

        val inBuf = ByteBuffer.allocate(1024).order(ByteOrder.nativeOrder())
        for (i in 0 until 256) {
            inBuf.putShort(12000)
            inBuf.putShort(12000)
        }
        inBuf.flip()

        processor.queueInput(inBuf)
        val outBuf = processor.output.order(ByteOrder.nativeOrder())
        while (outBuf.remaining() >= 2) {
            assertTrue(abs(outBuf.short.toInt()) <= 1)
        }
    }
}
