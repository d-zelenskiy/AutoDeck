package dev.caraalink.ui.theme.spatial

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color as AColor
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint as APaint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.Shader
import android.os.SystemClock
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect as ComposeRect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.roundToInt

/** Maneuver family of the active route, mapped from a navigation app's maneuver type by the shell. */
enum class SpatialTurn {
    STRAIGHT, LEFT, SLIGHT_LEFT, SHARP_LEFT, RIGHT, SLIGHT_RIGHT, SHARP_RIGHT,
    U_TURN, ROUNDABOUT, MERGE_LEFT, MERGE_RIGHT, DESTINATION,
}

/** Neutral route input: active only while a real navigation session or phone guidance is present. */
data class SpatialRoute(
    val active: Boolean = false,
    val turn: SpatialTurn = SpatialTurn.STRAIGHT,
)

/** Neutral drive input: real GPS speed/bearing/fix only; absent data never fabricates motion. */
data class SpatialDrive(
    val speedKmh: Float? = null,
    val bearingDeg: Float? = null,
    val hasFix: Boolean = false,
)

/** ContentScale.Crop geometry shared by SpatialMapBackdrop and liquid-glass sampling. */
internal data class SpatialCropMapping(
    val scale: Float,
    val offsetX: Float,
    val offsetY: Float,
)

internal fun spatialCropMapping(
    rootWidth: Float,
    rootHeight: Float,
    imageWidth: Int,
    imageHeight: Int,
): SpatialCropMapping {
    val imgW = imageWidth.coerceAtLeast(1).toFloat()
    val imgH = imageHeight.coerceAtLeast(1).toFloat()
    val rootW = rootWidth.coerceAtLeast(1f)
    val rootH = rootHeight.coerceAtLeast(1f)
    val scale = maxOf(rootW / imgW, rootH / imgH)
    return SpatialCropMapping(
        scale = scale,
        offsetX = (rootW - imgW * scale) / 2f,
        offsetY = (rootH - imgH * scale) / 2f,
    )
}

/**
 * Shared Spatial Glass backdrop state: the low-res ambient depth-field image plus its root
 * bounds. Glass surfaces sample [glassSnapshot] (a frosted mip when frost > 0, else [snapshot]).
 */
class SpatialMapState {
    var snapshot by mutableStateOf<ImageBitmap?>(null)
    var glassSnapshot by mutableStateOf<ImageBitmap?>(null)
    var rootBounds by mutableStateOf(ComposeRect.Zero)
    var hasGps by mutableStateOf(false)
    var navActive by mutableStateOf(false)
    var bearingDeg: Float? = null
    var speedKmh: Float? = null
}

private data class SpatialInputKey(
    val routeActive: Boolean,
    val turn: SpatialTurn,
    val speedKmh: Float?,
    val bearingDeg: Float?,
    val hasFix: Boolean,
    val dark: Boolean,
    val frost: Float,
)

private fun inputKey(route: SpatialRoute, drive: SpatialDrive, dark: Boolean, frost: Float): SpatialInputKey {
    val hasFix = drive.hasFix
    return SpatialInputKey(
        routeActive = route.active,
        turn = route.turn,
        // Ignore raw speed/bearing while there is no GPS fix: stale/irrelevant values must not
        // wake the renderer from its idle suspension.
        speedKmh = if (hasFix) drive.speedKmh else null,
        bearingDeg = if (hasFix) drive.bearingDeg else null,
        hasFix = hasFix,
        dark = dark,
        frost = frost.coerceIn(0f, 1f),
    )
}

/** Target frame intervals: 30 fps normal, 24 fps adaptive fallback. */
private const val FRAME_NANOS_30 = 33_333_333L
private const val FRAME_NANOS_24 = 41_666_667L

/**
 * Ambient Depth Field backdrop: real GPS speed/bearing drive smooth grid motion and the ego
 * marker; [route] drives the route ribbon only when a real navigation session is active.
 * Idle renders one static frame and suspends until an input changes; moving renders at 30 fps
 * (24 fps adaptive fallback) and frost changes only rebuild the shared glass mip.
 */
