package com.melopair.app.ui.components

import android.provider.Settings
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToDown
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.melopair.app.R
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.atan2
import kotlin.math.roundToInt
import kotlin.math.sin

/** Matches Theme.MeloPair's windowBackground so the system launch frame blends in. */
private val SplashBackground = Color(0xFF07080B)
private val LogoPurple = Color(0xFF7C3AED)
private val LogoPink = Color(0xFFFF4769)
private val AccentCoral = Color(0xFFFF784E)
private val LogoInk = Color(0xFF070709)
private val LogoSquircle = Color(0xFF0B0B10)

private fun lerpRect(a: Rect, b: Rect, t: Float): Rect =
    Rect(
        left = a.left + (b.left - a.left) * t,
        top = a.top + (b.top - a.top) * t,
        right = a.right + (b.right - a.right) * t,
        bottom = a.bottom + (b.bottom - a.bottom) * t
    )

private enum class SplashPhase { ENTER, SWIRL, MERGE, WORDMARK, HOLD, FLY, DONE }

private data class SplashGeometry(
    val center: Offset,
    val purpleTarget: Offset,
    val pinkTarget: Offset,
    val logoRect: Rect
)

private fun splashGeometry(size: Size, logoPx: Float): SplashGeometry {
    val center = Offset(size.width / 2f, size.height * 0.42f)
    val half = logoPx / 2f
    return SplashGeometry(
        center = center,
        purpleTarget = Offset(center.x - 0.11f * logoPx, center.y),
        pinkTarget = Offset(center.x + 0.11f * logoPx, center.y),
        logoRect = Rect(center.x - half, center.y - half, center.x + half, center.y + half)
    )
}

private fun quadBezier(p0: Offset, p1: Offset, p2: Offset, t: Float): Offset {
    val u = 1f - t
    return p0 * (u * u) + p1 * (2f * u * t) + p2 * (t * t)
}

private fun Rect.scaledAboutCenter(scale: Float): Rect {
    val cx = (left + right) / 2f
    val cy = (top + bottom) / 2f
    val hw = width * scale / 2f
    val hh = height * scale / 2f
    return Rect(cx - hw, cy - hh, cx + hw, cy + hh)
}

private fun lensPath(rect: Rect): Path {
    val s = rect.minDimension
    val l = rect.left
    val t = rect.top
    val r = 0.33f * s
    val top = Offset(l + 0.50f * s, t + 0.189f * s)
    val bot = Offset(l + 0.50f * s, t + 0.811f * s)
    val pinkC = Offset(l + 0.61f * s, t + 0.5f * s)
    val purpC = Offset(l + 0.39f * s, t + 0.5f * s)
    fun angle(c: Offset, p: Offset): Float =
        Math.toDegrees(atan2((p.y - c.y).toDouble(), (p.x - c.x).toDouble())).toFloat()
    val pinkRect = Rect(pinkC.x - r, pinkC.y - r, pinkC.x + r, pinkC.y + r)
    val purpRect = Rect(purpC.x - r, purpC.y - r, purpC.x + r, purpC.y + r)
    // Lens = intersection eye: right edge is the purple circle's arc through
    // its rightmost point, left edge is the pink circle's arc through its
    // leftmost point (matching the SVG drawable's two 141-degree arcs).
    val aTopPurp = angle(purpC, top)
    val aBotPurp = angle(purpC, bot)
    val aBotPink = angle(pinkC, bot)
    val aTopPink = angle(pinkC, top)
    val path = Path()
    path.moveTo(top.x, top.y)
    path.addArc(purpRect, aTopPurp, aBotPurp - aTopPurp)
    path.addArc(pinkRect, aBotPink, (aTopPink + 360f) - aBotPink)
    path.close()
    return path
}

private fun DrawScope.drawSquircle(rect: Rect, fillAlpha: Float, strokeAlpha: Float) {
    if (fillAlpha <= 0f) return
    val radius = CornerRadius(rect.minDimension * 0.24f, rect.minDimension * 0.24f)
    drawRoundRect(
        color = LogoSquircle.copy(alpha = fillAlpha),
        topLeft = rect.topLeft,
        size = rect.size,
        cornerRadius = radius
    )
    if (strokeAlpha > 0f) {
        drawRoundRect(
            color = Color.White.copy(alpha = strokeAlpha * fillAlpha),
            topLeft = rect.topLeft,
            size = rect.size,
            cornerRadius = radius,
            style = Stroke(width = 1.dp.toPx())
        )
    }
}

