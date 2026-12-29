package dev.caraalink.carapp.fauto.ui.car

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.graphics.drawscope.Stroke
import dev.caraalink.R
import dev.caraalink.carapp.fauto.Settings
import dev.caraalink.carapp.fauto.ui.theme.LocalCarIconShape
import dev.caraalink.ui.theme.spatial.liquidGlass
import kotlin.math.abs
import kotlin.math.roundToInt

/** One resolved Spatial dashboard window: its persisted slot index (0/1) and the app it shows. */
internal data class SpatialWindowRef(val slot: Int, val app: CarAppEntry)

/** Kinds with a native glass-capable car UI; every other supported kind is a hosted surface window. */
internal fun spatialGlassCapable(kind: CarAppKind): Boolean = when (kind) {
    CarAppKind.MEDIA, CarAppKind.MESSAGING, CarAppKind.PHONE, CarAppKind.SETTINGS, CarAppKind.NOTIFICATIONS -> true
    else -> false
}

/** Kinds the Spatial window picker offers: Box-only/unsupported apps are never listed. */
internal fun spatialWindowSupported(app: CarAppEntry): Boolean = when (app.kind) {
    CarAppKind.PHONE_SCREEN, CarAppKind.STANDALONE, CarAppKind.PROJECTED, CarAppKind.OFFLINE_MAP,
    CarAppKind.BROWSER, CarAppKind.CAR_DATA, CarAppKind.EXIT -> false
    else -> true
}

private fun spatialAutoApp(state: CarUiState, excludeId: String? = null): CarAppEntry? {
    fun usable(app: CarAppEntry?): CarAppEntry? =
        app?.takeIf { spatialWindowSupported(it) && it.id != excludeId }
    val activeNav = usable(state.app(state.activeNavAppId)?.takeIf { it.kind == CarAppKind.NAVIGATION })
    val activeMedia = usable(state.app(state.activeMediaAppId)?.takeIf { it.kind == CarAppKind.MEDIA })
    val firstMedia = usable(state.apps.firstOrNull { it.kind == CarAppKind.MEDIA })
    return activeNav ?: activeMedia ?: firstMedia
}

/** Resolves a slot value (`auto` / `none` / explicit app id) against the current app list. */
internal fun spatialResolveSlot(state: CarUiState, slot: Int, excludeId: String? = null): CarAppEntry? {
    val raw = if (slot == 0) state.spatialSlotA else state.spatialSlotB
    return when (raw) {
        Settings.SPATIAL_SLOT_NONE, "" -> null
        // Auto skips the excluded app while walking its preference chain, so a collision never
        // makes A drop out entirely when another candidate exists.
        Settings.SPATIAL_SLOT_AUTO -> spatialAutoApp(state, excludeId)
        else -> state.app(raw)?.takeIf { spatialWindowSupported(it) && it.id != excludeId }
    }
}

/**
 * Resolved windows in display order (slot A then slot B), at most two and always unique.
 * Slot B resolves first (explicit/none), then slot A resolves skipping B's app; a slot A auto
 * collision can therefore never hide slot B's window.
 */
internal fun spatialResolvedWindows(state: CarUiState): List<SpatialWindowRef> {
    val b = spatialResolveSlot(state, 1)
    val a = spatialResolveSlot(state, 0, excludeId = b?.id)
    val result = ArrayList<SpatialWindowRef>(2)
    if (a != null) result.add(SpatialWindowRef(0, a))
    if (b != null) result.add(SpatialWindowRef(1, b))
    return result
}

private fun spatialFullSide(ratio: Float): Int? = when {
    ratio >= 0.90f -> 0
    ratio <= 0.10f -> 1
    else -> null
}

/** Snaps a touch release to the valid resting presets that still satisfy the min pane size. */
private fun spatialSnapResting(raw: Float, totalDp: Float, minPaneDp: Float): Float {
    val presets = floatArrayOf(0.35f, 0.5f, 0.65f)
    val fits = presets.filter { minOf(it, 1f - it) * totalDp >= minPaneDp }
    val choices = if (fits.isEmpty()) listOf(0.5f) else fits
    return choices.minByOrNull { abs(it - raw) } ?: 0.5f
}

