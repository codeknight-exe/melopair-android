package com.melopair.app.engine

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sqrt

/**
 * "Deja-Vu Riff Finder" (Cross-Song Pocket Teleport) 16-Feature Extractor.
 *
 * Computes 12 pitch-class chroma bins (Goertzel resonators) + 4 timbral/rhythmic
 * descriptors, L2-normalized to a 16-float vector.
 */
object PocketSignatureExtractor {

    private val CHROMA_FREQS = doubleArrayOf(
        261.63, 277.18, 293.66, 311.13, 329.63, 349.23,
        369.99, 392.00, 415.30, 440.00, 466.16, 493.88
    )

    fun extractSignature(monoSamples: FloatArray, sampleRate: Int, bpm: Float): FloatArray {
        val out = FloatArray(16)
        if (monoSamples.isEmpty()) return out

        // 12 Chroma bins via Goertzel
        for (i in 0 until 12) {
            out[i] = goertzelMagnitude(monoSamples, sampleRate, CHROMA_FREQS[i])
        }

        // 4 Timbral/Rhythmic descriptors
        var energySum = 0.0
        var zeroCrossings = 0
        for (i in monoSamples.indices) {
            val s = monoSamples[i].toDouble()
            energySum += s * s
            if (i > 0 && ((monoSamples[i] >= 0f) != (monoSamples[i - 1] >= 0f))) {
                zeroCrossings++
            }
        }
        val rms = sqrt(energySum / monoSamples.size).toFloat()
        val zcr = zeroCrossings.toFloat() / monoSamples.size

        out[12] = (bpm / 200f).coerceIn(0f, 1f)
        out[13] = rms.coerceIn(0f, 1f)
        out[14] = zcr.coerceIn(0f, 1f)
        out[15] = (rms * (1f - zcr)).coerceIn(0f, 1f)

        // L2 normalize
        var normSq = 0f
        for (v in out) normSq += v * v
        val norm = sqrt(normSq)
        if (norm > 1e-6f) {
            for (i in out.indices) out[i] /= norm
        }
        return out
    }

    private fun goertzelMagnitude(samples: FloatArray, sr: Int, targetFreq: Double): Float {
        val w = 2.0 * PI * targetFreq / sr
        val coeff = 2.0 * cos(w)
        var q1 = 0.0
        var q2 = 0.0
        for (s in samples) {
            val q0 = coeff * q1 - q2 + s
            q2 = q1
            q1 = q0
        }
        val magSq = q1 * q1 + q2 * q2 - q1 * q2 * coeff
        return sqrt(magSq.coerceAtLeast(0.0)).toFloat()
    }
}
