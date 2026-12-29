package dev.caraalink.carapp.fauto.media

import android.app.ActivityOptions
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Build
import android.view.Display
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Album
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.media3.common.MediaItem
import dev.caraalink.R
import dev.caraalink.carapp.fauto.ui.car.LocalSpatialSkin
import dev.caraalink.carapp.fauto.ui.car.LocalSpatialWindowChrome
import dev.caraalink.carapp.fauto.ui.car.SpatialBarAction
import dev.caraalink.carapp.fauto.ui.car.SpatialBarBack
import dev.caraalink.carapp.fauto.ui.car.SpatialBarTab
import dev.caraalink.carapp.fauto.ui.car.SpatialGlassSurface
import dev.caraalink.carapp.fauto.ui.car.SpatialInnerShape
import dev.caraalink.carapp.fauto.ui.car.SpatialOuterShape
import dev.caraalink.carapp.fauto.ui.car.carFocusHighlight
import dev.caraalink.carapp.fauto.ui.car.SpatialScreenScaffold
import dev.caraalink.carapp.fauto.ui.car.spatialPill
import dev.caraalink.carapp.fauto.ui.theme.LocalCarDimens
import dev.caraalink.ui.theme.spatial.liquidGlass

/**
 * Full-screen UI of one media app: a top bar (back, title or tabs, search, now playing) over the
 * browse tree, the now-playing view, the queue or the search keyboard.
 */
