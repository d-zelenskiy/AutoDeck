package dev.caraalink.desktop

import android.content.Context
import android.media.AudioManager
import android.os.SystemClock
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import dev.caraalink.R
import dev.caraalink.carapp.fauto.ui.car.PhoneStatusCluster
import dev.caraalink.carapp.fauto.ui.car.StatusColors
import dev.caraalink.carapp.fauto.ui.car.StatusLayout
import dev.caraalink.aa.AaMetadata
import kotlinx.coroutines.delay
import java.util.Locale
import kotlin.math.roundToInt

class LauncherApp(val label: String, val component: String, val icon: ImageBitmap)

enum class LauncherTab { OVERVIEW, MAP, APPS, THEME }

@Composable
fun M3LauncherScreen(
    allApps: List<LauncherApp>,
    quickApps: List<LauncherApp>,
    loading: Boolean,
    themeId: Int,
    dark: Boolean,
    speedKmh: Float?,
    weather: LauncherWeather.Weather?,
    weatherError: String?,
    meta: AaMetadata.Snapshot,
    time: String,
    linkLabel: String,
    embeddedApps: List<LauncherApp>,
    connectingApp: LauncherApp?,
    connectingSlot: Int,
    onOpenSlot: (LauncherApp, Int) -> Unit,
    onRemoveWindow: (Int) -> Unit,
    onPickApps: () -> Unit,
    onBack: () -> Unit,
    onThemeChange: (Int, Boolean) -> Unit,
) {
    val palette = LauncherTheme.all[themeId.coerceIn(0, 3)]
    val c = if (dark) palette.dark else palette.light
    var tab by remember { mutableStateOf(LauncherTab.OVERVIEW) }
    var replaceTarget by remember { mutableStateOf<LauncherApp?>(null) }

    val requestOpen: (LauncherApp) -> Unit = { app ->
        if (connectingApp == null && embeddedApps.none { it.component == app.component }) {
            if (embeddedApps.size < 2) {
                onOpenSlot(app, embeddedApps.size)
            } else {
                replaceTarget = app
            }
        }
    }

    BackHandler(enabled = tab != LauncherTab.OVERVIEW) { tab = LauncherTab.OVERVIEW }

    Box(Modifier.fillMaxSize().background(c.bg)) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val boxWidth = maxWidth
            val landscape = boxWidth > maxHeight && boxWidth >= 600.dp
            if (landscape) {
                val base = LocalDensity.current
                val uiScale = minOf(1f, maxWidth.value / 1280f, maxHeight.value / 720f)
                CompositionLocalProvider(LocalDensity provides Density(base.density * uiScale, base.fontScale)) {
                    Row(
                        Modifier.fillMaxSize().padding(16.dp),
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        NavRail(c, tab, time, linkLabel, onTab = { tab = it }, onBack = onBack)
                        Box(Modifier.weight(1f).fillMaxHeight()) {
                            Box(
                                Modifier.fillMaxSize().graphicsLayer {
                                    alpha = if (tab == LauncherTab.OVERVIEW) 1f else 0f
                                },
                            ) {
                                OverviewContent(
                                    c = c,
                                    primary = embeddedApps.getOrNull(0),
                                    secondary = embeddedApps.getOrNull(1),
                                    connectingApp = connectingApp,
                                    connectingSlot = connectingSlot,
                                    speedKmh = speedKmh,
                                    weather = weather,
                                    weatherError = weatherError,
                                    media = meta.media,
                                    nav = meta.nav,
                                    quickApps = quickApps,
                                    embeddedApps = embeddedApps,
                                    onCloseWindow = onRemoveWindow,
                                    onRequestOpen = requestOpen,
                                    onOpenAppsTab = { tab = LauncherTab.APPS },
                                )
                            }
                            if (tab != LauncherTab.OVERVIEW) {
                                Box(
                                    Modifier.fillMaxSize().background(c.bg)
                                        .pointerInput(Unit) {
                                            awaitPointerEventScope { while (true) { awaitPointerEvent() } }
                                        },
                                ) {
                                    when (tab) {
                                        LauncherTab.MAP -> MapTabContent(
                                            c = c, nav = meta.nav,
                                            onOpenApps = { tab = LauncherTab.APPS },
                                            onOverview = { tab = LauncherTab.OVERVIEW },
                                            onBack = onBack,
                                        )
                                        LauncherTab.APPS -> AppsTabContent(
                                            c = c, allApps = allApps, loading = loading,
                                            embeddedApps = embeddedApps,
                                            onOpen = requestOpen,
                                            onPickApps = onPickApps,
                                        )
                                        LauncherTab.THEME -> ThemeTabContent(
                                            c = c, themeId = themeId, dark = dark,
                                            onThemeChange = onThemeChange,
                                        )
                                        LauncherTab.OVERVIEW -> Unit
                                    }
                                }
                            }
                        }
                    }
                }
            } else {
                Column(
                    Modifier.fillMaxSize().padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp)).background(c.surfaceLow)
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("AUTODECK", color = c.primary, fontSize = 14.sp, fontWeight = FontWeight.Black, letterSpacing = 1.sp)
                        Spacer(Modifier.weight(1f))
                        Text(time, color = c.onSurface, fontSize = 16.sp, fontWeight = FontWeight.ExtraBold)
                        Spacer(Modifier.width(10.dp))
                        PhoneStatusCluster(
                            StatusColors(c.onSurface, c.onSurfaceVariant, c.error, c.surfaceLow),
                            if (boxWidth >= 420.dp) StatusLayout.Bar else StatusLayout.BatteryOnly,
                        )
                        Spacer(Modifier.width(10.dp))
                        Box(
                            Modifier.clip(RoundedCornerShape(999.dp)).background(c.primaryContainer)
                                .clickable(onClick = onBack).padding(horizontal = 12.dp, vertical = 6.dp),
                        ) {
                            Text("AA", color = c.onPrimaryContainer, fontSize = 12.sp, fontWeight = FontWeight.ExtraBold)
                        }
                    }
                    Box(Modifier.weight(1f).fillMaxWidth()) {
                        Box(
                            Modifier.fillMaxSize().graphicsLayer {
                                alpha = if (tab == LauncherTab.OVERVIEW) 1f else 0f
                            },
                        ) {
                            OverviewPortrait(
                                c = c,
                                primary = embeddedApps.getOrNull(0),
                                secondary = embeddedApps.getOrNull(1),
                                connectingApp = connectingApp,
                                connectingSlot = connectingSlot,
                                speedKmh = speedKmh,
                                weather = weather,
                                weatherError = weatherError,
                                media = meta.media,
                                nav = meta.nav,
                                quickApps = quickApps,
                                embeddedApps = embeddedApps,
                                onCloseWindow = onRemoveWindow,
                                onRequestOpen = requestOpen,
                                onOpenAppsTab = { tab = LauncherTab.APPS },
                            )
                        }
                        if (tab != LauncherTab.OVERVIEW) {
                            Box(
                                Modifier.fillMaxSize().background(c.bg)
                                    .pointerInput(Unit) {
                                        awaitPointerEventScope { while (true) { awaitPointerEvent() } }
                                    },
                            ) {
                                when (tab) {
                                    LauncherTab.MAP -> MapTabContent(
                                        c = c, nav = meta.nav,
                                        onOpenApps = { tab = LauncherTab.APPS },
                                        onOverview = { tab = LauncherTab.OVERVIEW },
                                        onBack = onBack,
                                    )
                                    LauncherTab.APPS -> AppsTabContent(
                                        c = c, allApps = allApps, loading = loading,
                                        embeddedApps = embeddedApps,
                                        onOpen = requestOpen,
                                        onPickApps = onPickApps,
                                    )
                                    LauncherTab.THEME -> ThemeTabContent(
                                        c = c, themeId = themeId, dark = dark,
                                        onThemeChange = onThemeChange,
                                    )
                                    LauncherTab.OVERVIEW -> Unit
                                }
                            }
                        }
                    }
                    NavBottomBar(c, tab, onTab = { tab = it }, onBack = onBack)
                }
            }
        }
    }

    val target = replaceTarget
    if (target != null) {
        SlotDialog(
            c = c, app = target,
            primary = embeddedApps.getOrNull(0),
            secondary = embeddedApps.getOrNull(1),
            onDismiss = { replaceTarget = null },
            onReplace = { slot ->
                replaceTarget = null
                onOpenSlot(target, slot)
            },
        )
    }
}

