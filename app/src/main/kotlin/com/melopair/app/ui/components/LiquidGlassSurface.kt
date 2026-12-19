package com.melopair.app.ui.components

import android.graphics.RenderEffect as AndroidRenderEffect
import android.graphics.RuntimeShader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.melopair.app.ui.theme.MeloTheme

/**
 * Provides the root GraphicsLayer capturing the dynamic album backdrop + scrolling content
 * so LiquidGlassSurface can refract it with an AGSL RuntimeShader on Android 13+ (API 33+).
 */
val LocalBackdropGraphicsLayer = staticCompositionLocalOf<GraphicsLayer?> { null }

private const val LIQUID_GLASS_AGSL = """
    uniform shader contents;
    uniform float2 resolution;
    uniform float cornerRadius;
    uniform float bezelWidth;

    float sdRoundedBox(float2 p, float2 b, float r) {
        float2 q = abs(p) - b;
        return length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - r;
    }

    half4 main(float2 fragCoord) {
        float2 halfRes = max(resolution * 0.5, float2(1.0));
        float r = clamp(cornerRadius, 1.0, min(halfRes.x, halfRes.y));
        float2 b = halfRes - float2(r);
        float2 p = fragCoord - halfRes;

        float dist = sdRoundedBox(p, b, r);

        // Outside or flat interior: sample cleanly
        if (dist > 0.0 || dist < -bezelWidth) {
            return contents.eval(fragCoord);
        }

        // Edge normal via finite differences on the rounded-rect SDF
        float eps = 1.0;
        float dx = sdRoundedBox(p + float2(eps, 0.0), b, r) - sdRoundedBox(p - float2(eps, 0.0), b, r);
        float dy = sdRoundedBox(p + float2(0.0, eps), b, r) - sdRoundedBox(p - float2(0.0, eps), b, r);
        float2 normal = normalize(float2(dx, dy) + float2(1e-5));

        // Normalized curvature factor along bezel (0 at inner edge -> 1 at outer rim)
        float t = clamp((dist + bezelWidth) / max(bezelWidth, 1.0), 0.0, 1.0);
        float curve = t * t;

        // Curved lens refraction with IOR = 1.48
        float refractOffset = (1.0 - 1.0 / 1.48) * bezelWidth * curve;
        float2 refractedCoord = fragCoord - normal * refractOffset;

        // Subtle RGB chromatic dispersion (~2.0px) restricted to the curved bezel rim
        float dispersion = 2.0 * curve;
        half rChan = contents.eval(refractedCoord + normal * dispersion).r;
        half gChan = contents.eval(refractedCoord).g;
        half bChan = contents.eval(refractedCoord - normal * dispersion).b;
        half aChan = contents.eval(refractedCoord).a;

        return half4(rChan, gChan, bChan, aChan);
    }
"""

/**
 * Real Refractive "Liquid Glass" Surface.
 * Separates the glass background layer from crisp foreground content (never blurs child text/icons).
 * - Lite Mode: Solid #101013 + 1.dp #242429 border.
 * - API 33+: GraphicsLayer backdrop capture + AGSL RuntimeShader (SDF bezel, IOR=1.48 refraction,
 *   ~2px RGB dispersion) + frost/depth tint + directional specular rim highlight.
 * - API < 33: Translucent #B816161C + 1.dp vertical specular gradient border + top highlight.
 */
