package com.melopair.app.engine

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Result of background PCM analysis for a streamed track.
 */
data class TrackAnalysisResult(
    val bpm: Float,
    val beatOffsetMs: Long,
    val lufsGainDb: Float,
    val confidence: Float
)

/**
 * Pure Kotlin onset-energy + autocorrelation BPM detector.
 * Runs on [Dispatchers.Default] over the first ~25s of buffered stereo PCM.
 */
object BpmAnalyzer {

    suspend fun analyze(
        ringBuffer: PcmRingBuffer,
        maxSeconds: Int = 25
    ): TrackAnalysisResult = withContext(Dispatchers.Default) {
        val sr = ringBuffer.sampleRate
        val ch = ringBuffer.channels
        val maxFrames = minOf(ringBuffer.availableFrames(), sr * maxSeconds)
        if (maxFrames < sr * 4) {
            return@withContext TrackAnalysisResult(120f, 0L, 0f, 0f)
        }

        val totalSamples = maxFrames * ch
        val pcm = FloatArray(totalSamples)
        ringBuffer.readLookback(pcm, totalSamples, totalSamples)

        // Compute RMS for rough LUFS-style auto-gain normalization (-14 dBFS target)
        var sumSq = 0.0
        for (i in pcm.indices) {
            val s = pcm[i].toDouble()
            sumSq += s * s
        }
        val rms = sqrt(sumSq / pcm.size).coerceAtLeast(1e-6)
        val rmsDb = (20.0 * log10(rms)).toFloat()
        val lufsGainDb = (-14f - rmsDb).coerceIn(-12f, 12f)

        // Downsample to 10ms energy envelope (100 Hz)
        val hopFrames = sr / 100
        val envSize = maxFrames / hopFrames
        val envelope = FloatArray(envSize)
        for (i in 0 until envSize) {
            var e = 0f
            val base = i * hopFrames * ch
            for (f in 0 until hopFrames) {
                val idx = base + f * ch
                val mono = 0.5f * (pcm[idx] + pcm[idx + 1])
                e += mono * mono
            }
            envelope[i] = sqrt(e / hopFrames)
        }

        // Half-wave rectified onset flux
        val flux = FloatArray(envSize)
        for (i in 1 until envSize) {
            flux[i] = max(0f, envelope[i] - envelope[i - 1])
        }

        // Autocorrelation across 70..180 BPM (lag in 10ms frames)
        val minLag = (60f * 100f / 180f).toInt() // ~33
        val maxLag = (60f * 100f / 70f).toInt()  // ~85
        var bestLag = 50 // 120 BPM
        var bestScore = -1f
        var totalScore = 0f

        for (lag in minLag..maxLag) {
            var corr = 0f
            for (i in 0 until envSize - lag) {
                corr += flux[i] * flux[i + lag]
            }
            totalScore += corr
            if (corr > bestScore) {
                bestScore = corr
                bestLag = lag
            }
        }

        val detectedBpm = (6000f / bestLag.toFloat()).coerceIn(70f, 180f)
        val avgScore = totalScore / (maxLag - minLag + 1).coerceAtLeast(1)
        val confidence = if (avgScore > 0f) (bestScore / (avgScore * 3f)).coerceIn(0f, 1f) else 0f

        // Find first strong onset peak for beatOffsetMs
        var peakIdx = 0
        var peakVal = 0f
        val searchLimit = minOf(envSize, bestLag)
        for (i in 0 until searchLimit) {
            if (flux[i] > peakVal) {
                peakVal = flux[i]
                peakIdx = i
            }
        }
        val beatOffsetMs = peakIdx * 10L

        TrackAnalysisResult(
            bpm = detectedBpm,
            beatOffsetMs = beatOffsetMs,
            lufsGainDb = lufsGainDb,
            confidence = confidence
        )
    }
}