@Composable
internal fun MediaAppScreen(
    hub: DefaultMediaHub,
    app: MediaApp,
    driving: Boolean,
    modifier: Modifier,
    onExit: () -> Unit,
) {
    LaunchedEffect(app.service) { hub.select(app) }
    val current by hub.connection.collectAsState()
    val connection = current?.takeIf { it.app.service == app.service }
    val skin = LocalSpatialSkin.current
    if (connection == null) {
        if (skin != null) {
            val backLabel = stringResource(R.string.common_back)
            val chrome = LocalSpatialWindowChrome.current
            val leading: @Composable () -> Unit = if (chrome.active) {
                {
                    Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                        AppBadge(app, 44)
                    }
                }
            } else {
                { SpatialBarBack(skin, backLabel, onExit) }
            }
            SpatialScreenScaffold(
                skin = skin,
                modifier = modifier,
                leading = leading,
                title = app.label,
                content = {
                    Placeholder(
                        stringResource(R.string.media_connecting_to, app.label),
                        loading = true,
                        modifier = Modifier.fillMaxSize(),
                    )
                },
            )
        } else {
            Placeholder(
                stringResource(R.string.media_connecting_to, app.label),
                loading = true,
                modifier = modifier.background(MaterialTheme.colorScheme.background),
            )
        }
        return
    }
    val ui = remember(connection) { hub.uiFor(connection) }
    val status by connection.status.collectAsState()
    val source by connection.state.collectAsState()

    LaunchedEffect(status) { (status as? MediaConnection.Status.Ready)?.let(ui::onReady) }
    // subscribe to the levels the user can see, so lists refresh when the app changes them
    val watched = ui.watched
    LaunchedEffect(connection, watched) { connection.watch(watched) }
    LaunchedEffect(ui) {
        if (!ui.opened) {
            ui.opened = true
            if (connection.state.value.info?.playing == true) ui.view = MediaView.NOW_PLAYING
        }
    }
    val failed = status as? MediaConnection.Status.Failed
    val restrictedFallback = failed?.error?.restricted == true
    val sessions by hub.sessionSources.collectAsState()
    val restrictedSession = if (restrictedFallback) sessions.firstOrNull { it.packageName == app.packageName } else null
    val restrictedQueue = restrictedFallback && restrictedSession != null && ui.view == MediaView.QUEUE
    // The restricted session can disappear while the queue is open: fall back to the player view
    // (not the queue's title/back branch) so Back leaves to the dashboard cleanly.
    LaunchedEffect(restrictedFallback, restrictedSession, ui.view) {
        if (restrictedFallback && restrictedSession == null && ui.view == MediaView.QUEUE) {
            ui.view = MediaView.NOW_PLAYING
        }
    }
    // Restricted fallback: queue closes to the player, otherwise the back control leaves to the
    // dashboard. Normal views pop their own stack and exit from the root.
    val onBack: () -> Unit = {
        when {
            restrictedQueue -> ui.view = MediaView.NOW_PLAYING
            restrictedFallback -> onExit()
            ui.canGoBack -> ui.back()
            else -> onExit()
        }
    }
    BackHandler(enabled = true) { onBack() }

    val restrictedStateFlow = restrictedSession?.state
    val restrictedState: SourceState? by if (restrictedStateFlow != null) {
        restrictedStateFlow.collectAsState()
    } else {
        remember { mutableStateOf(null) }
    }
    // The player backdrop is full-bleed behind the top bar; browse/search and the restricted
    // no-session error stay on the flat background. A restricted session's own art backs the
    // restricted player/queue.
    val backdropVisible = (ui.view == MediaView.NOW_PLAYING || ui.view == MediaView.QUEUE) &&
        !(restrictedFallback && failed != null && restrictedSession == null)
    val backdropArt = if (restrictedFallback && restrictedSession != null) {
        restrictedState?.info?.art
    } else {
        source.info?.art
    }

    val rootModifier = if (skin != null) modifier else modifier.background(MaterialTheme.colorScheme.background)
    val windowChrome = LocalSpatialWindowChrome.current
    val inWindow = windowChrome.active
    // Restricted fallback player/error inside a Spatial window: no top bar (the window menu
    // handles close/full/replace) and the player fills the full window height. The compact player
    // header reserves the window-chrome end inset so its More button never collides with the menu.
    val hideBar = skin != null && restrictedFallback && !restrictedQueue && inWindow
    val headerEndInset = if (hideBar) windowChrome.topEndInset else 0.dp
    val mediaContent: @Composable () -> Unit = {
        Box(Modifier.fillMaxSize()) {
            if (restrictedFallback && failed != null) {
                RestrictedMediaBody(
                    hub = hub,
                    app = app,
                    error = failed.error,
                    session = restrictedSession,
                    ui = ui,
                    onRetry = connection::retry,
                    headerEndInset = headerEndInset,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                AnimatedContent(
                    targetState = ui.view,
                    transitionSpec = { fadeIn(tween(160)) togetherWith fadeOut(tween(120)) },
                    label = "media-view",
                ) { view ->
                    when (view) {
                        MediaView.BROWSE -> BrowseBody(hub, ui, status, source)
                        MediaView.NOW_PLAYING -> NowPlayingView(hub, connection, source, { ui.view = it }, app)
                        MediaView.QUEUE -> QueueView(connection, source) { ui.view = MediaView.NOW_PLAYING }
                        MediaView.SEARCH -> SearchView(ui, driving)
                    }
                }
            }
        }
    }
    if (skin == null) {
        Box(rootModifier) {
            AnimatedVisibility(
                visible = backdropVisible,
                enter = fadeIn(tween(160)),
                exit = fadeOut(tween(120)),
                modifier = Modifier.fillMaxSize(),
            ) {
                Crossfade(targetState = backdropArt, animationSpec = tween(400), label = "media-backdrop-art") { art ->
                    MediaBackdrop(art)
                }
            }
            Column(Modifier.fillMaxSize()) {
                // No background or divider: the screen backdrop (or flat base) shows behind the bar.
                TopBar(
                    app, ui, status, source, onBack,
                    queueVisible = if (restrictedFallback) restrictedQueue else ui.view == MediaView.QUEUE,
                )
                Box(Modifier.weight(1f).fillMaxWidth()) { mediaContent() }
            }
        }
    } else {
        val tabs = ui.tabs
        val ready = status as? MediaConnection.Status.Ready
        val backLabel = stringResource(R.string.common_back)
        val showTabs = !restrictedQueue && !restrictedFallback && ui.view == MediaView.BROWSE &&
            ui.stack.isEmpty() && !tabs.isNullOrEmpty()
        val barTitle: String? = when {
            restrictedQueue -> stringResource(R.string.media_queue_title)
            restrictedFallback -> app.label
            ui.view == MediaView.NOW_PLAYING -> if (inWindow) null else app.label
            ui.view == MediaView.QUEUE -> stringResource(R.string.media_queue_title)
            ui.view == MediaView.SEARCH -> ui.query.ifEmpty { stringResource(R.string.media_search_app, app.label) }
            ui.stack.isNotEmpty() -> ui.stack.last().title
            showTabs -> null
            else -> app.label
        }
        val browseAction = SpatialBarAction(
            icon = Icons.Rounded.LibraryMusic,
            label = stringResource(R.string.media_action_browse),
            onClick = { ui.view = MediaView.BROWSE },
        )
        val barPrimary = if (ui.view == MediaView.NOW_PLAYING && !restrictedFallback) browseAction else null
        val barActions = if (ui.view == MediaView.BROWSE && !restrictedFallback && ready?.searchSupported == true) {
            listOf(
                SpatialBarAction(
                    icon = Icons.Rounded.Search,
                    label = stringResource(R.string.media_action_search),
                    onClick = { ui.view = MediaView.SEARCH },
                ),
            )
        } else {
            emptyList()
        }
        val barChip: (@Composable () -> Unit)? = if (
            ui.view == MediaView.BROWSE && !restrictedFallback && source.info != null
        ) {
            { NowPlayingChip(source) { ui.view = MediaView.NOW_PLAYING } }
        } else {
            null
        }
        val barTabs: (@Composable RowScope.() -> Unit)? = if (showTabs && tabs != null) {
            {
                tabs.forEachIndexed { i, item ->
                    SpatialBarTab(
                        skin = skin,
                        label = item.titleText,
                        selected = i == ui.tab,
                        onClick = { ui.selectTab(i) },
                    )
                }
            }
        } else {
            null
        }
        // Spatial window root (browse with empty stack, connecting): no dead back arrow; the
        // window menu's Close leaves. Nested views and the player keep back (player -> browse,
        // restricted queue -> player). Fullscreen always shows back.
        val rootWindow = inWindow && !restrictedFallback && !ui.canGoBack
        val leading: @Composable () -> Unit = if (rootWindow) {
            {
                Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                    AppBadge(app, 44)
                }
            }
        } else {
            { SpatialBarBack(skin, backLabel, onBack) }
        }
        Box(rootModifier) {
            SpatialScreenScaffold(
                skin = skin,
                modifier = Modifier.fillMaxSize(),
                leading = leading,
                title = barTitle,
                tabs = barTabs,
                primary = barPrimary,
                actions = barActions,
                accentChip = barChip,
                barVisible = !hideBar,
                content = {
                    Box(Modifier.fillMaxSize()) { mediaContent() }
                },
            )
        }
    }
}

