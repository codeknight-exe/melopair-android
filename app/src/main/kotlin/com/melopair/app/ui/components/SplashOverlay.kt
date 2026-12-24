package com.melopair.app.ui.components

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.melopair.app.R
import kotlinx.coroutines.delay

/** Matches Theme.MeloPair's windowBackground so the system launch frame blends in. */
private val SplashBackground = Color(0xFF07080b)
private val AccentCoral = Color(0xFFFF784E)

/** The tactile spring easing from the design system (slight overshoot). */
private val SpringEase = CubicBezierEasing(0.22f, 1.25f, 0.36f, 1f)

/**
 * Cold-start launch animation: the MeloPair mark springs in behind a coral
 * glow, the wordmark fades up over pulsing equalizer bars, then the whole
 * overlay fades out to reveal the app. Only transform/opacity animate, so
 * every frame stays GPU-composited.
 */
@Composable
fun SplashOverlay(onFinished: () -> Unit) {
    var started by remember { mutableStateOf(false) }
    var glowStarted by remember { mutableStateOf(false) }
    var wordStarted by remember { mutableStateOf(false) }
    var exiting by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        started = true
        delay(130)
        glowStarted = true
        delay(270)
        wordStarted = true
        delay(1400)
        exiting = true
        delay(420)
        onFinished()
    }

    // Single fade-out on the root; entry states only ever move forward.
    val exitAlpha by animateFloatAsState(
        targetValue = if (exiting) 0f else 1f,
        animationSpec = tween(400),
        label = "splash_exit_alpha"
    )

    val logoScale by animateFloatAsState(
        targetValue = when {
            exiting -> 0.96f
            started -> 1f
            else -> 0.55f
        },
        animationSpec = tween(
            durationMillis = if (exiting) 400 else 760,
            easing = SpringEase
        ),
        label = "splash_logo_scale"
    )
    val logoAlpha by animateFloatAsState(
        targetValue = if (started) 1f else 0f,
        animationSpec = tween(420),
        label = "splash_logo_alpha"
    )

    val glowScale by animateFloatAsState(
        targetValue = if (glowStarted) 1.25f else 0.7f,
        animationSpec = tween(1000, easing = SpringEase),
        label = "splash_glow_scale"
    )
    val glowAlpha by animateFloatAsState(
        targetValue = if (glowStarted) 0.55f else 0f,
        animationSpec = tween(900),
        label = "splash_glow_alpha"
    )

    val wordAlpha by animateFloatAsState(
        targetValue = if (wordStarted) 1f else 0f,
        animationSpec = tween(520),
        label = "splash_word_alpha"
    )
    val wordOffset by animateFloatAsState(
        targetValue = if (wordStarted) 0f else 22f,
        animationSpec = tween(620, easing = SpringEase),
        label = "splash_word_offset"
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(SplashBackground)
            .alpha(exitAlpha),
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Box(contentAlignment = Alignment.Center) {
                // Soft coral glow ring expanding behind the mark
                Box(
                    modifier = Modifier
                        .size(168.dp)
                        .graphicsLayer {
                            scaleX = glowScale
                            scaleY = glowScale
                            alpha = glowAlpha
                        }
                        .clip(CircleShape)
                        .background(
                            Brush.radialGradient(
                                colors = listOf(
                                    AccentCoral.copy(alpha = 0.45f),
                                    AccentCoral.copy(alpha = 0.12f),
                                    Color.Transparent
                                )
                            )
                        )
                )

                Image(
                    painter = painterResource(id = R.drawable.ic_melopair_logo),
                    contentDescription = null,
                    modifier = Modifier
                        .size(104.dp)
                        .graphicsLayer {
                            scaleX = logoScale
                            scaleY = logoScale
                            alpha = logoAlpha
                        }
                )
            }

            Spacer(modifier = Modifier.height(26.dp))

            Text(
                text = "MeloPair",
                color = Color.White,
                fontSize = 30.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = (-0.8).sp,
                modifier = Modifier
                    .alpha(wordAlpha)
                    .graphicsLayer { translationY = wordOffset }
            )

            Spacer(modifier = Modifier.height(14.dp))

            // Pulsing equalizer bars under the wordmark
            Row(
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .height(20.dp)
                    .graphicsLayer { alpha = wordAlpha }
            ) {
                EqBar(delayMs = 0, color = Color.White.copy(alpha = 0.85f))
                EqBar(delayMs = 160, color = AccentCoral)
                EqBar(delayMs = 80, color = Color.White.copy(alpha = 0.85f))
            }
        }
    }
}

@Composable
private fun EqBar(delayMs: Int, color: Color) {
    val transition = rememberInfiniteTransition(label = "splash_eq")
    val scale by transition.animateFloat(
        initialValue = 0.35f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(
                durationMillis = 560,
                easing = CubicBezierEasing(0.4f, 0f, 0.6f, 1f),
                delayMillis = delayMs
            ),
            repeatMode = RepeatMode.Reverse
        ),
        label = "splash_eq_bar"
    )
    Box(
        modifier = Modifier
            .size(width = 5.dp, height = 20.dp)
            .graphicsLayer { scaleY = scale }
            .clip(RoundedCornerShape(50))
            .background(color)
    )
}