// --- navigation ---

@Composable
private fun NavRail(
    c: LauncherColors,
    tab: LauncherTab,
    time: String,
    linkLabel: String,
    onTab: (LauncherTab) -> Unit,
    onBack: () -> Unit,
) {
    Column(
        Modifier.width(92.dp).fillMaxHeight().clip(RoundedCornerShape(28.dp)).background(c.surfaceLow)
            .padding(vertical = 16.dp, horizontal = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Box(
            Modifier.size(60.dp).clip(RoundedCornerShape(20.dp)).background(c.primaryContainer)
                .clickable(onClick = onBack),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painterResource(R.drawable.ic_m3_car), contentDescription = stringResource(R.string.hud_back),
                tint = c.onPrimaryContainer, modifier = Modifier.size(28.dp),
            )
        }
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            LauncherTab.values().forEach { t ->
                val active = t == tab
                Column(
                    Modifier.fillMaxWidth().clickable { onTab(t) }.padding(vertical = 2.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box(
                        Modifier.size(60.dp, 36.dp).clip(RoundedCornerShape(999.dp))
                            .background(if (active) c.secondaryContainer else Color.Transparent),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            painterResource(tabIcon(t)), contentDescription = null,
                            tint = if (active) c.onSecondaryContainer else c.onSurfaceVariant,
                            modifier = Modifier.size(24.dp),
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        stringResource(tabLabel(t)), color = if (active) c.onSurface else c.onSurfaceVariant,
                        fontSize = 12.sp, fontWeight = if (active) FontWeight.Bold else FontWeight.Medium, maxLines = 1,
                    )
                }
            }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(time, color = c.onSurface, fontSize = 18.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1)
            Spacer(Modifier.height(4.dp))
            PhoneStatusCluster(
                StatusColors(c.onSurface, c.onSurfaceVariant, c.error, c.surfaceLow),
                StatusLayout.BatteryOnly,
            )
            Spacer(Modifier.height(2.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(linkLabel, color = c.onSurfaceVariant, fontSize = 11.sp)
                Text("BT", color = c.onSurfaceVariant, fontSize = 11.sp)
            }
        }
    }
}

@Composable
private fun NavBottomBar(
    c: LauncherColors,
    tab: LauncherTab,
    onTab: (LauncherTab) -> Unit,
    onBack: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp)).background(c.surfaceLow)
            .padding(horizontal = 8.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(48.dp).clip(RoundedCornerShape(16.dp)).background(c.primaryContainer)
                .clickable(onClick = onBack),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painterResource(R.drawable.ic_m3_car), contentDescription = stringResource(R.string.hud_back),
                tint = c.onPrimaryContainer, modifier = Modifier.size(24.dp),
            )
        }
        LauncherTab.values().forEach { t ->
            val active = t == tab
            Column(
                Modifier.weight(1f).clickable { onTab(t) }.padding(vertical = 3.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(
                    Modifier.size(52.dp, 32.dp).clip(RoundedCornerShape(999.dp))
                        .background(if (active) c.secondaryContainer else Color.Transparent),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painterResource(tabIcon(t)), contentDescription = null,
                        tint = if (active) c.onSecondaryContainer else c.onSurfaceVariant,
                        modifier = Modifier.size(21.dp),
                    )
                }
                Text(
                    stringResource(tabLabel(t)), color = if (active) c.onSurface else c.onSurfaceVariant,
                    fontSize = 10.sp, fontWeight = if (active) FontWeight.Bold else FontWeight.Medium, maxLines = 1,
                )
            }
        }
    }
}