@Composable
fun rememberSpatialMapState(
    route: SpatialRoute,
    drive: SpatialDrive,
    dark: Boolean,
    frost: Float = 0f,
): SpatialMapState {
    val state = remember { SpatialMapState() }
    val renderer = remember { SpatialMapRenderer() }
    val currentRoute = rememberUpdatedState(route)
    val currentDrive = rememberUpdatedState(drive)
    val currentDark = rememberUpdatedState(dark)
    val currentFrost = rememberUpdatedState(frost)

    LaunchedEffect(Unit) {
        val frameDurations = FloatArray(20)
        var durationIndex = 0
        var durationCount = 0
        var wake = true
        var wasActive = false
        while (isActive) {
            val routeNow = currentRoute.value
            val driveNow = currentDrive.value
            val darkNow = currentDark.value
            val frostNow = currentFrost.value.coerceIn(0f, 1f)
            val fromIdle = wake
            val frameStart = SystemClock.elapsedRealtimeNanos()
            val activeNow = withContext(Dispatchers.Default) {
                renderer.renderFrame(
                    nowNanos = frameStart,
                    resetClock = wake,
                    continuous = !fromIdle,
                    dark = darkNow,
                    frost = frostNow,
                    hasGps = driveNow.hasFix,
                    speedKmh = driveNow.speedKmh,
                    bearingDeg = driveNow.bearingDeg,
                    routeActive = routeNow.active,
                    turn = routeNow.turn,
                )
            }
            state.hasGps = driveNow.hasFix
            state.navActive = routeNow.active
            state.bearingDeg = driveNow.bearingDeg
            state.speedKmh = driveNow.speedKmh
            // Publish both images together; the renderer guarantees the glass image is never
            // stale when the loop is about to suspend (final/idle frames flush the mip).
            renderer.frameImage?.let { state.snapshot = it }
            renderer.glassImage?.let { state.glassSnapshot = it }
            // Measure render + publish/copy together; adaptive fallback sees real frame cost.
            val frameEnd = SystemClock.elapsedRealtimeNanos()
            val durationMs = (frameEnd - frameStart) / 1_000_000f

            if (activeNow) {
                // Start a fresh timing window when entering active; stale idle/spike samples
                // must not pin the fallback 24 fps interval after becoming active again.
                if (!wasActive) {
                    durationIndex = 0
                    durationCount = 0
                }
                frameDurations[durationIndex] = durationMs
                durationIndex = (durationIndex + 1) % frameDurations.size
                if (durationCount < frameDurations.size) durationCount++
                var over12 = 0
                for (i in 0 until durationCount) if (frameDurations[i] > 12f) over12++
                val interval = if (durationCount >= 10 && over12 >= 2) FRAME_NANOS_24 else FRAME_NANOS_30
                val nextFrame = frameStart + interval
                val now = SystemClock.elapsedRealtimeNanos()
                if (nextFrame > now) delay(((nextFrame - now) / 1_000_000L).coerceAtLeast(0L))
                wake = false
            } else {
                wake = true
                val key = inputKey(routeNow, driveNow, darkNow, frostNow)
                snapshotFlow {
                    inputKey(
                        currentRoute.value,
                        currentDrive.value,
                        currentDark.value,
                        currentFrost.value.coerceIn(0f, 1f),
                    )
                }.first { it != key }
            }
            wasActive = activeNow
        }
    }
    return state
}

@Composable
fun SpatialMapBackdrop(
    state: SpatialMapState,
    dark: Boolean,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier.onGloballyPositioned { coords ->
            state.rootBounds = coords.boundsInRoot()
        },
    ) {
        val image = state.snapshot
        if (image != null) {
            Image(
                bitmap = image,
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
                filterQuality = FilterQuality.Low,
            )
        } else {
            Box(
                Modifier.fillMaxSize().background(
                    if (dark) {
                        Brush.verticalGradient(listOf(AColor.parseColor("#0A1424").toCompose(), AColor.parseColor("#070A10").toCompose()))
                    } else {
                        Brush.verticalGradient(listOf(AColor.parseColor("#F2F9FF").toCompose(), AColor.parseColor("#CFE5F7").toCompose()))
                    },
                ),
            )
        }
    }
}

