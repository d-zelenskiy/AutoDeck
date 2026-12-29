package dev.caraalink.ui.theme.spatial

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color as AColor
import android.graphics.LinearGradient
import android.graphics.Paint as APaint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sin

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
 * Shared Spatial Glass backdrop state: the low-res procedural map image plus its root bounds.
 * Glass surfaces sample the matching sub-rect of [snapshot] for the frosted look.
 */
class SpatialMapState {
    var snapshot by mutableStateOf<ImageBitmap?>(null)
    var rootBounds by mutableStateOf(Rect.Zero)
    var hasGps by mutableStateOf(false)
    var navActive by mutableStateOf(false)
    var bearingDeg: Float? = null
    var speedKmh: Float? = null
}

/**
 * Generates a stylized 3D-perspective city map into a low-res bitmap. Real GPS speed/bearing drive
 * motion and the ego arrow; [route] drives the route when a real navigation session is active.
 * Without GPS/route the static fallback city is shown (no fabricated route, POIs or speed limits).
 * Motion renders at ~9 fps only while actually moving; otherwise a frame is rendered only when the
 * visible state key changes (stationary bearing jitter is ignored), so an idle backdrop costs no
 * bitmap work. Two ARGB buffers are reused and swapped so Compose never reads a bitmap that is
 * being redrawn into.
 */