/** Width/height-based resting clamp: never lets a pane rest below [minPaneDp]. */
private fun spatialClampToWidth(raw: Float, totalDp: Float, minPaneDp: Float): Float {
    if (totalDp <= 0f) return raw.coerceIn(0.35f, 0.65f)
    val minRatio = (minPaneDp / totalDp).coerceAtMost(0.5f)
    return raw.coerceIn(minRatio, 1f - minRatio)
}

private fun spatialSnapPresetClose(raw: Float): Float {
    val clamped = raw.coerceIn(0.35f, 0.65f)
    val nearest = listOf(0.35f, 0.5f, 0.65f).minByOrNull { abs(it - clamped) } ?: 0.5f
    return if (abs(nearest - clamped) <= 0.011f) nearest else clamped
}

/**
 * Spatial Glass main screen: the fixed floating rail stays in [HybridShell]; this content area
 * hosts at most two app windows side by side (or stacked when narrow), an invisible vertical
 * split divider, a sheet picker for empty/add/replace and a glass fullscreen cover.
 */
@Composable
internal fun SpatialDashboard(
    state: CarUiState,
    actions: CarActions,
    appContent: @Composable (CarAppEntry, Modifier) -> Unit,
    navMap: @Composable (CarAppEntry, Modifier) -> Unit,
    modifier: Modifier = Modifier,
) {
    val skin = LocalSpatialSkin.current ?: return
    val tokens = skin.tokens
    val windows = spatialResolvedWindows(state)
    val pickerSlot = state.spatialPickerSlot
    val pendingFullId = state.spatialFullscreenPendingAppId
    val windowKey = windows.joinToString("|") { "${it.slot}:${it.app.id}" }

    var previewRatio by remember { mutableFloatStateOf(state.spatialSplit) }
    var dragging by remember { mutableStateOf(false) }
    var fullPreviewSide by remember { mutableStateOf<Int?>(null) }
    val coverProgress = remember { Animatable(0f) }

    fun openFullscreen(app: CarAppEntry?) {
        if (app == null) {
            actions.openLauncher()
        } else if (state.spatialFullscreenPendingAppId == null) {
            state.spatialFullscreenPendingAppId = app.id
        }
    }

    LaunchedEffect(pendingFullId) {
        val id = pendingFullId ?: return@LaunchedEffect
        coverProgress.snapTo(0f)
        coverProgress.animateTo(1f, tween(durationMillis = 220, easing = FastOutSlowInEasing))
        if (state.spatialFullscreenPendingAppId != id) return@LaunchedEffect
        val app = state.app(id)
        state.spatialFullscreenPendingAppId = null
        if (app != null) actions.openSpatialFullscreen(app) else actions.openLauncher()
    }

    // Any picker/window-set change invalidates a D-pad full preview; leaving the Dashboard
    // disposes this composable and its local gesture/preview state.
    LaunchedEffect(pickerSlot, windowKey) {
        fullPreviewSide = null
        dragging = false
        previewRatio = state.spatialSplit
    }

    Box(modifier) {
        Box(Modifier.fillMaxSize().padding(12.dp)) {
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val sideBySide = maxWidth >= 720.dp
                val gutter = 12.dp
                val totalMainDp = (if (sideBySide) maxWidth - gutter else maxHeight - gutter).value
                val totalMainPx = (if (sideBySide) maxWidth - gutter else maxHeight - gutter).let { d ->
                    with(androidx.compose.ui.platform.LocalDensity.current) { d.toPx() }
                }
                val minPaneDp = if (sideBySide) 300f else 160f
                val hasSurfaceWindow = windows.any { !spatialGlassCapable(it.app.kind) }

                val activePicker = pickerSlot
                if (activePicker != null) {
                    val otherId = windows.firstOrNull { it.slot != activePicker }?.app?.id
                    SpatialWindowPicker(
                        state = state,
                        skin = skin,
                        excludeId = otherId,
                        onPick = { app ->
                            actions.setSpatialSlot(activePicker, app.id)
                            state.spatialPickerSlot = null
                        },
                        onAllApps = {
                            state.spatialPickerSlot = null
                            actions.openLauncher()
                        },
                        onClose = { state.spatialPickerSlot = null },
                        modifier = Modifier.fillMaxSize(),
                    )
                } else if (windows.isEmpty()) {
                    SpatialWindowPicker(
                        state = state,
                        skin = skin,
                        excludeId = null,
                        onPick = { app ->
                            actions.setSpatialSlot(0, app.id)
                            state.spatialPickerSlot = null
                        },
                        onAllApps = { actions.openLauncher() },
                        onClose = null,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    val windowA = windows.firstOrNull { it.slot == 0 }
                    val windowB = windows.firstOrNull { it.slot == 1 }
                    val two = windowA != null && windowB != null
                    val restingSplit = spatialClampToWidth(state.spatialSplit, totalMainDp, minPaneDp)
                    val displayRatio = when {
                        !two -> 1f
                        dragging && hasSurfaceWindow -> restingSplit
                        dragging -> previewRatio.coerceIn(0.1f, 0.9f)
                        else -> restingSplit
                    }
                    val firstSize = (totalMainDp * displayRatio).dp
                    val secondSize = (totalMainDp * (1f - displayRatio)).dp
                    val addSlot = if (!two) (if (windowA != null) 1 else 0) else null

                    fun onDragStart() {
                        if (!dragging) {
                            dragging = true
                            previewRatio = state.spatialSplit
                            fullPreviewSide = null
                        }
                    }

                    fun onDragDelta(deltaFraction: Float) {
                        previewRatio = (previewRatio + deltaFraction).coerceIn(0f, 1f)
                    }

                    fun onDragFinished() {
                        if (!dragging) return
                        val raw = previewRatio
                        dragging = false
                        fullPreviewSide = null
                        val side = spatialFullSide(raw)
                        if (side != null) {
                            openFullscreen(if (side == 0) windowA?.app else windowB?.app)
                        } else {
                            val snapped = spatialSnapResting(raw, totalMainDp, minPaneDp)
                            previewRatio = snapped
                            actions.setSpatialSplit(snapped)
                        }
                    }

                    fun onKey(key: Key): Boolean {
                        if (!two) return false
                        val increase = if (sideBySide) key == Key.DirectionRight else key == Key.DirectionDown
                        val decrease = if (sideBySide) key == Key.DirectionLeft else key == Key.DirectionUp
                        return when {
                            increase || decrease -> {
                                val current = state.spatialSplit
                                val fullSide = fullPreviewSide
                                if (fullSide != null) {
                                    if ((fullSide == 0 && decrease) || (fullSide == 1 && increase)) {
                                        fullPreviewSide = null
                                        actions.setSpatialSplit(if (fullSide == 0) 0.65f else 0.35f)
                                    }
                                    true
                                } else {
                                    val raw = current + (if (increase) 0.05f else -0.05f)
                                    when {
                                        raw > 0.65f + 0.001f -> fullPreviewSide = 0
                                        raw < 0.35f - 0.001f -> fullPreviewSide = 1
                                        else -> {
                                            val next = spatialSnapPresetClose(raw)
                                            val clamped = spatialClampToWidth(next, totalMainDp, minPaneDp)
                                            actions.setSpatialSplit(spatialSnapPresetClose(clamped))
                                        }
                                    }
                                    true
                                }
                            }
                            key == Key.DirectionCenter || key == Key.Enter || key == Key.NumPadEnter -> {
                                val fullSide = fullPreviewSide
                                if (fullSide != null) {
                                    fullPreviewSide = null
                                    openFullscreen(if (fullSide == 0) windowA?.app else windowB?.app)
                                } else {
                                    val current = state.spatialSplit
                                    val next = when {
                                        abs(current - 0.5f) < 0.03f -> 0.65f
                                        abs(current - 0.65f) < 0.03f -> 0.35f
                                        abs(current - 0.35f) < 0.03f -> 0.5f
                                        else -> 0.5f
                                    }
                                    actions.setSpatialSplit(next)
                                }
                                true
                            }
                            else -> false
                        }
                    }

                    Box(Modifier.fillMaxSize()) {
                        val firstModifier = when {
                            !two -> Modifier.fillMaxSize()
                            sideBySide -> Modifier.width(firstSize).fillMaxHeight()
                            else -> Modifier.fillMaxWidth().height(firstSize)
                        }
                        val secondModifier = when {
                            !two -> Modifier.fillMaxSize()
                            sideBySide -> Modifier.width(secondSize).fillMaxHeight()
                            else -> Modifier.fillMaxWidth().height(secondSize)
                        }
                        // Header controls near the divider get an 18 dp gutter-side inset so the
                        // invisible 48 dp divider hit zone never covers a 48 dp header button.
                        val headerEndInsetA = if (two && sideBySide) 18.dp else 0.dp
                        val headerStartInsetB = if (two && sideBySide) 18.dp else 0.dp
                        val headerTopInsetB = if (two && !sideBySide) 18.dp else 0.dp
                        val slotContent: @Composable (SpatialWindowRef?, Modifier, Dp, Dp, Dp) -> Unit = { ref, paneModifier, startInset, endInset, topInset ->
                            if (ref != null) {
                                SpatialAppWindow(
                                    window = ref,
                                    skin = skin,
                                    actions = actions,
                                    appContent = appContent,
                                    navMap = navMap,
                                    showAdd = !two,
                                    onPick = { state.spatialPickerSlot = ref.slot },
                                    onAdd = { addSlot?.let { state.spatialPickerSlot = it } },
                                    onFull = { openFullscreen(ref.app) },
                                    headerStartInset = startInset,
                                    headerEndInset = endInset,
                                    headerTopInset = topInset,
                                    modifier = paneModifier,
                                )
                            }
                        }
                        if (sideBySide) {
                            Row(Modifier.fillMaxSize()) {
                                key(0) { slotContent(windowA, firstModifier, 0.dp, headerEndInsetA, 0.dp) }
                                Spacer(Modifier.width(if (two) gutter else 0.dp))
                                key(1) { slotContent(windowB, secondModifier, headerStartInsetB, 0.dp, 0.dp) }
                            }
                        } else {
                            Column(Modifier.fillMaxSize()) {
                                key(0) { slotContent(windowA, firstModifier, 0.dp, 0.dp, 0.dp) }
                                Spacer(Modifier.height(if (two) gutter else 0.dp))
                                key(1) { slotContent(windowB, secondModifier, 0.dp, 0.dp, headerTopInsetB) }
                            }
                        }

                        if (two) {
                            // Drag preview outlines when a hosted surface window would otherwise have to resize.
                            if (dragging && hasSurfaceWindow) {
                                Canvas(Modifier.matchParentSize()) {
                                    val ratio = previewRatio.coerceIn(0.1f, 0.9f)
                                    val gap = gutter.toPx()
                                    val stroke = 2.dp.toPx()
                                    val radius = CornerRadius(26.dp.toPx(), 26.dp.toPx())
                                    val color = tokens.accent.copy(alpha = 0.55f)
                                    if (sideBySide) {
                                        val total = size.width - gap
                                        val w1 = total * ratio
                                        val w2 = total - w1
                                        drawRoundRect(color, Offset.Zero, Size(w1, size.height), radius, style = Stroke(stroke))
                                        drawRoundRect(color, Offset(w1 + gap, 0f), Size(w2, size.height), radius, style = Stroke(stroke))
                                    } else {
                                        val total = size.height - gap
                                        val h1 = total * ratio
                                        val h2 = total - h1
                                        drawRoundRect(color, Offset.Zero, Size(size.width, h1), radius, style = Stroke(stroke))
                                        drawRoundRect(color, Offset(0f, h1 + gap), Size(size.width, h2), radius, style = Stroke(stroke))
                                    }
                                }
                            }

                            // Invisible full-height split divider: drag/focus hit area centered on the gutter.
                            val dividerModifier = if (sideBySide) {
                                Modifier.align(Alignment.TopStart)
                                    .offset(x = firstSize - 18.dp, y = 0.dp)
                                    .width(48.dp)
                                    .fillMaxHeight()
                            } else {
                                Modifier.align(Alignment.TopStart)
                                    .offset(x = 0.dp, y = firstSize - 18.dp)
                                    .fillMaxWidth()
                                    .height(48.dp)
                            }
                            SpatialSplitDivider(
                                sideBySide = sideBySide,
                                ratio = restingSplit,
                                totalPx = totalMainPx,
                                activeDrag = dragging,
                                onDragStart = { onDragStart() },
                                onDragDelta = { onDragDelta(it) },
                                onDragEnd = { onDragFinished() },
                                onDragCancel = {
                                    dragging = false
                                    previewRatio = state.spatialSplit
                                    fullPreviewSide = null
                                },
                                onDoubleTap = {
                                    dragging = false
                                    fullPreviewSide = null
                                    previewRatio = 0.5f
                                    actions.setSpatialSplit(0.5f)
                                },
                                onSetProgress = { target ->
                                    val snapped = spatialSnapResting(target, totalMainDp, minPaneDp)
                                    fullPreviewSide = null
                                    actions.setSpatialSplit(snapped)
                                },
                                onKey = { onKey(it) },
                                onDecrease = {
                                    onKey(if (sideBySide) Key.DirectionLeft else Key.DirectionUp)
                                },
                                onIncrease = {
                                    onKey(if (sideBySide) Key.DirectionRight else Key.DirectionDown)
                                },
                                modifier = dividerModifier,
                            )
                        }

                        val fullSide = (spatialFullSide(previewRatio).takeIf { dragging } ?: fullPreviewSide).takeIf { two }
                        if (fullSide != null) {
                            Box(
                                Modifier.matchParentSize()
                                    .border(2.dp, tokens.accent, SpatialOuterShape),
                            )
                            Box(
                                Modifier.align(Alignment.Center)
                                    .clip(SpatialPillShape)
                                    .background(tokens.sheetFill)
                                    .border(1.dp, tokens.accent, SpatialPillShape)
                                    .padding(horizontal = 18.dp, vertical = 8.dp),
                            ) {
                                Text(
                                    stringResource(R.string.spatial_window_full_snap),
                                    color = tokens.ink,
                                    fontSize = 16.sp,
                                    fontWeight = FontWeight.Medium,
                                )
                            }
                        }
                    }
                }
            }
        }

        // Opaque glass cover for the fullscreen transition; consumes all pointer input while up.
        if (pendingFullId != null) {
            Box(
                Modifier.matchParentSize()
                    .graphicsLayer {
                        val p = coverProgress.value
                        scaleX = 0.94f + 0.06f * p
                        scaleY = 0.94f + 0.06f * p
                        alpha = p
                    }
                    .padding(12.dp)
                    .clip(SpatialOuterShape)
                    .background(tokens.sheetFill)
                    .border(2.dp, tokens.accent, SpatialOuterShape)
                    .pointerInput(Unit) {
                        awaitPointerEventScope {
                            while (true) {
                                val event = awaitPointerEvent()
                                event.changes.forEach { it.consume() }
                            }
                        }
                    },
            )
        }
    }
}

