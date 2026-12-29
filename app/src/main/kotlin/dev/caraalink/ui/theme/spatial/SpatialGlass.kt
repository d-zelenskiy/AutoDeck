package dev.caraalink.ui.theme.spatial

import android.graphics.BlurMaskFilter
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.AndroidPaint
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/** Design tokens for one Spatial Glass mode (Tinted dark glass or Light transparent glass). */
data class SpatialTokens(
    val dark: Boolean,
    val fill: Color,
    val orbiterFill: Color,
    val navCardFill: Color,
    val mapFill: Color,
    /** Near-opaque scrim under fullscreen app screens so their content stays readable over the map. */
    val appScrim: Color,
    /** Lighter scrim under glass-capable native app screens so the map backdrop stays visible. */
    val screenScrim: Color,
    /** Near-opaque panel fill for surfaces that must never be glass (keyboards, text compose, overflow panels). */
    val sheetFill: Color,
    val tabScrim: Color,
    val chipFill: Color,
    val chipActive: Color,
    val ink: Color,
    val inkSecondary: Color,
    val accent: Color,
    val onAccent: Color,
    val error: Color,
    val rimColors: List<Color>,
    val rimFlash: Color,
    val topHighlight: Color,
    val shadowColor: Color,
    val shadowOffsetY: Dp,
    val shadowBlur: Dp,
    val radiusOuter: Dp = 26.dp,
    val radiusInner: Dp = 18.dp,
    val radiusPill: Dp = 999.dp,
    val blurRadius: Dp = 32.dp,
    /** Frost amount this token set was generated for: 0 = Clear … 1 = matte/frosted. */
    val frost: Float = 0f,
    /** Card/chrome fill used by the car settings screen (token-derived instead of hard-coded). */
    val settingsFill: Color = fill,
)

object SpatialGlassTokens {
    val Tinted = SpatialTokens(
        dark = true,
        fill = Color(0xFF12161E).copy(alpha = 0.56f),
        orbiterFill = Color(0xFF12161E).copy(alpha = 0.64f),
        navCardFill = Color(0xFF12161E).copy(alpha = 0.60f),
        mapFill = Color(0xFF12161E).copy(alpha = 0.28f),
        appScrim = Color(0xFF070A10).copy(alpha = 0.88f),
        screenScrim = Color(0xFF070A10).copy(alpha = 0.48f),
        sheetFill = Color(0xFF12161E).copy(alpha = 0.96f),
        settingsFill = Color(0xFF12161E).copy(alpha = 0.74f),
        tabScrim = Color.Black.copy(alpha = 0.35f),
        chipFill = Color.White.copy(alpha = 0.08f),
        chipActive = Color.White.copy(alpha = 0.24f),
        ink = Color(0xFFFFFFFF),
        inkSecondary = Color(0xFFC7D2E0),
        accent = Color(0xFF38BDF8),
        onAccent = Color(0xFF04121D),
        error = Color(0xFFFF8A80),
        rimColors = listOf(
            Color.White.copy(alpha = 0.34f),
            Color.Transparent,
            Color.White.copy(alpha = 0.06f),
        ),
        rimFlash = Color.White.copy(alpha = 0.55f),
        topHighlight = Color.White.copy(alpha = 0.14f),
        shadowColor = Color.Black.copy(alpha = 0.38f),
        shadowOffsetY = 12.dp,
        shadowBlur = 28.dp,
    )

    val Light = SpatialTokens(
        dark = false,
        fill = Color.White.copy(alpha = 0.24f),
        orbiterFill = Color.White.copy(alpha = 0.32f),
        navCardFill = Color.White.copy(alpha = 0.24f),
        mapFill = Color.White.copy(alpha = 0.16f),
        appScrim = Color(0xFFF2F8FD).copy(alpha = 0.90f),
        screenScrim = Color(0xFFF2F8FD).copy(alpha = 0.55f),
        sheetFill = Color(0xFFF2F8FD).copy(alpha = 0.96f),
        settingsFill = Color.White.copy(alpha = 0.66f),
        tabScrim = Color.White.copy(alpha = 0.25f),
        chipFill = Color.White.copy(alpha = 0.40f),
        chipActive = Color.White.copy(alpha = 0.65f),
        ink = Color(0xFF0B1220),
        inkSecondary = Color(0xFF334155),
        accent = Color(0xFF0A6EA8),
        onAccent = Color(0xFFFFFFFF),
        error = Color(0xFFB3261E),
        rimColors = listOf(
            Color.White.copy(alpha = 0.65f),
            Color.Transparent,
            Color.White.copy(alpha = 0.14f),
        ),
        rimFlash = Color.White.copy(alpha = 0.72f),
        topHighlight = Color.White.copy(alpha = 0.52f),
        shadowColor = Color.Black.copy(alpha = 0.18f),
        shadowOffsetY = 8.dp,
        shadowBlur = 20.dp,
    )

