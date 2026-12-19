package com.melopair.app.stems

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.melopair.app.R
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

/**
 * Background / foreground-capable WorkManager job for Tier 2 on-device AI 4-stem separation.
 * Supports cancellation so users can continue listening while stems render.
 */
class StemSeparationWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    companion object {
        private const val TAG = "StemSeparationWorker"
        private const val CHANNEL_ID = "melopair_stem_separation"
        private const val NOTIFICATION_ID = 4401

        const val KEY_TRACK_ID = "track_id"
        const val KEY_TRACK_TITLE = "track_title"
        const val KEY_LOCAL_PATH = "local_path"
        const val KEY_STREAM_URL = "stream_url"
        const val KEY_PROGRESS = "progress"

        @Volatile
        private var sharedSeparator: OnnxStemSeparator? = null

        fun getOrCreateSeparator(context: Context): OnnxStemSeparator {
            return sharedSeparator ?: synchronized(this) {
                sharedSeparator ?: OnnxStemSeparator(context.applicationContext).also {
                    sharedSeparator = it
                }
            }
        }

        fun releaseSharedSeparator() {
            synchronized(this) {
                runCatching { sharedSeparator?.close() }
                sharedSeparator = null
            }
        }

        fun uniqueWorkName(trackId: String): String =
            "stem_sep_${StemCacheManager.sanitizeTrackId(trackId)}"

        fun enqueue(
            context: Context,
            trackId: String,
            trackTitle: String,
            localPath: String? = null,
            streamUrl: String? = null
        ) {
            val data = workDataOf(
                KEY_TRACK_ID to trackId,
                KEY_TRACK_TITLE to trackTitle,
                KEY_LOCAL_PATH to (localPath ?: ""),
                KEY_STREAM_URL to (streamUrl ?: "")
            )
            val request = OneTimeWorkRequestBuilder<StemSeparationWorker>()
                .setInputData(data)
                .addTag(uniqueWorkName(trackId))
                .build()

            Log.i(TAG, "Enqueuing stem separation for $trackId ($trackTitle)")
            WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
                uniqueWorkName(trackId),
                ExistingWorkPolicy.REPLACE,
                request
            )
        }

        fun cancel(context: Context, trackId: String) {
            WorkManager.getInstance(context.applicationContext)
                .cancelUniqueWork(uniqueWorkName(trackId))
            OnnxStemSeparator.resetState()
        }
    }

    override suspend fun doWork(): Result = coroutineScope {
        val trackId = inputData.getString(KEY_TRACK_ID)?.takeIf { it.isNotBlank() }
            ?: return@coroutineScope Result.failure()

        // Prevent infinite startup crash loop if worker was killed multiple times
        if (runAttemptCount >= 2) {
            Log.w(TAG, "Aborting retried stem separation worker (attempt=$runAttemptCount) for $trackId")
            return@coroutineScope Result.failure()
        }
        val trackTitle = inputData.getString(KEY_TRACK_TITLE).orEmpty().ifBlank { "Track" }
        val localPath = inputData.getString(KEY_LOCAL_PATH)?.takeIf { it.isNotBlank() }
        val streamUrl = inputData.getString(KEY_STREAM_URL)?.takeIf { it.isNotBlank() }

        ensureNotificationChannel()
        runCatching { setForeground(createForegroundInfo(trackTitle, 0)) }

        val cloudRepo = CloudStemRepository(applicationContext)

        val progressObserver = launch {
            OnnxStemSeparator.jobState.collect { state ->
                if (state is StemJobState.Separating && state.trackId == trackId) {
                    setProgressAsync(workDataOf(KEY_PROGRESS to state.progressPercent))
                    runCatching {
                        setForeground(createForegroundInfo(trackTitle, state.progressPercent))
                    }
                }
            }
        }

        return@coroutineScope try {
            val result = cloudRepo.separateTrack(
                trackId = trackId,
                trackTitle = trackTitle,
                localAudioPath = localPath,
                streamUrl = streamUrl
            )
            progressObserver.cancel()
            if (result.isSuccess) {
                Result.success()
            } else {
                Log.w(TAG, "Worker separation failed: ${result.exceptionOrNull()?.message}")
                Result.failure()
            }
        } catch (ce: kotlinx.coroutines.CancellationException) {
            progressObserver.cancel()
            throw ce
        } catch (t: Throwable) {
            progressObserver.cancel()
            Log.e(TAG, "Worker exception: ${t.message}", t)
            Result.failure()
        }
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    "Cover Studio AI Stems",
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = "On-device 4-stem audio separation progress"
                }
                nm.createNotificationChannel(channel)
            }
        }
    }

    private fun createForegroundInfo(trackTitle: String, progress: Int): ForegroundInfo {
        val cancelIntent = WorkManager.getInstance(applicationContext).createCancelPendingIntent(id)
        val notification = NotificationCompat.Builder(applicationContext, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle("Cover Studio • Splitting AI Stems")
            .setContentText(if (progress > 0) "$trackTitle ($progress%)" else "Preparing $trackTitle…")
            .setProgress(100, progress, progress == 0)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Cancel", cancelIntent)
            .build()

        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            ForegroundInfo(NOTIFICATION_ID, notification)
        }
    }
}
