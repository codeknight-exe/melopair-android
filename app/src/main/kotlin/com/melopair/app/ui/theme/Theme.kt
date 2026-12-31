package com.melopair.app.ui.theme

import android.app.ActivityManager
import android.content.Context
import android.graphics.drawable.BitmapDrawable
import android.os.Build
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.EmojiSupportMatch
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.ColorUtils
import androidx.palette.graphics.Palette
import coil.Coil
import coil.request.ImageRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// Shared Photo-Glass Design Tokens (8.dp Grid)
val ObsidianBase = Color(0xFF06070B)
val ObsidianOled = Color(0xFF000000)
val BackgroundDark = ObsidianBase
val SurfaceDark = Color(0xFF0C0D14)
val SurfaceTranslucent = Color(0x700C0D14)
val SurfaceCard = Color(0x700C0D14)
val BorderSubtle = Color.White.copy(alpha = 0.14f)

val GlassCardFill = Color(0xFF0B0D14).copy(alpha = 0.34f)
val GlassCardBorder = Color.White.copy(alpha = 0.18f)
val GlassSubtleFill = Color(0xFF0B0D14).copy(alpha = 0.22f)
val GlassSheetFill = Color(0xFF0A0C12).copy(alpha = 0.86f)
val FloatingDockFill = Color(0xFF0A0C12).copy(alpha = 0.42f)
val FloatingDockRimBrush = Brush.linearGradient(
    colors = listOf(
        Color.White.copy(alpha = 0.34f),
        Color.White.copy(alpha = 0.12f),
        Color.White.copy(alpha = 0.06f)
    )
)

val ObsidianGlassFill = GlassCardFill
val ObsidianDockFill = FloatingDockFill
val ObsidianFallbackGlow = Color(0xFF1A1423)

// Default Warm Coral Accent (#FF784E, onPrimary = Color.Black)
val DefaultAccentCoral = Color(0xFFFF784E)
val CoralGradientStart = Color(0xFFFFB092)
val CoralGradientEnd = Color(0xFFFF8960)
val AccentCoral = DefaultAccentCoral
val CoralGradientBrush = Brush.linearGradient(
    colors = listOf(CoralGradientStart, CoralGradientEnd)
)

val AccentTeal = DefaultAccentCoral
val AccentCyan = DefaultAccentCoral
val AccentCrimson = DefaultAccentCoral
val TextPrimary = Color(0xFFFFFFFF)
val TextSecondary = Color(0xA6FFFFFF) // 65% white
val TextMuted = Color(0x80FFFFFF)

/**
 * Derives a contrast-safe primary accent and matching onPrimary from raw album art palette color.
 * Clamps HSL saturation to 0.50f..0.85f and lightness to 0.58f..0.74f so dark or neon artwork
 * remains crisp and legible on #121216 surfaces.
 */
fun deriveContrastSafeAccent(rawColor: Color): Pair<Color, Color> {
    val hsl = FloatArray(3)
    ColorUtils.colorToHSL(rawColor.toArgb(), hsl)
    hsl[1] = hsl[1].coerceIn(0.50f, 0.85f)
    hsl[2] = hsl[2].coerceIn(0.58f, 0.74f)
    val clampedArgb = ColorUtils.HSLToColor(hsl)
    val onPrimary = if (ColorUtils.calculateLuminance(clampedArgb) > 0.45) Color.Black else Color.White
    return Color(clampedArgb) to onPrimary
}

@Composable
fun rememberAlbumAccentColor(artworkUrl: String?): Color? {
    val context = LocalContext.current
    var extracted by remember(artworkUrl) { mutableStateOf<Color?>(null) }

    LaunchedEffect(artworkUrl) {
        if (artworkUrl.isNullOrBlank()) {
            extracted = null
            return@LaunchedEffect
        }
        val color = withContext(Dispatchers.IO) {
            runCatching {
                val loader = Coil.imageLoader(context)
                val req = ImageRequest.Builder(context)
                    .data(artworkUrl)
                    .allowHardware(false)
                    .size(120, 120)
                    .build()
                val result = loader.execute(req)
                val bitmap = (result.drawable as? BitmapDrawable)?.bitmap ?: return@runCatching null
                val palette = Palette.from(bitmap).generate()
                val rgb = palette.vibrantSwatch?.rgb
                    ?: palette.dominantSwatch?.rgb
                    ?: palette.mutedSwatch?.rgb
                rgb?.let { Color(it) }
            }.getOrNull()
        }
        extracted = color
    }

    return extracted
}