    private val TintedMatte = Tinted.copy(
        fill = Color(0xFF12161E).copy(alpha = 0.82f),
        orbiterFill = Color(0xFF12161E).copy(alpha = 0.88f),
        navCardFill = Color(0xFF12161E).copy(alpha = 0.84f),
        mapFill = Color(0xFF12161E).copy(alpha = 0.52f),
        appScrim = Color(0xFF070A10).copy(alpha = 0.94f),
        screenScrim = Color(0xFF070A10).copy(alpha = 0.64f),
        sheetFill = Color(0xFF12161E).copy(alpha = 0.98f),
        settingsFill = Color(0xFF12161E).copy(alpha = 0.90f),
        tabScrim = Color.Black.copy(alpha = 0.43f),
        chipFill = Color.White.copy(alpha = 0.14f),
        chipActive = Color.White.copy(alpha = 0.34f),
        rimColors = listOf(
            Color.White.copy(alpha = 0.46f),
            Color.Transparent,
            Color.White.copy(alpha = 0.10f),
        ),
        rimFlash = Color.White.copy(alpha = 0.45f),
        topHighlight = Color.White.copy(alpha = 0.08f),
        shadowColor = Color.Black.copy(alpha = 0.42f),
        shadowOffsetY = 10.dp,
        shadowBlur = 32.dp,
        frost = 1f,
    )

    private val LightMatte = Light.copy(
        fill = Color.White.copy(alpha = 0.68f),
        orbiterFill = Color.White.copy(alpha = 0.78f),
        // Clear base is 0.24; matte target 0.68 (linear midpoint 0.46) to keep f=0 identical.
        navCardFill = Color.White.copy(alpha = 0.68f),
        mapFill = Color.White.copy(alpha = 0.54f),
        appScrim = Color(0xFFF2F8FD).copy(alpha = 0.94f),
        screenScrim = Color(0xFFF2F8FD).copy(alpha = 0.73f),
        sheetFill = Color(0xFFF2F8FD).copy(alpha = 0.98f),
        settingsFill = Color.White.copy(alpha = 0.82f),
        tabScrim = Color.White.copy(alpha = 0.33f),
        chipFill = Color.White.copy(alpha = 0.76f),
        chipActive = Color.White.copy(alpha = 0.90f),
        rimColors = listOf(
            Color.White.copy(alpha = 0.76f),
            Color.Transparent,
            Color.White.copy(alpha = 0.22f),
        ),
        rimFlash = Color.White.copy(alpha = 0.60f),
        topHighlight = Color.White.copy(alpha = 0.30f),
        shadowColor = Color.Black.copy(alpha = 0.24f),
        shadowOffsetY = 6.dp,
        shadowBlur = 24.dp,
        frost = 1f,
    )

    /** Linear Clear↔Matte interpolation; frost = 0 returns the existing Tinted/Light object. */
    fun forMode(dark: Boolean, frost: Float = 0f): SpatialTokens {
        val t = frost.coerceIn(0f, 1f)
        val base = if (dark) Tinted else Light
        if (t <= 0f) return base
        val matte = if (dark) TintedMatte else LightMatte
        if (t >= 1f) return matte
        return lerpTokens(base, matte, t)
    }
}

private fun lerpColor(a: Color, b: Color, t: Float): Color = Color(
    red = a.red + (b.red - a.red) * t,
    green = a.green + (b.green - a.green) * t,
    blue = a.blue + (b.blue - a.blue) * t,
    alpha = a.alpha + (b.alpha - a.alpha) * t,
)