private fun DrawScope.drawLensAndBars(rect: Rect, lensScale: Float, bars: List<Float>) {
    val s = rect.minDimension
    val l = rect.left
    val t = rect.top
    if (lensScale > 0f) {
        val pivot = Offset(l + 0.5f * s, t + 0.5f * s)
        withTransform({ scale(scaleX = lensScale, scaleY = 1f, pivot = pivot) }) {
            drawPath(lensPath(rect), Color.White)
        }
    }
    val barSpecs = listOf(
        Rect(l + 0.375f * s, t + 0.42f * s, l + 0.41f * s, t + 0.58f * s),
        Rect(l + 0.465f * s, t + 0.35f * s, l + 0.535f * s, t + 0.65f * s),
        Rect(l + 0.59f * s, t + 0.42f * s, l + 0.625f * s, t + 0.58f * s)
    )
    barSpecs.forEachIndexed { i, barRect ->
        val bp = bars.getOrElse(i) { 0f }
        if (bp > 0f) {
            val pivot = barRect.center
            withTransform({ scale(scaleX = 1f, scaleY = bp, pivot = pivot) }) {
                drawRoundRect(
                    color = LogoInk,
                    topLeft = barRect.topLeft,
                    size = barRect.size,
                    cornerRadius = CornerRadius(barRect.width / 2f, barRect.width / 2f)
                )
            }
        }
    }
}

private fun DrawScope.drawLogo(rect: Rect, strokeAlpha: Float, lensScale: Float, bars: List<Float>) {
    drawSquircle(rect, fillAlpha = 1f, strokeAlpha = strokeAlpha)
    val s = rect.minDimension
    val r = 0.33f * s
    drawCircle(LogoPurple, radius = r, center = Offset(rect.left + 0.39f * s, rect.top + 0.5f * s))
    drawCircle(LogoPink, radius = r, center = Offset(rect.left + 0.61f * s, rect.top + 0.5f * s))
    drawLensAndBars(rect, lensScale, bars)
}

private fun DrawScope.drawTrail(dot: Offset, center: Offset, color: Color, phase: Float, alpha: Float) {
    if (alpha <= 0f) return
    val away = dot - center
    val len = away.getDistance()
    val u = if (len > 1f) away / len else Offset(-1f, 0f)
    val perp = Offset(-u.y, u.x)
    val trailLen = 88.dp.toPx()
    val amp = 7.dp.toPx()
    val path = Path()
    val steps = 28
    for (i in 0..steps) {
        val t = i / steps.toFloat()
        val wave = sin(t.toDouble() * 10.5 + phase.toDouble()).toFloat() * amp * t
        val p = dot + u * (t * trailLen) + perp * wave
        if (i == 0) path.moveTo(p.x, p.y) else path.lineTo(p.x, p.y)
    }
    drawPath(
        path = path,
        color = color.copy(alpha = alpha),
        style = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round)
    )
}

private fun DrawScope.drawPulseRing(center: Offset, baseRadius: Float, p: Float) {
    if (p <= 0f || p >= 1f) return
    val radius = baseRadius * (0.55f + 0.65f * p)
    drawCircle(
        color = AccentCoral.copy(alpha = (1f - p) * 0.85f),
        radius = radius,
        center = center,
        style = Stroke(width = 2.5.dp.toPx())
    )
}

/**
 * Cold-start launch animation — "two sounds finding each other".
 *
 * A purple and a pink dot enter from opposite sides trailing soft waveforms,
 * swirl toward each other (waveforms start out of rhythm, then sync), merge
 * with an elastic bounce into the MeloPair logo with one orange pulse ring,
 * the wordmark slides out from behind the logo, and finally the logo flies
 * into its exact slot in the home header while the splash background fades
 * away to reveal the already-composed home screen underneath.
 *
 * First launch plays the full ~1.9s sequence; later cold starts play a
 * 0.7s merge-and-fly version. Home loads underneath the whole time — if it
 * isn't ready by the wordmark hold, the logo pulses gently (capped) instead
 * of blocking. The two dots can be dragged (spring follow, snap + haptic
 * tick on release); a tap anywhere else skips straight to the fly-out.
 * Only position/scale/opacity-style transforms animate (plus the two cheap
 * waveform paths), keeping it smooth on low-end phones.
 */