private fun tabIcon(t: LauncherTab): Int = when (t) {
    LauncherTab.OVERVIEW -> R.drawable.ic_m3_dashboard
    LauncherTab.MAP -> R.drawable.ic_m3_nav
    LauncherTab.APPS -> R.drawable.ic_m3_apps
    LauncherTab.THEME -> R.drawable.ic_m3_theme
}

private fun tabLabel(t: LauncherTab): Int = when (t) {
    LauncherTab.OVERVIEW -> R.string.launcher_tab_overview
    LauncherTab.MAP -> R.string.launcher_tab_map
    LauncherTab.APPS -> R.string.launcher_tab_apps
    LauncherTab.THEME -> R.string.launcher_tab_theme
}

// --- overview ---

@Composable
private fun OverviewContent(
    c: LauncherColors,
    primary: LauncherApp?,
    secondary: LauncherApp?,
    connectingApp: LauncherApp?,
    connectingSlot: Int,
    speedKmh: Float?,
    weather: LauncherWeather.Weather?,
    weatherError: String?,
    media: AaMetadata.MediaState?,
    nav: AaMetadata.NavState?,
    quickApps: List<LauncherApp>,
    embeddedApps: List<LauncherApp>,
    onCloseWindow: (Int) -> Unit,
    onRequestOpen: (LauncherApp) -> Unit,
    onOpenAppsTab: () -> Unit,
) {
    Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        MapCard(
            c = c, modifier = Modifier.weight(1.35f).fillMaxHeight(),
            app = primary, connecting = connectingApp?.takeIf { connectingSlot == 0 },
            nav = nav,
            onClose = { onCloseWindow(0) }, onOpenApps = onOpenAppsTab,
        )
        Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Row(Modifier.fillMaxWidth().height(168.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                SpeedCard(c, speedKmh, Modifier.weight(1f).fillMaxHeight())
                WeatherCard(c, weather, weatherError, Modifier.weight(1f).fillMaxHeight())
            }
            MediaCard(
                c = c, modifier = Modifier.weight(1f).fillMaxWidth(),
                app = secondary, connecting = connectingApp?.takeIf { connectingSlot == 1 },
                media = media,
                onClose = { onCloseWindow(1) },
            )
            QuickAppsCard(
                c, apps = quickApps, embeddedApps = embeddedApps,
                modifier = Modifier.fillMaxWidth().height(116.dp),
                onOpen = onRequestOpen,
            )
        }
    }
}

@Composable
private fun OverviewPortrait(
    c: LauncherColors,
    primary: LauncherApp?,
    secondary: LauncherApp?,
    connectingApp: LauncherApp?,
    connectingSlot: Int,
    speedKmh: Float?,
    weather: LauncherWeather.Weather?,
    weatherError: String?,
    media: AaMetadata.MediaState?,
    nav: AaMetadata.NavState?,
    quickApps: List<LauncherApp>,
    embeddedApps: List<LauncherApp>,
    onCloseWindow: (Int) -> Unit,
    onRequestOpen: (LauncherApp) -> Unit,
    onOpenAppsTab: () -> Unit,
) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        MapCard(
            c = c, modifier = Modifier.fillMaxWidth().height(300.dp),
            app = primary, connecting = connectingApp?.takeIf { connectingSlot == 0 },
            nav = nav,
            onClose = { onCloseWindow(0) }, onOpenApps = onOpenAppsTab,
        )
        Row(Modifier.fillMaxWidth().height(170.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            SpeedCard(c, speedKmh, Modifier.weight(1f).fillMaxHeight())
            WeatherCard(c, weather, weatherError, Modifier.weight(1f).fillMaxHeight())
        }
        MediaCard(
            c = c, modifier = Modifier.fillMaxWidth().height(300.dp),
            app = secondary, connecting = connectingApp?.takeIf { connectingSlot == 1 },
            media = media,
            onClose = { onCloseWindow(1) },
        )
        QuickAppsCard(
            c, apps = quickApps, embeddedApps = embeddedApps,
            modifier = Modifier.fillMaxWidth().height(112.dp),
            onOpen = onRequestOpen,
        )
        Spacer(Modifier.height(4.dp))
    }
}