private fun Int.toCompose() = androidx.compose.ui.graphics.Color(this)

private const val MAP_W = 512
private const val MAP_H = 288
private const val HORIZON_FRAC = 0.36f
private const val START_KMH = 0.8f
private const val FADE_FULL_KMH = 2.5f
private const val SPEED_TAU_S = 0.35f
private const val BEARING_TAU_S = 0.45f
private const val RUNG_METERS = 12f
private const val ROUTE_FADE_S = 0.25f
private const val BEND_EASE_S = 0.45f

// Renderer implementation is appended below.

/**
 * Triple-buffered 512x288 Ambient Depth Field renderer. Renders on Dispatchers.Default, owns
 * time-based motion smoothing, pre-renders static sky/ground/glow/haze per mode, preallocates
 * all Paints/Paths/shaders/bitmaps, and maintains one shared frosted mip triple for glass sampling.
 *
 * Three buffers per stream are enough at 30 fps: each frame writes a buffer different from the
 * last two published ones, so the currently displayed buffer and the one before it are never
 * mutated; a published frame only becomes writable again after two newer frames have been
 * produced (~67 ms at 30 fps), comfortably past one Compose/RenderThread frame.
 */
private class SpatialMapRenderer {
    private val egoX = MAP_W * 0.5f
    private val egoY = MAP_H * 0.84f

    private val bitmaps = Array(3) { Bitmap.createBitmap(MAP_W, MAP_H, Bitmap.Config.ARGB_8888) }
    private val canvases = Array(3) { Canvas(bitmaps[it]) }
    private val images = Array(3) { bitmaps[it].asImageBitmap() }
    private var baseWrite = 0
    private var lastBasePublished = -1
    private var prevBasePublished = -1
    private var glassContentDirty = false

    private val staticBitmap = Bitmap.createBitmap(MAP_W, MAP_H, Bitmap.Config.ARGB_8888)
    private val staticCanvas = Canvas(staticBitmap)
    private val fillPaint = APaint(APaint.ANTI_ALIAS_FLAG)
    private val strokePaint = APaint(APaint.ANTI_ALIAS_FLAG).apply {
        style = APaint.Style.STROKE
        strokeCap = APaint.Cap.ROUND
        strokeJoin = APaint.Join.ROUND
    }
    private val routePath = Path()
    private val egoArrowPath = Path().apply {
        moveTo(egoX, egoY - 13f)
        lineTo(egoX + 8.8f, egoY + 9.6f)
        lineTo(egoX, egoY + 4.6f)
        lineTo(egoX - 8.8f, egoY + 9.6f)
        close()
    }

    private var modeDark: Boolean? = null
    private var gridShader: Shader? = null
    private var railShader: Shader? = null
    private var vignetteShader: Shader? = null
    private var egoHaloShader: Shader? = null
    private var gridColor = 0
    private var accentColor = 0
    private var markerFillColor = 0
    private var markerOutlineColor = 0
    private var rungLowAlpha = 0f
    private var rungHighAlpha = 0f
    private var routeGlowAlpha = 0f
    private var routeMainAlpha = 0f
    private var routeCoreAlpha = 0f