/** Full-bleed soft backdrop: album art wash, vertical scrim and two ambient radial glows. */
@Composable
private fun MediaBackdrop(art: Bitmap?) {
    val cs = MaterialTheme.colorScheme
    val night = cs.background.luminance() < 0.5f
    Box(Modifier.fillMaxSize().background(cs.background)) {
        if (art != null) {
            val wash = remember(art) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S || art.width <= 0 || art.height <= 0) art
                else runCatching { Bitmap.createScaledBitmap(art, 32, 32, true) }.getOrDefault(art)
            }
            val imageModifier = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                Modifier.fillMaxSize().blur(48.dp)
            } else {
                Modifier.fillMaxSize()
            }
            Image(
                wash.asImageBitmap(), null, imageModifier,
                contentScale = ContentScale.Crop,
                alpha = if (night) 0.30f else 0.12f,
            )
        }
        Box(
            Modifier.fillMaxSize().background(
                Brush.verticalGradient(
                    listOf(
                        cs.background.copy(alpha = 0.30f),
                        cs.background.copy(alpha = 0.62f),
                        cs.background.copy(alpha = 0.90f),
                    ),
                ),
            ),
        )
        val primaryAlpha = if (night) 0.24f else 0.10f
        val tertiaryAlpha = if (night) 0.16f else 0.08f
        Box(
            Modifier.fillMaxSize().drawBehind {
                val radius = maxOf(size.width, size.height) * 0.78f
                drawRect(
                    brush = Brush.radialGradient(
                        colors = listOf(cs.primary.copy(alpha = primaryAlpha), Color.Transparent),
                        center = Offset(size.width * 0.04f, size.height * 0.96f),
                        radius = radius,
                    ),
                )
                drawRect(
                    brush = Brush.radialGradient(
                        colors = listOf(cs.tertiary.copy(alpha = tertiaryAlpha), Color.Transparent),
                        center = Offset(size.width * 0.96f, size.height * 0.04f),
                        radius = radius,
                    ),
                )
            },
        )
    }
}