data class MeloColors(
    val isLiteMode: Boolean,
    val canvas: Color,
    val surface: Color,
    val surfaceGlass: Color,
    val border: Color,
    val crimson: Color,
    val cyan: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textMuted: Color,
    val cardBackground: Color
)

val LocalMeloColors = staticCompositionLocalOf {
    MeloColors(
        isLiteMode = false,
        canvas = Color(0xFF0A0A0C),
        surface = Color(0xFF141418),
        surfaceGlass = Color(0xB816161A),
        border = Color(0x1AFFFFFF),
        crimson = Color(0xFFFA2D48),
        cyan = Color(0xFF38BDF8),
        textPrimary = Color(0xFFF5F5F7),
        textSecondary = Color(0xFFA1A5B2),
        textMuted = Color(0xFF71717A),
        cardBackground = Color(0xFF18181D)
    )
}

val LocalIsLiteMode = staticCompositionLocalOf { false }

object MeloTheme {
    val colors: MeloColors
        @Composable
        get() = LocalMeloColors.current

    val isLite: Boolean
        @Composable
        get() = LocalIsLiteMode.current
}

object MeloThemePreferences {
    private const val PREFS_NAME = "melopair_theme_prefs"
    private const val KEY_LITE_MODE = "is_lite_mode"
    private const val KEY_FIRST_LAUNCH = "is_first_launch"

    fun getInitialLiteMode(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (!prefs.contains(KEY_FIRST_LAUNCH)) {
            val actManager = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            val isLowRam = actManager?.isLowRamDevice == true
            prefs.edit()
                .putBoolean(KEY_FIRST_LAUNCH, false)
                .putBoolean(KEY_LITE_MODE, isLowRam)
                .apply()
            return isLowRam
        }
        return prefs.getBoolean(KEY_LITE_MODE, false)
    }

    fun setLiteMode(context: Context, isLite: Boolean) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putBoolean(KEY_LITE_MODE, isLite).apply()
    }
}

/**
 * Multilingual Typography: Includes 1.35x line-height multiplier so Hindi/Punjabi matras never clip.
 * Forces clean FontFamily.SansSerif across all headings, track titles, and labels.
 */
val MultilingualTextStyle = TextStyle(
    fontFamily = FontFamily.SansSerif,
    lineHeight = 24.sp,
    lineHeightStyle = LineHeightStyle(
        alignment = LineHeightStyle.Alignment.Center,
        trim = LineHeightStyle.Trim.None
    ),
    platformStyle = PlatformTextStyle(
        emojiSupportMatch = EmojiSupportMatch.Default
    )
)

val TabularNumStyle = TextStyle(
    fontFamily = FontFamily.SansSerif,
    fontFeatureSettings = "tnum"
)

val MeloTypography = Typography(
    displayLarge = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Bold),
    displayMedium = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Bold),
    displaySmall = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Bold),
    headlineLarge = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Bold),
    headlineMedium = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Bold),
    headlineSmall = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.SemiBold),
    titleLarge = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Bold),
    titleMedium = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.SemiBold),
    titleSmall = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Medium),
    bodyLarge = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Normal),
    bodyMedium = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Normal),
    bodySmall = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Normal),
    labelLarge = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.SemiBold),
    labelMedium = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Medium),
    labelSmall = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Medium)
)

/**
 * Photo-Glass Surface Modifier.
 * - Full Photo-Glass Mode: Color(0xFF0C0D14).copy(alpha = 0.44f) + 1.dp Color.White.copy(alpha = 0.14f) border.
 * - Pure OLED Lite Mode: Solid #101013 + 1.dp #242429 hairline border, zero blur.
 */
fun Modifier.meloGlassSurface(
    isLiteMode: Boolean,
    shape: Shape = RoundedCornerShape(16.dp),
    backgroundColor: Color? = null,
    borderColor: Color? = null
): Modifier = composed {
    val bg = backgroundColor ?: if (isLiteMode) Color(0xFF101013) else GlassCardFill
    val borderCol = borderColor ?: if (isLiteMode) Color(0xFF242429) else GlassCardBorder

    this
        .clip(shape)
        .background(bg, shape)
        .border(1.dp, borderCol, shape)
}