@Composable
fun SplashOverlay(
    isFirstLaunch: Boolean,
    homeReady: Boolean,
    headerIconRect: Rect?,
    onFinished: () -> Unit
) {
    val context = LocalContext.current
    val reducedMotion = remember {
        runCatching {
            Settings.Global.getFloat(
                context.contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE,
                1f
            ) == 0f
        }.getOrDefault(false)
    }
    if (reducedMotion) {
        ReducedMotionSplash(onFinished)
        return
    }

    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current
    fun dp(value: Float): Float = with(density) { value.dp.toPx() }

    val homeReadyState = rememberUpdatedState(homeReady)
    val headerRectState = rememberUpdatedState(headerIconRect)

    var splashSize by remember { mutableStateOf(IntSize.Zero) }
    var started by remember { mutableStateOf(false) }
    var scriptGeom by remember { mutableStateOf<SplashGeometry?>(null) }
    var phase by remember { mutableStateOf(SplashPhase.ENTER) }
    val phaseState = rememberUpdatedState(phase)
    var mergeDone by remember { mutableStateOf(false) }
    var finished by remember { mutableStateOf(false) }
    var flyStarted by remember { mutableStateOf(false) }

    val purpleX = remember { Animatable(0f) }
    val purpleY = remember { Animatable(0f) }
    val pinkX = remember { Animatable(0f) }
    val pinkY = remember { Animatable(0f) }
    fun purplePoint(): Offset = Offset(purpleX.value, purpleY.value)
    fun pinkPoint(): Offset = Offset(pinkX.value, pinkY.value)
    val dotGrow = remember { Animatable(0f) }
    val phaseDiff = remember { Animatable(2.4f) }
    val ripple = remember { Animatable(0f) }
    val swirlP = remember { Animatable(0f) }
    val squircleP = remember { Animatable(0f) }
    val lensP = remember { Animatable(0f) }
    val barP0 = remember { Animatable(0f) }
    val barP1 = remember { Animatable(0f) }
    val barP2 = remember { Animatable(0f) }
    val ringP = remember { Animatable(0f) }
    val wordP = remember { Animatable(0f) }
    val pulseP = remember { Animatable(1f) }
    val flyP = remember { Animatable(0f) }

    var purpleHeld by remember { mutableStateOf(false) }
    var pinkHeld by remember { mutableStateOf(false) }
    var purpleSnapped by remember { mutableStateOf(false) }
    var pinkSnapped by remember { mutableStateOf(false) }

    var scriptJob by remember { mutableStateOf<Job?>(null) }
    var purpleEnterJob by remember { mutableStateOf<Job?>(null) }
    var pinkEnterJob by remember { mutableStateOf<Job?>(null) }
    var purpleFollowJob by remember { mutableStateOf<Job?>(null) }
    var pinkFollowJob by remember { mutableStateOf<Job?>(null) }
    var purpleReleaseJob by remember { mutableStateOf<Job?>(null) }
    var pinkReleaseJob by remember { mutableStateOf<Job?>(null) }

    var nameSize by remember { mutableStateOf(IntSize.Zero) }

    fun geometryForCurrentSize(): SplashGeometry? {
        scriptGeom?.let { return it }
        if (splashSize.width == 0) return null
        return splashGeometry(
            Size(splashSize.width.toFloat(), splashSize.height.toFloat()),
            dp(124f)
        )
    }

    fun finish() {
        if (!finished) {
            finished = true
            onFinished()
        }
    }

    suspend fun flyToHeader(fromScript: Boolean) {
        if (flyStarted) return
        flyStarted = true
        phase = SplashPhase.FLY
        if (!fromScript) scriptJob?.cancel()
        var waited = 0
        while (headerRectState.value == null && waited < 600) {
            delay(50)
            waited += 50
        }
        flyP.animateTo(
            targetValue = 1f,
            animationSpec = tween(
                durationMillis = if (isFirstLaunch) 340 else 300,
                easing = CubicBezierEasing(0.45f, 0f, 0.2f, 1f)
            )
        )
        phase = SplashPhase.DONE
        finish()
    }

    fun snapMergeVisuals() {
        mergeDone = true
        scope.launch {
            val geom = geometryForCurrentSize() ?: return@launch
            purpleX.snapTo(geom.purpleTarget.x)
            purpleY.snapTo(geom.purpleTarget.y)
            pinkX.snapTo(geom.pinkTarget.x)
            pinkY.snapTo(geom.pinkTarget.y)
            squircleP.snapTo(1f)
            lensP.snapTo(1f)
            barP0.snapTo(1f)
            barP1.snapTo(1f)
            barP2.snapTo(1f)
            ringP.snapTo(1f)
            mergeDone = true
        }
    }

    fun skipToFly() {
        if (flyStarted || phaseState.value == SplashPhase.DONE) return
        snapMergeVisuals()
        scriptJob?.cancel()
        scope.launch { flyToHeader(fromScript = false) }
    }

    fun grabDot(isPurple: Boolean) {
        if (isPurple) {
            purpleHeld = true
            purpleEnterJob?.cancel()
            purpleReleaseJob?.cancel()
            purpleFollowJob?.cancel()
        } else {
            pinkHeld = true
            pinkEnterJob?.cancel()
            pinkReleaseJob?.cancel()
            pinkFollowJob?.cancel()
        }
    }

    fun dragFollow(isPurple: Boolean, pos: Offset) {
        val animX = if (isPurple) purpleX else pinkX
        val animY = if (isPurple) purpleY else pinkY
        val followSpec = spring<Float>(dampingRatio = 0.6f, stiffness = Spring.StiffnessMedium)
        val job = scope.launch {
            coroutineScope {
                launch { animX.animateTo(pos.x, followSpec) }
                launch { animY.animateTo(pos.y, followSpec) }
            }
        }
        if (isPurple) {
            purpleFollowJob?.cancel()
            purpleFollowJob = job
        } else {
            pinkFollowJob?.cancel()
            pinkFollowJob = job
        }
    }

    fun releaseDot(isPurple: Boolean) {
        val geom = geometryForCurrentSize() ?: return
        val target = if (isPurple) geom.purpleTarget else geom.pinkTarget
        val animX = if (isPurple) purpleX else pinkX
        val animY = if (isPurple) purpleY else pinkY
        if (isPurple) {
            purpleHeld = false
            purpleFollowJob?.cancel()
        } else {
            pinkHeld = false
            pinkFollowJob?.cancel()
        }
        val job = scope.launch {
            val snapSpec = spring<Float>(
                dampingRatio = Spring.DampingRatioMediumBouncy,
                stiffness = Spring.StiffnessLow
            )
            coroutineScope {
                launch { animX.animateTo(target.x, snapSpec) }
                launch { animY.animateTo(target.y, snapSpec) }
            }
            if (isPurple) {
                if (!purpleSnapped) {
                    purpleSnapped = true
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                }
            } else {
                if (!pinkSnapped) {
                    pinkSnapped = true
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                }
            }
        }
        if (isPurple) purpleReleaseJob = job else pinkReleaseJob = job
    }

    suspend fun awaitPhaseEnd(timeoutMs: Long, condition: () -> Boolean) {
        var waited = 0L
        while (waited < timeoutMs) {
            if (condition()) return
            delay(40)
            waited += 40
        }
    }

    // Unit-keyed on purpose: the layout size can flicker once during the first
    // frames, and a size-keyed effect would restart and kill the script.
    // Await the first real size instead, then run the whole sequence once.
    LaunchedEffect(Unit) {
        val firstSize = snapshotFlow { splashSize }.first { it.width > 0 }
        if (started) return@LaunchedEffect
        val geom = splashGeometry(
            Size(firstSize.width.toFloat(), firstSize.height.toFloat()),
            dp(124f)
        )
        scriptGeom = geom
        started = true
        scriptJob = currentCoroutineContext()[Job]
        val full = isFirstLaunch
        val cx = geom.center.x
        val cy = geom.center.y

        // ---- ENTER: dots streak in from opposite sides, waveform trails behind
        purpleX.snapTo(cx - dp(300f))
        purpleY.snapTo(cy - dp(26f))
        pinkX.snapTo(cx + dp(300f))
        pinkY.snapTo(cy + dp(26f))
        dotGrow.snapTo(0f)
        phaseDiff.snapTo(2.4f)
        ripple.snapTo(0f)
        phase = SplashPhase.ENTER

        val enterMs = if (full) 380 else 170
        val enterEndP = Offset(cx - dp(if (full) 150f else 110f), cy - dp(44f))
        val enterEndK = Offset(cx + dp(if (full) 150f else 110f), cy + dp(44f))
        purpleEnterJob = launch {
            val enterSpec = tween<Float>(enterMs, easing = CubicBezierEasing(0.25f, 1f, 0.5f, 1f))
            coroutineScope {
                launch { purpleX.animateTo(enterEndP.x, enterSpec) }
                launch { purpleY.animateTo(enterEndP.y, enterSpec) }
            }
        }
        pinkEnterJob = launch {
            val enterSpec = tween<Float>(enterMs, easing = CubicBezierEasing(0.25f, 1f, 0.5f, 1f))
            coroutineScope {
                launch { pinkX.animateTo(enterEndK.x, enterSpec) }
                launch { pinkY.animateTo(enterEndK.y, enterSpec) }
            }
        }
        launch { dotGrow.animateTo(0.35f, tween(enterMs)) }
        launch { ripple.animateTo(12.56f, tween(if (full) 820 else 380, easing = LinearEasing)) }
        awaitPhaseEnd(if (full) 400 else 190) { purpleSnapped && pinkSnapped }
        if (!isActive) return@LaunchedEffect

        // ---- SWIRL: orbit toward each other; waveforms sync (phaseDiff -> 0)
        phase = SplashPhase.SWIRL
        val swirlMs = if (full) 420 else 200
        launch { phaseDiff.animateTo(0f, tween(swirlMs, easing = FastOutSlowInEasing)) }
        launch { dotGrow.animateTo(0.8f, tween(swirlMs)) }
        val purpleCtrl = Offset(cx - dp(180f), cy - dp(190f))
        val pinkCtrl = Offset(cx + dp(180f), cy + dp(190f))
        val purpleOver = geom.purpleTarget + Offset(-dp(16f), 0f)
        val pinkOver = geom.pinkTarget + Offset(dp(16f), 0f)
        val pStart = purplePoint()
        val kStart = pinkPoint()
        swirlP.snapTo(0f)
        val swirlAnimJob = launch {
            swirlP.animateTo(1f, tween(swirlMs, easing = FastOutSlowInEasing))
        }
        val swirlJob = launch {
            while (isActive) {
                val v = swirlP.value
                if (!purpleHeld && !purpleSnapped) {
                    val pt = quadBezier(pStart, purpleCtrl, purpleOver, v)
                    purpleX.snapTo(pt.x)
                    purpleY.snapTo(pt.y)
                }
                if (!pinkHeld && !pinkSnapped) {
                    val pt = quadBezier(kStart, pinkCtrl, pinkOver, v)
                    pinkX.snapTo(pt.x)
                    pinkY.snapTo(pt.y)
                }
                if (!swirlAnimJob.isActive) break
                withFrameMillis { }
            }
        }
        awaitPhaseEnd(swirlMs.toLong() + 40) {
            swirlJob.isCompleted || (purpleSnapped && pinkSnapped)
        }
        if (!isActive) return@LaunchedEffect
        launch { dotGrow.animateTo(1f, tween(180)) }

        // ---- MERGE: elastic bounce into the logo, bars pop, one orange pulse ring
        phase = SplashPhase.MERGE
        launch { ringP.animateTo(1f, tween(550, easing = LinearEasing)) }
        launch { squircleP.animateTo(1f, tween(200, easing = FastOutSlowInEasing)) }
        launch {
            lensP.animateTo(
                targetValue = 1f,
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioMediumBouncy,
                    stiffness = Spring.StiffnessLow
                )
            )
        }
        listOf(barP0, barP1, barP2).forEachIndexed { i, bar ->
            launch {
                delay(i * 70L)
                bar.animateTo(
                    targetValue = 1f,
                    animationSpec = spring(
                        dampingRatio = Spring.DampingRatioMediumBouncy,
                        stiffness = Spring.StiffnessMediumLow
                    )
                )
            }
        }
        coroutineScope {
            val mergeSpec = spring<Float>(
                dampingRatio = Spring.DampingRatioMediumBouncy,
                stiffness = Spring.StiffnessLow
            )
            val a = async {
                coroutineScope {
                    launch { purpleX.animateTo(geom.purpleTarget.x, mergeSpec) }
                    launch { purpleY.animateTo(geom.purpleTarget.y, mergeSpec) }
                }
            }
            val b = async {
                coroutineScope {
                    launch { pinkX.animateTo(geom.pinkTarget.x, mergeSpec) }
                    launch { pinkY.animateTo(geom.pinkTarget.y, mergeSpec) }
                }
            }
            a.await()
            b.await()
        }
        mergeDone = true
        if (!isActive) return@LaunchedEffect

        // ---- WORDMARK: name slides out from behind the logo and holds
        if (full) {
            phase = SplashPhase.WORDMARK
            wordP.animateTo(1f, tween(520, easing = FastOutSlowInEasing))
            if (!isActive) return@LaunchedEffect
        }

        // ---- HOLD: if home isn't ready yet, pulse gently instead of blocking
        phase = SplashPhase.HOLD
        val maxHoldMs = if (full) 1900L else 1200L
        var pulseJob: Job? = null
        if (!homeReadyState.value) {
            pulseJob = launch {
                while (isActive) {
                    pulseP.animateTo(1.035f, tween(360, easing = FastOutSlowInEasing))
                    pulseP.animateTo(1f, tween(360, easing = FastOutSlowInEasing))
                }
            }
        }
        var heldMs = 0L
        while (!homeReadyState.value && heldMs < maxHoldMs) {
            delay(50)
            heldMs += 50
        }
        pulseJob?.cancel()
        if (!isActive) return@LaunchedEffect
        flyToHeader(fromScript = true)
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .onSizeChanged { splashSize = it }
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val downEvent = awaitPointerEvent(PointerEventPass.Main)
                        val down = downEvent.changes.firstOrNull { it.changedToDown() } ?: continue
                        val downPos = down.position
                        down.consume()
                        val hitRadius = 64.dp.toPx()
                        val ph = phaseState.value
                        var dragIsPurple: Boolean? = null
                        if (ph == SplashPhase.ENTER || ph == SplashPhase.SWIRL) {
                            val dP = (downPos - purplePoint()).getDistance()
                            val dK = (downPos - pinkPoint()).getDistance()
                            dragIsPurple = when {
                                dP <= hitRadius && dP <= dK -> true
                                dK <= hitRadius -> false
                                else -> null
                            }
                        }
                        var dragging = false
                        var up = false
                        while (!up) {
                            val ev = awaitPointerEvent(PointerEventPass.Main)
                            val ch = ev.changes.firstOrNull { it.id == down.id } ?: continue
                            if (ch.changedToUp()) {
                                ch.consume()
                                up = true
                                if (dragIsPurple != null) {
                                    releaseDot(dragIsPurple)
                                } else {
                                    skipToFly()
                                }
                            } else if (ch.pressed) {
                                if (dragIsPurple != null && !dragging &&
                                    (ch.position - downPos).getDistance() > 16.dp.toPx()
                                ) {
                                    dragging = true
                                    grabDot(dragIsPurple)
                                }
                                if (dragging && dragIsPurple != null) {
                                    dragFollow(dragIsPurple, ch.position)
                                    ch.consume()
                                }
                            }
                        }
                    }
                }
            }
    ) {
        // Background layer (fades out during fly-out to reveal home beneath).
        // Alpha is read in the graphics layer so flyP ticks don't recompose.
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(SplashBackground)
                .graphicsLayer {
                    alpha = if (phaseState.value == SplashPhase.FLY || phaseState.value == SplashPhase.DONE) {
                        (1f - flyP.value).coerceIn(0f, 1f)
                    } else {
                        1f
                    }
                }
        )

        // Wordmark — sits behind the Canvas-drawn logo, slides out from behind it
        if (isFirstLaunch) {
            val nameText = remember {
                buildAnnotatedString {
                    withStyle(SpanStyle(color = Color.White)) { append("Melo") }
                    withStyle(SpanStyle(color = AccentCoral)) { append("Pair") }
                }
            }
            Text(
                text = nameText,
                fontSize = 30.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = (-0.8).sp,
                maxLines = 1,
                modifier = Modifier
                    .align(Alignment.Center)
                    .onSizeChanged { nameSize = it }
                    // Position/alpha computed in layout+graphics layers (not composition)
                    // so wordP/flyP ticks redraw instead of recomposing the whole splash.
                    // The lockup shifts left as the name emerges to stay centred on screen.
                    .offset {
                        val shift = (nameSize.width / 2f + 8.dp.toPx()) * wordP.value
                        val endX = 124.dp.toPx() / 2f + 16.dp.toPx() + nameSize.width / 2f
                        val wx = -shift + (-14.dp.toPx() + (endX + 14.dp.toPx()) * wordP.value)
                        // Align with the logo centre line (42% height), not the box centre
                        val wy = (splashSize.height * 0.42f - splashSize.height / 2f).roundToInt()
                        IntOffset(wx.roundToInt(), wy)
                    }
                    .graphicsLayer {
                        val appear = ((wordP.value - 0.25f) / 0.3f).coerceIn(0f, 1f)
                        val flyFade = if (phaseState.value == SplashPhase.FLY || phaseState.value == SplashPhase.DONE) {
                            (1f - flyP.value * 1.6f).coerceIn(0f, 1f)
                        } else {
                            1f
                        }
                        alpha = appear * flyFade
                    }
            )
        }

        Canvas(modifier = Modifier.fillMaxSize()) {
            if (!started) return@Canvas
            val geom = scriptGeom ?: splashGeometry(size, 124.dp.toPx())
            val current = phaseState.value
            if (mergeDone) {
                pulseP.value // read for redraw during hold pulse
                wordP.value // read for redraw during wordmark shift
                // Lockup shifts left as the wordmark emerges so logo+name stay centred
                val shiftPx = (nameSize.width / 2f + 8.dp.toPx()) * wordP.value
                val shiftedRect = Rect(
                    geom.logoRect.left - shiftPx,
                    geom.logoRect.top,
                    geom.logoRect.right - shiftPx,
                    geom.logoRect.bottom
                )
                val headerRect = headerRectState.value
                val rect = when {
                    current == SplashPhase.FLY || current == SplashPhase.DONE -> {
                        val flyTarget = headerRect ?: Rect(
                            Offset(36.dp.toPx(), 52.dp.toPx()),
                            Size(30.dp.toPx(), 30.dp.toPx())
                        )
                        lerpRect(shiftedRect, flyTarget, flyP.value)
                    }
                    current == SplashPhase.HOLD -> shiftedRect.scaledAboutCenter(pulseP.value)
                    else -> shiftedRect
                }
                drawPulseRing(geom.center, geom.logoRect.minDimension * 0.5f, ringP.value)
                val strokeAlpha = if (current == SplashPhase.FLY || current == SplashPhase.DONE) {
                    0.08f * (1f - flyP.value)
                } else {
                    0.08f
                }
                drawLogo(
                    rect = rect,
                    strokeAlpha = strokeAlpha,
                    lensScale = 1f,
                    bars = listOf(1f, 1f, 1f)
                )
            } else {
                val waveAlpha = 0.6f * (1f - squircleP.value)
                drawTrail(
                    dot = purplePoint(),
                    center = geom.center,
                    color = LogoPurple,
                    phase = ripple.value + phaseDiff.value / 2f,
                    alpha = waveAlpha
                )
                drawTrail(
                    dot = pinkPoint(),
                    center = geom.center,
                    color = LogoPink,
                    phase = ripple.value - phaseDiff.value / 2f,
                    alpha = waveAlpha
                )
                val dotRadius = 11.dp.toPx() +
                    (geom.logoRect.minDimension * 0.33f - 11.dp.toPx()) * dotGrow.value.coerceIn(0f, 1f)
                if (squircleP.value > 0f) {
                    val sqRect = geom.logoRect.scaledAboutCenter(0.92f + 0.08f * squircleP.value)
                    drawSquircle(sqRect, fillAlpha = squircleP.value, strokeAlpha = 0.08f)
                }
                drawCircle(LogoPurple, radius = dotRadius, center = purplePoint())
                drawCircle(LogoPink, radius = dotRadius, center = pinkPoint())
                if (lensP.value > 0f || barP0.value > 0f) {
                    drawLensAndBars(
                        rect = geom.logoRect,
                        lensScale = lensP.value,
                        bars = listOf(barP0.value, barP1.value, barP2.value)
                    )
                }
                drawPulseRing(geom.center, geom.logoRect.minDimension * 0.5f, ringP.value)
            }
        }
    }
}

/** Reduced-motion path: a simple fade, no travelling dots or fly-out. */
@Composable
private fun ReducedMotionSplash(onFinished: () -> Unit) {
    val alphaAnim = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        alphaAnim.animateTo(1f, tween(180))
        delay(350)
        alphaAnim.animateTo(0f, tween(250))
        onFinished()
    }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(SplashBackground)
    ) {
        Image(
            painter = painterResource(id = R.drawable.ic_melopair_logo),
            contentDescription = null,
            modifier = Modifier
                .align(Alignment.Center)
                .size(104.dp)
                .alpha(alphaAnim.value)
        )
    }
}