@Composable
private fun MapCard(
    c: LauncherColors,
    modifier: Modifier,
    app: LauncherApp?,
    connecting: LauncherApp?,
    nav: AaMetadata.NavState?,
    onClose: () -> Unit,
    onOpenApps: () -> Unit,
) {
    Box(modifier.clip(RoundedCornerShape(28.dp)).background(c.surfaceLow)) {
        when {
            app != null -> {
                EmbeddedAppView(c, app, Modifier.fillMaxSize())
                Row(
                    Modifier.align(Alignment.TopStart).fillMaxWidth().padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        Modifier.clip(RoundedCornerShape(999.dp)).background(c.surface.copy(alpha = 0.94f))
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                    ) {
                        Text(
                            app.label, color = c.onSurface, fontSize = 14.sp, fontWeight = FontWeight.Bold,
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Spacer(Modifier.weight(1f))
                    CloseChip(c, onClose)
                }
            }
            connecting != null -> ConnectingWindow(c)
            else -> {
                Box(Modifier.fillMaxSize().clickable(onClick = onOpenApps)) {
                    Canvas(Modifier.fillMaxSize()) {
                        val w = size.width
                        val h = size.height
                        val outline = c.outlineVariant
                        val road1 = Path().apply {
                            moveTo(-0.02f * w, 0.86f * h)
                            cubicTo(0.30f * w, 0.74f * h, 0.48f * w, 0.50f * h, 1.02f * w, 0.14f * h)
                        }
                        val road2 = Path().apply {
                            moveTo(0.20f * w, -0.02f * h)
                            lineTo(0.48f * w, 0.50f * h)
                            lineTo(0.74f * w, 1.02f * h)
                        }
                        val route = Path().apply {
                            moveTo(-0.02f * w, 0.86f * h)
                            cubicTo(0.30f * w, 0.74f * h, 0.48f * w, 0.50f * h, 0.74f * w, 1.02f * h)
                        }
                        drawPath(road1, outline, style = Stroke(width = 26.dp.toPx(), cap = StrokeCap.Round))
                        drawPath(road2, outline, style = Stroke(width = 18.dp.toPx(), cap = StrokeCap.Round))
                        drawPath(route, c.primary, style = Stroke(width = 12.dp.toPx(), cap = StrokeCap.Round))
                    }
                    Box(
                        Modifier.align(Alignment.Center).size(54.dp).clip(CircleShape).background(c.primary),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            painterResource(R.drawable.ic_m3_nav), contentDescription = null,
                            tint = c.onPrimary, modifier = Modifier.size(28.dp),
                        )
                    }
                    Box(
                        Modifier.align(Alignment.TopStart).padding(18.dp).clip(RoundedCornerShape(999.dp))
                            .background(c.secondaryContainer).padding(horizontal = 12.dp, vertical = 6.dp),
                    ) {
                        Text(
                            stringResource(R.string.launcher_nav_title), color = c.onSecondaryContainer,
                            fontSize = 12.sp, fontWeight = FontWeight.Bold,
                        )
                    }
                    TurnBanner(c, nav, Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(20.dp))
                }
            }
        }
    }
}