/**
 * Frosted Glass Modifier: delegates cleanly to meloGlassSurface with zero child blurring.
 */
fun Modifier.meloFrosted(
    isLiteMode: Boolean,
    shape: Shape = RoundedCornerShape(16.dp),
    backgroundColor: Color? = null,
    borderColor: Color? = null
): Modifier = meloGlassSurface(isLiteMode, shape, backgroundColor, borderColor)

/**
 * Reusable Tactile Press Feedback (0.95f spring scale) on cards, transport buttons, pills, and nav icons.
 */
fun Modifier.pressScale(
    pressedScale: Float = 0.95f,
    isLiteMode: Boolean = false,
    onLongClick: (() -> Unit)? = null,
    onClick: () -> Unit
): Modifier = composed {
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val currentOnClick by rememberUpdatedState(onClick)
    val currentOnLongClick by rememberUpdatedState(onLongClick)
    val targetScale = if (isPressed) {
        if (isLiteMode) 0.97f else pressedScale
    } else 1.0f

    val scale by animateFloatAsState(
        targetValue = targetScale,
        animationSpec = if (isLiteMode) {
            tween(durationMillis = 140, easing = FastOutSlowInEasing)
        } else {
            spring(dampingRatio = 0.65f, stiffness = 500f)
        },
        label = "press_scale"
    )

    this
        .graphicsLayer {
            scaleX = scale
            scaleY = scale
        }
        .combinedClickable(
            interactionSource = interactionSource,
            indication = ripple(),
            onClick = { currentOnClick() },
            onLongClick = currentOnLongClick?.let { fn -> { fn() } }
        )
}

/**
 * Tactile spring press feedback (delegates to pressScale(0.95f)).
 */
fun Modifier.tactilePress(
    isLiteMode: Boolean = false,
    onClick: () -> Unit
): Modifier = pressScale(pressedScale = 0.95f, isLiteMode = isLiteMode, onClick = onClick)

@Composable
fun MeloPairTheme(
    isLiteMode: Boolean = false,
    dynamicPrimary: Color? = null,
    content: @Composable () -> Unit
) {
    val (rawPrimary, rawOnPrimary) = remember(dynamicPrimary) {
        if (dynamicPrimary != null) deriveContrastSafeAccent(dynamicPrimary)
        else DefaultAccentCoral to Color.Black
    }
    val animatedPrimary by animateColorAsState(
        targetValue = rawPrimary,
        animationSpec = tween(durationMillis = 500),
        label = "theme_primary_accent"
    )

    val colors = if (isLiteMode) {
        MeloColors(
            isLiteMode = true,
            canvas = ObsidianOled,
            surface = Color(0xFF101013),
            surfaceGlass = Color(0xFF101013),
            border = Color(0xFF242429),
            crimson = animatedPrimary,
            cyan = animatedPrimary,
            textPrimary = Color(0xFFFFFFFF),
            textSecondary = Color(0xFF9E9EA8),
            textMuted = Color(0xFF71717A),
            cardBackground = Color(0xFF16161A)
        )
    } else {
        MeloColors(
            isLiteMode = false,
            canvas = Color.Transparent, // Transparent so GlobalAlbumBackdrop shines through everywhere
            surface = Color.Transparent,
            surfaceGlass = GlassCardFill,
            border = GlassCardBorder,
            crimson = animatedPrimary,
            cyan = animatedPrimary,
            textPrimary = Color(0xFFFFFFFF),
            textSecondary = Color(0xA6FFFFFF),
            textMuted = Color(0x80FFFFFF),
            cardBackground = GlassCardFill
        )
    }

    val darkColorScheme = darkColorScheme(
        primary = animatedPrimary,
        secondary = animatedPrimary,
        background = colors.canvas,
        surface = colors.surface,
        onPrimary = rawOnPrimary,
        onSecondary = rawOnPrimary,
        onBackground = colors.textPrimary,
        onSurface = colors.textPrimary
    )

    CompositionLocalProvider(
        LocalMeloColors provides colors,
        LocalIsLiteMode provides isLiteMode
    ) {
        MaterialTheme(
            colorScheme = darkColorScheme,
            typography = MeloTypography,
            content = content
        )
    }
}
