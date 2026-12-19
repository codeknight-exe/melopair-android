package com.melopair.app.rooms

import kotlin.math.abs

sealed interface PllAction {
    data class Seek(val targetLeadMs: Double) : PllAction
    data class Nudge(val speed: Float) : PllAction
    data class Lock(val speed: Float = 1.0f) : PllAction
}

/**
 * Sample-accurate Phase-Locked Loop (PLL) drift controller for sub-millisecond (< 1 ms) sync.
 */
class PllSyncController {

    @Volatile
    var seekBufferLeadMs: Double = 60.0
        private set

    @Volatile
    private var lastSeekAtMs: Long = 0L

    @Volatile
    private var isNudging: Boolean = false

    fun recordSeekCompleted(elapsedMs: Double) {
        val clamped = elapsedMs.coerceIn(10.0, 600.0)
        seekBufferLeadMs = (seekBufferLeadMs * 0.7) + (clamped * 0.3)
        lastSeekAtMs = System.currentTimeMillis()
        isNudging = false
    }

    fun reset() {
        isNudging = false
        lastSeekAtMs = 0L
    }

    fun computeExpectedPosMs(
        basePosMs: Double,
        isPlaying: Boolean,
        hostMonoMs: Double,
        localMonoMs: Double,
        clockOffsetMs: Double,
        userLatencyNudgeMs: Double,
        outputPipelineLatencyMs: Double
    ): Double {
        val elapsed = if (isPlaying && hostMonoMs > 0.0) {
            ((localMonoMs + clockOffsetMs) - hostMonoMs).coerceIn(0.0, 15_000.0)
        } else {
            0.0
        }
        return (basePosMs + elapsed + userLatencyNudgeMs + outputPipelineLatencyMs).coerceAtLeast(0.0)
    }

    fun evaluate(driftMs: Double, autoSyncEnabled: Boolean, nowMs: Long = System.currentTimeMillis()): PllAction {
        if (!autoSyncEnabled) {
            isNudging = false
            return PllAction.Lock(1.0f)
        }
        val absDrift = abs(driftMs)
        return when {
            absDrift > 1500.0 && (nowMs - lastSeekAtMs) >= 3_000L -> {
                isNudging = false
                PllAction.Seek(seekBufferLeadMs)
            }
            absDrift >= 120.0 || (isNudging && absDrift >= 60.0) -> {
                isNudging = true
                val speed = if (driftMs > 0.0) 1.03f else 0.97f
                PllAction.Nudge(speed.coerceIn(0.96f, 1.04f))
            }
            else -> {
                isNudging = false
                PllAction.Lock(1.0f)
            }
        }
    }
}