@Composable
private fun TurnBanner(c: LauncherColors, nav: AaMetadata.NavState?, modifier: Modifier) {
    val active = nav?.active == true
    val km = stringResource(R.string.launcher_unit_km)
    val m = stringResource(R.string.launcher_unit_m)
    val min = stringResource(R.string.launcher_unit_min)
    val distance = nav?.distanceMeters?.takeIf { active || it > 0 }?.let { meters ->
        if (meters >= 1000) String.format(Locale.getDefault(), "%.1f $km", meters / 1000f) else "$meters $m"
    } ?: "—"
    val road = nav?.road?.takeIf { it.isNotBlank() } ?: stringResource(R.string.launcher_nav_inactive)
    val eta = if (nav != null) {
        listOfNotNull(
            nav.timeSeconds?.let { "${(it / 60).coerceAtLeast(1)} $min" },
            nav.destinationMeters?.let {
                if (it >= 1000) String.format(Locale.getDefault(), "%.1f $km", it / 1000f) else "$it $m"
            },
        ).joinToString(" • ").ifBlank { stringResource(R.string.launcher_nav_no_route) }
    } else stringResource(R.string.launcher_nav_no_route)
    Row(
        modifier.clip(RoundedCornerShape(20.dp)).background(c.primaryContainer).padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Box(
            Modifier.size(52.dp).clip(RoundedCornerShape(16.dp)).background(c.primary),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painterResource(R.drawable.ic_m3_turn_right), contentDescription = null,
                tint = c.onPrimary, modifier = Modifier.size(32.dp),
            )
        }
        Column(Modifier.weight(1f)) {
            Text(distance, color = c.onPrimaryContainer, fontSize = 26.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1)
            Text(
                road, color = c.onPrimaryContainer, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        Box(
            Modifier.clip(RoundedCornerShape(999.dp)).background(c.surfaceHigh).padding(horizontal = 14.dp, vertical = 8.dp),
        ) {
            Text(eta, color = c.onSurface, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1)
        }
    }
}

@Composable
private fun SpeedCard(c: LauncherColors, speedKmh: Float?, modifier: Modifier) {
    var simulated by remember { mutableStateOf<Float?>(null) }
    val shown = simulated ?: (speedKmh ?: 0f)
    Box(modifier.clip(RoundedCornerShape(28.dp)).background(c.surface).padding(18.dp)) {
        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.SpaceBetween) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Box(
                    Modifier.clip(RoundedCornerShape(999.dp)).background(c.secondaryContainer)
                        .padding(horizontal = 10.dp, vertical = 4.dp),
                ) {
                    Text(stringResource(R.string.launcher_gear_auto), color = c.onSecondaryContainer, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
                Box(
                    Modifier.size(30.dp).clip(CircleShape).border(3.dp, Color(0xFFE53935), CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("60", color = c.onSurface, fontSize = 11.sp, fontWeight = FontWeight.ExtraBold)
                }
            }
            Row(verticalAlignment = Alignment.Bottom, modifier = Modifier.clickable { simulated = null }) {
                Text(
                    shown.roundToInt().coerceAtLeast(0).toString(), color = c.primary,
                    fontSize = 46.sp, fontWeight = FontWeight.Black, lineHeight = 46.sp,
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    stringResource(R.string.launcher_unit_speed), color = c.onSurfaceVariant, fontSize = 14.sp,
                    modifier = Modifier.padding(bottom = 6.dp),
                )
            }
            Slider(
                value = shown.coerceIn(0f, 140f),
                onValueChange = { simulated = it },
                valueRange = 0f..140f,
                modifier = Modifier.fillMaxWidth().height(28.dp),
                colors = SliderDefaults.colors(
                    thumbColor = c.primary,
                    activeTrackColor = c.primary,
                    inactiveTrackColor = c.surfaceHigh,
                    activeTickColor = Color.Transparent,
                    inactiveTickColor = Color.Transparent,
                ),
            )
        }
    }
}

@Composable
private fun WeatherCard(c: LauncherColors, weather: LauncherWeather.Weather?, error: String?, modifier: Modifier) {
    val temp = weather?.tempC?.roundToInt()
    val tempText = if (temp == null) "—°" else "$temp°".replace("-", "−")
    val desc = when {
        weather != null -> LauncherWeather.conditionLabel(androidx.compose.ui.platform.LocalContext.current, weather.weatherCode, weather.tempC).lowercase(Locale.getDefault()).replaceFirstChar { it.uppercase() }
        error == "NO_PERM" -> stringResource(R.string.launcher_weather_no_perm)
        error == "NO_GPS" -> stringResource(R.string.launcher_weather_no_gps)
        error == "OFFLINE" -> stringResource(R.string.launcher_weather_offline)
        else -> stringResource(R.string.launcher_weather_loading)
    }
    val sub = if (weather != null) {
        listOfNotNull(weather.city, stringResource(R.string.launcher_feels, weather.feelsLikeC.roundToInt().toString().replace("-", "−")))
            .joinToString(" • ")
    } else ""
    Box(modifier.clip(RoundedCornerShape(28.dp)).background(c.surface).padding(18.dp)) {
        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.SpaceBetween) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Icon(
                    painterResource(R.drawable.ic_m3_cloud), contentDescription = null,
                    tint = c.primary, modifier = Modifier.size(34.dp),
                )
                Text(tempText, color = c.onSurface, fontSize = 38.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1)
            }
            Column {
                Text(
                    desc, color = c.onSurface, fontSize = 15.sp, fontWeight = FontWeight.Bold,
                    maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
                if (sub.isNotBlank()) {
                    Spacer(Modifier.height(2.dp))
                    Text(sub, color = c.onSurfaceVariant, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

@Composable
private fun MediaCard(
    c: LauncherColors,
    modifier: Modifier,
    app: LauncherApp?,
    connecting: LauncherApp?,
    media: AaMetadata.MediaState?,
    onClose: () -> Unit,
) {
    Box(modifier.clip(RoundedCornerShape(28.dp)).background(c.surface)) {
        when {
            app != null -> Column(Modifier.fillMaxSize().padding(14.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        app.label, color = c.onSurface, fontSize = 16.sp, fontWeight = FontWeight.ExtraBold,
                        maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                    )
                    CloseChip(c, onClose)
                }
                Spacer(Modifier.height(8.dp))
                EmbeddedAppView(c, app, Modifier.weight(1f).fillMaxWidth())
            }
            connecting != null -> ConnectingWindow(c)
            else -> MediaPlayerContent(c, media)
        }
    }
}

@Composable
private fun MediaPlayerContent(c: LauncherColors, media: AaMetadata.MediaState?) {
    val context = LocalContext.current
    val audioManager = remember(context) { context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager }
    val sendMediaKey: (Int) -> Unit = { code ->
        val am = audioManager
        if (am != null) {
            val now = SystemClock.uptimeMillis()
            runCatching {
                am.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, code, 0))
                am.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, code, 0))
            }
        }
    }
    var progress by remember(media?.song) { mutableStateOf(if (media?.song != null) 0.42f else 0f) }
    LaunchedEffect(media?.playing, media?.song) {
        if (media?.playing == true) {
            val duration = (media.durationSeconds ?: 180).coerceAtLeast(30)
            while (true) {
                delay(1000)
                progress = (progress + 1f / duration) % 1f
            }
        }
    }
    Column(
        Modifier.fillMaxSize().padding(20.dp),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Box(
                Modifier.size(64.dp).clip(RoundedCornerShape(18.dp)).background(c.primaryContainer),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painterResource(R.drawable.ic_m3_music), contentDescription = null,
                    tint = c.onPrimaryContainer, modifier = Modifier.size(32.dp),
                )
            }
            Column(Modifier.weight(1f)) {
                Text(
                    media?.song ?: stringResource(R.string.launcher_no_track),
                    color = c.onSurface, fontSize = 18.sp, fontWeight = FontWeight.ExtraBold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    listOfNotNull(media?.artist, media?.album).joinToString(" • ")
                        .ifBlank { media?.source ?: stringResource(R.string.launcher_media_source) },
                    color = c.onSurfaceVariant, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Box(Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(999.dp)).background(c.surfaceHigh)) {
            Box(
                Modifier.fillMaxHeight().fillMaxWidth(progress.coerceIn(0f, 1f)).clip(RoundedCornerShape(999.dp))
                    .background(c.primary),
            )
        }
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            MediaButton(c, R.drawable.ic_m3_prev, KeyEvent.KEYCODE_MEDIA_PREVIOUS, primary = false, height = 54.dp, modifier = Modifier.weight(1f), onKey = sendMediaKey)
            MediaButton(
                c, if (media?.playing == true) R.drawable.ic_m3_pause else R.drawable.ic_m3_play,
                KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, primary = true, height = 58.dp, modifier = Modifier.weight(1.4f), onKey = sendMediaKey,
            )
            MediaButton(c, R.drawable.ic_m3_next, KeyEvent.KEYCODE_MEDIA_NEXT, primary = false, height = 54.dp, modifier = Modifier.weight(1f), onKey = sendMediaKey)
        }
    }
}

@Composable
private fun MediaButton(
    c: LauncherColors,
    icon: Int,
    keyCode: Int,
    primary: Boolean,
    height: Dp,
    modifier: Modifier,
    onKey: (Int) -> Unit,
) {
    Box(
        modifier.height(height).clip(RoundedCornerShape(999.dp))
            .background(if (primary) c.primary else c.surfaceHigh)
            .clickable { onKey(keyCode) },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painterResource(icon), contentDescription = null,
            tint = if (primary) c.onPrimary else c.onSurface, modifier = Modifier.size(26.dp),
        )
    }
}

