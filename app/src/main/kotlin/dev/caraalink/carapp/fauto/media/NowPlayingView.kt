package dev.caraalink.carapp.fauto.media

import android.graphics.Bitmap
import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlin.math.abs
import dev.caraalink.R
import dev.caraalink.carapp.fauto.ui.car.LocalSpatialSkin
import dev.caraalink.carapp.fauto.ui.car.PlaybackProgressMath
import dev.caraalink.carapp.fauto.ui.car.SpatialCircleButton
import dev.caraalink.carapp.fauto.ui.car.SpatialGlassSurface
import dev.caraalink.carapp.fauto.ui.car.SpatialInnerShape
import dev.caraalink.carapp.fauto.ui.car.SpatialOuterShape
import dev.caraalink.carapp.fauto.ui.car.SpatialSkin
import dev.caraalink.carapp.fauto.ui.car.carFocusHighlight
import dev.caraalink.carapp.fauto.ui.theme.LocalCarDimens
import dev.caraalink.ui.theme.spatial.liquidGlass

/**
 * Now playing, adapted to the dark-glass reference: album card with a soft glass backdrop,
 * title/artist, custom seek bar, transport cluster with app actions and a queue chip. Side by
 * side in landscape, stacked in portrait. The 250 ms progress ticker lives inside the seek bar
 * so header/actions don't recompose with it.
 */
