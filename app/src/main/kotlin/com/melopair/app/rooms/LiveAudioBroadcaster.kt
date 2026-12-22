package com.melopair.app.rooms

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.os.Build
import android.util.Log
import com.melopair.app.engine.LiveRoomAudioTap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okio.ByteString
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs
import kotlin.math.tanh

/**
 * Encodes passive PCM tapped from [LiveRoomAudioTap] (deckA + deckB) into 96 kbps Opus
 * (or AAC-LC fallback) via Android [MediaCodec] and streams batched binary packets over
 * the room's cloud WebSocket.
 */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class LiveAudioBroadcaster(
    private val scope: CoroutineScope,
    private val tapA: LiveRoomAudioTap,
    private val tapB: LiveRoomAudioTap,
    private val sendBinary: (ByteString) -> Boolean
) {
    companion object {
        private const val TAG = "LiveAudioBroadcaster"
        private const val SAMPLE_RATE = LiveRoomAudioTap.TARGET_SAMPLE_RATE
        private const val CHANNELS = LiveRoomAudioTap.TARGET_CHANNELS
        private const val BITRATE = 96_000
        private const val FRAME_SAMPLES = 960 // 20 ms at 48 kHz
        private const val FRAME_SHORTS = FRAME_SAMPLES * CHANNELS
        private const val FRAME_BYTES = FRAME_SHORTS * 2
        private const val BATCH_SIZE = 2 // 40 ms per WebSocket binary message
        private const val RAMP_SAMPLES = 128 // ~2.6 ms entry/exit ramp
        private const val HEADER_SIZE = 12
        private const val VERSION: Byte = 1
        private const val CODEC_OPUS: Byte = 1
        private const val CODEC_AAC: Byte = 2
        private const val PACKET_CONFIG: Byte = 0
        private const val PACKET_AUDIO: Byte = 1
    }

    private var job: Job? = null
    private val seq = AtomicInteger(0)

    @Volatile
    private var codecType: Byte = CODEC_OPUS

    @Volatile
    private var aacConfigBytes: ByteArray = ByteArray(0)

    @Volatile
    private var configSent = false

    val isRunning: Boolean
        get() = job?.isActive == true

    fun start() {
        if (job?.isActive == true) {
            sendConfigPacket()
            return
        }
        tapA.clearBuffer()
        tapB.clearBuffer()
        LiveRoomAudioTap.isStreamingEnabled = true
        seq.set(0)
        aacConfigBytes = ByteArray(0)
        configSent = false

        job = scope.launch(Dispatchers.Default) {
            var encoder: MediaCodec? = null
            try {
                val created = createEncoder()
                encoder = created.first
                codecType = created.second
                val codecName = runCatching { encoder.name }.getOrDefault("unknown")
                Log.i(
                    TAG,
                    "Broadcaster started: codec=${if (codecType == CODEC_OPUS) "opus" else "aac-lc"} " +
                        "($codecName) sampleRate=$SAMPLE_RATE bitrate=$BITRATE"
                )

                if (codecType == CODEC_OPUS) {
                    sendConfigPacket()
                }

                runEncodingLoop(encoder)
            } catch (t: Throwable) {
                Log.e(TAG, "Broadcaster stopped with error: ${t.message}", t)
            } finally {
                LiveRoomAudioTap.isStreamingEnabled = false
                runCatching { encoder?.stop() }
                runCatching { encoder?.release() }
                Log.i(TAG, "Broadcaster stopped and MediaCodec released")
            }
        }
    }

    fun stop() {
        LiveRoomAudioTap.isStreamingEnabled = false
        job?.cancel()
        job = null
        configSent = false
    }

    fun sendConfigPacket() {
        if (!isRunning) return
        if (codecType == CODEC_AAC && aacConfigBytes.isEmpty()) return
        val body = if (codecType == CODEC_OPUS) ByteArray(0) else aacConfigBytes
        val pkt = buildPacket(
            codec = codecType,
            packetType = PACKET_CONFIG,
            frameCount = 0,
            body = body
        )
        sendBinary(ByteString.of(*pkt))
        configSent = true
    }

    private fun createEncoder(): Pair<MediaCodec, Byte> {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            runCatching {
                val format = MediaFormat.createAudioFormat(
                    MediaFormat.MIMETYPE_AUDIO_OPUS,
                    SAMPLE_RATE,
                    CHANNELS
                ).apply {
                    setInteger(MediaFormat.KEY_BIT_RATE, BITRATE)
                    setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, FRAME_BYTES * 2)
                }
                val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_OPUS)
                codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                codec.start()
                return codec to CODEC_OPUS
            }.onFailure {
                Log.w(TAG, "Opus MediaCodec unavailable (${it.message}); falling back to AAC-LC")
            }
        }

        val format = MediaFormat.createAudioFormat(
            MediaFormat.MIMETYPE_AUDIO_AAC,
            SAMPLE_RATE,
            CHANNELS
        ).apply {
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_BIT_RATE, BITRATE)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, FRAME_BYTES * 2)
        }
        val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
        codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        codec.start()
        return codec to CODEC_AAC
    }

    private suspend fun CoroutineScope.runEncodingLoop(encoder: MediaCodec) {
        val bufA = ShortArray(FRAME_SHORTS)
        val bufB = ShortArray(FRAME_SHORTS)
        val mixed = ShortArray(FRAME_SHORTS)
        val pcmBytes = ByteArray(FRAME_BYTES)
        val batchFrames = ArrayList<ByteArray>(BATCH_SIZE)
        val bufferInfo = MediaCodec.BufferInfo()

        var presentationUs = 0L
        var lastStatsAt = System.currentTimeMillis()
        var statsFrames = 0L
        var statsBytes = 0L
        var burstWindowStartMs = System.currentTimeMillis()
        var framesInBurstWindow = 0
        var wasAActive = false
        var wasBActive = false
        var lastAL = 0f
        var lastAR = 0f
        var lastBL = 0f
        var lastBR = 0f

        while (isActive) {
            val availA = tapA.availableFrames() >= FRAME_SAMPLES
            val availB = tapB.availableFrames() >= FRAME_SAMPLES

            if (!availA && !availB) {
                if (wasAActive || wasBActive) {
                    wasAActive = false
                    wasBActive = false
                }
                if (batchFrames.isNotEmpty()) {
                    val sentBytes = flushBatch(batchFrames)
                    statsFrames += batchFrames.size
                    statsBytes += sentBytes
                    batchFrames.clear()
                }
                delay(4L)
                continue
            }

            val loopNow = System.currentTimeMillis()
            if (loopNow - burstWindowStartMs >= 15L) {
                burstWindowStartMs = loopNow
                framesInBurstWindow = 0
            } else if (framesInBurstWindow >= 2) {
                delay(2L)
                continue
            }

            val readA = if (availA) tapA.readStereoFrames(bufA, FRAME_SAMPLES) else 0
            val readB = if (availB) tapB.readStereoFrames(bufB, FRAME_SAMPLES) else 0
            val hasA = readA == FRAME_SAMPLES
            val hasB = readB == FRAME_SAMPLES
            if (!hasA && !hasB) {
                delay(4L)
                continue
            }
            framesInBurstWindow++

            val rampInA = hasA && !wasAActive && wasBActive
            val rampOutA = !hasA && wasAActive
            val rampInB = hasB && !wasBActive && wasAActive
            val rampOutB = !hasB && wasBActive

            for (f in 0 until FRAME_SAMPLES) {
                val iL = f * 2
                val iR = iL + 1
                var aL = if (hasA) bufA[iL] / 32768f else 0f
                var aR = if (hasA) bufA[iR] / 32768f else 0f
                var bL = if (hasB) bufB[iL] / 32768f else 0f
                var bR = if (hasB) bufB[iR] / 32768f else 0f

                if (rampInA && f < RAMP_SAMPLES) {
                    val g = f / RAMP_SAMPLES.toFloat()
                    aL *= g; aR *= g
                } else if (rampOutA && f < RAMP_SAMPLES) {
                    val g = 1f - (f / RAMP_SAMPLES.toFloat())
                    aL = lastAL * g; aR = lastAR * g
                }

                if (rampInB && f < RAMP_SAMPLES) {
                    val g = f / RAMP_SAMPLES.toFloat()
                    bL *= g; bR *= g
                } else if (rampOutB && f < RAMP_SAMPLES) {
                    val g = 1f - (f / RAMP_SAMPLES.toFloat())
                    bL = lastBL * g; bR = lastBR * g
                }

                if (hasA) { lastAL = aL; lastAR = aR }
                if (hasB) { lastBL = bL; lastBR = bR }

                mixed[iL] = softLimitToShort(aL + bL)
                mixed[iR] = softLimitToShort(aR + bR)
            }

            wasAActive = hasA
            wasBActive = hasB

            val inputBytesCount = FRAME_BYTES
            ByteBuffer.wrap(pcmBytes, 0, inputBytesCount)
                .order(ByteOrder.LITTLE_ENDIAN)
                .asShortBuffer()
                .put(mixed, 0, FRAME_SHORTS)

            val inIdx = encoder.dequeueInputBuffer(5_000L)
            if (inIdx >= 0) {
                val inBuf = encoder.getInputBuffer(inIdx)
                if (inBuf != null) {
                    inBuf.clear()
                    inBuf.put(pcmBytes, 0, inputBytesCount)
                    encoder.queueInputBuffer(inIdx, 0, inputBytesCount, presentationUs, 0)
                    presentationUs += (FRAME_SAMPLES * 1_000_000L) / SAMPLE_RATE
                }
            }

            while (true) {
                val outIdx = encoder.dequeueOutputBuffer(bufferInfo, 0L)
                if (outIdx == MediaCodec.INFO_TRY_AGAIN_LATER) break
                if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    if (codecType == CODEC_AAC) {
                        val csd = encoder.outputFormat.getByteBuffer("csd-0")
                        if (csd != null) {
                            val bytes = ByteArray(csd.remaining())
                            csd.duplicate().get(bytes)
                            aacConfigBytes = bytes
                            sendConfigPacket()
                        }
                    }
                    continue
                }
                if (outIdx < 0) continue

                val outBuf = encoder.getOutputBuffer(outIdx)
                if (outBuf != null && bufferInfo.size > 0) {
                    val isConfig = (bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0
                    val data = ByteArray(bufferInfo.size)
                    outBuf.position(bufferInfo.offset)
                    outBuf.limit(bufferInfo.offset + bufferInfo.size)
                    outBuf.get(data)

                    if (isConfig) {
                        if (codecType == CODEC_AAC && data.isNotEmpty()) {
                            aacConfigBytes = data
                            sendConfigPacket()
                        }
                        // Opus: intentionally ignore AOPUSHDR CSD-0; WebCodecs uses empty description.
                    } else {
                        if (!configSent) {
                            sendConfigPacket()
                        }
                        batchFrames.add(data)
                        if (batchFrames.size >= BATCH_SIZE) {
                            val sentBytes = flushBatch(batchFrames)
                            statsFrames += batchFrames.size
                            statsBytes += sentBytes
                            batchFrames.clear()
                        }
                    }
                }
                encoder.releaseOutputBuffer(outIdx, false)
            }

            val now = System.currentTimeMillis()
            if (now - lastStatsAt >= 10_000L) {
                val elapsedSec = ((now - lastStatsAt) / 1000.0).coerceAtLeast(1.0)
                val dropped = tapA.droppedFrames.getAndSet(0) + tapB.droppedFrames.getAndSet(0)
                Log.i(
                    TAG,
                    "Live audio stats: frames=$statsFrames bytesPerSec=${(statsBytes / elapsedSec).toLong()} " +
                        "droppedRingFrames=$dropped"
                )
                lastStatsAt = now
                statsFrames = 0L
                statsBytes = 0L
            }
        }
    }

    private fun softLimitToShort(x: Float): Short {
        val absX = abs(x)
        val limited = if (absX > 0.9f) {
            val sign = if (x >= 0f) 1f else -1f
            sign * (0.9f + 0.1f * tanh(((absX - 0.9f) / 0.1f).toDouble()).toFloat())
        } else {
            x
        }
        return (limited * 32767f).toInt().coerceIn(-32768, 32767).toShort()
    }

    private fun flushBatch(frames: List<ByteArray>): Int {
        val out = ByteArrayOutputStream(frames.sumOf { it.size + 2 })
        for (frame in frames) {
            val len = frame.size
            out.write((len ushr 8) and 0xFF)
            out.write(len and 0xFF)
            out.write(frame)
        }
        val pkt = buildPacket(
            codec = codecType,
            packetType = PACKET_AUDIO,
            frameCount = frames.size,
            body = out.toByteArray()
        )
        sendBinary(ByteString.of(*pkt))
        return pkt.size
    }

    private fun buildPacket(
        codec: Byte,
        packetType: Byte,
        frameCount: Int,
        body: ByteArray
    ): ByteArray {
        val out = ByteArray(HEADER_SIZE + body.size)
        val bb = ByteBuffer.wrap(out).order(ByteOrder.BIG_ENDIAN)
        bb.put(VERSION)
        bb.put(codec)
        bb.put(packetType)
        bb.put((frameCount and 0xFF).toByte())
        bb.putInt(SAMPLE_RATE)
        bb.putInt(seq.getAndIncrement())
        if (body.isNotEmpty()) {
            System.arraycopy(body, 0, out, HEADER_SIZE, body.size)
        }
        return out
    }
}
