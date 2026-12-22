package com.melopair.app.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import com.melopair.app.R
import com.melopair.app.service.MeloPairPlaybackService

/**
 * MeloPair Vinyl Studio Card Widget (4x2) with blurred album art backdrop,
 * ambient glow, live decorated active lyric line, and progress bar.
 */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class MeloPairVinylWidgetProvider : AppWidgetProvider() {

    companion object {
        fun updateAll(context: Context) {
            val manager = AppWidgetManager.getInstance(context) ?: return
            val ids = manager.getAppWidgetIds(ComponentName(context, MeloPairVinylWidgetProvider::class.java))
            if (ids.isEmpty()) return
            for (id in ids) {
                runCatching { manager.updateAppWidget(id, buildViews(context)) }
            }
        }

        private fun buildViews(context: Context): RemoteViews {
            val views = RemoteViews(context.packageName, R.layout.widget_melopair_vinyl)
            val service = MeloPairPlaybackService.instance
            val state = service?.uiState?.value
            val track = state?.currentTrack

            views.setTextViewText(
                R.id.widget_vinyl_title,
                track?.title?.takeIf { it.isNotBlank() } ?: context.getString(R.string.widget_nothing_playing)
            )
            views.setTextViewText(
                R.id.widget_vinyl_artist,
                track?.artist?.takeIf { it.isNotBlank() } ?: context.getString(R.string.widget_tap_to_open)
            )
            views.setImageViewResource(
                R.id.widget_vinyl_play_pause,
                if (state?.isPlaying == true) android.R.drawable.ic_media_pause
                else android.R.drawable.ic_media_play
            )

            val lyricWindow = WidgetArtHelper.resolveLyricsWindow(
                context,
                state,
                context.getString(R.string.widget_lyrics_idle)
            )
            views.setTextViewText(R.id.widget_vinyl_lyric, lyricWindow.active)

            val pos = state?.currentPositionMs ?: 0L
            val dur = (state?.durationMs ?: 0L).coerceAtLeast(track?.durationSec?.times(1000L) ?: 0L)
            val progress = if (dur > 0L) ((pos * 1000L) / dur).toInt().coerceIn(0, 1000) else 0
            views.setProgressBar(R.id.widget_vinyl_progress, 1000, progress, false)
            views.setTextViewText(
                R.id.widget_vinyl_time,
                "${WidgetArtHelper.formatTimeMs(pos)} / ${WidgetArtHelper.formatTimeMs(dur)}"
            )

            WidgetArtHelper.ensureArtwork(context, track?.effectiveArtwork) {
                MeloPairWidgetProvider.updateAll(context)
            }
            val cover = WidgetArtHelper.cachedCover
            val backdrop = WidgetArtHelper.cachedBackdrop
            val glow = WidgetArtHelper.cachedGlow
            if (cover != null) {
                views.setImageViewBitmap(R.id.widget_vinyl_art, cover)
            } else {
                views.setImageViewResource(R.id.widget_vinyl_art, R.drawable.ic_notification)
            }
            if (backdrop != null) {
                views.setImageViewBitmap(R.id.widget_vinyl_backdrop, backdrop)
            } else {
                views.setImageViewResource(R.id.widget_vinyl_backdrop, android.R.color.transparent)
            }
            if (glow != null) {
                views.setImageViewBitmap(R.id.widget_vinyl_glow, glow)
            } else {
                views.setImageViewResource(R.id.widget_vinyl_glow, android.R.color.transparent)
            }

            views.setOnClickPendingIntent(R.id.widget_vinyl_root, MeloPairWidgetProvider.openAppPending(context, 11))
            views.setOnClickPendingIntent(
                R.id.widget_vinyl_play_pause,
                MeloPairWidgetProvider.broadcast(context, 12, MeloPairWidgetProvider.ACTION_PLAY_PAUSE, MeloPairVinylWidgetProvider::class.java)
            )
            views.setOnClickPendingIntent(
                R.id.widget_vinyl_next,
                MeloPairWidgetProvider.broadcast(context, 13, MeloPairWidgetProvider.ACTION_NEXT, MeloPairVinylWidgetProvider::class.java)
            )
            views.setOnClickPendingIntent(
                R.id.widget_vinyl_prev,
                MeloPairWidgetProvider.broadcast(context, 14, MeloPairWidgetProvider.ACTION_PREV, MeloPairVinylWidgetProvider::class.java)
            )
            return views
        }
    }

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        for (id in appWidgetIds) {
            runCatching { appWidgetManager.updateAppWidget(id, buildViews(context)) }
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            MeloPairWidgetProvider.ACTION_PLAY_PAUSE -> MeloPairPlaybackService.instance?.togglePlayPause()
            MeloPairWidgetProvider.ACTION_NEXT -> MeloPairPlaybackService.instance?.advanceNextTrack()
            MeloPairWidgetProvider.ACTION_PREV -> MeloPairPlaybackService.instance?.playPreviousTrack()
            else -> {
                super.onReceive(context, intent)
                return
            }
        }
        MeloPairWidgetProvider.updateAll(context)
    }
}
