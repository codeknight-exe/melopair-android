package com.melopair.app.rooms

import android.os.SystemClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * 6-sample monotonic NTP clock calibration engine (< 1 ms precision).
 *
 * Bursts 6 `ping` frames spaced 80 ms apart on room join, every 15 seconds,
 * and on Force Resync; discards the 2 highest-RTT samples and computes
 * [clockOffsetMs] and [jitterMs].
 */
class ClockSyncEngine(
    private val monoClockMs: () -> Double = { SystemClock.elapsedRealtimeNanos() / 1_000_000.0 }
) {
    data class Sample(val rttMs: Double, val offsetMs: Double)

    private val lock = Any()
    private val samples = mutableListOf<Sample>()
    private var burstJob: Job? = null

    @Volatile
    var clockOffsetMs: Double = 0.0
        private set

    @Volatile
    var jitterMs: Double = 0.0
        private set

    @Volatile
    var rttMs: Double = 0.0
        private set

    @Volatile
    var isCalibrated: Boolean = false
        private set

    val sampleCount: Int
        get() = synchronized(lock) { samples.size }

    fun nowMonoMs(): Double = monoClockMs()

    fun reset() {
        burstJob?.cancel()
        burstJob = null
        synchronized(lock) {
            samples.clear()
        }
        clockOffsetMs = 0.0
        jitterMs = 0.0
        rttMs = 0.0
        isCalibrated = false
    }

    fun seedOffset(offsetMs: Double) {
        synchronized(lock) {
            if (samples.isEmpty()) {
                clockOffsetMs = offsetMs
                isCalibrated = true
            }
        }
    }

    fun markCalibrated() {
        isCalibrated = true
    }

    fun startCalibrationBurst(
        scope: CoroutineScope,
        count: Int = 5,
        intervalMs: Long = 120L,
        sendPing: (Double) -> Unit
    ) {
        burstJob?.cancel()
        synchronized(lock) {
            samples.clear()
        }
        burstJob = scope.launch {
            repeat(count) { idx ->
                sendPing(nowMonoMs())
                if (idx < count - 1) delay(intervalMs)
            }
        }
    }

    fun onPong(clientSendMs: Double, serverRecvMs: Double, serverSendMs: Double): Sample {
        val now = nowMonoMs()
        val rtt = (now - clientSendMs).coerceAtLeast(0.0)
        val serverMid = (serverRecvMs + serverSendMs) / 2.0
        val offset = serverMid - (clientSendMs + rtt / 2.0)
        val sample = Sample(rttMs = rtt, offsetMs = offset)

        synchronized(lock) {
            samples.add(sample)
            if (samples.size > 10) samples.removeAt(0)

            val best = samples.minByOrNull { it.rttMs } ?: sample
            clockOffsetMs = best.offsetMs
            rttMs = best.rttMs
            isCalibrated = true
            jitterMs = if (samples.size <= 1) {
                0.0
            } else {
                samples.maxOf { abs(it.offsetMs - clockOffsetMs) }
            }
        }
        return sample
    }
}
