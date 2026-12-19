package com.melopair.app.ui.components

import android.graphics.Bitmap
import android.os.Build
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import coil.Coil
import coil.compose.AsyncImage
import coil.request.ImageRequest
import coil.request.SuccessResult
import com.melopair.app.ui.theme.ObsidianBase
import com.melopair.app.ui.theme.ObsidianOled
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Shared Live Crossfading Album-Cover Photo Backdrop rendered behind Home and Now Playing.
 * - Pure OLED Lite Mode: Solid #000000 with zero blur or photo backdrop.
 * - Full Photo-Glass Mode:
 *   Layer 1: 550ms Crossfade of full-bleed AsyncImage (scale 1.12f, alpha 0.90f, isolated 24.dp blur on API 31+
 *            or downscaled Coil + fastBoxBlur fallback on API < 31).
 *   Layer 2: Obsidian Vignette Scrim (#06070B @ 0.24f -> 0.58f -> 0.92f) for crisp foreground contrast.
 */
@Composable
fun GlobalAlbumBackdrop(
    artworkUrl: String?,
    isLiteMode: Boolean,
    modifier: Modifier = Modifier
) {
    if (isLiteMode) {
        Box(
            modifier = modifier
                .fillMaxSize()
                .background(ObsidianOled)
        )
        return
    }

    val context = LocalContext.current
    val vignetteBrush = remember {
        Brush.verticalGradient(
            colors = listOf(
                ObsidianBase.copy(alpha = 0.24f),
                ObsidianBase.copy(alpha = 0.58f),
                ObsidianBase.copy(alpha = 0.92f)
            )
        )
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(ObsidianBase)
    ) {
        // Layer 1: Photo Backdrop (isolated blur ONLY on the background artwork layer)
        Crossfade(
            targetState = artworkUrl.orEmpty(),
            animationSpec = tween(durationMillis = 550),
            label = "global_album_backdrop_crossfade"
        ) { targetUrl ->
            if (targetUrl.isNotBlank()) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    AsyncImage(
                        model = ImageRequest.Builder(context)
                            .data(targetUrl)
                            .crossfade(false)
                            .build(),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxSize()
                            .scale(1.12f)
                            .blur(24.dp)
                            .alpha(0.90f)
                    )
                } else {
                    var blurredBitmap by remember(targetUrl) { mutableStateOf<ImageBitmap?>(null) }
                    LaunchedEffect(targetUrl) {
                        blurredBitmap = withContext(Dispatchers.IO) {
                            loadAndBlurFallback(context, targetUrl)
                        }
                    }
                    blurredBitmap?.let { bmp ->
                        Image(
                            bitmap = bmp,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .fillMaxSize()
                                .scale(1.12f)
                                .alpha(0.90f)
                        )
                    }
                }
            }
        }

        // Layer 2: Obsidian Vignette Scrim
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(vignetteBrush)
        )

        // Layer 3: Top Status-Bar Protection Scrim (prevents bright covers from washing out status bar & MeloPair header)
        Box(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .height(110.dp)
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            ObsidianBase.copy(alpha = 0.72f),
                            Color.Transparent
                        )
                    )
                )
        )
    }
}

private suspend fun loadAndBlurFallback(context: android.content.Context, url: String): ImageBitmap? {
    return try {
        val loader = Coil.imageLoader(context)
        val request = ImageRequest.Builder(context)
            .data(url)
            .allowHardware(false)
            .size(96)
            .build()
        val result = loader.execute(request) as? SuccessResult ?: return null
        val drawable = result.drawable
        val bmp = Bitmap.createBitmap(
            drawable.intrinsicWidth.coerceIn(16, 96),
            drawable.intrinsicHeight.coerceIn(16, 96),
            Bitmap.Config.ARGB_8888
        )
        val canvas = android.graphics.Canvas(bmp)
        drawable.setBounds(0, 0, canvas.width, canvas.height)
        drawable.draw(canvas)
        fastBoxBlur(bmp, radius = 8).asImageBitmap()
    } catch (_: Throwable) {
        null
    }
}

private fun fastBoxBlur(src: Bitmap, radius: Int): Bitmap {
    val w = src.width
    val h = src.height
    val pix = IntArray(w * h)
    src.getPixels(pix, 0, w, 0, 0, w, h)
    val tmp = IntArray(w * h)

    repeat(2) {
        for (y in 0 until h) {
            for (x in 0 until w) {
                var r = 0; var g = 0; var b = 0; var count = 0
                for (dx in -radius..radius) {
                    val nx = (x + dx).coerceIn(0, w - 1)
                    val c = pix[y * w + nx]
                    r += (c shr 16) and 0xFF
                    g += (c shr 8) and 0xFF
                    b += c and 0xFF
                    count++
                }
                tmp[y * w + x] = (0xFF shl 24) or ((r / count) shl 16) or ((g / count) shl 8) or (b / count)
            }
        }
        for (x in 0 until w) {
            for (y in 0 until h) {
                var r = 0; var g = 0; var b = 0; var count = 0
                for (dy in -radius..radius) {
                    val ny = (y + dy).coerceIn(0, h - 1)
                    val c = tmp[ny * w + x]
                    r += (c shr 16) and 0xFF
                    g += (c shr 8) and 0xFF
                    b += c and 0xFF
                    count++
                }
                pix[y * w + x] = (0xFF shl 24) or ((r / count) shl 16) or ((g / count) shl 8) or (b / count)
            }
        }
    }
    return Bitmap.createBitmap(pix, w, h, Bitmap.Config.ARGB_8888)
}