    /** Shared frosted glass mip triple, reallocated only when frost level changes. */
    private var mipLevel = -1
    private var mipBitmaps: Array<Bitmap>? = null
    private var mipCanvases: Array<Canvas>? = null
    private var mipImages: Array<ImageBitmap>? = null
    private var mipDst: Rect? = null
    private var mipWrite = 0
    private var lastMipPublished = -1
    private var prevMipPublished = -1
    private var glassPublishCounter = 0
    private val mipPaint = APaint(APaint.ANTI_ALIAS_FLAG or APaint.FILTER_BITMAP_FLAG).apply {
        colorFilter = ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(1f - 0.28f) })
    }

    var frameImage: ImageBitmap? = null
        private set
    var glassImage: ImageBitmap? = null
        private set

    // Motion/animation state (monotonic time).
    private var lastNowNanos = 0L
    private var smoothedSpeedKmh = 0f
    private var moving = false
    private var travelPhase = 0f
    private var smoothedBearing: Float? = null
    private var routeAlpha = 0f
    private var routeBend = 0f
    private var routeBendStart = 0f
    private var routeBendTarget = 0f
    private var routeBendElapsed = BEND_EASE_S

    fun renderFrame(
        nowNanos: Long,
        resetClock: Boolean,
        continuous: Boolean,
        dark: Boolean,
        frost: Float,
        hasGps: Boolean,
        speedKmh: Float?,
        bearingDeg: Float?,
        routeActive: Boolean,
        turn: SpatialTurn,
    ): Boolean {
        if (modeDark != dark) applyMode(dark)
        val dt = if (resetClock || lastNowNanos == 0L) {
            0f
        } else {
            ((nowNanos - lastNowNanos) / 1_000_000_000.0).toFloat().coerceIn(0f, 0.1f)
        }
        lastNowNanos = nowNanos

        // Speed smoothing (tau 0.35 s), start > 0.8 km/h, fade in 0.8–2.5 km/h, stop <= 0.8.
        val targetSpeed = if (hasGps) (speedKmh ?: 0f).coerceAtLeast(0f) else 0f
        if (dt > 0f) {
            val factor = 1f - exp(-dt / SPEED_TAU_S)
            smoothedSpeedKmh += (targetSpeed - smoothedSpeedKmh) * factor
        }
        if (abs(targetSpeed - smoothedSpeedKmh) < 0.05f) smoothedSpeedKmh = targetSpeed
        if (!hasGps) {
            moving = false
        } else if (!moving) {
            if (smoothedSpeedKmh > START_KMH) moving = true
        } else if (smoothedSpeedKmh <= START_KMH) {
            moving = false
        }
        // When stopped and the target is at/below the start threshold no visual motion is
        // possible: snap the smoothed speed so parked GPS noise cannot keep the loop awake.
        if (!moving && targetSpeed <= START_KMH) {
            smoothedSpeedKmh = targetSpeed
        }
        val speedSettling = abs(targetSpeed - smoothedSpeedKmh) > 0.05f
        // Smoothing is only a visual reason to render while starting from rest above the
        // threshold or while already moving; sub-threshold noise draws identical frames.
        val startSettling = !moving && hasGps && targetSpeed > START_KMH && speedSettling
        val motionGain = if (moving) {
            ((smoothedSpeedKmh - START_KMH) / (FADE_FULL_KMH - START_KMH)).coerceIn(0f, 1f)
        } else {
            0f
        }
        val effectiveMps = if (moving) (smoothedSpeedKmh / 3.6f) * motionGain else 0f
        if (dt > 0f && effectiveMps > 0f) {
            travelPhase += effectiveMps * dt / RUNG_METERS
            travelPhase -= floor(travelPhase)
        }
        val motionActive = moving && (effectiveMps > 0.0005f || speedSettling)

        // Bearing shortest-arc smoothing (tau 0.45 s), wrap-safe.
        val rawBearing = if (hasGps) bearingDeg else null
        if (rawBearing == null) smoothedBearing = null
        var bearingSettling = false
        if (rawBearing != null) {
            val norm = normalizeDeg(rawBearing)
            val prev = smoothedBearing
            if (prev == null) {
                smoothedBearing = norm
            } else {
                val delta = shortestDelta(norm, prev)
                val factor = if (dt > 0f) 1f - exp(-dt / BEARING_TAU_S) else 0f
                val remaining = delta * (1f - factor)
                if (abs(remaining) <= 0.08f) {
                    smoothedBearing = norm
                } else {
                    smoothedBearing = normalizeDeg(prev + delta * factor)
                    bearingSettling = true
                }
            }
        }

        // Route alpha fade 250 ms and bend easing 450 ms (FastOutSlowInEasing).
        val targetRouteAlpha = if (routeActive) 1f else 0f
        if (dt > 0f && routeAlpha != targetRouteAlpha) {
            val step = dt / ROUTE_FADE_S
            routeAlpha = if (routeAlpha < targetRouteAlpha) minOf(targetRouteAlpha, routeAlpha + step)
            else maxOf(targetRouteAlpha, routeAlpha - step)
        }
        val routeAnimating = routeAlpha != targetRouteAlpha
        val bendTarget = routeBendFor(turn)
        if (bendTarget != routeBendTarget) {
            routeBendStart = routeBend
            routeBendTarget = bendTarget
            routeBendElapsed = 0f
        }
        if (routeBendElapsed < BEND_EASE_S) {
            if (dt > 0f) routeBendElapsed = (routeBendElapsed + dt).coerceAtMost(BEND_EASE_S)
            val eased = FastOutSlowInEasing.transform(routeBendElapsed / BEND_EASE_S)
            routeBend = routeBendStart + (routeBendTarget - routeBendStart) * eased
        }
        val bendAnimating = routeBendElapsed < BEND_EASE_S

        val gridBearingPhase = (smoothedBearing ?: 0f) / 360f * motionGain
        val stillActive = motionActive || startSettling || routeAnimating || bendAnimating || bearingSettling

        // Pick a triple-buffer slot that is neither the last nor the second-to-last published
        // frame, so the buffer Compose/RenderThread may still be drawing is never mutated.
        val index = chooseBuffer(lastBasePublished, prevBasePublished, baseWrite)
        baseWrite = (index + 1) % 3
        val cv = canvases[index]
        drawFrame(cv, gridBearingPhase, hasGps, rawBearing != null)
        prevBasePublished = lastBasePublished
        lastBasePublished = index
        val baseBitmap = bitmaps[index]
        val baseImage = images[index]
        frameImage = baseImage
        // Throttle the heavy frosted mip only during consecutive active motion frames; idle
        // one-shot renders and the final frame before sleeping always publish fresh glass.
        updateGlass(
            frost = frost,
            baseBitmap = baseBitmap,
            baseImage = baseImage,
            allowThrottle = continuous && stillActive && moving,
            forcePublish = !stillActive,
        )
        return stillActive
    }

    private fun chooseBuffer(last: Int, prev: Int, hint: Int): Int {
        var idx = hint % 3
        repeat(3) {
            if (idx != last && idx != prev) return idx
            idx = (idx + 1) % 3
        }
        return hint % 3
    }

    private fun updateGlass(
        frost: Float,
        baseBitmap: Bitmap,
        baseImage: ImageBitmap,
        allowThrottle: Boolean,
        forcePublish: Boolean,
    ) {
        val level = if (frost <= 0f) 0 else (frost * 4f).roundToInt().coerceIn(1, 4)
        var levelChanged = false
        if (level != mipLevel) {
            mipLevel = level
            levelChanged = true
            glassPublishCounter = 0
            if (level == 0) {
                mipBitmaps = null
                mipCanvases = null
                mipImages = null
                mipDst = null
                lastMipPublished = -1
                prevMipPublished = -1
            } else {
                val mw: Int
                val mh: Int
                when (level) {
                    1 -> { mw = 256; mh = 144 }
                    2 -> { mw = 160; mh = 90 }
                    3 -> { mw = 96; mh = 54 }
                    else -> { mw = 64; mh = 36 }
                }
                val bitmaps = Array(3) { Bitmap.createBitmap(mw, mh, Bitmap.Config.ARGB_8888) }
                mipBitmaps = bitmaps
                mipCanvases = Array(3) { Canvas(bitmaps[it]) }
                mipImages = Array(3) { bitmaps[it].asImageBitmap() }
                mipDst = Rect(0, 0, mw, mh)
                mipWrite = 0
                lastMipPublished = -1
                prevMipPublished = -1
            }
        }
        if (level == 0) {
            glassImage = baseImage
            glassContentDirty = false
            glassPublishCounter = 0
            return
        }
        val mipCanvases = mipCanvases ?: return
        val mipImages = mipImages ?: return
        val dst = mipDst ?: return
        // Only throttle during continuous active motion for the expensive frost levels; any
        // level change, mode/content change, idle wake or final resting frame publishes now.
        val throttle = allowThrottle && !forcePublish && !levelChanged && !glassContentDirty && level >= 3
        if (throttle) {
            val parity = glassPublishCounter and 1
            glassPublishCounter++
            if (parity == 1) return
        } else {
            glassPublishCounter = 0
        }
        val slot = chooseBuffer(lastMipPublished, prevMipPublished, mipWrite)
        mipWrite = (slot + 1) % 3
        mipCanvases[slot].drawBitmap(baseBitmap, null, dst, mipPaint)
        prevMipPublished = lastMipPublished
        lastMipPublished = slot
        glassImage = mipImages[slot]
        glassContentDirty = false
    }

    private fun applyMode(dark: Boolean) {
        modeDark = dark
        glassContentDirty = true
        val fw = MAP_W.toFloat()
        val fh = MAP_H.toFloat()
        val horizon = fh * HORIZON_FRAC
        staticBitmap.eraseColor(0)

        val skyColors: IntArray
        val groundColors: IntArray
        val gridColorValue: Int
        val glowColor: Int
        val glowAlpha: Float
        val hazeColor: Int
        val hazeAlpha: Float
        val gridLow: Float
        val gridHigh: Float
        val railColor: Int
        val railLow: Float
        val railHigh: Float
        val routeGlow: Float
        val routeMain: Float
        val routeCore: Float
        val haloAlpha: Float
        val markerFill: Int
        val markerOutline: Int
        val vignetteColor: Int
        val vignetteAlpha: Float
        if (dark) {
            skyColors = intArrayOf(0xFF050914.toInt(), 0xFF0E1F3A.toInt(), 0xFF1B3358.toInt())
            groundColors = intArrayOf(0xFF0B1220.toInt(), 0xFF060A12.toInt(), 0xFF04060A.toInt())
            gridColorValue = 0xFF38BDF8.toInt()
            glowColor = 0xFF38BDF8.toInt()
            glowAlpha = 0.26f
            hazeColor = 0xFF102040.toInt()
            hazeAlpha = 0.65f
            gridLow = 0.04f
            gridHigh = 0.14f
            rungLowAlpha = 0.10f
            rungHighAlpha = 0.20f
            railColor = 0xFF38BDF8.toInt()
            railLow = 0.10f
            railHigh = 0.30f
            routeGlow = 0.22f
            routeMain = 0.95f
            routeCore = 0.35f
            haloAlpha = 0.32f
            markerFill = 0xFFFFFFFF.toInt()
            markerOutline = 0xFF38BDF8.toInt()
            vignetteColor = 0xFF000000.toInt()
            vignetteAlpha = 0.55f
        } else {
            skyColors = intArrayOf(0xFFF2F9FF.toInt(), 0xFFDDEEFB.toInt(), 0xFFBFDCF3.toInt())
            groundColors = intArrayOf(0xFFCDE3F6.toInt(), 0xFFE1EFFA.toInt(), 0xFFEDF6FD.toInt())
            gridColorValue = 0xFF5E8AAE.toInt()
            glowColor = 0xFF0A6EA8.toInt()
            glowAlpha = 0.16f
            hazeColor = 0xFFDCECFA.toInt()
            hazeAlpha = 0.70f
            gridLow = 0.06f
            gridHigh = 0.18f
            rungLowAlpha = 0.10f
            rungHighAlpha = 0.22f
            railColor = 0xFF5E8AAE.toInt()
            railLow = 0.08f
            railHigh = 0.22f
            routeGlow = 0.16f
            routeMain = 0.92f
            routeCore = 0.70f
            haloAlpha = 0.28f
            markerFill = 0xFF0A6EA8.toInt()
            markerOutline = 0xFFFFFFFF.toInt()
            vignetteColor = 0xFF0B1220.toInt()
            vignetteAlpha = 0.10f
        }
        accentColor = glowColor
        gridColor = gridColorValue
        markerFillColor = markerFill
        markerOutlineColor = markerOutline
        routeGlowAlpha = routeGlow
        routeMainAlpha = routeMain
        routeCoreAlpha = routeCore

        fillPaint.style = APaint.Style.FILL
        fillPaint.shader = LinearGradient(0f, 0f, 0f, horizon, skyColors, null, Shader.TileMode.CLAMP)
        staticCanvas.drawRect(0f, 0f, fw, horizon, fillPaint)
        fillPaint.shader = LinearGradient(0f, horizon, 0f, fh, groundColors, null, Shader.TileMode.CLAMP)
        staticCanvas.drawRect(0f, horizon, fw, fh, fillPaint)
        fillPaint.shader = RadialGradient(
            fw * 0.5f, horizon, fw * 0.62f,
            intArrayOf(withAlpha(glowColor, glowAlpha), withAlpha(glowColor, 0f)),
            null, Shader.TileMode.CLAMP,
        )
        staticCanvas.drawRect(0f, horizon - fh * 0.20f, fw, horizon + fh * 0.08f, fillPaint)
        fillPaint.shader = LinearGradient(
            0f, horizon, 0f, horizon + fh * 0.26f,
            intArrayOf(withAlpha(hazeColor, hazeAlpha), withAlpha(hazeColor, 0f)),
            null, Shader.TileMode.CLAMP,
        )
        staticCanvas.drawRect(0f, horizon, fw, horizon + fh * 0.26f, fillPaint)
        fillPaint.shader = null

        gridShader = LinearGradient(
            0f, horizon, 0f, fh,
            intArrayOf(withAlpha(gridColorValue, gridLow), withAlpha(gridColorValue, gridHigh)),
            null, Shader.TileMode.CLAMP,
        )
        railShader = LinearGradient(
            0f, horizon, 0f, fh,
            intArrayOf(withAlpha(railColor, railLow), withAlpha(railColor, railHigh)),
            null, Shader.TileMode.CLAMP,
        )
        vignetteShader = RadialGradient(
            fw * 0.5f, fh * 0.52f, fw * 0.72f,
            intArrayOf(
                withAlpha(vignetteColor, 0f),
                withAlpha(vignetteColor, 0f),
                withAlpha(vignetteColor, vignetteAlpha),
            ),
            floatArrayOf(0f, 0.52f, 1f), Shader.TileMode.CLAMP,
        )
        egoHaloShader = RadialGradient(
            egoX, egoY, 24f,
            intArrayOf(withAlpha(glowColor, haloAlpha), withAlpha(glowColor, 0f)),
            null, Shader.TileMode.CLAMP,
        )
    }

    private fun drawFrame(cv: Canvas, gridBearingPhase: Float, hasGps: Boolean, hasBearing: Boolean) {
        val fw = MAP_W.toFloat()
        val fh = MAP_H.toFloat()
        val horizon = fh * HORIZON_FRAC
        val vanX = fw * 0.5f
        cv.drawBitmap(staticBitmap, 0f, 0f, null)

        // Radial perspective grid: 15 lines, fading toward the horizon.
        strokePaint.shader = gridShader
        strokePaint.strokeWidth = 0.75f
        for (i in -7..7) {
            val bottomX = vanX + (i + gridBearingPhase) * fw * 0.10f
            cv.drawLine(vanX, horizon, bottomX, fh, strokePaint)
        }

        // 10 horizontal rungs, quadratic spacing, scrolling by distance, alpha increases toward viewer.
        strokePaint.shader = null
        strokePaint.strokeWidth = 0.75f
        for (k in 0..9) {
            val t = (k + travelPhase) / 10f
            val y = horizon + (fh - horizon) * t * t
            val alpha = rungLowAlpha + (rungHighAlpha - rungLowAlpha) * t
            strokePaint.color = withAlpha(gridColor, alpha)
            cv.drawLine(0f, y, fw, y, strokePaint)
        }

        // Two faint corridor rails (no road fill).
        strokePaint.shader = railShader
        strokePaint.strokeWidth = 1.4f
        cv.drawLine(fw * 0.35f, fh, fw * 0.485f, horizon, strokePaint)
        cv.drawLine(fw * 0.65f, fh, fw * 0.515f, horizon, strokePaint)
        strokePaint.shader = null

        // Route ribbon only while a real route is active (fades 250 ms).
        if (routeAlpha > 0.01f) {
            routePath.reset()
            routePath.moveTo(vanX, fh * 0.94f)
            routePath.cubicTo(
                vanX + routeBend * fw * 0.05f, fh * 0.74f,
                vanX + routeBend * fw * 0.20f, horizon + fh * 0.20f,
                vanX + routeBend * fw * 0.07f, horizon + 2f,
            )
            strokePaint.strokeWidth = 8f
            strokePaint.color = withAlpha(accentColor, routeGlowAlpha * routeAlpha)
            cv.drawPath(routePath, strokePaint)
            strokePaint.strokeWidth = 3f
            strokePaint.color = withAlpha(accentColor, routeMainAlpha * routeAlpha)
            cv.drawPath(routePath, strokePaint)
            strokePaint.strokeWidth = 1f
            strokePaint.color = withAlpha(0xFFFFFFFF.toInt(), routeCoreAlpha * routeAlpha)
            cv.drawPath(routePath, strokePaint)
        }

        // Ego marker only with a real GPS fix; arrow only when a real bearing exists.
        if (hasGps) {
            fillPaint.style = APaint.Style.FILL
            fillPaint.shader = egoHaloShader
            cv.drawCircle(egoX, egoY, 24f, fillPaint)
            fillPaint.shader = null
            val bearing = smoothedBearing
            if (hasBearing && bearing != null) {
                cv.save()
                cv.rotate(bearing, egoX, egoY)
                fillPaint.color = markerFillColor
                cv.drawPath(egoArrowPath, fillPaint)
                strokePaint.color = markerOutlineColor
                strokePaint.strokeWidth = 2f
                cv.drawPath(egoArrowPath, strokePaint)
                cv.restore()
            } else {
                fillPaint.color = markerFillColor
                cv.drawCircle(egoX, egoY, 7f, fillPaint)
                strokePaint.color = markerOutlineColor
                strokePaint.strokeWidth = 2.4f
                cv.drawCircle(egoX, egoY, 11f, strokePaint)
            }
        }

        // Vignette (preallocated shader; radial clear centre to darkened edges).
        fillPaint.style = APaint.Style.FILL
        fillPaint.shader = vignetteShader
        cv.drawRect(0f, 0f, fw, fh, fillPaint)
        fillPaint.shader = null
        strokePaint.shader = null
    }
}


private fun routeBendFor(turn: SpatialTurn): Float = when (turn) {
    SpatialTurn.LEFT, SpatialTurn.SHARP_LEFT, SpatialTurn.MERGE_LEFT -> -1f
    SpatialTurn.SLIGHT_LEFT -> -0.55f
    SpatialTurn.RIGHT, SpatialTurn.SHARP_RIGHT, SpatialTurn.MERGE_RIGHT -> 1f
    SpatialTurn.SLIGHT_RIGHT -> 0.55f
    SpatialTurn.U_TURN, SpatialTurn.ROUNDABOUT -> 0.75f
    else -> 0f
}

private fun normalizeDeg(deg: Float): Float = ((deg % 360f) + 360f) % 360f

private fun shortestDelta(target: Float, current: Float): Float = ((target - current + 540f) % 360f) - 180f

private fun withAlpha(color: Int, alpha: Float): Int {
    val a = (alpha.coerceIn(0f, 1f) * 255f).roundToInt()
    return (color and 0x00FFFFFF) or (a shl 24)
}