@Composable
private fun SpatialAppWindow(
    window: SpatialWindowRef,
    skin: SpatialSkin,
    actions: CarActions,
    appContent: @Composable (CarAppEntry, Modifier) -> Unit,
    navMap: @Composable (CarAppEntry, Modifier) -> Unit,
    showAdd: Boolean,
    onPick: () -> Unit,
    onAdd: () -> Unit,
    onFull: () -> Unit,
    modifier: Modifier,
    headerStartInset: Dp = 0.dp,
    headerEndInset: Dp = 0.dp,
    headerTopInset: Dp = 0.dp,
) {
    val app = window.app
    val tokens = skin.tokens
    val glassCapable = spatialGlassCapable(app.kind)
    if (glassCapable) {
        val scrim = tokens.screenScrim
        Box(
            modifier.liquidGlass(
                tokens = tokens,
                shape = SpatialOuterShape,
                backdrop = skin.map,
                fill = scrim,
                pressScale = 1f,
                drawShadow = true,
                showHighlight = false,
            ),
        ) {
            Column(Modifier.fillMaxSize()) {
                SpatialWindowHeader(
                    app = app,
                    showAdd = showAdd,
                    surface = false,
                    skin = skin,
                    onPick = onPick,
                    onAdd = onAdd,
                    onFull = onFull,
                    onClose = { actions.setSpatialSlot(window.slot, null) },
                    startInset = headerStartInset,
                    endInset = headerEndInset,
                    topInset = headerTopInset,
                    modifier = Modifier.fillMaxWidth(),
                )
                Box(Modifier.fillMaxWidth().height(1.dp).background(tokens.rimColors.first().copy(alpha = 0.18f)))
                Box(Modifier.fillMaxWidth().weight(1f)) {
                    appContent(app, Modifier.fillMaxSize())
                }
            }
        }
    } else {
        // Hosted navigation/template windows may contain a SurfaceView: no clip, glass, shadow,
        // scale or alpha on the window body or any ancestor. Header is a separate glass strip.
        Column(modifier) {
            SpatialWindowHeader(
                app = app,
                showAdd = showAdd,
                surface = true,
                skin = skin,
                onPick = onPick,
                onAdd = onAdd,
                onFull = onFull,
                onClose = { actions.setSpatialSlot(window.slot, null) },
                startInset = headerStartInset,
                endInset = headerEndInset,
                topInset = headerTopInset,
                modifier = Modifier.fillMaxWidth(),
            )
            Box(
                Modifier.fillMaxWidth().weight(1f)
                    .background(MaterialTheme.colorScheme.surfaceContainer),
            ) {
                if (app.kind == CarAppKind.NAVIGATION) {
                    navMap(app, Modifier.fillMaxSize())
                } else {
                    appContent(app, Modifier.fillMaxSize())
                }
            }
        }
    }
}

