package com.melopair.app.widget

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.BitmapDrawable
import androidx.palette.graphics.Palette
import coil.Coil
import coil.request.ImageRequest
import com.melopair.app.lyrics.EmojiMapper
import com.melopair.app.model.PlayerUiState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Loads, rounds, and creates darkened blurred backdrops + dynamic album-art ambient glow
 * for MeloPair home-screen widgets, plus live decorated lyrics helpers.
 */
object WidgetArtHelper {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var cachedUrl: String? = null
    @Volatile
    var cachedCover: Bitmap? = null
        private set
    @Volatile
    var cachedBackdrop: Bitmap? = null
        private set
    @Volatile
    var cachedGlow: Bitmap? = null
        private set
    @Volatile
    private var loadingUrl: String? = null

    fun ensureArtwork(context: Context, artworkUrl: String?, onReady: () -> Unit) {
        if (artworkUrl.isNullOrBlank()) {
            cachedUrl = null
            cachedCover = null
            cachedBackdrop = null
            cachedGlow = null
            return
        }
        if (artworkUrl == cachedUrl && cachedCover != null && cachedBackdrop != null && cachedGlow != null) return
        if (artworkUrl == loadingUrl) return
        loadingUrl = artworkUrl

        val appContext = context.applicationContext
        scope.launch {
            runCatching {
                val request = ImageRequest.Builder(appContext)
                    .data(artworkUrl)
                    .size(256, 256)
                    .allowHardware(false)
                    .build()
                val result = Coil.imageLoader(appContext).execute(request)
                val raw = (result.drawable as? BitmapDrawable)?.bitmap ?: return@runCatching
                val palette = runCatching { Palette.from(raw).generate() }.getOrNull()
                val accentColor = palette?.getVibrantColor(0)
                    ?.takeIf { it != 0 }
                    ?: palette?.getDominantColor(0xFFFA2D48.toInt())
                    ?: 0xFFFA2D48.toInt()

                val cover = roundCorners(raw, 28f)
                val backdrop = createDarkBlurredBackdrop(raw, accentColor)
                val glow = createAmbientGlow(accentColor)
                cachedUrl = artworkUrl
                cachedCover = cover
                cachedBackdrop = backdrop
                cachedGlow = glow
                onReady()
            }
            if (loadingUrl == artworkUrl) {
                loadingUrl = null
            }
        }
    }

    private fun roundCorners(source: Bitmap, radiusPx: Float): Bitmap {
        val size = minOf(source.width, source.height).coerceAtLeast(1)
        val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val rect = Rect(0, 0, size, size)
        val rectF = RectF(rect)
        canvas.drawRoundRect(rectF, radiusPx, radiusPx, paint)
        paint.xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_IN)
        val srcLeft = (source.width - size) / 2
        val srcTop = (source.height - size) / 2
        val srcRect = Rect(srcLeft, srcTop, srcLeft + size, srcTop + size)
        canvas.drawBitmap(source, srcRect, rect, paint)
        return out
    }

    private fun createDarkBlurredBackdrop(source: Bitmap, accentColor: Int): Bitmap {
        val tiny = Bitmap.createScaledBitmap(source, 24, 24, true)
        val blurred = Bitmap.createScaledBitmap(tiny, 240, 240, true)
        if (tiny !== source) tiny.recycle()
        val canvas = Canvas(blurred)
        canvas.drawColor(0x880D0D0F.toInt())
        val glowCenter = (accentColor and 0x00FFFFFF) or 0x55000000
        val glowEdge = accentColor and 0x00FFFFFF
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(120f, 120f, 130f, glowCenter, glowEdge, Shader.TileMode.CLAMP)
        }
        canvas.drawCircle(120f, 120f, 130f, paint)
        return blurred
    }

    private fun createAmbientGlow(accentColor: Int): Bitmap {
        val out = Bitmap.createBitmap(240, 120, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val centerColor = (accentColor and 0x00FFFFFF) or 0x7A000000
        val midColor = (accentColor and 0x00FFFFFF) or 0x2E000000
        val edgeColor = accentColor and 0x00FFFFFF
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                120f,
                60f,
                115f,
                intArrayOf(centerColor, midColor, edgeColor),
                floatArrayOf(0f, 0.55f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, 0f, 240f, 120f, paint)
        return out
    }

    data class LyricWindow(
        val prev: String,
        val active: String,
        val next: String,
        val isSynced: Boolean,
        val badge: String
    )

    fun resolveLyricsWindow(context: Context, state: PlayerUiState?, idleText: String): LyricWindow {
        val track = state?.currentTrack
            ?: return LyricWindow(prev = "", active = idleText, next = "", isSynced = false, badge = "LYRICS")

        val lines = state.lyrics?.lines.orEmpty()
        if (lines.isNotEmpty()) {
            val posSec = (state.currentPositionMs / 1000.0) + state.lyricsOffsetSec
            val activeIdx = lines.indexOfLast { it.time <= posSec }.coerceAtLeast(0)
            return LyricWindow(
                prev = lines.getOrNull(activeIdx - 1)?.text?.let {
                    EmojiMapper.buildStyledActiveLine(it, (activeIdx - 1).coerceAtLeast(0), true).text
                }.orEmpty(),
                active = EmojiMapper.buildStyledActiveLine(lines[activeIdx].text, activeIdx, true).text,
                next = lines.getOrNull(activeIdx + 1)?.text?.let {
                    EmojiMapper.buildStyledActiveLine(it, activeIdx + 1, true).text
                }.orEmpty(),
                isSynced = true,
                badge = state.lyrics?.source?.uppercase() ?: "SYNCED"
            )
        }

        val plainLine = state.lyrics?.lyrics?.lineSequence()?.firstOrNull { it.isNotBlank() }
        val activeText = if (plainLine != null) {
            EmojiMapper.buildStyledActiveLine(plainLine, 0, true).text
        } else {
            "♪ ${track.title}"
        }
        return LyricWindow(
            prev = "",
            active = activeText,
            next = track.artist,
            isSynced = false,
            badge = "LYRICS"
        )
    }

    fun formatTimeMs(ms: Long): String {
        val totalSec = (ms / 1000L).coerceAtLeast(0L)
        val m = totalSec / 60L
        val s = totalSec % 60L
        return "%d:%02d".format(m, s)
    }
}
