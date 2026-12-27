package dev.caraalink.carapp

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.caraalink.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val CarAppsColors = darkColorScheme(
    primary = Color(0xFF5EEAD4),
    onPrimary = Color(0xFF00201C),
    primaryContainer = Color(0xFF0E3B36),
    onPrimaryContainer = Color(0xFFB9F5EA),
    secondary = Color(0xFFB4CAC5),
    onSecondary = Color(0xFF1F3531),
    secondaryContainer = Color(0xFF263330),
    onSecondaryContainer = Color(0xFFD0E6E1),
    tertiary = Color(0xFFFFB86B),
    background = Color(0xFF0A0E12),
    onBackground = Color(0xFFE8F1F2),
    surface = Color(0xFF121A20),
    onSurface = Color(0xFFE8F1F2),
    surfaceVariant = Color(0xFF1A2120),
    onSurfaceVariant = Color(0xFFAFBAB7),
    surfaceContainer = Color(0xFF1A2120),
    surfaceContainerHigh = Color(0xFF202A2C),
    surfaceContainerHighest = Color(0xFF263330),
    error = Color(0xFFFF8A80),
)

@Composable
fun CarAppsTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = CarAppsColors, content = content)
}

/** Where the standalone Car Apps shell currently is. */
private sealed interface CarAppsRoute {
    data object Home : CarAppsRoute
    data object Apps : CarAppsRoute
    data class App(val app: CarAppInfo) : CarAppsRoute
}

