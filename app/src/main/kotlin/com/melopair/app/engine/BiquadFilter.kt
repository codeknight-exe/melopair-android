package com.melopair.app.engine

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Pure Kotlin RBJ Audio EQ Cookbook stereo biquad filter.
 * Supports Low-Shelf, Peaking, High-Shelf, Low-Pass, and High-Pass topologies
 * with zero allocations on the audio thread.
 */
class BiquadFilter {
    enum class Type { LOW_SHELF, PEAKING, HIGH_SHELF, LOW_PASS, HIGH_PASS }

    private var b0 = 1.0f
    private var b1 = 0.0f
    private var b2 = 0.0f
    private var a1 = 0.0f
    private var a2 = 0.0f

    // Stereo state (Direct Form I)
    private var x1L = 0f; private var x2L = 0f; private var y1L = 0f; private var y2L = 0f
    private var x1R = 0f; private var x2R = 0f; private var y1R = 0f; private var y2R = 0f

    fun configure(
        type: Type,
        sampleRate: Int,
        freqHz: Float,
        q: Float = 0.707f,
        gainDb: Float = 0f
    ) {
        val sr = sampleRate.coerceAtLeast(8000).toDouble()
        val f0 = freqHz.toDouble().coerceIn(20.0, sr * 0.45)
        val w0 = 2.0 * PI * f0 / sr
        val cosW0 = cos(w0)
        val sinW0 = sin(w0)
        val alpha = sinW0 / (2.0 * q.toDouble().coerceAtLeast(0.1))
        val a = 10.0.pow(gainDb.toDouble() / 40.0)

        var rb0 = 1.0; var rb1 = 0.0; var rb2 = 0.0
        var ra0 = 1.0; var ra1 = 0.0; var ra2 = 0.0

        when (type) {
            Type.LOW_SHELF -> {
                val twoSqrtAAlpha = 2.0 * sqrt(a) * alpha
                rb0 = a * ((a + 1.0) - (a - 1.0) * cosW0 + twoSqrtAAlpha)
                rb1 = 2.0 * a * ((a - 1.0) - (a + 1.0) * cosW0)
                rb2 = a * ((a + 1.0) - (a - 1.0) * cosW0 - twoSqrtAAlpha)
                ra0 = (a + 1.0) + (a - 1.0) * cosW0 + twoSqrtAAlpha
                ra1 = -2.0 * ((a - 1.0) + (a + 1.0) * cosW0)
                ra2 = (a + 1.0) + (a - 1.0) * cosW0 - twoSqrtAAlpha
            }
            Type.PEAKING -> {
                rb0 = 1.0 + alpha * a
                rb1 = -2.0 * cosW0
                rb2 = 1.0 - alpha * a
                ra0 = 1.0 + alpha / a
                ra1 = -2.0 * cosW0
                ra2 = 1.0 - alpha / a
            }
            Type.HIGH_SHELF -> {
                val twoSqrtAAlpha = 2.0 * sqrt(a) * alpha
                rb0 = a * ((a + 1.0) + (a - 1.0) * cosW0 + twoSqrtAAlpha)
                rb1 = -2.0 * a * ((a - 1.0) + (a + 1.0) * cosW0)
                rb2 = a * ((a + 1.0) + (a - 1.0) * cosW0 - twoSqrtAAlpha)
                ra0 = (a + 1.0) - (a - 1.0) * cosW0 + twoSqrtAAlpha
                ra1 = 2.0 * ((a - 1.0) - (a + 1.0) * cosW0)
                ra2 = (a + 1.0) - (a - 1.0) * cosW0 - twoSqrtAAlpha
            }
            Type.LOW_PASS -> {
                rb0 = (1.0 - cosW0) / 2.0
                rb1 = 1.0 - cosW0
                rb2 = (1.0 - cosW0) / 2.0
                ra0 = 1.0 + alpha
                ra1 = -2.0 * cosW0
                ra2 = 1.0 - alpha
            }
            Type.HIGH_PASS -> {
                rb0 = (1.0 + cosW0) / 2.0
                rb1 = -(1.0 + cosW0)
                rb2 = (1.0 + cosW0) / 2.0
                ra0 = 1.0 + alpha
                ra1 = -2.0 * cosW0
                ra2 = 1.0 - alpha
            }
        }

        val invA0 = 1.0 / ra0
        b0 = (rb0 * invA0).toFloat()
        b1 = (rb1 * invA0).toFloat()
        b2 = (rb2 * invA0).toFloat()
        a1 = (ra1 * invA0).toFloat()
        a2 = (ra2 * invA0).toFloat()
    }

    fun processLeft(x: Float): Float {
        val y = b0 * x + b1 * x1L + b2 * x2L - a1 * y1L - a2 * y2L
        x2L = x1L; x1L = x; y2L = y1L; y1L = y
        return y
    }

    fun processRight(x: Float): Float {
        val y = b0 * x + b1 * x1R + b2 * x2R - a1 * y1R - a2 * y2R
        x2R = x1R; x1R = x; y2R = y1R; y1R = y
        return y
    }

    fun reset() {
        x1L = 0f; x2L = 0f; y1L = 0f; y2L = 0f
        x1R = 0f; x2R = 0f; y1R = 0f; y2R = 0f
    }
}