/**
 * Fallback for media apps whose browser refuses third-party hosts (Yandex Music/Plus and similar):
 * when they play, their system media session still exposes the current track, controls and queue.
 * Otherwise explain the restriction and give a shortcut to start the app on the phone.
 */
@Composable
private fun RestrictedMediaBody(
    hub: DefaultMediaHub,
    app: MediaApp,
    error: MediaError,
    session: PlaybackSource?,
    ui: MediaUi,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    headerEndInset: Dp = 0.dp,
) {
    if (session != null) {
        val state by session.state.collectAsState()
        if (ui.view == MediaView.QUEUE) {
            QueueView(session, state) { ui.view = MediaView.NOW_PLAYING }
        } else {
            NowPlayingView(hub, session, state, { view ->
                if (view == MediaView.QUEUE) ui.view = MediaView.QUEUE else onRetry()
            }, app, headerEndInset = headerEndInset)
        }
        return
    }
    val context = LocalContext.current
    val skin = LocalSpatialSkin.current
    val baseModifier = if (skin != null) modifier else modifier.background(MaterialTheme.colorScheme.background)
    // Short displays (e.g. 1024x540 fullscreen above the bottom bar) or narrow windows: tighten
    // the spacing/icon so the whole hint and both actions fit; very short heights still scroll.
    BoxWithConstraints(baseModifier) {
        val compact = maxHeight < 420.dp
        val badgeSize = if (compact) 48 else 72
        val outer = if (compact) 16.dp else 32.dp
        val gapIcon = if (compact) 8.dp else 20.dp
        val gapTitle = if (compact) 8.dp else 12.dp
        val gapActions = if (compact) 12.dp else 24.dp
        val scroll = rememberScrollState()
        Column(
            Modifier.fillMaxWidth()
                .verticalScroll(scroll)
                .heightIn(min = maxHeight)
                .padding(horizontal = outer, vertical = outer),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            AppBadge(app, badgeSize)
            Spacer(Modifier.height(gapIcon))
            Text(error.message, style = MaterialTheme.typography.titleLarge, color = skin?.tokens?.ink ?: Color.Unspecified, textAlign = TextAlign.Center)
            Spacer(Modifier.height(gapTitle))
            Text(
                stringResource(R.string.media_restricted_hint),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(gapActions))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Pill(stringResource(R.string.media_open_on_phone), selected = true, onClick = { openOnPhone(context, app.packageName) })
                Pill(stringResource(R.string.media_action_retry), selected = false, onClick = onRetry)
            }
        }
    }
}

/** Starts a phone app on the phone's own display, even from the car Presentation context. */
private fun openOnPhone(context: Context, packageName: String) {
    val intent = context.packageManager.getLaunchIntentForPackage(packageName)?.apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
    } ?: return
    val appContext = context.applicationContext
    runCatching {
        val options = ActivityOptions.makeBasic().setLaunchDisplayId(Display.DEFAULT_DISPLAY)
        appContext.startActivity(intent, options.toBundle())
    }.onFailure {
        runCatching { appContext.startActivity(intent) }
    }
}