private fun lerpTokens(a: SpatialTokens, b: SpatialTokens, t: Float): SpatialTokens = SpatialTokens(
    dark = a.dark,
    fill = lerpColor(a.fill, b.fill, t),
    orbiterFill = lerpColor(a.orbiterFill, b.orbiterFill, t),
    navCardFill = lerpColor(a.navCardFill, b.navCardFill, t),
    mapFill = lerpColor(a.mapFill, b.mapFill, t),
    appScrim = lerpColor(a.appScrim, b.appScrim, t),
    screenScrim = lerpColor(a.screenScrim, b.screenScrim, t),
    sheetFill = lerpColor(a.sheetFill, b.sheetFill, t),
    settingsFill = lerpColor(a.settingsFill, b.settingsFill, t),
    tabScrim = lerpColor(a.tabScrim, b.tabScrim, t),
    chipFill = lerpColor(a.chipFill, b.chipFill, t),
    chipActive = lerpColor(a.chipActive, b.chipActive, t),
    ink = a.ink,
    inkSecondary = a.inkSecondary,
    accent = a.accent,
    onAccent = a.onAccent,
    error = a.error,
    rimColors = a.rimColors.indices.map { lerpColor(a.rimColors[it], b.rimColors[it], t) },
    rimFlash = lerpColor(a.rimFlash, b.rimFlash, t),
    topHighlight = lerpColor(a.topHighlight, b.topHighlight, t),
    shadowColor = lerpColor(a.shadowColor, b.shadowColor, t),
    shadowOffsetY = (a.shadowOffsetY.value + (b.shadowOffsetY.value - a.shadowOffsetY.value) * t).dp,
    shadowBlur = (a.shadowBlur.value + (b.shadowBlur.value - a.shadowBlur.value) * t).dp,
    radiusOuter = a.radiusOuter,
    radiusInner = a.radiusInner,
    radiusPill = a.radiusPill,
    blurRadius = a.blurRadius,
    frost = t,
)

/**
 * Liquid Glass surface: translucent tint, low-res backdrop sampling matched to this card's
 * bounds, specular rim, top highlight and soft shadow. A lightweight snapshot sample replaces
 * real-time blur (no Haze dependency, works from API 29; the low-res map + FilterQuality.Low
 * provides the frosted look, with the tint fill keeping text legible on older APIs).
 *
 * When [onClick] is provided the surface provides press scale + rim flash feedback with no
 * Material ripple. Never use this around a SurfaceView (embedded app slots stay opaque).
 */
@Composable
fun Modifier.liquidGlass(
    tokens: SpatialTokens,
    shape: Shape = RoundedCornerShape(tokens.radiusOuter),
    backdrop: SpatialMapState? = null,
    fill: Color = tokens.fill,
    onClick: (() -> Unit)? = null,
    onClickLabel: String? = null,
    enabled: Boolean = true,
    pressScale: Float = 0.95f,
    drawShadow: Boolean = true,
    sharedInteractionSource: MutableInteractionSource? = null,
    showHighlight: Boolean = true,
): Modifier {
    val fallbackInteraction = remember { MutableInteractionSource() }
    val interaction = sharedInteractionSource ?: fallbackInteraction
    val pressed by interaction.collectIsPressedAsState()
    val interactive = onClick != null || sharedInteractionSource != null
    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled && interactive) pressScale else 1f,
        animationSpec = tween(durationMillis = 90),
        label = "spatialGlassPress",
    )
    val bounds = remember { mutableStateOf(Rect.Zero) }
    val cache = remember { GlassDrawCache() }
    var modifier: Modifier = this.onGloballyPositioned { coords ->
        bounds.value = coords.boundsInRoot()
    }
    modifier = modifier.graphicsLayer {
        scaleX = scale
        scaleY = scale
    }
    if (drawShadow) {
        modifier = modifier.drawBehind { drawGlassShadow(tokens, shape, cache) }
    }
    if (onClick != null) {
        modifier = modifier.clickable(
            interactionSource = interaction,
            indication = null,
            enabled = enabled,
            role = Role.Button,
            onClickLabel = onClickLabel,
            onClick = onClick,
        )
    }
    return modifier
        .clip(shape)
        .drawBehind {
            drawGlassContent(tokens, shape, backdrop, bounds.value, fill, pressed && interactive, showHighlight, cache)
        }
}