@Composable
private fun SpatialWindowHeader(
    app: CarAppEntry,
    showAdd: Boolean,
    surface: Boolean,
    skin: SpatialSkin,
    onPick: () -> Unit,
    onAdd: () -> Unit,
    onFull: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    startInset: Dp = 0.dp,
    endInset: Dp = 0.dp,
    topInset: Dp = 0.dp,
) {
    val tokens = skin.tokens
    val pickLabel = stringResource(R.string.spatial_window_pick)
    val fullLabel = stringResource(R.string.spatial_window_full)
    val addLabel = stringResource(R.string.spatial_window_add)
    val closeLabel = stringResource(R.string.spatial_window_close)
    val headerShape = RoundedCornerShape(18.dp)
    val headerContent: @Composable () -> Unit = {
        Row(
            Modifier.fillMaxWidth()
                .height(56.dp + topInset)
                .padding(start = 10.dp + startInset, end = 8.dp + endInset, top = topInset),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                Modifier.weight(1f).fillMaxHeight()
                    .clip(headerShape)
                    .carFocusHighlight(headerShape)
                    .clickable(role = Role.Button, onClickLabel = pickLabel, onClick = onPick)
                    .padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AppIcon(app, 28, tint = tokens.ink)
                Spacer(Modifier.width(10.dp))
                Text(
                    app.label,
                    color = tokens.ink,
                    fontSize = 18.sp,
                    lineHeight = 24.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (showAdd) {
                SpatialWindowButton(
                    icon = Icons.Rounded.Add,
                    label = addLabel,
                    description = addLabel,
                    tokens = tokens,
                    onClick = onAdd,
                )
            }
            SpatialWindowButton(
                icon = Icons.Rounded.Fullscreen,
                label = fullLabel,
                description = fullLabel,
                tokens = tokens,
                onClick = onFull,
            )
            SpatialWindowButton(
                icon = Icons.Rounded.Close,
                label = null,
                description = closeLabel,
                tokens = tokens,
                onClick = onClose,
            )
        }
    }
    if (surface) {
        Box(
            modifier.liquidGlass(
                tokens = tokens,
                shape = RoundedCornerShape(26.dp),
                backdrop = skin.map,
                fill = tokens.fill,
                pressScale = 1f,
                drawShadow = true,
                showHighlight = false,
            ),
        ) { headerContent() }
    } else {
        Box(modifier) { headerContent() }
    }
}

@Composable
private fun SpatialWindowButton(
    icon: ImageVector,
    label: String?,
    description: String,
    tokens: dev.caraalink.ui.theme.spatial.SpatialTokens,
    onClick: () -> Unit,
) {
    val shape = SpatialPillShape
    val base = Modifier
        .height(48.dp)
        .clip(shape)
        .background(tokens.chipFill)
        .carFocusHighlight(shape)
        .semantics { contentDescription = description }
        .clickable(role = Role.Button, onClickLabel = description, onClick = onClick)
    Row(
        if (label == null) base.width(48.dp) else base.padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        Icon(icon, null, tint = tokens.ink, modifier = Modifier.size(22.dp))
        if (label != null) {
            Spacer(Modifier.width(6.dp))
            Text(
                label,
                color = tokens.ink,
                fontSize = 15.sp,
                lineHeight = 20.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun SpatialWindowPicker(
    state: CarUiState,
    skin: SpatialSkin,
    excludeId: String?,
    onPick: (CarAppEntry) -> Unit,
    onAllApps: () -> Unit,
    onClose: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val tokens = skin.tokens
    val labelShape = RoundedCornerShape(26.dp)
    val allLabel = stringResource(R.string.dash_all_apps)
    val closeLabel = stringResource(R.string.spatial_window_close)
    val apps = state.apps.filter { spatialWindowSupported(it) && it.id != excludeId }
    Box(
        modifier
            .spatialSheet(skin, labelShape),
    ) {
        Column(Modifier.fillMaxSize()) {
            Row(
                Modifier.fillMaxWidth().height(56.dp).padding(start = 20.dp, end = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    stringResource(R.string.spatial_window_pick),
                    color = tokens.ink,
                    fontSize = 18.sp,
                    lineHeight = 24.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                PickerPill(allLabel, tokens, onAllApps)
                if (onClose != null) PickerPill(closeLabel, tokens, onClose)
            }
            LazyVerticalGrid(
                columns = GridCells.Fixed(4),
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(apps, key = { it.id }) { app ->
                    val cellShape = RoundedCornerShape(18.dp)
                    Column(
                        Modifier.fillMaxWidth()
                            .clip(cellShape)
                            .carFocusHighlight(cellShape)
                            .clickable(role = Role.Button, onClickLabel = app.label) { onPick(app) }
                            .padding(vertical = 8.dp, horizontal = 4.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Box(
                            Modifier.size(72.dp)
                                .clip(LocalCarIconShape.current)
                                .background(tokens.chipFill),
                            contentAlignment = Alignment.Center,
                        ) {
                            AppIcon(app, 72, tint = tokens.ink)
                        }
                        Spacer(Modifier.height(6.dp))
                        Text(
                            app.label,
                            color = tokens.ink,
                            fontSize = 15.sp,
                            lineHeight = 20.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PickerPill(label: String, tokens: dev.caraalink.ui.theme.spatial.SpatialTokens, onClick: () -> Unit) {
    val shape = SpatialPillShape
    Box(
        Modifier.height(48.dp)
            .clip(shape)
            .background(tokens.chipFill)
            .carFocusHighlight(shape)
            .semantics { contentDescription = label }
            .clickable(role = Role.Button, onClickLabel = label, onClick = onClick)
            .padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = tokens.ink, fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun SpatialSplitDivider(
    sideBySide: Boolean,
    ratio: Float,
    totalPx: Float,
    activeDrag: Boolean,
    onDragStart: () -> Unit,
    onDragDelta: (Float) -> Unit,
    onDragEnd: () -> Unit,
    onDragCancel: () -> Unit,
    onDoubleTap: () -> Unit,
    onSetProgress: (Float) -> Unit,
    onKey: (Key) -> Boolean,
    onDecrease: () -> Unit,
    onIncrease: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val skin = LocalSpatialSkin.current ?: return
    val tokens = skin.tokens
    val resizeLabel = stringResource(R.string.spatial_window_resize)
    val increaseLabel = stringResource(R.string.spatial_window_resize_increase)
    val decreaseLabel = stringResource(R.string.spatial_window_resize_decrease)
    var focused by remember { mutableStateOf(false) }
    val latestStart by rememberUpdatedState(onDragStart)
    val latestDelta by rememberUpdatedState(onDragDelta)
    val latestEnd by rememberUpdatedState(onDragEnd)
    val latestCancel by rememberUpdatedState(onDragCancel)
    val latestDouble by rememberUpdatedState(onDoubleTap)
    val latestSetProgress by rememberUpdatedState(onSetProgress)
    val latestKey by rememberUpdatedState(onKey)
    val latestDecrease by rememberUpdatedState(onDecrease)
    val latestIncrease by rememberUpdatedState(onIncrease)
    val focusShape = RoundedCornerShape(24.dp)
    val stateText = "${(ratio.coerceIn(0f, 1f) * 100f).roundToInt()}%"

    Box(
        modifier
            .carFocusHighlight(focusShape)
            .onFocusChanged { focused = it.isFocused }
            .semantics {
                contentDescription = resizeLabel
                stateDescription = stateText
                progressBarRangeInfo = ProgressBarRangeInfo(ratio.coerceIn(0f, 1f), 0f..1f, 0)
                setProgress { target ->
                    latestSetProgress(target)
                    true
                }
                customActions = listOf(
                    CustomAccessibilityAction(decreaseLabel) { latestDecrease(); true },
                    CustomAccessibilityAction(increaseLabel) { latestIncrease(); true },
                )
            }
            .onKeyEvent { event ->
                if (event.type == KeyEventType.KeyDown) latestKey(event.key) else false
            }
            .focusable()
            .pointerInput(Unit) {
                detectTapGestures(onDoubleTap = { latestDouble() })
            }
            .pointerInput(sideBySide, totalPx) {
                val total = totalPx.coerceAtLeast(1f)
                detectDragGestures(
                    onDragStart = { latestStart() },
                    onDragEnd = { latestEnd() },
                    onDragCancel = { latestCancel() },
                    onDrag = { change, dragAmount ->
                        change.consume()
                        val delta = if (sideBySide) dragAmount.x else dragAmount.y
                        latestDelta(delta / total)
                    },
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        // At rest the divider is completely invisible; a minimal accent dot/line only during
        // active drag or when focused by D-pad/rotary.
        if (focused || activeDrag) {
            val hintModifier = if (sideBySide) {
                Modifier.width(3.dp).height(28.dp)
            } else {
                Modifier.width(28.dp).height(3.dp)
            }
            Box(
                hintModifier
                    .clip(SpatialPillShape)
                    .background(tokens.accent.copy(alpha = 0.55f)),
            )
        }
    }
}