@Composable
private fun TopBar(
    app: MediaApp,
    ui: MediaUi,
    status: MediaConnection.Status,
    source: SourceState,
    onBack: () -> Unit,
    queueVisible: Boolean = ui.view == MediaView.QUEUE,
) {
    val d = LocalCarDimens.current
    // Restricted-session fallback body is already the player, so the top bar uses the player
    // variant there too (and omits the browse button / now-playing chip).
    val restrictedFallback = (status as? MediaConnection.Status.Failed)?.error?.restricted == true
    val playerView = ui.view == MediaView.NOW_PLAYING || restrictedFallback
    val skin = LocalSpatialSkin.current
    val windowChrome = LocalSpatialWindowChrome.current
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val boundsW = maxWidth
        val activeChrome = windowChrome.active
        val endPad = if (activeChrome) 12.dp + windowChrome.topEndInset else 12.dp
        val rowInnerW = if (activeChrome) {
            (boundsW - 12.dp - endPad - 24.dp).coerceAtLeast(0.dp)
        } else {
            boundsW
        }
        val backW = d.touchTarget
        val wantBadge = playerView || !ui.canGoBack
        val showBadge = wantBadge && (!activeChrome || rowInnerW >= 360.dp)
        val badgeW = if (showBadge) 52.dp else 0.dp
        val wantPlayerAction = playerView && !restrictedFallback
        val ready = status as? MediaConnection.Status.Ready
        val wantSearch = !playerView && ready?.searchSupported == true && ui.view == MediaView.BROWSE
        val wantChip = !playerView && ui.view == MediaView.BROWSE && source.info != null
        var showSearch = wantSearch
        var showChip = wantChip
        if (activeChrome) {
            val available = (rowInnerW - backW - badgeW).coerceAtLeast(0.dp)
            if (showChip && showSearch && available < 76.dp + 8.dp + 120.dp) showSearch = false
            if (showChip && available < 120.dp) showChip = false
            if (showSearch && available < 76.dp) showSearch = false
            if (!showChip && !showSearch && wantSearch && available >= 76.dp) showSearch = true
        }
        val actionsW = (if (wantPlayerAction) 76.dp else 0.dp) +
            (if (showSearch) 76.dp else 0.dp) +
            (if (showChip) 120.dp else 0.dp) +
            (if (showSearch && showChip) 8.dp else 0.dp)
        val showTitle = !activeChrome || (rowInnerW - backW - badgeW - actionsW - 12.dp) >= 96.dp
        val content: @Composable RowScope.() -> Unit = {
            // Always give a visible exit: back to the previous media view, queue to the player, or
            // out to the dashboard from the root/restricted player.
            CircleButton(Icons.AutoMirrored.Rounded.ArrowBack, stringResource(R.string.common_back), onClick = onBack)
            if (showBadge) {
                Spacer(Modifier.width(8.dp))
                AppBadge(app, 44, ring = playerView)
            }
            if (showTitle) {
                Spacer(Modifier.width(12.dp))
                val tabs = ui.tabs
                Box(Modifier.weight(1f)) {
                    when {
                        queueVisible -> Title(stringResource(R.string.media_queue_title))
                        playerView -> Title(app.label)
                        ui.view == MediaView.SEARCH -> Title(ui.query.ifEmpty { stringResource(R.string.media_search_app, app.label) })
                        ui.stack.isNotEmpty() -> Title(ui.stack.last().title)
                        !tabs.isNullOrEmpty() -> Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            tabs.forEachIndexed { i, item -> Pill(item.titleText, selected = i == ui.tab, onClick = { ui.selectTab(i) }) }
                        }
                        else -> Title(app.label)
                    }
                }
            } else {
                Spacer(Modifier.weight(1f))
            }
            if (playerView) {
                if (wantPlayerAction) {
                    GlassCircleButton(
                        Icons.Rounded.LibraryMusic,
                        stringResource(R.string.media_action_browse),
                        onClick = { ui.view = MediaView.BROWSE },
                        size = d.touchTarget,
                        visualSize = 64.dp,
                        iconSize = 32.dp,
                    )
                }
            } else {
                if (showSearch) {
                    CircleButton(Icons.Rounded.Search, stringResource(R.string.media_action_search), onClick = { ui.view = MediaView.SEARCH })
                }
                if (showSearch && showChip) Spacer(Modifier.width(8.dp))
                if (showChip && source.info != null) {
                    NowPlayingChip(source) { ui.view = MediaView.NOW_PLAYING }
                }
            }
        }
        if (skin != null) {
            // Floating glass capsule: 84 dp tall inside the 92 dp top-bar slot, inset 12 dp sides / 8 dp top.
            Box(
                Modifier.fillMaxWidth().height(d.touchTarget + 16.dp)
                    .padding(start = 12.dp, end = endPad, top = 8.dp),
            ) {
                Row(
                    Modifier.fillMaxWidth().height(84.dp)
                        .liquidGlass(skin.tokens, SpatialOuterShape, skin.map, fill = skin.tokens.fill, drawShadow = false)
                        .padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    content = content,
                )
            }
        } else {
            Row(
                Modifier.fillMaxWidth().height(d.touchTarget + 16.dp).padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                content = content,
            )
        }
    }
}