/** Standalone Car App Library shell: home, all apps, hosted app and a persistent nav bar. */
@Composable
fun CarAppsScreen(runtime: CarAppsRuntime, onExit: () -> Unit) {
    val context = LocalContext.current
    var apps by remember { mutableStateOf<List<CarAppInfo>?>(null) }
    var route by remember { mutableStateOf<CarAppsRoute>(CarAppsRoute.Home) }
    var lastApp by remember { mutableStateOf<CarAppInfo?>(null) }
    var recents by remember { mutableStateOf<List<CarAppInfo>>(emptyList()) }
    val activeConn = remember { mutableStateOf<CarAppConnection?>(null) }

    LaunchedEffect(Unit) {
        apps = withContext(Dispatchers.IO) { CarAppCatalog.query(context, 128) }
    }

    fun openApp(app: CarAppInfo) {
        lastApp = app
        recents = (listOf(app) + recents.filterNot { it.service == app.service }).take(4)
        route = CarAppsRoute.App(app)
    }

    DisposableEffect(runtime) {
        runtime.onAppFinished = { finished ->
            if (finished === activeConn.value) {
                activeConn.value = null
                route = CarAppsRoute.Home
            }
        }
        runtime.onHomeKey = {
            route = CarAppsRoute.Home
            true
        }
        onDispose {
            runtime.onAppFinished = null
            runtime.onHomeKey = null
        }
    }

    val goBack: () -> Unit = {
        when (val r = route) {
            is CarAppsRoute.App -> {
                val conn = activeConn.value
                if (conn != null && conn.status == CarAppConnection.Status.READY) conn.back()
                else route = CarAppsRoute.Home
            }
            CarAppsRoute.Apps -> route = CarAppsRoute.Home
            CarAppsRoute.Home -> onExit()
        }
    }
    BackHandler(enabled = true) { goBack() }

    BoxWithConstraints(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        val landscape = maxWidth >= maxHeight
        val currentRoute = route
        val content: @Composable () -> Unit = {
            when (currentRoute) {
                CarAppsRoute.Home -> CarAppsHome(
                    apps = apps,
                    lastApp = lastApp,
                    recents = recents,
                    onOpen = ::openApp,
                    onAllApps = { route = CarAppsRoute.Apps },
                )
                CarAppsRoute.Apps -> CarAppsAllApps(apps = apps, onOpen = ::openApp)
                is CarAppsRoute.App -> CarAppHosted(
                    app = currentRoute.app,
                    runtime = runtime,
                    activeConn = activeConn,
                )
            }
        }
        val selectedId = (currentRoute as? CarAppsRoute.App)?.app?.service?.flattenToString()
        if (landscape) {
            Row(Modifier.fillMaxSize()) {
                CarAppsNavRail(
                    selectedId = selectedId,
                    recents = recents,
                    onBack = goBack,
                    onHome = { route = CarAppsRoute.Home },
                    onApps = { route = CarAppsRoute.Apps },
                    onOpenRecent = ::openApp,
                    modifier = Modifier.fillMaxHeight(),
                )
                Box(Modifier.weight(1f).fillMaxHeight()) { content() }
            }
        } else {
            Column(Modifier.fillMaxSize()) {
                Box(Modifier.weight(1f).fillMaxWidth()) { content() }
                CarAppsNavBar(
                    selectedId = selectedId,
                    recents = recents,
                    onBack = goBack,
                    onHome = { route = CarAppsRoute.Home },
                    onApps = { route = CarAppsRoute.Apps },
                    onOpenRecent = ::openApp,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

@Composable
private fun CarAppsNavRail(
    selectedId: String?,
    recents: List<CarAppInfo>,
    onBack: () -> Unit,
    onHome: () -> Unit,
    onApps: () -> Unit,
    onOpenRecent: (CarAppInfo) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier.width(76.dp).fillMaxHeight()
            .background(MaterialTheme.colorScheme.surface)
            .padding(vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        NavButton(Icons.AutoMirrored.Rounded.ArrowBack, stringResource(R.string.carapps_nav_back), onBack)
        NavButton(Icons.Rounded.Home, stringResource(R.string.carapps_nav_home), onHome)
        NavButton(Icons.Rounded.Apps, stringResource(R.string.carapps_nav_apps), onApps)
        if (recents.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            recents.forEach { app ->
                RecentButton(app, selected = app.service.flattenToString() == selectedId) { onOpenRecent(app) }
            }
        }
    }
}

@Composable
private fun CarAppsNavBar(
    selectedId: String?,
    recents: List<CarAppInfo>,
    onBack: () -> Unit,
    onHome: () -> Unit,
    onApps: () -> Unit,
    onOpenRecent: (CarAppInfo) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier.height(72.dp).background(MaterialTheme.colorScheme.surface).padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        NavButton(Icons.AutoMirrored.Rounded.ArrowBack, stringResource(R.string.carapps_nav_back), onBack, compact = true)
        NavButton(Icons.Rounded.Home, stringResource(R.string.carapps_nav_home), onHome, compact = true)
        NavButton(Icons.Rounded.Apps, stringResource(R.string.carapps_nav_apps), onApps, compact = true)
        recents.forEach { app ->
            RecentButton(app, selected = app.service.flattenToString() == selectedId) { onOpenRecent(app) }
        }
    }
}

@Composable
private fun NavButton(icon: ImageVector, label: String, onClick: () -> Unit, compact: Boolean = false) {
    Column(
        Modifier.clip(RoundedCornerShape(16.dp)).clickable(onClick = onClick).padding(horizontal = 10.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(icon, contentDescription = label, tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(26.dp))
        Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = if (compact) 10.sp else 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun RecentButton(app: CarAppInfo, selected: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    Box(
        Modifier.size(52.dp).clip(shape)
            .background(if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer)
            .then(if (selected) Modifier.border(2.dp, MaterialTheme.colorScheme.primary, shape) else Modifier)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        AppIcon(app.icon, Modifier.size(32.dp))
    }
}

@Composable
private fun CarAppsHome(
    apps: List<CarAppInfo>?,
    lastApp: CarAppInfo?,
    recents: List<CarAppInfo>,
    onOpen: (CarAppInfo) -> Unit,
    onAllApps: () -> Unit,
) {
    Column(Modifier.fillMaxSize()) {
        CarAppsHeader(title = stringResource(R.string.carapps_title))
        when {
            apps == null -> LoadingBox()
            apps.isEmpty() -> EmptyApps()
            else -> {
                if (lastApp != null) {
                    Text(
                        stringResource(R.string.carapps_continue),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 24.dp, vertical = 4.dp),
                    )
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 6.dp)
                            .clip(RoundedCornerShape(24.dp))
                            .background(MaterialTheme.colorScheme.surface)
                            .clickable { onOpen(lastApp) }
                            .padding(horizontal = 20.dp, vertical = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        AppIcon(lastApp.icon, Modifier.size(52.dp))
                        Spacer(Modifier.width(16.dp))
                        Column(Modifier.weight(1f)) {
                            Text(lastApp.label, style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(stringResource(R.string.carapps_continue_hint), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(stringResource(R.string.carapps_quick_apps), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onBackground, modifier = Modifier.weight(1f))
                    Text(
                        stringResource(R.string.carapps_all_apps),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.clip(RoundedCornerShape(999.dp)).clickable(onClick = onAllApps).padding(horizontal = 12.dp, vertical = 6.dp),
                    )
                }
                val shown = (recents + apps).distinctBy { it.service }.take(8)
                AppGrid(shown, onOpen, Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun CarAppsAllApps(apps: List<CarAppInfo>?, onOpen: (CarAppInfo) -> Unit) {
    Column(Modifier.fillMaxSize()) {
        CarAppsHeader(title = stringResource(R.string.carapps_all_apps))
        when {
            apps == null -> LoadingBox()
            apps.isEmpty() -> EmptyApps()
            else -> {
                Text(
                    stringResource(R.string.carapps_hint),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 24.dp),
                )
                Spacer(Modifier.height(8.dp))
                AppGrid(apps, onOpen, Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun CarAppsHeader(title: String) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onBackground, fontWeight = FontWeight.Bold)
        Spacer(Modifier.width(10.dp))
        Text(
            stringResource(R.string.carapps_alpha_badge),
            color = MaterialTheme.colorScheme.primary,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.clip(RoundedCornerShape(999.dp))
                .background(MaterialTheme.colorScheme.primaryContainer)
                .padding(horizontal = 10.dp, vertical = 4.dp),
        )
    }
}

@Composable
private fun AppGrid(apps: List<CarAppInfo>, onOpen: (CarAppInfo) -> Unit, modifier: Modifier = Modifier) {
    LazyVerticalGrid(
        columns = GridCells.Adaptive(150.dp),
        contentPadding = PaddingValues(24.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        modifier = modifier.fillMaxWidth(),
    ) {
        items(apps, key = { it.service.flattenToString() }) { app ->
            CarAppTile(app) { onOpen(app) }
        }
    }
}

@Composable
private fun LoadingBox() = Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
    CircularProgressIndicator()
}

@Composable
private fun EmptyApps() = Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
    Text(
        stringResource(R.string.carapps_empty),
        style = MaterialTheme.typography.bodyLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
    )
}

@Composable
private fun CarAppTile(app: CarAppInfo, onClick: () -> Unit) {
    Column(
        Modifier.clip(RoundedCornerShape(20.dp))
            .background(MaterialTheme.colorScheme.surface)
            .clickable(onClick = onClick)
            .padding(vertical = 18.dp, horizontal = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        AppIcon(app.icon, Modifier.size(64.dp))
        Spacer(Modifier.height(10.dp))
        Text(
            app.label,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun AppIcon(bitmap: Bitmap?, modifier: Modifier = Modifier) {
    if (bitmap != null) {
        Image(
            bitmap = bitmap.asImageBitmap(),
            contentDescription = null,
            contentScale = ContentScale.Fit,
            modifier = modifier.clip(CircleShape),
        )
    } else {
        Box(modifier.clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer))
    }
}

@Composable
private fun CarAppHosted(
    app: CarAppInfo,
    runtime: CarAppsRuntime,
    activeConn: MutableState<CarAppConnection?>,
) {
    // One persistent connection per app (kept by runtime), paused while another app is shown.
    val conn = remember(app.service) { runtime.connectionFor(app) }
    DisposableEffect(conn) {
        activeConn.value = conn
        onDispose { if (activeConn.value === conn) activeConn.value = null }
    }
    Box(Modifier.fillMaxSize()) {
        CarAppScreen(conn, runtime, Modifier.fillMaxSize())
    }
}
