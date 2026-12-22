package com.melopair.app.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import com.melopair.app.MainActivity
import com.melopair.app.R
import com.melopair.app.service.MeloPairPlaybackService

/**
 * MeloPair Compact Glass Widget (4x1) + central updater for the MeloPair Widget Pack.
 */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class MeloPairWidgetProvider : AppWidgetProvider() {

    companion object {
        internal const val ACTION_PLAY_PAUSE = "com.melopair.app.widget.PLAY_PAUSE"
        internal const val ACTION_NEXT = "com.melopair.app.widget.NEXT"
        internal const val ACTION_PREV = "com.melopair.app.widget.PREV"

        /** Pushes the current track/play/lyrics state into every placed widget across the pack. */
        fun updateAll(context: Context) {
            updateProvider(context)
            MeloPairVinylWidgetProvider.updateAll(context)
            MeloPairLyricsWidgetProvider.updateAll(context)
        }

        private fun updateProvider(context: Context) {
            val manager = AppWidgetManager.getInstance(context) ?: return
            val ids = manager.getAppWidgetIds(ComponentName(context, MeloPairWidgetProvider::class.java))
            if (ids.isEmpty()) return
            for (id in ids) {
                runCatching { manager.updateAppWidget(id, buildViews(context)) }
            }
        }

        private fun buildViews(context: Context): RemoteViews {
            val views = RemoteViews(context.packageName, R.layout.widget_melopair)
            val service = MeloPairPlaybackService.instance
            val state = service?.uiState?.value
            val track = state?.currentTrack

            views.setTextViewText(
                R.id.widget_title,
                track?.title?.takeIf { it.isNotBlank() } ?: context.getString(R.string.widget_nothing_playing)
            )
            views.setTextViewText(
                R.id.widget_artist,
                track?.artist?.takeIf { it.isNotBlank() } ?: context.getString(R.string.widget_tap_to_open)
            )
            views.setImageViewResource(
                R.id.widget_play_pause,
                if (state?.isPlaying == true) android.R.drawable.ic_media_pause
                else android.R.drawable.ic_media_play
            )

            WidgetArtHelper.ensureArtwork(context, track?.effectiveArtwork) {
                updateAll(context)
            }
            val cover = WidgetArtHelper.cachedCover
            val backdrop = WidgetArtHelper.cachedBackdrop
            if (cover != null) {
                views.setImageViewBitmap(R.id.widget_art, cover)
            } else {
                views.setImageViewResource(R.id.widget_art, R.drawable.ic_notification)
            }
            if (backdrop != null) {
                views.setImageViewBitmap(R.id.widget_backdrop, backdrop)
            } else {
                views.setImageViewResource(R.id.widget_backdrop, android.R.color.transparent)
            }

            val openIntent = Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
            views.setOnClickPendingIntent(R.id.widget_root, pending(context, 1, openIntent))
            views.setOnClickPendingIntent(R.id.widget_play_pause, broadcast(context, 2, ACTION_PLAY_PAUSE))
            views.setOnClickPendingIntent(R.id.widget_next, broadcast(context, 3, ACTION_NEXT))
            views.setOnClickPendingIntent(R.id.widget_prev, broadcast(context, 4, ACTION_PREV))
            return views
        }

        internal fun broadcast(
            context: Context,
            requestCode: Int,
            action: String,
            cls: Class<*> = MeloPairWidgetProvider::class.java
        ): PendingIntent? {
            val intent = Intent(context, cls).setAction(action)
            return pending(context, requestCode, intent)
        }

        internal fun pending(context: Context, requestCode: Int, intent: Intent): PendingIntent? =
            PendingIntent.getBroadcast(
                context,
                requestCode,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

        internal fun openAppPending(context: Context, requestCode: Int): PendingIntent? {
            val openIntent = Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
            return PendingIntent.getActivity(
                context,
                requestCode,
                openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }
    }

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        for (id in appWidgetIds) {
            runCatching { appWidgetManager.updateAppWidget(id, buildViews(context)) }
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            ACTION_PLAY_PAUSE -> MeloPairPlaybackService.instance?.togglePlayPause()
            ACTION_NEXT -> MeloPairPlaybackService.instance?.advanceNextTrack()
            ACTION_PREV -> MeloPairPlaybackService.instance?.playPreviousTrack()
            else -> {
                super.onReceive(context, intent)
                return
            }
        }
        updateAll(context)
    }
}