@Composable
internal fun NowPlayingView(
    hub: DefaultMediaHub,
    source: PlaybackSource,
    state: SourceState,
    setView: (MediaView) -> Unit,
    app: MediaApp? = null,
    headerEndInset: Dp = 0.dp,
) {
    val info = state.info
    if (info == null) {
        // right after a tap the app needs a moment to resolve the item: wait before saying "nothing"
        var waited by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) {
            delay(4_000)
            waited = true
        }
        Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
            state.error?.let { ErrorCard(it, Modifier.fillMaxWidth().padding(16.dp)) }
            Placeholder(
                if (waited) stringResource(R.string.media_nothing_playing) else stringResource(R.string.media_starting),
                loading = !waited && state.error == null,
                modifier = Modifier.weight(1f), icon = Icons.Rounded.MusicNote,
            )
            if (waited) {
                Pill(stringResource(R.string.media_action_browse), selected = true, onClick = { setView(MediaView.BROWSE) }, icon = Icons.Rounded.LibraryMusic)
                Spacer(Modifier.height(32.dp))
            }
        }
        return
    }
    var overflowToShow by remember { mutableStateOf<List<PlayerActions.Chip>?>(null) }
    var overflowQueue by remember { mutableStateOf(false) }
    val skin = LocalSpatialSkin.current
    Box(Modifier.fillMaxSize()) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val boundsW = maxWidth
            val boundsH = maxHeight
            val cs = MaterialTheme.colorScheme
            val night = cs.background.luminance() < 0.5f
            val glassFill = if (night) cs.surfaceContainer.copy(alpha = 0.58f) else cs.surfaceContainerLowest.copy(alpha = 0.80f)
            val error = state.error
            val hasHeaderAction = PlayerActions.chips(state.actions).isNotEmpty() || state.queue.isNotEmpty()
            val fontScale = LocalDensity.current.fontScale
            val layout = nowPlayingLayout(
                boundsW = boundsW.value,
                boundsH = boundsH.value,
                endInset = headerEndInset.value,
                hasDuration = info.durationMs > 0L,
                hasArtist = info.artist.isNotEmpty(),
                hasError = error != null,
                hasErrorAction = error?.action != null,
                errorLines = if (error != null) {
                    estimateErrorLines(error.message, error.action != null)
                } else {
                    1
                },
                hasHeaderAction = hasHeaderAction,
                fontScale = fontScale,
            )
            Box(Modifier.fillMaxSize()) {
                when (layout.mode) {
                    NowPlayingMode.SIDE_BY_SIDE -> {
                        val compactInfo = !layout.fullInfo
                        val footerVisible = layout.footerVisible
                        val infoPadH = layout.cardPadH.dp
                        val infoPadV = layout.cardPadV.dp
                        val transport = TransportSizes(
                            secondary = layout.transportSecondary.dp,
                            play = layout.transportPlay.dp,
                            gap = layout.transportGap.dp,
                        )
                        Column(
                            Modifier.fillMaxSize().padding(horizontal = layout.outerH.dp, vertical = layout.outerV.dp),
                        ) {
                            Row(Modifier.weight(1f).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                NowPlayingArtwork(
                                    info.art,
                                    radius = if (compactInfo) 20.dp else 26.dp,
                                    skin = skin,
                                    modifier = Modifier.size(layout.art.dp),
                                )
                                Spacer(Modifier.width(layout.artGap.dp))
                                InfoPane(
                                    skin = skin,
                                    modifier = Modifier.weight(1f).fillMaxHeight(),
                                    contentModifier = Modifier.fillMaxSize(),
                                    contentPadding = PaddingValues(
                                        start = infoPadH,
                                        top = infoPadV,
                                        end = infoPadH + headerEndInset,
                                        bottom = infoPadV,
                                    ),
                                    verticalArrangement = Arrangement.Center,
                                ) {
                                    state.error?.let { ErrorCard(it, Modifier.fillMaxWidth()); Spacer(Modifier.height(if (compactInfo) 6.dp else 10.dp)) }
                                    if (!compactInfo) {
                                        TrackHeader(info, app, compact = false)
                                        Spacer(Modifier.height(4.dp))
                                    }
                                    TrackTitle(info, compact = compactInfo)
                                    ArtistLine(info, compact = compactInfo)
                                    Spacer(Modifier.height(if (compactInfo) 6.dp else 10.dp))
                                    PlayerSeekBar(info, state.canSeek, source::seekTo, compact = compactInfo, timesBelow = layout.seekBelow)
                                    Spacer(Modifier.height(if (compactInfo) 8.dp else 10.dp))
                                    PlayerActionsRow(
                                        hub, source, state, setView, compact = compactInfo, glassFill = glassFill,
                                        onShowOverflow = { overflowToShow = it; overflowQueue = false },
                                        transportPlaySize = transport.play,
                                        transportSecondarySize = transport.secondary,
                                        transportGap = transport.gap,
                                    )
                                }
                            }
                            if (footerVisible) PlayerFooter(info, source, app, state.queue.size)
                        }
                    }
                    NowPlayingMode.STACK_HERO -> {
                        val chips = PlayerActions.chips(state.actions)
                        val hasQueue = state.queue.isNotEmpty()
                        val endButton = playerHeaderButton(
                            chips = chips,
                            hasQueue = hasQueue,
                            skin = skin,
                            glassFill = glassFill,
                            onShowOverflow = { overflowChips, queue ->
                                overflowQueue = queue
                                overflowToShow = overflowChips
                            },
                            onOpenQueue = { setView(MediaView.QUEUE) },
                        )
                        Column(
                            Modifier.fillMaxSize().padding(horizontal = layout.outerH.dp, vertical = layout.outerV.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                        ) {
                            NowPlayingArtwork(
                                info.art,
                                radius = 26.dp,
                                skin = skin,
                                modifier = Modifier.size(layout.art.dp),
                            )
                            Spacer(Modifier.height(layout.artGap.dp))
                            InfoPane(
                                skin = skin,
                                modifier = Modifier.fillMaxWidth(),
                                contentModifier = Modifier.fillMaxWidth(),
                                contentPadding = PaddingValues(
                                    start = layout.cardPadH.dp,
                                    top = layout.cardPadV.dp,
                                    end = layout.cardPadH.dp,
                                    bottom = layout.cardPadV.dp,
                                ),
                            ) {
                                state.error?.let { ErrorCard(it, Modifier.fillMaxWidth()); Spacer(Modifier.height(6.dp)) }
                                Row(
                                    Modifier.fillMaxWidth().padding(end = if (endButton != null) headerEndInset else 0.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(
                                        Modifier.weight(1f).then(
                                            if (endButton == null) Modifier.padding(end = headerEndInset) else Modifier,
                                        ),
                                    ) {
                                        if (layout.eyebrow) {
                                            TrackHeader(info, app, compact = false)
                                            Spacer(Modifier.height(4.dp))
                                        }
                                        Text(
                                            info.title,
                                            style = MaterialTheme.typography.headlineMedium.copy(
                                                fontSize = layout.titleSizeSp.sp,
                                                lineHeight = layout.titleLineHeightSp.sp,
                                                fontWeight = FontWeight.Bold,
                                            ),
                                            maxLines = layout.titleLines,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        if (info.artist.isNotEmpty()) {
                                            Spacer(Modifier.height(2.dp))
                                            Text(
                                                info.artist,
                                                style = MaterialTheme.typography.bodyMedium.copy(
                                                    fontSize = layout.artistSizeSp.sp,
                                                    lineHeight = layout.artistLineHeightSp.sp,
                                                ),
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                    }
                                    if (endButton != null) {
                                        Spacer(Modifier.width(8.dp))
                                        endButton()
                                    }
                                }
                                if (layout.showSeek && info.durationMs > 0L) {
                                    Spacer(Modifier.height(if (layout.tier == NowPlayingTier.A) 8.dp else 6.dp))
                                    PlayerSeekBar(info, state.canSeek, source::seekTo, compact = false, timesBelow = layout.seekBelow)
                                    Spacer(Modifier.height(if (layout.tier == NowPlayingTier.A) 10.dp else 8.dp))
                                }
                                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                                    TransportCluster(
                                        source = source,
                                        state = state,
                                        playSize = layout.transportPlay.dp,
                                        secondarySize = layout.transportSecondary.dp,
                                        gap = layout.transportGap.dp,
                                    )
                                }
                            }
                        }
                    }
                    NowPlayingMode.COMPACT -> {
                        Box(Modifier.fillMaxSize().padding(horizontal = layout.outerH.dp, vertical = layout.outerV.dp)) {
                            InfoPane(
                                skin = skin,
                                modifier = Modifier.fillMaxSize(),
                                contentModifier = Modifier.fillMaxSize(),
                                contentPadding = PaddingValues(horizontal = layout.cardPadH.dp, vertical = layout.cardPadV.dp),
                                verticalArrangement = Arrangement.Center,
                            ) {
                                CompactControls(
                                    info = info,
                                    hub = hub,
                                    source = source,
                                    state = state,
                                    setView = setView,
                                    skin = skin,
                                    glassFill = glassFill,
                                    layout = layout,
                                    headerEndInset = headerEndInset,
                                    onShowOverflow = { chips, queue ->
                                        overflowQueue = queue
                                        overflowToShow = chips
                                    },
                                    onOpenQueue = { setView(MediaView.QUEUE) },
                                )
                            }
                        }
                    }
                }
                val overflow = overflowToShow
                if (overflow != null && (overflow.isNotEmpty() || overflowQueue)) {
                    ActionOverflowPanel(
                        hub, overflow,
                        onDismiss = { overflowToShow = null; overflowQueue = false },
                        showQueue = overflowQueue,
                        onQueue = { setView(MediaView.QUEUE) },
                    )
                }
            }
        }
    }
}

private data class TransportSizes(val secondary: Dp, val play: Dp, val gap: Dp)

@Composable
private fun CompactControls(
    info: PlaybackInfo,
    hub: DefaultMediaHub,
    source: PlaybackSource,
    state: SourceState,
    setView: (MediaView) -> Unit,
    skin: SpatialSkin?,
    glassFill: Color,
    layout: NowPlayingLayout,
    headerEndInset: Dp,
    onShowOverflow: (List<PlayerActions.Chip>, Boolean) -> Unit,
    onOpenQueue: () -> Unit,
) {
    val chips = PlayerActions.chips(state.actions)
    val hasQueue = state.queue.isNotEmpty()
    val headerButton = playerHeaderButton(
        chips = chips,
        hasQueue = hasQueue,
        skin = skin,
        glassFill = glassFill,
        onShowOverflow = onShowOverflow,
        onOpenQueue = onOpenQueue,
    )
    state.error?.let { ErrorCard(it, Modifier.fillMaxWidth()); Spacer(Modifier.height(6.dp)) }
    CompactTrackHeader(
        info = info,
        skin = skin,
        layout = layout,
        endButton = headerButton,
        endInset = headerEndInset,
    )
    if (layout.showSeek) {
        Spacer(Modifier.height(8.dp))
        PlayerSeekBar(info, state.canSeek, source::seekTo, compact = true, timesBelow = false)
    }
    Spacer(Modifier.height(8.dp))
    PlayerActionsRow(
        hub, source, state, setView, compact = true, glassFill = glassFill,
        onShowOverflow = { onShowOverflow(it, false) },
        compactStacked = true,
        transportPlaySize = layout.transportPlay.dp,
        transportSecondarySize = layout.transportSecondary.dp,
        transportGap = layout.transportGap.dp,
    )
}

/** Shared end-of-header action: More when there are chips, else Queue, else none. */
@Composable
private fun playerHeaderButton(
    chips: List<PlayerActions.Chip>,
    hasQueue: Boolean,
    skin: SpatialSkin?,
    glassFill: Color,
    onShowOverflow: (List<PlayerActions.Chip>, Boolean) -> Unit,
    onOpenQueue: () -> Unit,
): (@Composable () -> Unit)? {
    val hasActions = chips.isNotEmpty()
    if (!hasActions && !hasQueue) return null
    val icon = if (hasActions) Icons.Rounded.MoreHoriz else Icons.AutoMirrored.Rounded.QueueMusic
    val label = if (hasActions) stringResource(R.string.player_actions_more) else stringResource(R.string.media_queue_title)
    return {
        CompactHeaderButton(
            icon = icon,
            label = label,
            skin = skin,
            glassFill = glassFill,
            onClick = {
                if (hasActions) onShowOverflow(chips, hasQueue) else onOpenQueue()
            },
        )
    }
}

/**
 * Compact split-window header: optional mini artwork, one-line title/artist sized by layout
 * and an optional 48 dp More/Queue button. No eyebrow/equalizer in compact mode.
 */
@Composable
private fun CompactTrackHeader(
    info: PlaybackInfo,
    skin: SpatialSkin?,
    layout: NowPlayingLayout,
    endButton: (@Composable () -> Unit)? = null,
    endInset: Dp = 0.dp,
) {
    Row(Modifier.fillMaxWidth().padding(end = endInset), verticalAlignment = Alignment.CenterVertically) {
        if (layout.compactShowArt) {
            NowPlayingArtwork(
                info.art,
                radius = 18.dp,
                radiusOverride = 18.dp,
                skin = skin,
                modifier = Modifier.size(layout.art.dp),
            )
            Spacer(Modifier.width(8.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(
                info.title,
                style = MaterialTheme.typography.titleLarge.copy(
                    fontSize = layout.titleSizeSp.sp,
                    lineHeight = layout.titleLineHeightSp.sp,
                    fontWeight = FontWeight.Bold,
                ),
                maxLines = layout.titleLines,
                overflow = TextOverflow.Ellipsis,
            )
            if (info.artist.isNotEmpty()) {
                Text(
                    info.artist,
                    style = MaterialTheme.typography.bodyMedium.copy(
                        fontSize = layout.artistSizeSp.sp,
                        lineHeight = layout.artistLineHeightSp.sp,
                    ),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (endButton != null) endButton()
    }
}

@Composable
private fun CompactHeaderButton(
    icon: ImageVector,
    label: String,
    skin: SpatialSkin?,
    glassFill: Color,
    onClick: () -> Unit,
) {
    if (skin != null) {
        SpatialCircleButton(
            skin = skin,
            label = label,
            onClick = onClick,
            touchSize = 48.dp,
            visualSize = 44.dp,
        ) {
            Icon(icon, null, tint = skin.tokens.ink, modifier = Modifier.size(22.dp))
        }
        return
    }
    val cs = MaterialTheme.colorScheme
    val shape = CircleShape
    Box(
        Modifier.size(48.dp).clip(shape).carFocusHighlight(shape).clickable(onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.size(44.dp).clip(shape).background(glassFill).border(1.dp, cs.outlineVariant, shape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, null, tint = cs.onSurface, modifier = Modifier.size(22.dp))
        }
    }
}

/**
 * Now-playing info pane. In Spatial Glass the glass surface is a sibling behind the content
 * column, so the seek-bar ticker and equalizer animation never sit under the glass layer.
 */
@Composable
private fun InfoPane(
    skin: SpatialSkin?,
    modifier: Modifier,
    contentModifier: Modifier,
    contentPadding: PaddingValues = PaddingValues(20.dp),
    verticalArrangement: Arrangement.Vertical = Arrangement.Top,
    content: @Composable ColumnScope.() -> Unit,
) {
    Box(modifier) {
        if (skin != null) {
            Box(
                Modifier.matchParentSize().liquidGlass(
                    tokens = skin.tokens,
                    shape = SpatialOuterShape,
                    backdrop = skin.map,
                    fill = skin.tokens.orbiterFill,
                    onClick = null,
                ),
            )
        }
        Column(
            contentModifier.padding(contentPadding),
            verticalArrangement = verticalArrangement,
            content = content,
        )
    }
}

/** Album card with a subtle 1 dp outline and primary halo ring. */
@Composable
private fun NowPlayingArtwork(
    art: Bitmap?,
    radius: Dp,
    skin: SpatialSkin?,
    modifier: Modifier,
    radiusOverride: Dp? = null,
) {
    val cs = MaterialTheme.colorScheme
    val night = cs.background.luminance() < 0.5f
    val artRadius = if (skin != null && radiusOverride == null) 26.dp else (radiusOverride ?: radius)
    val shape = if (skin != null && radiusOverride == null) SpatialOuterShape else RoundedCornerShape(artRadius)
    val rimColor = skin?.tokens?.rimColors?.first() ?: cs.outlineVariant
    Box(
        modifier
            .drawBehind {
                val halo = 10.dp.toPx()
                drawRoundRect(
                    color = cs.primary.copy(alpha = if (night) 0.17f else 0.09f),
                    topLeft = Offset(-halo, -halo),
                    size = Size(size.width + halo * 2f, size.height + halo * 2f),
                    cornerRadius = CornerRadius(artRadius.toPx() + halo, artRadius.toPx() + halo),
                )
            }
            .clip(shape)
            .border(1.dp, rimColor, shape),
        contentAlignment = Alignment.Center,
    ) {
        ArtBox(art, Icons.Rounded.MusicNote, Modifier.fillMaxSize(), shape)
        if (skin == null) {
            Box(
                Modifier.fillMaxSize().border(
                    1.5.dp,
                    cs.primary.copy(alpha = if (night) 0.38f else 0.24f),
                    shape,
                ),
            )
        }
    }
}

/** Eyebrow (album / app) plus the decorative equalizer. */
@Composable
private fun TrackHeader(info: PlaybackInfo, app: MediaApp?, compact: Boolean) {
    val eyebrow = info.album.takeIf { it.isNotBlank() } ?: app?.label ?: info.packageName
    Row(Modifier.fillMaxWidth().height(24.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            eyebrow,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.primary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (!compact) {
            Spacer(Modifier.width(8.dp))
            EqualizerBars(playing = info.playing)
        }
    }
}

@Composable
private fun TrackTitle(info: PlaybackInfo, compact: Boolean) {
    val style = if (compact) {
        MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold)
    } else {
        MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.Bold, letterSpacing = (-0.2).sp)
    }
    Text(
        info.title,
        style = style,
        maxLines = if (compact) 1 else 2,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
private fun ArtistLine(info: PlaybackInfo, compact: Boolean) {
    if (info.artist.isEmpty()) return
    Spacer(Modifier.height(2.dp))
    Text(
        info.artist,
        style = if (compact) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.titleMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

/** Four tiny equalizer bars; animated only while playing, static and dim when paused. */
@Composable
private fun EqualizerBars(playing: Boolean, modifier: Modifier = Modifier) {
    val cs = MaterialTheme.colorScheme
    Row(
        modifier.size(width = 26.dp, height = 20.dp),
        verticalAlignment = Alignment.Bottom,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        if (playing) {
            val transition = rememberInfiniteTransition(label = "playerEq")
            val h1 by transition.animateFloat(8f, 22f, infiniteRepeatable(tween(430, easing = LinearEasing), RepeatMode.Reverse), label = "eq1")
            val h2 by transition.animateFloat(20f, 8f, infiniteRepeatable(tween(560, easing = LinearEasing), RepeatMode.Reverse), label = "eq2")
            val h3 by transition.animateFloat(10f, 21f, infiniteRepeatable(tween(380, easing = LinearEasing), RepeatMode.Reverse), label = "eq3")
            val h4 by transition.animateFloat(18f, 9f, infiniteRepeatable(tween(640, easing = LinearEasing), RepeatMode.Reverse), label = "eq4")
            listOf(h1 to cs.primary, h2 to cs.primary, h3 to cs.tertiary, h4 to cs.primary).forEach { (height, color) ->
                Box(Modifier.width(5.dp).height(height.dp).clip(RoundedCornerShape(3.dp)).background(color))
            }
        } else {
            repeat(4) {
                Box(Modifier.width(5.dp).height(8.dp).clip(RoundedCornerShape(3.dp)).background(cs.primary.copy(alpha = 0.35f)))
            }
        }
    }
}

@Composable
private fun PlayerFooter(info: PlaybackInfo, source: PlaybackSource, app: MediaApp?, queueSize: Int) {
    val cs = MaterialTheme.colorScheme
    val appLabel = app?.label ?: info.packageName
    val left = buildString {
        append(stringResource(R.string.media_playing_from, appLabel))
        if (!source.isConnection) append(" · ").append(stringResource(R.string.player_footer_session))
    }
    Column(Modifier.fillMaxWidth().padding(top = 8.dp)) {
        Box(Modifier.fillMaxWidth().height(1.dp).background(cs.outlineVariant))
        Spacer(Modifier.height(6.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                left,
                style = MaterialTheme.typography.labelMedium,
                color = cs.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (queueSize >= 2) {
                Spacer(Modifier.width(12.dp))
                Text(
                    stringResource(R.string.player_queue_count, queueSize),
                    style = MaterialTheme.typography.labelMedium,
                    color = cs.onSurfaceVariant,
                    maxLines = 1,
                )
            }
        }
    }
}

/** Custom capsule seek bar: smooth extrapolated progress, tap/drag seeking, local ticker. */
@Composable
private fun PlayerSeekBar(info: PlaybackInfo, canSeek: Boolean, seekTo: (Long) -> Unit, compact: Boolean, timesBelow: Boolean) {
    if (info.durationMs <= 0L) return
    val ticking = info.playing && info.durationMs > 0L
    var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(ticking) {
        now = SystemClock.elapsedRealtime()
        if (ticking) {
            while (true) {
                delay(PlaybackProgressMath.TICK_MS)
                now = SystemClock.elapsedRealtime()
            }
        }
    }
    LaunchedEffect(info.sampledAtMs, ticking) { now = SystemClock.elapsedRealtime() }
    val pos = PlaybackProgressMath.positionMs(info.positionMs, info.durationMs, info.playing, info.sampledAtMs, now)
    val targetFraction = (pos.toFloat() / info.durationMs).coerceIn(0f, 1f)
    val animatedFraction by animateFloatAsState(
        targetValue = targetFraction,
        animationSpec = tween(durationMillis = PlaybackProgressMath.TICK_MS.toInt(), easing = LinearEasing),
        label = "nowPlayingProgress",
    )
    var dragging by remember { mutableStateOf(false) }
    var dragValue by remember { mutableFloatStateOf(0f) }
    val fraction = if (dragging) dragValue else animatedFraction
    val shownMs = if (dragging) (dragValue * info.durationMs).toLong() else pos
    val timeStyle = MaterialTheme.typography.labelMedium.copy(fontSize = 18.sp)

    if (timesBelow) {
        Column(Modifier.fillMaxWidth()) {
            SeekTrack(
                fraction = fraction, dragging = dragging, canSeek = canSeek, compact = compact,
                durationMs = info.durationMs, seekTo = seekTo,
                modifier = Modifier.fillMaxWidth(),
                onDragging = { dragging = it },
                onDragValue = { dragValue = it },
            )
            Spacer(Modifier.height(2.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(formatTime(shownMs), style = timeStyle, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.weight(1f))
                Text(formatTime(info.durationMs), style = timeStyle, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    } else {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(formatTime(shownMs), style = timeStyle, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.width(12.dp))
            SeekTrack(
                fraction = fraction, dragging = dragging, canSeek = canSeek, compact = compact,
                durationMs = info.durationMs, seekTo = seekTo,
                modifier = Modifier.weight(1f),
                onDragging = { dragging = it },
                onDragValue = { dragValue = it },
            )
            Spacer(Modifier.width(12.dp))
            Text(formatTime(info.durationMs), style = timeStyle, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun SeekTrack(
    fraction: Float,
    dragging: Boolean,
    canSeek: Boolean,
    compact: Boolean,
    durationMs: Long,
    seekTo: (Long) -> Unit,
    modifier: Modifier,
    onDragging: (Boolean) -> Unit,
    onDragValue: (Float) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalDensity.current
    val thumbInsetPx = with(density) { 11.dp.toPx() }
    val slop = with(density) { 8.dp.toPx() }
    val pointerModifier = if (canSeek) {
        Modifier.pointerInput(canSeek, durationMs, thumbInsetPx) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                val width = size.width.toFloat()
                val downFraction = seekFraction(down.position.x, width, thumbInsetPx)
                var draggingNow = false
                var lastFraction = downFraction
                var released = false
                while (true) {
                    val event = awaitPointerEvent()
                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                    if (!change.pressed) {
                        released = true
                        break
                    }
                    if (!draggingNow && abs(change.position.x - down.position.x) > slop) {
                        draggingNow = true
                        onDragging(true)
                    }
                    if (draggingNow) {
                        lastFraction = seekFraction(change.position.x, width, thumbInsetPx)
                        onDragValue(lastFraction)
                        change.consume()
                    }
                }
                if (released) {
                    val finalFraction = if (draggingNow) lastFraction else downFraction
                    seekTo((finalFraction * durationMs).toLong())
                }
                onDragging(false)
            }
        }
    } else {
        Modifier
    }
    val semanticsModifier = Modifier.semantics {
        progressBarRangeInfo = ProgressBarRangeInfo(fraction, 0f..1f)
        if (canSeek) {
            setProgress { value ->
                seekTo((value.coerceIn(0f, 1f) * durationMs).toLong())
                true
            }
        }
    }
    Canvas(
        modifier = modifier
            .height(48.dp)
            .then(pointerModifier)
            .then(semanticsModifier),
    ) {
        val trackH = if (compact) 8.dp.toPx() else 10.dp.toPx()
        val cy = size.height / 2f
        val startX = thumbInsetPx
        val endX = size.width - thumbInsetPx
        val trackW = (endX - startX).coerceAtLeast(1f)
        val activeW = trackW * fraction.coerceIn(0f, 1f)
        // rest track
        drawRoundRect(
            color = cs.onSurface.copy(alpha = 0.14f),
            topLeft = Offset(startX, cy - trackH / 2f),
            size = Size(trackW, trackH),
            cornerRadius = CornerRadius(trackH / 2f),
        )
        if (activeW > 0f) {
            val activeBrush = Brush.horizontalGradient(
                colors = listOf(cs.primary, cs.tertiary),
                startX = startX, endX = endX,
            )
            // wider soft glow underneath the active part
            val glowH = trackH * 2.4f
            drawRoundRect(
                color = cs.primary.copy(alpha = 0.20f),
                topLeft = Offset(startX, cy - glowH / 2f),
                size = Size(activeW, glowH),
                cornerRadius = CornerRadius(glowH / 2f),
            )
            drawRoundRect(
                brush = activeBrush,
                topLeft = Offset(startX, cy - trackH / 2f),
                size = Size(activeW, trackH),
                cornerRadius = CornerRadius(trackH / 2f),
            )
        }
        if (canSeek) {
            val thumbX = startX + trackW * fraction.coerceIn(0f, 1f)
            val thumbR = if (dragging) 14.dp.toPx() else 11.dp.toPx()
            drawCircle(color = cs.primary.copy(alpha = 0.16f), radius = 18.dp.toPx(), center = Offset(thumbX, cy))
            drawCircle(color = Color.White, radius = thumbR, center = Offset(thumbX, cy))
            drawCircle(
                color = cs.primary,
                radius = thumbR,
                center = Offset(thumbX, cy),
                style = Stroke(width = 2.dp.toPx()),
            )
        }
    }
}

private fun seekFraction(x: Float, width: Float, inset: Float): Float {
    val usable = (width - inset * 2f).coerceAtLeast(1f)
    return ((x - inset) / usable).coerceIn(0f, 1f)
}

/** Transport cluster: glass previous/next, gradient play/pause with a soft halo. */
@Composable
private fun TransportCluster(
    source: PlaybackSource,
    state: SourceState,
    playSize: Dp,
    secondarySize: Dp = 76.dp,
    gap: Dp = 12.dp,
) {
    val cs = MaterialTheme.colorScheme
    val night = cs.background.luminance() < 0.5f
    val secondaryIcon = (secondarySize.value * 0.45f).dp
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(gap)) {
        GlassCircleButton(
            Icons.Rounded.SkipPrevious,
            stringResource(R.string.media_action_previous),
            onClick = source::previous,
            enabled = state.canPrevious,
            size = secondarySize,
            visualSize = secondarySize,
            iconSize = secondaryIcon,
        )
        Box(
            Modifier.size(playSize)
                .drawBehind {
                    val alpha = if (night) 0.22f else 0.12f
                    drawCircle(cs.primary.copy(alpha = alpha * 0.55f), radius = size.minDimension * 0.72f)
                    drawCircle(cs.primary.copy(alpha = alpha), radius = size.minDimension * 0.58f)
                }
                .clip(CircleShape)
                .carFocusHighlight(CircleShape)
                .clickable(onClick = source::playPause),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                Modifier.fillMaxSize().clip(CircleShape).background(
                    Brush.linearGradient(listOf(cs.primary, cs.tertiary)),
                ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    if (state.showPause) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                    stringResource(if (state.showPause) R.string.media_action_pause else R.string.media_action_play),
                    tint = cs.onPrimary,
                    modifier = Modifier.size(playSize * 0.46f),
                )
            }
        }
        GlassCircleButton(
            Icons.Rounded.SkipNext,
            stringResource(R.string.media_action_next),
            onClick = source::next,
            enabled = state.canNext,
            size = secondarySize,
            visualSize = secondarySize,
            iconSize = secondaryIcon,
        )
    }
}

/** Shared glass circular button used by the player transport and the top bar. */
@Composable
internal fun GlassCircleButton(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    size: Dp = 76.dp,
    visualSize: Dp = 64.dp,
    iconSize: Dp = 30.dp,
) {
    val skin = LocalSpatialSkin.current
    if (skin != null) {
        SpatialCircleButton(
            skin = skin,
            label = label,
            onClick = onClick,
            modifier = modifier,
            enabled = enabled,
            touchSize = size,
            visualSize = visualSize,
        ) {
            Icon(icon, null, tint = skin.tokens.ink, modifier = Modifier.size(iconSize))
        }
        return
    }
    val cs = MaterialTheme.colorScheme
    val night = cs.background.luminance() < 0.5f
    val fill = if (night) cs.surfaceContainer.copy(alpha = 0.58f) else cs.surfaceContainerLowest.copy(alpha = 0.80f)
    val shape = CircleShape
    Box(
        modifier.size(size).clip(shape)
            .alpha(if (enabled) 1f else 0.38f)
            .carFocusHighlight(shape)
            .clickable(enabled = enabled, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.size(visualSize).clip(shape).background(fill)
                .border(1.dp, cs.outlineVariant, shape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, null, tint = cs.onSurface, modifier = Modifier.size(iconSize))
        }
    }
}

/** Custom action row: measures its own width (inside the right column in landscape). */
@Composable
private fun PlayerActionsRow(
    hub: DefaultMediaHub,
    source: PlaybackSource,
    state: SourceState,
    setView: (MediaView) -> Unit,
    compact: Boolean,
    glassFill: Color,
    onShowOverflow: (List<PlayerActions.Chip>) -> Unit,
    compactStacked: Boolean = false,
    transportPlaySize: Dp = if (compact) 84.dp else 96.dp,
    transportSecondarySize: Dp = 76.dp,
    transportGap: Dp = 12.dp,
) {
    if (compactStacked) {
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            TransportCluster(
                source, state,
                playSize = transportPlaySize,
                secondarySize = transportSecondarySize,
                gap = transportGap,
            )
        }
        return
    }
    val playSize = transportPlaySize
    val textMeasurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val labelStyle = MaterialTheme.typography.labelLarge
    // Recompute with the current state: CustomAction.equals ignores `run`, so a remembered
    // chip list would keep closures from a previous connection/source after reconnect/app switch.
    val chips = PlayerActions.chips(state.actions)
    val queueLabel = stringResource(R.string.media_queue_title)
    val hasQueue = state.queue.isNotEmpty()
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val maxWidthDp = maxWidth.value
        val transportWidth = PlayerActions.transportWidthDp(
            playSize.value,
            transportSecondarySize.value,
            transportGap.value,
        )
        val sideBox = PlayerActions.sideBoxDp(maxWidthDp, transportWidth)
        val sideBudget = PlayerActions.sideBudgetDp(maxWidthDp, transportWidth)
        // Measure label text with the real font so layout matches rendered pill widths exactly.
        val measuredText = remember(chips, labelStyle, density) {
            chips.associateWith { chip ->
                if (chip.style == PlayerActions.Style.CIRCLE || chip.label.isEmpty()) {
                    0f
                } else {
                    with(density) {
                        textMeasurer.measure(chip.label, style = labelStyle, maxLines = 1, softWrap = false).size.width.toDp().value
                    }
                }
            }
        }
        val widthOf: (PlayerActions.Chip) -> Float = remember(measuredText) {
            { chip ->
                if (chip.style == PlayerActions.Style.CIRCLE) {
                    PlayerActions.TOUCH_CIRCLE_DP
                } else {
                    val textDp = measuredText[chip] ?: 0f
                    PlayerActions.touchWidthDp(PlayerActions.pillVisualWidthDp(chip.hasIcon, textDp))
                }
            }
        }
        val queueTextDp = remember(queueLabel, labelStyle, density) {
            with(density) {
                textMeasurer.measure(queueLabel, style = labelStyle, maxLines = 1, softWrap = false).size.width.toDp().value
            }
        }
        val queueVisualWidth = PlayerActions.pillVisualWidthDp(hasIcon = true, textWidthDp = queueTextDp)
        val queueTouchWidth = PlayerActions.touchWidthDp(queueVisualWidth)
        val queueIsCircle = hasQueue && (compact || maxWidth < 720.dp || queueTouchWidth > sideBudget)
        val queueWidth = when {
            !hasQueue -> 0f
            queueIsCircle -> PlayerActions.TOUCH_CIRCLE_DP
            else -> queueTouchWidth
        }
        val layout = PlayerActions.layout(
            chips, maxWidthDp, playSize.value, hasQueue, queueWidth, widthOf,
            secondarySizeDp = transportSecondarySize.value,
            transportGapDp = transportGap.value,
        )
        if (layout.stacked) {
            // Too narrow for the transport plus any full 76 dp control beside it: keep the
            // transport centered on its own row and put the queue/More in a full-width row, so
            // overflow stays reachable and no fixed 76 dp child is clamped.
            Column(
                Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                TransportCluster(
                    source, state,
                    playSize = playSize,
                    secondarySize = transportSecondarySize,
                    gap = transportGap,
                )
                if (hasQueue || layout.hasOverflow) {
                    Row(
                        Modifier.fillMaxWidth().height(76.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (hasQueue) {
                            QueueChip(queueIsCircle, queueVisualWidth, queueTouchWidth, glassFill) { setView(MediaView.QUEUE) }
                            if (layout.hasOverflow) Spacer(Modifier.width(PlayerActions.CHIP_GAP_DP.dp))
                        }
                        if (layout.hasOverflow) {
                            OverflowButton { onShowOverflow(layout.overflow) }
                        }
                    }
                }
            }
            return@BoxWithConstraints
        }
        // Actual side box width: a fallback More button may use the whole side box (>= 76 dp)
        // instead of being clamped to the narrower preferred budget.
        val sideGuard = sideBox.dp
        Row(Modifier.fillMaxWidth().height(playSize), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.CenterStart) {
                Row(
                    Modifier.widthIn(max = sideGuard),
                    horizontalArrangement = Arrangement.spacedBy(PlayerActions.CHIP_GAP_DP.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    layout.startVisible.forEach { chip ->
                        PlayerActionChip(
                            hub, chip, compact, glassFill,
                            visualWidthDp = PlayerActions.pillVisualWidthDp(chip.hasIcon, measuredText[chip] ?: 0f),
                            touchWidthDp = widthOf(chip),
                        )
                    }
                    if (layout.moreOnStart) {
                        OverflowButton { onShowOverflow(layout.overflow) }
                    }
                }
            }
            TransportCluster(
                source, state,
                playSize = playSize,
                secondarySize = transportSecondarySize,
                gap = transportGap,
            )
            Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.CenterEnd) {
                Row(
                    Modifier.widthIn(max = sideGuard),
                    horizontalArrangement = Arrangement.spacedBy(PlayerActions.CHIP_GAP_DP.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    layout.endVisible.forEach { chip ->
                        PlayerActionChip(
                            hub, chip, compact, glassFill,
                            visualWidthDp = PlayerActions.pillVisualWidthDp(chip.hasIcon, measuredText[chip] ?: 0f),
                            touchWidthDp = widthOf(chip),
                        )
                    }
                    if (layout.moreOnEnd) {
                        OverflowButton { onShowOverflow(layout.overflow) }
                    }
                    if (hasQueue) {
                        QueueChip(queueIsCircle, queueVisualWidth, queueTouchWidth, glassFill) { setView(MediaView.QUEUE) }
                    }
                }
            }
        }
    }
}

@Composable
private fun OverflowButton(onClick: () -> Unit) {
    GlassCircleButton(
        Icons.Rounded.MoreHoriz,
        stringResource(R.string.player_actions_more),
        onClick = onClick,
        size = 76.dp,
        visualSize = 64.dp,
        iconSize = 32.dp,
    )
}

@Composable
private fun PlayerActionChip(
    hub: DefaultMediaHub,
    chip: PlayerActions.Chip,
    compact: Boolean,
    glassFill: Color,
    visualWidthDp: Float,
    touchWidthDp: Float,
) {
    val cs = MaterialTheme.colorScheme
    val action = chip.action
    val iconBitmap = rememberIcon(hub.art, action.icon, 96)
    val skin = LocalSpatialSkin.current
    if (chip.style == PlayerActions.Style.CIRCLE) {
        val shape = CircleShape
        if (skin != null) {
            SpatialCircleButton(
                skin = skin,
                label = chip.contentDescription,
                onClick = { action.run() },
                touchSize = 76.dp,
                visualSize = 64.dp,
            ) {
                when {
                    chip.sparkle -> Icon(Icons.Rounded.AutoAwesome, null, tint = cs.primary, modifier = Modifier.size(30.dp))
                    iconBitmap != null -> Icon(iconBitmap.asImageBitmap(), null, tint = cs.primary, modifier = Modifier.size(30.dp))
                    else -> Icon(Icons.Rounded.MusicNote, null, tint = cs.primary, modifier = Modifier.size(30.dp))
                }
            }
            return
        }
        Box(
            Modifier.size(76.dp).clip(shape).carFocusHighlight(shape).clickable { action.run() }
                .semantics { contentDescription = chip.contentDescription },
            contentAlignment = Alignment.Center,
        ) {
            Box(
                Modifier.size(64.dp).clip(shape).background(glassFill)
                    .border(1.dp, cs.outlineVariant, shape),
                contentAlignment = Alignment.Center,
            ) {
                when {
                    chip.sparkle -> Icon(Icons.Rounded.AutoAwesome, null, tint = cs.primary, modifier = Modifier.size(30.dp))
                    iconBitmap != null -> Icon(iconBitmap.asImageBitmap(), null, tint = cs.primary, modifier = Modifier.size(30.dp))
                    else -> Icon(Icons.Rounded.MusicNote, null, tint = cs.primary, modifier = Modifier.size(30.dp))
                }
            }
        }
        return
    }
    val pillHeight = if (compact) 56.dp else 60.dp
    val shape = RoundedCornerShape(pillHeight / 2)
    val touchShape = RoundedCornerShape(38.dp)
    val borderColor = if (chip.sparkle) cs.primary.copy(alpha = 0.55f) else cs.outlineVariant
    if (skin != null) {
        val interaction = remember { MutableInteractionSource() }
        Box(
            Modifier.width(touchWidthDp.dp).height(76.dp).clip(touchShape).carFocusHighlight(touchShape)
                .clickable(interactionSource = interaction, indication = null) { action.run() }
                .semantics { contentDescription = chip.contentDescription },
            contentAlignment = Alignment.Center,
        ) {
            Row(
                Modifier.width(visualWidthDp.dp).height(pillHeight)
                    .liquidGlass(
                        tokens = skin.tokens,
                        shape = shape,
                        backdrop = skin.map,
                        fill = skin.tokens.chipFill,
                        pressScale = 0.95f,
                        drawShadow = false,
                        sharedInteractionSource = interaction,
                    )
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                when {
                    chip.sparkle -> Icon(Icons.Rounded.AutoAwesome, null, tint = cs.primary, modifier = Modifier.size(28.dp))
                    iconBitmap != null -> Icon(iconBitmap.asImageBitmap(), null, tint = cs.primary, modifier = Modifier.size(28.dp))
                }
                if (chip.label.isNotEmpty()) {
                    Text(
                        chip.label,
                        style = MaterialTheme.typography.labelLarge,
                        color = skin.tokens.ink,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Start,
                    )
                }
            }
        }
        return
    }
    Box(
        Modifier.width(touchWidthDp.dp).height(76.dp).clip(touchShape).carFocusHighlight(touchShape)
            .clickable { action.run() }
            .semantics { contentDescription = chip.contentDescription },
        contentAlignment = Alignment.Center,
    ) {
        Row(
            Modifier.width(visualWidthDp.dp).height(pillHeight).clip(shape)
                .background(cs.surfaceContainer.copy(alpha = 0.30f))
                .border(1.5.dp, borderColor, shape)
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            when {
                chip.sparkle -> Icon(Icons.Rounded.AutoAwesome, null, tint = cs.primary, modifier = Modifier.size(28.dp))
                iconBitmap != null -> Icon(iconBitmap.asImageBitmap(), null, tint = cs.primary, modifier = Modifier.size(28.dp))
            }
            if (chip.label.isNotEmpty()) {
                Text(
                    chip.label,
                    style = MaterialTheme.typography.labelLarge,
                    color = cs.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Start,
                )
            }
        }
    }
}

@Composable
private fun QueueChip(
    narrow: Boolean,
    visualWidthDp: Float,
    touchWidthDp: Float,
    glassFill: Color,
    onClick: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val label = stringResource(R.string.media_queue_title)
    if (narrow) {
        GlassCircleButton(
            Icons.AutoMirrored.Rounded.QueueMusic,
            label,
            onClick = onClick,
            size = 76.dp,
            visualSize = 64.dp,
            iconSize = 34.dp,
        )
        return
    }
    val skin = LocalSpatialSkin.current
    val pillHeight = 60.dp
    val shape = RoundedCornerShape(pillHeight / 2)
    val touchShape = RoundedCornerShape(38.dp)
    if (skin != null) {
        val interaction = remember { MutableInteractionSource() }
        Box(
            Modifier.width(touchWidthDp.dp).height(76.dp).clip(touchShape).carFocusHighlight(touchShape)
                .clickable(interactionSource = interaction, indication = null, onClick = onClick)
                .semantics { contentDescription = label },
            contentAlignment = Alignment.Center,
        ) {
            Row(
                Modifier.width(visualWidthDp.dp).height(pillHeight)
                    .liquidGlass(
                        tokens = skin.tokens,
                        shape = shape,
                        backdrop = skin.map,
                        fill = skin.tokens.chipFill,
                        pressScale = 0.95f,
                        drawShadow = false,
                        sharedInteractionSource = interaction,
                    )
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(Icons.AutoMirrored.Rounded.QueueMusic, null, tint = cs.primary, modifier = Modifier.size(28.dp))
                Text(label, style = MaterialTheme.typography.labelLarge, color = skin.tokens.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        return
    }
    Box(
        Modifier.width(touchWidthDp.dp).height(76.dp).clip(touchShape).carFocusHighlight(touchShape)
            .clickable(onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Row(
            Modifier.width(visualWidthDp.dp).height(pillHeight).clip(shape)
                .background(glassFill)
                .border(1.dp, cs.outlineVariant, shape)
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(Icons.AutoMirrored.Rounded.QueueMusic, null, tint = cs.primary, modifier = Modifier.size(28.dp))
            Text(label, style = MaterialTheme.typography.labelLarge, color = cs.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** Glass overflow panel listing actions that didn't fit in the side budget. */
@Composable
private fun ActionOverflowPanel(
    hub: DefaultMediaHub,
    actions: List<PlayerActions.Chip>,
    onDismiss: () -> Unit,
    showQueue: Boolean = false,
    onQueue: (() -> Unit)? = null,
) {
    val cs = MaterialTheme.colorScheme
    val interaction = remember { MutableInteractionSource() }
    val skin = LocalSpatialSkin.current
    BackHandler(enabled = true) { onDismiss() }
    val dimColor = if (skin != null) {
        val tokens = skin.tokens
        // Derive from the translucent tokens so the frost setting also deepens the dim scrim;
        // at frost 0 this matches the previous 0.45 / 0.25 alphas exactly.
        if (tokens.dark) {
            tokens.appScrim.copy(alpha = tokens.appScrim.alpha * (0.45f / 0.88f))
        } else {
            tokens.ink.copy(alpha = tokens.ink.alpha * 0.25f * (tokens.appScrim.alpha / 0.90f))
        }
    } else {
        Color.Black.copy(alpha = 0.28f)
    }
    Box(
        Modifier.fillMaxSize().background(dimColor)
            .clickable(interactionSource = interaction, indication = null, onClick = onDismiss),
    ) {
        val panelShape = if (skin != null) SpatialOuterShape else RoundedCornerShape(28.dp)
        val panelBase = Modifier.align(Alignment.Center)
            .widthIn(max = 460.dp).fillMaxWidth()
            .heightIn(max = 460.dp)
        val panelModifier = if (skin != null) {
            panelBase
                .clip(panelShape)
                .background(skin.tokens.sheetFill)
                .border(1.dp, skin.tokens.rimColors.first(), panelShape)
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = {})
                .verticalScroll(rememberScrollState())
                .padding(8.dp)
        } else {
            panelBase
                .clip(panelShape)
                .background(cs.surfaceContainerHigh)
                .border(1.dp, cs.outlineVariant, panelShape)
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = {})
                .verticalScroll(rememberScrollState())
                .padding(8.dp)
        }
        Column(panelModifier) {
            if (showQueue && onQueue != null) {
                val queueLabel = stringResource(R.string.media_queue_title)
                val rowShape = if (skin != null) SpatialInnerShape else RoundedCornerShape(20.dp)
                val rowModifier = if (skin != null) {
                    Modifier.fillMaxWidth().heightIn(min = 64.dp)
                        .clip(rowShape)
                        .background(skin.tokens.chipFill)
                        .carFocusHighlight(rowShape)
                        .clickable {
                            onDismiss()
                            onQueue()
                        }
                        .padding(horizontal = 16.dp, vertical = 10.dp)
                } else {
                    Modifier.fillMaxWidth().heightIn(min = 64.dp)
                        .clip(rowShape)
                        .carFocusHighlight(rowShape)
                        .clickable {
                            onDismiss()
                            onQueue()
                        }
                        .padding(horizontal = 16.dp, vertical = 10.dp)
                }
                Row(
                    rowModifier,
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    Icon(
                        Icons.AutoMirrored.Rounded.QueueMusic,
                        null,
                        tint = cs.primary,
                        modifier = Modifier.size(36.dp),
                    )
                    Text(
                        queueLabel,
                        style = MaterialTheme.typography.labelLarge,
                        color = skin?.tokens?.ink ?: cs.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.height(4.dp))
            }
            actions.forEach { chip ->
                val action = chip.action
                val iconBitmap = rememberIcon(hub.art, action.icon, 120)
                val rowShape = if (skin != null) SpatialInnerShape else RoundedCornerShape(20.dp)
                val rowModifier = if (skin != null) {
                    Modifier.fillMaxWidth().heightIn(min = 64.dp)
                        .clip(rowShape)
                        .background(skin.tokens.chipFill)
                        .carFocusHighlight(rowShape)
                        .clickable {
                            onDismiss()
                            action.run()
                        }
                        .padding(horizontal = 16.dp, vertical = 10.dp)
                } else {
                    Modifier.fillMaxWidth().heightIn(min = 64.dp)
                        .clip(rowShape)
                        .carFocusHighlight(rowShape)
                        .clickable {
                            onDismiss()
                            action.run()
                        }
                        .padding(horizontal = 16.dp, vertical = 10.dp)
                }
                Row(
                    rowModifier,
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    when {
                        chip.sparkle -> Icon(Icons.Rounded.AutoAwesome, null, tint = cs.primary, modifier = Modifier.size(36.dp))
                        iconBitmap != null -> Icon(iconBitmap.asImageBitmap(), null, tint = cs.primary, modifier = Modifier.size(36.dp))
                        else -> Icon(Icons.Rounded.MusicNote, null, tint = cs.primary, modifier = Modifier.size(36.dp))
                    }
                    Text(
                        chip.label.ifEmpty { action.id },
                        style = MaterialTheme.typography.labelLarge,
                        color = skin?.tokens?.ink ?: cs.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/** The play queue; tapping an entry jumps to it. */
@Composable
internal fun QueueView(source: PlaybackSource, state: SourceState, done: () -> Unit) {
    if (state.queue.isEmpty()) {
        Placeholder(stringResource(R.string.media_queue_empty), loading = false, icon = Icons.Rounded.LibraryMusic)
        return
    }
    val cs = MaterialTheme.colorScheme
    val skin = LocalSpatialSkin.current
    val list = rememberLazyListState(initialFirstVisibleItemIndex = state.queue.indexOfFirst { it.current }.coerceAtLeast(0))
    LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)) {
        // keyed on the position too: buggy apps repeat queue ids, and duplicate keys crash the list
        itemsIndexed(state.queue, key = { i, entry -> "$i:${entry.id}" }) { _, entry ->
            val content: @Composable RowScope.() -> Unit = {
                Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) {
                    if (entry.current) Icon(Icons.Rounded.GraphicEq, null, tint = cs.primary)
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(entry.title, style = MaterialTheme.typography.titleMedium,
                        color = if (skin != null) skin.tokens.ink else Color.Unspecified,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (entry.subtitle.isNotEmpty()) {
                        Text(entry.subtitle, style = MaterialTheme.typography.bodyMedium,
                            color = if (skin != null) (if (entry.current) skin.tokens.ink else skin.tokens.inkSecondary) else cs.onSurfaceVariant,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            if (skin != null) {
                SpatialGlassSurface(
                    skin = skin,
                    modifier = Modifier.fillMaxWidth(),
                    shape = SpatialInnerShape,
                    fill = if (entry.current) skin.tokens.chipActive else skin.tokens.fill,
                    onClick = { source.skipTo(entry); done() },
                    pressScale = 0.95f,
                    drawShadow = false,
                ) {
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = LocalCarDimens.current.touchTarget)
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        content = content,
                    )
                }
            } else {
                val shape = RoundedCornerShape(24.dp)
                val rowModifier = if (entry.current) {
                    Modifier.fillMaxWidth().heightIn(min = LocalCarDimens.current.touchTarget).clip(shape)
                        .background(cs.primary.copy(alpha = 0.16f))
                        .border(1.dp, cs.primary.copy(alpha = 0.5f), shape)
                        .carFocusHighlight(shape)
                        .clickable { source.skipTo(entry); done() }
                } else {
                    Modifier.fillMaxWidth().heightIn(min = LocalCarDimens.current.touchTarget).clip(shape)
                        .carFocusHighlight(shape)
                        .clickable { source.skipTo(entry); done() }
                }
                Row(
                    rowModifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    content = content,
                )
            }
        }
    }
}