@Composable
fun rememberSpatialMapState(
    route: SpatialRoute,
    drive: SpatialDrive,
    dark: Boolean,
): SpatialMapState {
    val state = remember { SpatialMapState() }
    val renderer = remember { SpatialMapRenderer() }
    val currentRoute = rememberUpdatedState(route)
    val currentDrive = rememberUpdatedState(drive)
    val currentDark = rememberUpdatedState(dark)

    LaunchedEffect(Unit) {
        var tick = 0L
        var lastStaticKey: String? = null
        while (true) {
            val routeNow = currentRoute.value
            val driveNow = currentDrive.value
            val darkNow = currentDark.value
            val gps = driveNow.hasFix
            val navActive = routeNow.active
            val turn = routeNow.turn
            val speedBucket = ((driveNow.speedKmh ?: 0f) / 3f).roundToInt()
            val moving = speedBucket > 0 && gps
            // Ignore bearing-only jitter while stationary: the static key changes only on real state.
            val staticKey = buildString {
                append(darkNow).append('|').append(gps).append('|').append(navActive).append('|').append(turn)
                if (!moving) append('|').append(speedBucket)
            }
            val shouldRender = moving || staticKey != lastStaticKey
            if (shouldRender) {
                if (!moving) tick = 0
                val frameTick = if (moving) tick else 0L
                val frame = withContext(Dispatchers.Default) {
                    renderer.render(
                        dark = darkNow,
                        hasGps = gps,
                        bearingDeg = driveNow.bearingDeg,
                        routeActive = navActive,
                        turn = turn,
                        tick = frameTick,
                        moving = moving,
                    )
                }
                state.hasGps = gps
                state.navActive = navActive
                state.bearingDeg = driveNow.bearingDeg
                state.speedKmh = driveNow.speedKmh
                state.snapshot = frame
                lastStaticKey = staticKey
                if (moving) tick++
            }
            // ~9 fps only while moving; idle polls state changes at 2.5 Hz with no rendering.
            delay(if (moving) 110L else 400L)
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

private const val MAP_W = 320
private const val MAP_H = 180

/**
 * Double-buffered low-res map renderer. Draws into the back buffer while Compose may still be
 * reading the published front buffer, then swaps; the Canvas/Paint/path objects are reused.
 */
private class SpatialMapRenderer {
    private val bitmaps = Array(2) { Bitmap.createBitmap(MAP_W, MAP_H, Bitmap.Config.ARGB_8888) }
    private val canvases = Array(2) { Canvas(bitmaps[it]) }
    private val images = Array(2) { bitmaps[it].asImageBitmap() }
    private val paint = APaint(APaint.ANTI_ALIAS_FLAG)
    private val stroke = APaint(APaint.ANTI_ALIAS_FLAG).apply {
        style = APaint.Style.STROKE
        strokeCap = APaint.Cap.ROUND
    }
    private var back = 0

    fun render(
        dark: Boolean,
        hasGps: Boolean,
        bearingDeg: Float?,
        routeActive: Boolean,
        turn: SpatialTurn,
        tick: Long,
        moving: Boolean,
    ): ImageBitmap {
        val index = back
        val bmp = bitmaps[index]
        val cv = canvases[index]
        bmp.eraseColor(0)
        drawSpatialMap(
            cv = cv,
            paint = paint,
            stroke = stroke,
            dark = dark,
            hasGps = hasGps,
            bearingDeg = bearingDeg,
            routeActive = routeActive,
            turn = turn,
            tick = tick,
            moving = moving,
        )
        back = 1 - index
        return images[index]
    }
}

private fun hash01(n: Int): Float {
    val x = sin((n + 1) * 12.9898f) * 43758.5453f
    return abs(x - floor(x))
}

private fun withAlpha(color: Int, alpha: Float): Int {
    val a = (alpha.coerceIn(0f, 1f) * 255f).roundToInt()
    return (color and 0x00FFFFFF) or (a shl 24)
}

private fun drawSpatialMap(
    cv: Canvas,
    paint: APaint,
    stroke: APaint,
    dark: Boolean,
    hasGps: Boolean,
    bearingDeg: Float?,
    routeActive: Boolean,
    turn: SpatialTurn,
    tick: Long,
    moving: Boolean,
) {
    val fw = MAP_W.toFloat()
    val fh = MAP_H.toFloat()
    val horizon = fh * 0.36f
    val accent = AColor.parseColor(if (dark) "#38BDF8" else "#0A6EA8")
    paint.style = APaint.Style.FILL
    paint.shader = null
    stroke.style = APaint.Style.STROKE
    stroke.strokeCap = APaint.Cap.ROUND

    // --- sky ---
    paint.shader = LinearGradient(
        0f, 0f, 0f, horizon,
        if (dark) intArrayOf(0xFF050914.toInt(), 0xFF0E1F3A.toInt(), 0xFF1B3358.toInt())
        else intArrayOf(0xFFF2F9FF.toInt(), 0xFFDDEEFB.toInt(), 0xFFBFDCF3.toInt()),
        null,
        Shader.TileMode.CLAMP,
    )
    cv.drawRect(0f, 0f, fw, horizon, paint)
    paint.shader = null

    // --- horizon glow ---
    paint.shader = RadialGradient(
        fw * 0.5f, horizon, fw * 0.62f,
        intArrayOf(withAlpha(accent, if (dark) 0.30f else 0.18f), withAlpha(accent, 0f)),
        floatArrayOf(0f, 1f),
        Shader.TileMode.CLAMP,
    )
    cv.drawRect(0f, horizon - fh * 0.20f, fw, horizon + fh * 0.08f, paint)
    paint.shader = null

    // --- ground ---
    paint.shader = LinearGradient(
        0f, horizon, 0f, fh,
        if (dark) intArrayOf(0xFF0B1220.toInt(), 0xFF060A12.toInt(), 0xFF04060A.toInt())
        else intArrayOf(0xFFCDE3F6.toInt(), 0xFFE1EFFA.toInt(), 0xFFEDF6FD.toInt()),
        null,
        Shader.TileMode.CLAMP,
    )
    cv.drawRect(0f, horizon, fw, fh, paint)
    paint.shader = null

    val vanX = fw * 0.5f
    val bearing = ((bearingDeg ?: 0f) % 360f + 360f) % 360f
    val phase = bearing / 360f
    val motionPeriod = 8L
    val cycle = if (moving) tick / motionPeriod else 0L
    val frac = if (moving) (tick % motionPeriod) / motionPeriod.toFloat() else 0f

    // --- road corridor ---
    val corridor = Path().apply {
        moveTo(vanX - fw * 0.15f, fh)
        lineTo(vanX - fw * 0.014f, horizon)
        lineTo(vanX + fw * 0.014f, horizon)
        lineTo(vanX + fw * 0.15f, fh)
        close()
    }
    paint.style = APaint.Style.FILL
    paint.color = if (dark) withAlpha(0xFF16243B.toInt(), 0.85f) else withAlpha(0xFFC2DBEF.toInt(), 0.75f)
    cv.drawPath(corridor, paint)

    // --- perspective grid ---
    val gridColor = if (dark) withAlpha(accent, 0.18f) else withAlpha(0xFF5E8AAE.toInt(), 0.30f)
    stroke.color = gridColor
    stroke.strokeWidth = 1f
    // converging lines from the vanishing point, sliding with real bearing
    for (i in -12..12) {
        val t = i + phase
        val bottomX = vanX + t * fw * 0.115f
        if (bottomX < -fw * 0.2f || bottomX > fw * 1.2f) continue
        cv.drawLine(vanX, horizon, bottomX, fh, stroke)
    }
    // horizontal lines with perspective spacing, scrolling with real speed when moving
    for (k in 0..12) {
        val t = (k + frac) / 12f
        if (t <= 0.03f) continue
        val y = horizon + (fh - horizon) * t * t
        stroke.color = withAlpha(gridColor and 0x00FFFFFF, (0.16f + 0.34f * t) * (if (dark) 1f else 0.8f))
        cv.drawLine(0f, y, fw, y, stroke)
    }
    // corridor edge lights
    stroke.color = withAlpha(accent, if (dark) 0.34f else 0.28f)
    stroke.strokeWidth = 1.4f
    cv.drawLine(vanX - fw * 0.15f, fh, vanX - fw * 0.014f, horizon, stroke)
    cv.drawLine(vanX + fw * 0.15f, fh, vanX + fw * 0.014f, horizon, stroke)

    // --- route (only while real navigation guidance is active) ---
    if (routeActive) {
        val bend = when (turn) {
            SpatialTurn.LEFT, SpatialTurn.SHARP_LEFT, SpatialTurn.MERGE_LEFT -> -1f
            SpatialTurn.SLIGHT_LEFT -> -0.55f
            SpatialTurn.RIGHT, SpatialTurn.SHARP_RIGHT, SpatialTurn.MERGE_RIGHT -> 1f
            SpatialTurn.SLIGHT_RIGHT -> 0.55f
            SpatialTurn.U_TURN, SpatialTurn.ROUNDABOUT -> 0.75f
            else -> 0f
        }
        val route = Path().apply {
            moveTo(vanX, fh * 0.94f)
            cubicTo(
                vanX + bend * fw * 0.05f, fh * 0.74f,
                vanX + bend * fw * 0.20f, horizon + fh * 0.20f,
                vanX + bend * fw * 0.07f, horizon + 2f,
            )
        }
        stroke.strokeWidth = 9f
        stroke.color = withAlpha(accent, if (dark) 0.24f else 0.18f)
        cv.drawPath(route, stroke)
        stroke.strokeWidth = 4.2f
        stroke.color = withAlpha(accent, 0.96f)
        cv.drawPath(route, stroke)
        stroke.strokeWidth = 1.4f
        stroke.color = withAlpha(0xFFFFFFFF.toInt(), if (dark) 0.5f else 0.75f)
        cv.drawPath(route, stroke)
    }

    // --- extruded buildings, far to near ---
    val focal = fw * 0.62f
    val camH = 1.0f
    fun sx(wx: Float, wz: Float): Float = vanX + (wx / wz) * focal
    fun sy(wy: Float, wz: Float): Float = horizon + ((camH - wy) / wz) * focal

    // Rows continue through r = -1 so a building keeps scrolling off the bottom of the
    // screen while the world seed shifts by one row at the frac wrap; nothing pops at 0/8.
    val cycleIndex = if (moving) (cycle % 1_000_000L).toInt() else 0
    for (r in 7 downTo -1) {
        val zNear = 3.0f + (r + 1f - frac) * 2.2f
        if (zNear < 1.0f) continue
        val seedBase = (r + cycleIndex) * 13
        for (side in intArrayOf(-1, 1)) {
            for (k in 0..1) {
                val seed = seedBase + k * 5 + side * 3
                val centerX = side * (1.6f + k * 1.55f + hash01(seed) * 0.35f)
                val halfW = 0.34f + hash01(seed + 11) * 0.26f
                val depth = 0.9f + hash01(seed + 23) * 0.9f
                val height = 0.42f + hash01(seed + 37) * 1.35f
                if (height < 0.5f && k == 1) continue
                val zFar = zNear + depth
                val xL = centerX - halfW
                val xR = centerX + halfW
                val nBLx = sx(xL, zNear); val nBRx = sx(xR, zNear)
                val nTy = sy(height, zNear); val nBy = sy(0f, zNear)
                val fTLx = sx(xL, zFar); val fTRx = sx(xR, zFar)
                val fTy = sy(height, zFar); val fBy = sy(0f, zFar)

                // base palette with distance/depth variation
                val shade = hash01(seed + 51)
                val front = if (dark) {
                    blendRgb(0xFF142238.toInt(), 0xFF1E3554.toInt(), shade)
                } else {
                    blendRgb(0xFFD3E4F4.toInt(), 0xFFE7F2FC.toInt(), shade)
                }
                val sideCol = if (dark) blendRgb(0xFF0C1729.toInt(), 0xFF12243D.toInt(), shade)
                else blendRgb(0xFFB6D0E7.toInt(), 0xFFC8DDEF.toInt(), shade)
                val topCol = if (dark) blendRgb(0xFF243D60.toInt(), 0xFF2E4C74.toInt(), shade)
                else blendRgb(0xFFEEF7FE.toInt(), 0xFFF8FCFF.toInt(), shade)
                val edge = if (dark) withAlpha(accent, 0.35f) else withAlpha(0xFF6E97B8.toInt(), 0.55f)

                paint.style = APaint.Style.FILL
                // top face
                val top = Path().apply {
                    moveTo(nBLx, nTy)
                    lineTo(nBRx, nTy)
                    lineTo(fTRx, fTy)
                    lineTo(fTLx, fTy)
                    close()
                }
                paint.color = topCol
                cv.drawPath(top, paint)

                // inner side face (toward road)
                val inner = Path().apply {
                    if (side < 0) {
                        moveTo(nBRx, nTy)
                        lineTo(fTRx, fTy)
                        lineTo(fTRx, fBy)
                        lineTo(nBRx, nBy)
                    } else {
                        moveTo(nBLx, nTy)
                        lineTo(fTLx, fTy)
                        lineTo(fTLx, fBy)
                        lineTo(nBLx, nBy)
                    }
                    close()
                }
                paint.color = sideCol
                cv.drawPath(inner, paint)

                // front face (facing camera)
                paint.color = front
                cv.drawRect(nBLx, nTy, nBRx, nBy, paint)

                // facade edges
                stroke.color = edge
                stroke.strokeWidth = 0.8f
                cv.drawRect(nBLx, nTy, nBRx, nBy, stroke)
                cv.drawLine(nBLx, nTy, fTLx, fTy, stroke)
                cv.drawLine(nBRx, nTy, fTRx, fTy, stroke)
                if (side < 0) {
                    cv.drawLine(nBRx, nTy, fTRx, fTy, stroke)
                    cv.drawLine(nBRx, nBy, fTRx, fBy, stroke)
                } else {
                    cv.drawLine(nBLx, nTy, fTLx, fTy, stroke)
                    cv.drawLine(nBLx, nBy, fTLx, fBy, stroke)
                }

                // windows on the front face
                val faceW = abs(nBRx - nBLx)
                val faceH = nBy - nTy
                if (faceW > 3f && faceH > 4f) {
                    val cols = 2.coerceAtMost((faceW / 4f).toInt().coerceAtLeast(2))
                    val rows = (faceH / 4f).toInt().coerceAtLeast(2).coerceAtMost(6)
                    val winColor = if (dark) withAlpha(0xFFFDE68A.toInt(), 0.62f) else withAlpha(0xFFFFFFFF.toInt(), 0.85f)
                    val winAccent = withAlpha(accent, if (dark) 0.72f else 0.65f)
                    val darkWin = if (dark) withAlpha(0xFF091120.toInt(), 0.75f) else withAlpha(0xFF9DBBD4.toInt(), 0.55f)
                    for (c in 0 until cols) for (row in 0 until rows) {
                        val lit = hash01(seed + 71 + c * 3 + row * 7)
                        if (lit < 0.32f) continue
                        val x0 = nBLx + faceW * (0.16f + c * 0.72f / cols)
                        val x1 = x0 + faceW * 0.34f / cols
                        val y0 = nTy + faceH * (0.10f + row * 0.82f / rows)
                        val y1 = y0 + faceH * 0.34f / rows
                        paint.color = when {
                            lit > 0.86f -> winAccent
                            lit > 0.52f -> winColor
                            else -> darkWin
                        }
                        cv.drawRect(x0, y0, x1, y1, paint)
                    }
                }
            }
        }
    }

    // --- distance fog near the horizon ---
    paint.shader = LinearGradient(
        0f, horizon, 0f, horizon + fh * 0.26f,
        intArrayOf(
            if (dark) withAlpha(0xFF102040.toInt(), 0.72f) else withAlpha(0xFFDCECFA.toInt(), 0.72f),
            if (dark) withAlpha(0xFF0A1424.toInt(), 0f) else withAlpha(0xFFE6F2FC.toInt(), 0f),
        ),
        null,
        Shader.TileMode.CLAMP,
    )
    cv.drawRect(0f, horizon, fw, horizon + fh * 0.26f, paint)
    paint.shader = null

    // --- ego position (real GPS; arrow only when real bearing exists) ---
    if (hasGps || bearingDeg != null) {
        val egoY = fh * 0.84f
        val egoR = 15f
        paint.style = APaint.Style.FILL
        paint.shader = RadialGradient(
            vanX, egoY, egoR,
            intArrayOf(withAlpha(accent, if (dark) 0.42f else 0.30f), withAlpha(accent, 0f)),
            floatArrayOf(0f, 1f),
            Shader.TileMode.CLAMP,
        )
        cv.drawCircle(vanX, egoY, egoR, paint)
        paint.shader = null

        if (bearingDeg != null) {
            val arrowBearing = ((bearingDeg % 360f) + 360f) % 360f
            cv.save()
            cv.rotate(arrowBearing, vanX, egoY)
            val arrow = Path().apply {
                moveTo(vanX, egoY - 8.5f)
                lineTo(vanX + 5.6f, egoY + 6.5f)
                lineTo(vanX, egoY + 3f)
                lineTo(vanX - 5.6f, egoY + 6.5f)
                close()
            }
            paint.color = if (dark) 0xFFFFFFFF.toInt() else accent
            cv.drawPath(arrow, paint)
            stroke.color = if (dark) accent else 0xFFFFFFFF.toInt()
            stroke.strokeWidth = 1.3f
            cv.drawPath(arrow, stroke)
            cv.restore()
        } else {
            // GPS fix without a bearing: non-directional position dot, no fabricated heading.
            paint.color = if (dark) 0xFFFFFFFF.toInt() else accent
            cv.drawCircle(vanX, egoY, 4.2f, paint)
            stroke.color = accent
            stroke.strokeWidth = 1.6f
            cv.drawCircle(vanX, egoY, 6.8f, stroke)
        }
    }

    // --- vignette ---
    paint.shader = RadialGradient(
        fw * 0.5f, fh * 0.52f, fw * 0.72f,
        intArrayOf(
            withAlpha(if (dark) 0xFF000000.toInt() else 0xFF0B1220.toInt(), 0f),
            withAlpha(if (dark) 0xFF000000.toInt() else 0xFF0B1220.toInt(), 0f),
            withAlpha(if (dark) 0xFF000000.toInt() else 0xFF0B1220.toInt(), if (dark) 0.62f else 0.14f),
        ),
        floatArrayOf(0f, 0.52f, 1f),
        Shader.TileMode.CLAMP,
    )
    cv.drawRect(0f, 0f, fw, fh, paint)
    paint.shader = null
}

private fun blendRgb(a: Int, b: Int, t: Float): Int {
    val tt = t.coerceIn(0f, 1f)
    val ar = (a shr 16) and 0xFF
    val ag = (a shr 8) and 0xFF
    val ab = a and 0xFF
    val br = (b shr 16) and 0xFF
    val bg = (b shr 8) and 0xFF
    val bb = b and 0xFF
    val r = (ar + (br - ar) * tt).roundToInt().coerceIn(0, 255)
    val g = (ag + (bg - ag) * tt).roundToInt().coerceIn(0, 255)
    val bl = (ab + (bb - ab) * tt).roundToInt().coerceIn(0, 255)
    return AColor.rgb(r, g, bl)
}