@Composable
private fun Title(text: String) {
    Text(text, style = MaterialTheme.typography.headlineSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

@Composable
internal fun AppBadge(app: MediaApp, sizeDp: Int, ring: Boolean = false) {
    val primary = MaterialTheme.colorScheme.primary
    val badge = Modifier.size(sizeDp.dp)
        .then(
            if (ring) {
                Modifier.drawBehind {
                    drawCircle(primary.copy(alpha = 0.16f), radius = size.minDimension * 0.72f)
                }
            } else Modifier,
        )
        .clip(CircleShape)
        .then(if (ring) Modifier.border(1.5.dp, primary.copy(alpha = 0.55f), CircleShape) else Modifier)
    if (app.icon != null) {
        Image(app.icon.asImageBitmap(), app.label, badge)
    } else {
        Box(badge.background(MaterialTheme.colorScheme.primaryContainer), contentAlignment = Alignment.Center) {
            Text(app.label.take(1), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onPrimaryContainer)
        }
    }
}

/** Small "now playing" shortcut: the art with an equalizer badge. */
@Composable
private fun NowPlayingChip(source: SourceState, onClick: () -> Unit) {
    val info = source.info ?: return
    val skin = LocalSpatialSkin.current
    if (skin != null) {
        Row(
            Modifier.height(64.dp).spatialPill(skin, selected = false, onClick = onClick).padding(start = 8.dp, end = 20.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ArtBox(info.art, Icons.Rounded.MusicNote, Modifier.size(48.dp), CircleShape)
            Spacer(Modifier.width(12.dp))
            Icon(
                if (info.playing) Icons.Rounded.GraphicEq else Icons.Rounded.PlayArrow, stringResource(R.string.media_now_playing_label),
                tint = skin.tokens.ink, modifier = Modifier.size(32.dp),
            )
        }
        return
    }
    Row(
        Modifier.height(64.dp).clip(RoundedCornerShape(32.dp)).background(MaterialTheme.colorScheme.secondaryContainer)
            .carFocusHighlight(RoundedCornerShape(32.dp)).clickable(onClick = onClick).padding(start = 8.dp, end = 20.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ArtBox(info.art, Icons.Rounded.MusicNote, Modifier.size(48.dp), CircleShape)
        Spacer(Modifier.width(12.dp))
        Icon(
            if (info.playing) Icons.Rounded.GraphicEq else Icons.Rounded.PlayArrow, stringResource(R.string.media_now_playing_label),
            tint = MaterialTheme.colorScheme.onSecondaryContainer, modifier = Modifier.size(32.dp),
        )
    }
}

// ---------------------------------------------------------------- browse

@Composable
private fun BrowseBody(hub: DefaultMediaHub, ui: MediaUi, status: MediaConnection.Status, source: SourceState) {
    val level = ui.level
    Column(Modifier.fillMaxSize()) {
        val error = (status as? MediaConnection.Status.Failed)?.error ?: source.error
        if (error != null) {
            ErrorCard(
                error,
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                onRetry = if (status is MediaConnection.Status.Failed) ui.connection::retry else null,
            )
        }
        when {
            level != null -> BrowseLevel(hub, ui, level)
            status is MediaConnection.Status.Connecting -> Placeholder(stringResource(R.string.media_connecting_to, ui.connection.app.label), loading = true)
            status is MediaConnection.Status.Failed -> Unit
            else -> Placeholder(stringResource(R.string.common_loading), loading = true)
        }
    }
}

/**
 * One level as a single lazy grid: grid sections take one cell per item, list rows and headers
 * span the whole line, so mixed levels (albums grid, then tracks list) scroll as one.
 */
@Composable
private fun BrowseLevel(hub: DefaultMediaHub, ui: MediaUi, level: Level) {
    val loader = level.loader
    LaunchedEffect(level) {
        if (loader.items.isEmpty() && !loader.end) loader.loadMore()
    }
    val items = loader.items
    if (items.isEmpty()) {
        when {
            loader.error != null -> ErrorCard(loader.error!!, Modifier.fillMaxWidth().padding(16.dp), onRetry = loader::retry)
            loader.loading || !loader.end -> Placeholder(stringResource(R.string.common_loading), loading = true)
            else -> Placeholder(stringResource(R.string.media_nothing_here), loading = false, icon = Icons.Rounded.Folder)
        }
        return
    }
    val sections = remember(items, level.hints) { sections(items.map { it.entryHints() }, level.hints) }
    // load the next page when the user nears the end
    LaunchedEffect(level, loader) {
        snapshotFlow { (level.grid.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0) to level.grid.layoutInfo.totalItemsCount }
            .collect { (last, total) -> if (last >= total - 10) loader.loadMore() }
    }
    LazyVerticalGrid(
        columns = GridCells.Adaptive(170.dp),
        state = level.grid,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        sections.forEach { section ->
            if (section.title != null) {
                item(span = { GridItemSpan(maxLineSpan) }, contentType = "header") { SectionTitle(section.title) }
            }
            section.indices.forEach { i ->
                val item = items[i]
                if (section.style.isGrid) {
                    item(key = "${i}_${item.mediaId}", contentType = "tile") { Tile(hub, item, section.style) { ui.open(item) } }
                } else {
                    item(key = "${i}_${item.mediaId}", span = { GridItemSpan(maxLineSpan) }, contentType = "row") {
                        ItemRow(hub, item, section.style) { ui.open(item) }
                    }
                }
            }
        }
        if (loader.loading) {
            item(span = { GridItemSpan(maxLineSpan) }) { Placeholder("", loading = true, modifier = Modifier.height(96.dp)) }
        }
        // a later page failed: say so at the end, retrying only that page
        loader.error?.let { e ->
            item(span = { GridItemSpan(maxLineSpan) }, contentType = "more-error") {
                ErrorCard(
                    e.copy(message = stringResource(R.string.media_couldnt_load_more)),
                    Modifier.fillMaxWidth().padding(vertical = 8.dp),
                    onRetry = loader::retryMore,
                )
            }
        }
    }
}

private fun placeholderFor(item: MediaItem) = when {
    item.isBrowsableItem -> Icons.Rounded.Album
    else -> Icons.Rounded.MusicNote
}

@Composable
private fun ItemRow(hub: DefaultMediaHub, item: MediaItem, style: ContentStyle, onClick: () -> Unit) {
    val md = item.mediaMetadata
    val art = rememberArt(hub.art, md.artworkUri, md.artworkData, hub.connection.value?.packageName, 192)
    val skin = LocalSpatialSkin.current
    val content: @Composable RowScope.() -> Unit = {
        if (style.isCategory) {
            // category icons are monochrome glyphs: tint them instead of framing them like art
            val tint = MaterialTheme.colorScheme.primary
            if (art != null) Icon(art.asImageBitmap(), null, tint = tint, modifier = Modifier.size(40.dp))
            else Icon(Icons.Rounded.Folder, null, tint = tint, modifier = Modifier.size(40.dp))
        } else {
            ArtBox(art, placeholderFor(item), Modifier.size(64.dp), RoundedCornerShape(12.dp))
        }
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (item.isExplicit) ExplicitBadge()
                Text(item.titleText, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            val sub = item.subtitleText
            if (sub.isNotEmpty() && !style.isCategory) {
                Text(sub, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            item.completion?.let { done ->
                Spacer(Modifier.height(6.dp))
                LinearProgressIndicator(progress = { done }, modifier = Modifier.width(120.dp).height(4.dp).clip(RoundedCornerShape(2.dp)))
            }
        }
        if (item.isBrowsableItem) {
            Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(36.dp))
        }
    }
    if (skin != null) {
        SpatialGlassSurface(
            skin = skin,
            modifier = Modifier.fillMaxWidth(),
            shape = SpatialInnerShape,
            fill = skin.tokens.fill,
            onClick = onClick,
            pressScale = 0.95f,
            drawShadow = false,
        ) {
            Row(
                Modifier.fillMaxWidth().heightIn(min = LocalCarDimens.current.touchTarget)
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                content = content,
            )
        }
    } else {
        Row(
            Modifier.fillMaxWidth().heightIn(min = LocalCarDimens.current.touchTarget).clip(RoundedCornerShape(20.dp))
                .carFocusHighlight(RoundedCornerShape(20.dp)).clickable(onClick = onClick).padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            content = content,
        )
    }
}

@Composable
private fun Tile(hub: DefaultMediaHub, item: MediaItem, style: ContentStyle, onClick: () -> Unit) {
    val md = item.mediaMetadata
    val art = rememberArt(hub.art, md.artworkUri, md.artworkData, hub.connection.value?.packageName, 384)
    val skin = LocalSpatialSkin.current
    if (style.isCategory) {
        val categoryContent: @Composable ColumnScope.() -> Unit = {
            val tint = MaterialTheme.colorScheme.primary
            if (art != null) Icon(art.asImageBitmap(), null, tint = tint, modifier = Modifier.size(48.dp))
            else Icon(Icons.Rounded.Folder, null, tint = tint, modifier = Modifier.size(48.dp))
            Spacer(Modifier.height(10.dp))
            Text(item.titleText, style = MaterialTheme.typography.labelLarge,
                color = skin?.tokens?.ink ?: Color.Unspecified, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        if (skin != null) {
            SpatialGlassSurface(
                skin = skin,
                modifier = Modifier.fillMaxWidth(),
                shape = SpatialInnerShape,
                fill = skin.tokens.chipFill,
                onClick = onClick,
                pressScale = 0.95f,
                drawShadow = false,
            ) {
                Column(
                    Modifier.fillMaxWidth().padding(16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    content = categoryContent,
                )
            }
        } else {
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(MaterialTheme.colorScheme.surfaceContainer)
                    .carFocusHighlight(RoundedCornerShape(24.dp)).clickable(onClick = onClick).padding(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                content = categoryContent,
            )
        }
        return
    }
    val tileContent: @Composable ColumnScope.() -> Unit = {
        ArtBox(art, placeholderFor(item), Modifier.fillMaxWidth().aspectRatio(1f), if (skin != null) SpatialInnerShape else RoundedCornerShape(20.dp))
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 4.dp)) {
            if (item.isExplicit) ExplicitBadge()
            Text(item.titleText, style = MaterialTheme.typography.labelLarge,
                color = skin?.tokens?.ink ?: Color.Unspecified, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        val sub = item.subtitleText
        if (sub.isNotEmpty()) {
            Text(sub, style = MaterialTheme.typography.labelMedium,
                color = skin?.tokens?.inkSecondary ?: MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 4.dp))
        }
    }
    if (skin != null) {
        SpatialGlassSurface(
            skin = skin,
            modifier = Modifier.fillMaxWidth(),
            shape = SpatialInnerShape,
            fill = skin.tokens.chipFill,
            onClick = onClick,
            pressScale = 0.95f,
            drawShadow = false,
        ) {
            Column(Modifier.fillMaxWidth().padding(bottom = 8.dp), content = tileContent)
        }
    } else {
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp))
                .carFocusHighlight(RoundedCornerShape(20.dp)).clickable(onClick = onClick).padding(bottom = 8.dp),
            content = tileContent,
        )
    }
}

@Composable
private fun ExplicitBadge() {
    Box(
        Modifier.padding(end = 8.dp).size(24.dp).clip(RoundedCornerShape(4.dp)).background(MaterialTheme.colorScheme.onSurfaceVariant),
        contentAlignment = Alignment.Center,
    ) {
        Text("E", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.surface)
    }
}
