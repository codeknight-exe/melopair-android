package com.melopair.app.stems

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.Closeable

sealed interface StemJobState {
    data object Idle : StemJobState
    data class Preparing(val trackId: String, val stage: String, val trackTitle: String = "") : StemJobState
    data class Separating(
        val trackId: String,
        val progressPercent: Int,
        val chunkIndex: Int,
        val totalChunks: Int,
        val trackTitle: String = ""
    ) : StemJobState
    data class Completed(val trackId: String, val stems: StemFileSet, val trackTitle: String = "") : StemJobState
    data class Failed(val trackId: String, val message: String, val trackTitle: String = "") : StemJobState
    data class Cancelled(val trackId: String) : StemJobState
}

/**
 * Shared stem-separation state holder for Cloud/LAN AI 4-stem separation.
 * On-device ONNX Runtime inference was removed to keep release builds compact (~15-20 MB smaller).
 */
class OnnxStemSeparator(
    private val context: Context,
    private val stemCacheManager: StemCacheManager = StemCacheManager(context),
    private val modelManager: StemModelManager = StemModelManager(context)
) : Closeable {

    companion object {
        const val TARGET_SAMPLE_RATE = 44100
        const val CHANNELS = 2

        private val _jobState = MutableStateFlow<StemJobState>(StemJobState.Idle)
        val jobState: StateFlow<StemJobState> = _jobState.asStateFlow()

        fun resetState() {
            _jobState.value = StemJobState.Idle
        }

        fun updateJobState(state: StemJobState) {
            _jobState.value = state
        }

        fun isModelDownloaded(context: Context): Boolean =
            StemModelManager.isModelDownloaded(context)
    }

    override fun close() {
        // No native runtime resources allocated.
    }
}