/** Glass pill chip. Active chips use the brighter glass fill; [accent] fills with the theme accent. */
@Composable
fun Modifier.spatialChip(
    tokens: SpatialTokens,
    backdrop: SpatialMapState? = null,
    active: Boolean = false,
    accent: Boolean = false,
    enabled: Boolean = true,
    onClick: () -> Unit,
): Modifier = liquidGlass(
    tokens = tokens,
    shape = RoundedCornerShape(999.dp),
    backdrop = backdrop,
    fill = when {
        accent -> tokens.accent
        active -> tokens.chipActive
        else -> tokens.chipFill
    },
    onClick = onClick,
    enabled = enabled,
    pressScale = 0.94f,
    drawShadow = false,
    showHighlight = !accent,
)

/**
 * Per-surface draw cache: reuses the shape Path, shadow Paint/BlurMaskFilter, gradients and
 * Stroke objects across frames instead of allocating them on every draw. Keyed on shape/size/
 * density (and token colors) so a resized or retinted surface rebuilds only what changed.
 */
private class GlassDrawCache {
    private var cachedShape: Shape? = null
    private var cachedSize = Size.Zero
    private var cachedLayoutDirection: LayoutDirection? = null
    private var cachedDensity = Float.NaN
    private var cachedFontScale = Float.NaN
    private val path = Path()

    private val shadowPaint = Paint()
    private var shadowBlurPx = Float.NaN
    private var shadowColor: Color = Color.Unspecified

    private var topHighlightKey: Any? = null
    private var topHighlightBrush: Brush? = null
    private var rimBrushKey: Any? = null
    private var rimBrush: Brush? = null
    private var rimStrokeWidth = Float.NaN
    private var rimStroke: Stroke? = null
    private var flashStrokeWidth = Float.NaN
    private var flashStroke: Stroke? = null

    fun pathFor(shape: Shape, size: Size, layoutDirection: LayoutDirection, density: Density): Path {
        if (shape == cachedShape && size == cachedSize && layoutDirection == cachedLayoutDirection &&
            density.density == cachedDensity && density.fontScale == cachedFontScale
        ) {
            return path
        }
        cachedShape = shape
        cachedSize = size
        cachedLayoutDirection = layoutDirection
        cachedDensity = density.density
        cachedFontScale = density.fontScale
        path.reset()
        when (val outline = shape.createOutline(size, layoutDirection, density)) {
            is Outline.Rounded -> path.addRoundRect(outline.roundRect)
            is Outline.Rectangle -> path.addRect(outline.rect)
            is Outline.Generic -> path.addPath(outline.path)
            else -> Unit
        }
        return path
    }

    fun shadowPaint(color: Color, blurPx: Float): Paint {
        if (blurPx != shadowBlurPx) {
            (shadowPaint as? AndroidPaint)?.asFrameworkPaint()?.maskFilter =
                BlurMaskFilter(blurPx, BlurMaskFilter.Blur.NORMAL)
            shadowBlurPx = blurPx
        }
        if (color != shadowColor) {
            shadowPaint.color = color
            shadowColor = color
        }
        return shadowPaint
    }

    fun topHighlight(sizeHeight: Float, highlight: Color): Brush? {
        if (sizeHeight <= 1f) return null
        val key = Pair(sizeHeight, highlight)
        if (key != topHighlightKey) {
            topHighlightBrush = Brush.verticalGradient(
                colors = listOf(highlight, Color.Transparent),
                startY = 0f,
                endY = (sizeHeight * 0.45f).coerceAtLeast(1f),
            )
            topHighlightKey = key
        }
        return topHighlightBrush
    }

    fun rimBrush(width: Float, height: Float, colors: List<Color>): Brush {
        val endX = width.coerceAtLeast(1f)
        val endY = height.coerceAtLeast(1f)
        val key = Triple(endX, endY, colors)
        if (key != rimBrushKey) {
            rimBrush = Brush.linearGradient(
                0f to colors[0],
                0.45f to colors[1],
                1f to colors[2],
                start = Offset(0f, 0f),
                end = Offset(endX, endY),
            )
            rimBrushKey = key
        }
        return rimBrush!!
    }