@Composable
fun LiquidGlassSurface(
    modifier: Modifier = Modifier,
    isLiteMode: Boolean = MeloTheme.isLite,
    shape: Shape = RoundedCornerShape(24.dp),
    cornerRadiusDp: Dp = 24.dp,
    bezelWidthDp: Dp = 16.dp,
    backdropGraphicsLayer: GraphicsLayer? = LocalBackdropGraphicsLayer.current,
    content: @Composable BoxScope.() -> Unit
) {
    if (isLiteMode) {
        Box(
            modifier = modifier
                .clip(shape)
                .background(Color(0xFF101013), shape)
                .border(1.dp, Color(0xFF242429), shape),
            content = content
        )
        return
    }

    val density = LocalDensity.current
    val cornerPx = with(density) { cornerRadiusDp.toPx() }
    val bezelPx = with(density) { bezelWidthDp.toPx() }
    var rootOffset by remember { mutableStateOf(Offset.Zero) }
    var boxSize by remember { mutableStateOf(IntSize.Zero) }

    val specularRimBrush = remember {
        Brush.linearGradient(
            colors = listOf(
                Color.White.copy(alpha = 0.42f),
                Color.White.copy(alpha = 0.14f),
                Color.White.copy(alpha = 0.08f)
            )
        )
    }

    Box(
        modifier = modifier
            .onGloballyPositioned { coords ->
                rootOffset = coords.positionInRoot()
                boxSize = coords.size
            }
            .clip(shape)
    ) {
        // Layer 1: Glass Background ONLY (never wraps foreground text/icons)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            backdropGraphicsLayer != null &&
            boxSize.width > 0 &&
            boxSize.height > 0
        ) {
            LiquidGlassRefractiveBackdropApi33(
                backdropLayer = backdropGraphicsLayer,
                rootOffset = rootOffset,
                widthPx = boxSize.width.toFloat(),
                heightPx = boxSize.height.toFloat(),
                cornerRadiusPx = cornerPx,
                bezelWidthPx = bezelPx,
                modifier = Modifier.matchParentSize()
            )
            // Light frost + depth tint (0.10f white glass tint)
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .background(Color(0xFF0D0D0F).copy(alpha = 0.14f))
                    .background(Color.White.copy(alpha = 0.10f))
                    .border(1.dp, specularRimBrush, shape)
            )
        } else {
            // Fallback for API < 33 or when no GraphicsLayer backdrop is provided
            val fallbackBorder = remember {
                Brush.linearGradient(
                    colors = listOf(
                        Color.White.copy(alpha = 0.38f),
                        Color.White.copy(alpha = 0.12f),
                        Color.White.copy(alpha = 0.06f)
                    )
                )
            }
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .background(Color(0xA6181820), shape)
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                Color.White.copy(alpha = 0.12f),
                                Color.Transparent
                            )
                        ),
                        shape
                    )
                    .border(1.dp, fallbackBorder, shape)
            )
        }

        // Layer 2: Crisp Foreground Content
        content()
    }
}

/**
 * Spring press feedback (0.96f scale) for interactive Liquid Glass pills & buttons.
 */
fun Modifier.meloSpringPress(
    isLiteMode: Boolean = false,
    onClick: () -> Unit
): Modifier = composed {
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val currentOnClick by rememberUpdatedState(onClick)
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.96f else 1f,
        animationSpec = spring(dampingRatio = 0.72f, stiffness = Spring.StiffnessMedium),
        label = "glass_spring_press"
    )
    this
        .graphicsLayer {
            if (!isLiteMode) {
                scaleX = scale
                scaleY = scale
            }
        }
        .clickable(
            interactionSource = interactionSource,
            indication = ripple(),
            onClick = { currentOnClick() }
        )
}

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
@Composable
private fun LiquidGlassRefractiveBackdropApi33(
    backdropLayer: GraphicsLayer,
    rootOffset: Offset,
    widthPx: Float,
    heightPx: Float,
    cornerRadiusPx: Float,
    bezelWidthPx: Float,
    modifier: Modifier = Modifier
) {
    if (widthPx <= 0f || heightPx <= 0f) return

    val shader = remember {
        runCatching { RuntimeShader(LIQUID_GLASS_AGSL) }.getOrNull()
    }
    val renderEffect = remember(shader, widthPx, heightPx, cornerRadiusPx, bezelWidthPx) {
        if (shader == null || widthPx <= 0f || heightPx <= 0f) {
            null
        } else {
            runCatching {
                shader.setFloatUniform("resolution", widthPx, heightPx)
                shader.setFloatUniform("cornerRadius", cornerRadiusPx)
                shader.setFloatUniform("bezelWidth", bezelWidthPx)
                AndroidRenderEffect.createRuntimeShaderEffect(shader, "contents").asComposeRenderEffect()
            }.getOrNull()
        }
    }

    if (renderEffect == null) {
        Box(
            modifier = modifier.background(Color(0xB816161C))
        )
        return
    }

    Box(
        modifier = modifier
            .graphicsLayer {
                this.renderEffect = renderEffect
                clip = true
            }
            .drawWithContent {
                if (size.width > 0f && size.height > 0f &&
                    backdropLayer.size.width > 0 && backdropLayer.size.height > 0
                ) {
                    runCatching {
                        translate(left = -rootOffset.x, top = -rootOffset.y) {
                            drawLayer(backdropLayer)
                        }
                    }
                }
            }
    )
}