@Composable
private fun QuickAppsCard(
    c: LauncherColors,
    apps: List<LauncherApp>,
    embeddedApps: List<LauncherApp>,
    modifier: Modifier,
    onOpen: (LauncherApp) -> Unit,
) {
    Box(modifier.clip(RoundedCornerShape(28.dp)).background(c.surface).padding(14.dp)) {
        if (apps.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(stringResource(R.string.launcher_no_apps), color = c.onSurfaceVariant, fontSize = 13.sp)
            }
        } else {
            Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                apps.take(4).forEach { app ->
                    val slot = embeddedApps.indexOfFirst { it.component == app.component }
                    Box(
                        Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(20.dp)).background(c.surfaceHigh)
                            .clickable { onOpen(app) },
                    ) {
                        Column(
                            Modifier.fillMaxSize().padding(horizontal = 6.dp, vertical = 10.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                        ) {
                            AppIcon(app, 42.dp, 14.dp)
                            Spacer(Modifier.height(6.dp))
                            Text(
                                app.label, color = c.onSurface, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                                maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
                            )
                        }
                        if (slot >= 0) {
                            Box(
                                Modifier.align(Alignment.TopEnd).padding(6.dp).size(20.dp).clip(CircleShape)
                                    .background(c.primary),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text("${slot + 1}", color = c.onPrimary, fontSize = 10.sp, fontWeight = FontWeight.Black)
                            }
                        }
                    }
                }
                if (apps.size < 4) {
                    repeat(4 - apps.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

// --- tabs ---

@Composable
private fun MapTabContent(
    c: LauncherColors,
    nav: AaMetadata.NavState?,
    onOpenApps: () -> Unit,
    onOverview: () -> Unit,
    onBack: () -> Unit,
) {
    Box(Modifier.fillMaxSize().clip(RoundedCornerShape(28.dp)).background(c.surfaceLow)) {
        Column(
            Modifier.fillMaxSize().padding(28.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            Text(
                stringResource(R.string.launcher_nav_title), color = c.onSurface,
                fontSize = 22.sp, fontWeight = FontWeight.ExtraBold,
            )
            val km = stringResource(R.string.launcher_unit_km)
            val m = stringResource(R.string.launcher_unit_m)
            val min = stringResource(R.string.launcher_unit_min)
            val summary = if (nav != null && (nav.active || nav.road != null || nav.distanceMeters != null)) {
                listOfNotNull(
                    nav.road,
                    nav.distanceMeters?.let { if (it >= 1000) String.format(Locale.getDefault(), "%.1f $km", it / 1000f) else "$it $m" },
                    nav.timeSeconds?.let { "${(it / 60).coerceAtLeast(1)} $min" },
                ).joinToString(" · ").ifBlank { stringResource(R.string.launcher_nav_body) }
            } else stringResource(R.string.launcher_nav_body)
            Text(summary, color = c.onSurfaceVariant, fontSize = 15.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                M3PillButton(stringResource(R.string.launcher_open_apps), c, primary = true, onClick = onOpenApps)
                M3PillButton(stringResource(R.string.launcher_back_overview), c, tonal = true, onClick = onOverview)
                M3PillButton(stringResource(R.string.mirror_back_to_aa), c, outlined = true, onClick = onBack)
            }
        }
    }
}

@Composable
private fun AppsTabContent(
    c: LauncherColors,
    allApps: List<LauncherApp>,
    loading: Boolean,
    embeddedApps: List<LauncherApp>,
    onOpen: (LauncherApp) -> Unit,
    onPickApps: () -> Unit,
) {
    Box(Modifier.fillMaxSize().clip(RoundedCornerShape(28.dp)).background(c.surface)) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val columns = when {
                maxWidth >= 900.dp -> 4
                maxWidth >= 600.dp -> 3
                else -> 2
            }
            Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            stringResource(R.string.launcher_apps_title), color = c.onSurface,
                            fontSize = 22.sp, fontWeight = FontWeight.ExtraBold,
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            stringResource(R.string.launcher_apps_subtitle), color = c.onSurfaceVariant,
                            fontSize = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis,
                        )
                    }
                    M3PillButton(stringResource(R.string.launcher_customize), c, tonal = true, onClick = onPickApps)
                }
                when {
                    loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            CircularProgressIndicator(color = c.primary, modifier = Modifier.size(34.dp), strokeWidth = 3.dp)
                            Spacer(Modifier.height(10.dp))
                            Text(stringResource(R.string.launcher_apps_loading), color = c.onSurfaceVariant, fontSize = 13.sp)
                        }
                    }
                    allApps.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(stringResource(R.string.launcher_no_apps), color = c.onSurfaceVariant, fontSize = 14.sp)
                            Spacer(Modifier.height(12.dp))
                            M3PillButton(stringResource(R.string.hud_apps_pick), c, tonal = true, onClick = onPickApps)
                        }
                    }
                    else -> LazyVerticalGrid(
                        columns = GridCells.Fixed(columns),
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        items(allApps, key = { it.component }) { app ->
                            val slot = embeddedApps.indexOfFirst { it.component == app.component }
                            AppGridTile(c, app, slot, onClick = { onOpen(app) })
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AppGridTile(c: LauncherColors, app: LauncherApp, slot: Int, onClick: () -> Unit) {
    Box(
        Modifier.fillMaxWidth().height(126.dp).clip(RoundedCornerShape(20.dp)).background(c.surfaceHigh)
            .clickable(onClick = onClick),
    ) {
        Column(
            Modifier.fillMaxSize().padding(horizontal = 10.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            AppIcon(app, 46.dp, 14.dp)
            Spacer(Modifier.height(8.dp))
            Text(
                app.label, color = c.onSurface, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
            )
        }
        if (slot >= 0) {
            Box(
                Modifier.align(Alignment.TopEnd).padding(8.dp).clip(RoundedCornerShape(999.dp))
                    .background(if (slot == 0) c.primary else c.secondaryContainer)
                    .padding(horizontal = 8.dp, vertical = 3.dp),
            ) {
                Text(
                    stringResource(if (slot == 0) R.string.launcher_slot1 else R.string.launcher_slot2),
                    color = if (slot == 0) c.onPrimary else c.onSecondaryContainer,
                    fontSize = 10.sp, fontWeight = FontWeight.Bold,
                )
            }
        }
    }
}

@Composable
private fun ThemeTabContent(
    c: LauncherColors,
    themeId: Int,
    dark: Boolean,
    onThemeChange: (Int, Boolean) -> Unit,
) {
    Box(Modifier.fillMaxSize().clip(RoundedCornerShape(28.dp)).background(c.surface)) {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            Column {
                Text(
                    stringResource(R.string.launcher_theme_title), color = c.onSurface,
                    fontSize = 22.sp, fontWeight = FontWeight.ExtraBold,
                )
                Spacer(Modifier.height(6.dp))
                Text(stringResource(R.string.launcher_theme_subtitle), color = c.onSurfaceVariant, fontSize = 14.sp)
            }
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.launcher_mode_title), color = c.onSurface, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    M3PillButton(
                        stringResource(R.string.launcher_mode_dark), c,
                        primary = dark, tonal = !dark, onClick = { onThemeChange(themeId, true) },
                    )
                    M3PillButton(
                        stringResource(R.string.launcher_mode_light), c,
                        primary = !dark, tonal = dark, onClick = { onThemeChange(themeId, false) },
                    )
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.launcher_palette_title), color = c.onSurface, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    val twoColumns = maxWidth < 760.dp
                    if (twoColumns) {
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            LauncherTheme.all.chunked(2).forEach { row ->
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    row.forEach { t ->
                                        SwatchButton(t, t.id == themeId, dark, c, Modifier.weight(1f)) {
                                            onThemeChange(t.id, dark)
                                        }
                                    }
                                    if (row.size == 1) Spacer(Modifier.weight(1f))
                                }
                            }
                        }
                    } else {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            LauncherTheme.all.forEach { t ->
                                SwatchButton(t, t.id == themeId, dark, c, Modifier.weight(1f)) {
                                    onThemeChange(t.id, dark)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SwatchButton(
    t: LauncherTheme,
    selected: Boolean,
    dark: Boolean,
    c: LauncherColors,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    val tc = if (dark) t.dark else t.light
    val shape = RoundedCornerShape(999.dp)
    Row(
        modifier.height(52.dp).clip(shape).background(c.secondaryContainer)
            .then(if (selected) Modifier.border(3.dp, c.primary, shape) else Modifier)
            .clickable(onClick = onClick).padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        Box(Modifier.size(16.dp).clip(CircleShape).background(tc.primary))
        Spacer(Modifier.width(8.dp))
        Text(
            stringResource(t.nameRes), color = c.onSecondaryContainer, fontSize = 13.sp,
            fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
}

// --- shared pieces ---

@Composable
private fun AppIcon(app: LauncherApp, size: Dp, corner: Dp) {
    Image(
        bitmap = app.icon, contentDescription = null,
        modifier = Modifier.size(size).clip(RoundedCornerShape(corner)),
        contentScale = ContentScale.Crop,
    )
}

@Composable
private fun M3PillButton(
    text: String,
    c: LauncherColors,
    primary: Boolean = false,
    tonal: Boolean = false,
    outlined: Boolean = false,
    onClick: () -> Unit,
) {
    val bg = when {
        primary -> c.primary
        tonal -> c.secondaryContainer
        else -> Color.Transparent
    }
    val fg = when {
        primary -> c.onPrimary
        tonal -> c.onSecondaryContainer
        else -> c.onSurface
    }
    val shape = RoundedCornerShape(999.dp)
    Box(
        Modifier.clip(shape).background(bg)
            .then(if (outlined) Modifier.border(2.dp, c.outlineVariant, shape) else Modifier)
            .clickable(onClick = onClick).padding(horizontal = 22.dp, vertical = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text, color = fg, fontSize = 14.sp, fontWeight = FontWeight.Bold,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun CloseChip(c: LauncherColors, onClick: () -> Unit) {
    Box(
        Modifier.size(36.dp).clip(CircleShape).background(c.surfaceHigh).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painterResource(R.drawable.ic_m3_close), contentDescription = stringResource(R.string.hud_window_close),
            tint = c.onSurface, modifier = Modifier.size(20.dp),
        )
    }
}

@Composable
private fun ConnectingWindow(c: LauncherColors) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            CircularProgressIndicator(color = c.primary, modifier = Modifier.size(30.dp), strokeWidth = 3.dp)
            Spacer(Modifier.height(10.dp))
            Text(
                stringResource(R.string.hud_window_connecting), color = c.onSurfaceVariant,
                fontSize = 12.sp, textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun SlotDialog(
    c: LauncherColors,
    app: LauncherApp,
    primary: LauncherApp?,
    secondary: LauncherApp?,
    onDismiss: () -> Unit,
    onReplace: (Int) -> Unit,
) {
    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier.widthIn(max = 440.dp).clip(RoundedCornerShape(28.dp)).background(c.surfaceHigh)
                .padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                stringResource(R.string.launcher_both_busy_title), color = c.onSurface,
                fontSize = 22.sp, fontWeight = FontWeight.Black,
            )
            Text(
                stringResource(R.string.launcher_both_busy_text, app.label), color = c.onSurfaceVariant,
                fontSize = 14.sp,
            )
            if (primary != null) {
                DialogChoice(
                    stringResource(R.string.launcher_replace, primary.label), c, primary = true,
                    onClick = { onReplace(0) },
                )
            }
            if (secondary != null) {
                DialogChoice(
                    stringResource(R.string.launcher_replace, secondary.label), c, primary = false,
                    onClick = { onReplace(1) },
                )
            }
            Box(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(999.dp)).clickable(onClick = onDismiss)
                    .padding(vertical = 14.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(stringResource(R.string.cancel), color = c.onSurfaceVariant, fontSize = 14.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun DialogChoice(text: String, c: LauncherColors, primary: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(999.dp))
            .background(if (primary) c.primary else c.secondaryContainer)
            .clickable(onClick = onClick).padding(horizontal = 20.dp, vertical = 16.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text, color = if (primary) c.onPrimary else c.onSecondaryContainer,
            fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
}

/** The selected app renders into a nested virtual display inside the launcher. */
@Composable
private fun EmbeddedAppView(c: LauncherColors, app: LauncherApp, modifier: Modifier) {
    // Keyed by component: replacing the app in a slot must rebuild the SurfaceView and start
    // the new package, not keep the old factory closure bound to the previous app.
    key(app.component) {
        EmbeddedAppViewContent(c, app, modifier)
    }
}

@Composable
private fun EmbeddedAppViewContent(c: LauncherColors, app: LauncherApp, modifier: Modifier) {
    var error by remember { mutableStateOf<String?>(null) }
    val display = remember { intArrayOf(-1) }
    val owner = remember { arrayOfNulls<IShellDisplay>(1) }
    val pendingStart = remember { booleanArrayOf(false) }
    val disposed = remember { booleanArrayOf(false) }
    val scaledDensity = LocalDensity.current.density
    val windowDpi = remember(scaledDensity) { (scaledDensity * 160f).roundToInt().coerceAtLeast(120) }
    val currentDpi = rememberUpdatedState(windowDpi)
    // The helper can die or be restarted; when Desktop.shell changes identity, rebuild the
    // surface so the window is created on the new helper instead of staying black.
    var helperGeneration by remember { mutableStateOf(0) }
    LaunchedEffect(Unit) {
        var seen = Desktop.shell
        while (true) {
            delay(1_000)
            val current = Desktop.shell
            if (current !== seen) {
                seen = current
                helperGeneration++
            }
        }
    }
    DisposableEffect(Unit) {
        onDispose {
            disposed[0] = true
            val id = display[0]
            if (id >= 0) {
                val shell = owner[0] ?: Desktop.shell
                if (shell != null) {
                    runCatching { shell.setWindowSurface(id, null) }
                    runCatching { shell.releaseWindow(id) }
                }
                display[0] = -1
            }
            owner[0] = null
            pendingStart[0] = false
        }
    }
    Box(modifier) {
        key(helperGeneration) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    val view = SurfaceView(ctx)
                    view.setBackgroundColor(android.graphics.Color.BLACK)
                    val uiThread = { action: () -> Unit ->
                        (ctx as? android.app.Activity)?.runOnUiThread(action) ?: action()
                    }
                    fun startOn(id: Int) {
                        if (pendingStart[0]) return
                        val shell = Desktop.shell
                        if (shell == null) {
                            error = ctx.getString(R.string.launcher_window_error)
                            return
                        }
                        pendingStart[0] = true
                        Thread({
                            val err = runCatching { shell.startWindow(id, app.component) }.getOrElse { it.toString() }
                            if (disposed[0]) {
                                if (err == null) runCatching { shell.releaseWindow(id) }
                                return@Thread
                            }
                            if (err != null) {
                                android.util.Log.w("AutoDeckLauncher", "startWindow ${app.component} on $id failed: $err")
                                runCatching { shell.releaseWindow(id) }
                                uiThread {
                                    if (display[0] == id) display[0] = -1
                                    if (owner[0] === shell) owner[0] = null
                                    pendingStart[0] = false
                                    error = ctx.getString(R.string.launcher_window_error)
                                }
                            }
                        }, "EmbeddedStart").start()
                    }
                    view.holder.addCallback(object : SurfaceHolder.Callback {
                        override fun surfaceCreated(holder: SurfaceHolder) = Unit
                        override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
                            if (width <= 0 || height <= 0) return
                            val shell = Desktop.shell
                            if (shell == null) {
                                display[0] = -1
                                owner[0] = null
                                pendingStart[0] = false
                                error = ctx.getString(R.string.launcher_window_error)
                                return
                            }
                            if (owner[0] != null && owner[0] !== shell) {
                                // A new helper process has none of the old display ids.
                                display[0] = -1
                                owner[0] = null
                                pendingStart[0] = false
                            }
                            val existing = display[0]
                            if (existing >= 0) {
                                runCatching { shell.resizeWindow(existing, width, height, currentDpi.value) }
                                runCatching { shell.setWindowSurface(existing, holder.surface) }
                                return
                            }
                            val dpi = currentDpi.value
                            val id = runCatching { shell.createWindow(holder.surface, width, height, dpi) }.getOrDefault(-1)
                            if (id < 0) {
                                error = ctx.getString(R.string.launcher_window_error)
                                return
                            }
                            display[0] = id
                            owner[0] = shell
                            error = null
                            startOn(id)
                        }
                        override fun surfaceDestroyed(holder: SurfaceHolder) {
                            val existing = display[0]
                            if (existing >= 0) owner[0]?.let { runCatching { it.setWindowSurface(existing, null) } }
                        }
                    })
                    view.setOnTouchListener { _, event ->
                        val id = display[0]
                        val shell = owner[0] ?: Desktop.shell
                        if (id >= 0 && shell != null) {
                            when (event.actionMasked) {
                                MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE,
                                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                                    runCatching { shell.touchWindow(id, event.actionMasked, event.x, event.y) }
                            }
                        }
                        true
                    }
                    view
                },
            )
        }
        error?.let { message ->
            Box(
                Modifier.fillMaxSize().background(c.surface.copy(alpha = 0.9f)),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    message, color = c.onSurface, fontSize = 12.sp, textAlign = TextAlign.Center,
                    modifier = Modifier.padding(12.dp),
                )
            }
        }
    }
}