    fun strokeFor(widthPx: Float, flash: Boolean): Stroke = if (flash) {
        if (widthPx != flashStrokeWidth) {
            flashStroke = Stroke(width = widthPx, cap = StrokeCap.Round)
            flashStrokeWidth = widthPx
        }
        flashStroke!!
    } else {
        if (widthPx != rimStrokeWidth) {
            rimStroke = Stroke(width = widthPx, cap = StrokeCap.Round)
            rimStrokeWidth = widthPx
        }
        rimStroke!!
    }
}

private fun DrawScope.drawGlassShadow(tokens: SpatialTokens, shape: Shape, cache: GlassDrawCache) {
    val path = cache.pathFor(shape, size, layoutDirection, this)
    val offsetY = tokens.shadowOffsetY.toPx()
    val blur = tokens.shadowBlur.toPx()
    val paint = cache.shadowPaint(tokens.shadowColor, blur)
    drawIntoCanvas { canvas ->
        canvas.save()
        canvas.translate(0f, offsetY)
        canvas.drawPath(path, paint)
        canvas.restore()
    }
}

private fun DrawScope.drawGlassContent(
    tokens: SpatialTokens,
    shape: Shape,
    backdrop: SpatialMapState?,
    bounds: Rect,
    fill: Color,
    pressed: Boolean,
    showHighlight: Boolean,
    cache: GlassDrawCache,
) {
    // 1. Low-res map snapshot sample matching the card's rectangle in root coordinates.
    val image = backdrop?.glassSnapshot ?: backdrop?.snapshot
    val root = backdrop?.rootBounds
    if (image != null && root != null && root.width > 0f && root.height > 0f &&
        bounds.width > 0f && bounds.height > 0f
    ) {
        // Match SpatialMapBackdrop's ContentScale.Crop geometry exactly (both landscape and portrait).
        val mapping = spatialCropMapping(root.width, root.height, image.width, image.height)
        val relLeft = bounds.left - root.left
        val relTop = bounds.top - root.top
        val relRight = bounds.right - root.left
        val relBottom = bounds.bottom - root.top
        val x0 = ((relLeft - mapping.offsetX) / mapping.scale).coerceIn(0f, (image.width - 1).toFloat())
        val y0 = ((relTop - mapping.offsetY) / mapping.scale).coerceIn(0f, (image.height - 1).toFloat())
        val x1 = ((relRight - mapping.offsetX) / mapping.scale).coerceIn(x0 + 1f, image.width.toFloat())
        val y1 = ((relBottom - mapping.offsetY) / mapping.scale).coerceIn(y0 + 1f, image.height.toFloat())
        val srcOffset = IntOffset(x0.toInt(), y0.toInt())
        val srcSize = IntSize(
            (x1 - x0).roundToInt().coerceAtLeast(1).coerceAtMost(image.width - srcOffset.x),
            (y1 - y0).roundToInt().coerceAtLeast(1).coerceAtMost(image.height - srcOffset.y),
        )
        drawImage(
            image = image,
            srcOffset = srcOffset,
            srcSize = srcSize,
            dstOffset = IntOffset.Zero,
            dstSize = IntSize(
                size.width.roundToInt().coerceAtLeast(1),
                size.height.roundToInt().coerceAtLeast(1),
            ),
            alpha = 1f,
            filterQuality = FilterQuality.Low,
        )
    }
    // 2. Translucent tint fill.
    drawRect(fill)
    // 3. Inner top highlight (skipped on accent fills so white text keeps its contrast).
    if (showHighlight) {
        cache.topHighlight(size.height, tokens.topHighlight)?.let { drawRect(it) }
    }
    // 4. 1dp specular rim (2dp stroke, outer half clipped by the glass shape) + press flash.
    val path = cache.pathFor(shape, size, layoutDirection, this)
    val rim = cache.rimBrush(width = size.width, height = size.height, colors = tokens.rimColors)
    val strokeWidth = 2.dp.toPx()
    drawPath(path, rim, style = cache.strokeFor(strokeWidth, flash = false))
    if (pressed) {
        drawPath(path, tokens.rimFlash, style = cache.strokeFor(strokeWidth + 1.dp.toPx(), flash = true))
    }
}
