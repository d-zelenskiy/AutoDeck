package dev.caraalink.carapp

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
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

/** Standalone Car App Library launcher + hosted app screen, drawn on our car display. */
@Composable
fun CarAppsScreen(runtime: CarAppsRuntime, onExit: () -> Unit) {
    val context = LocalContext.current
    var apps by remember { mutableStateOf<List<CarAppInfo>?>(null) }
    var selected by remember { mutableStateOf<CarAppInfo?>(null) }
    val activeConn = remember { mutableStateOf<CarAppConnection?>(null) }

    LaunchedEffect(Unit) {
        apps = withContext(Dispatchers.IO) { CarAppCatalog.query(context, 128) }
    }
    DisposableEffect(runtime) {
        runtime.onAppFinished = { finished -> if (finished === activeConn.value) selected = null }
        onDispose { runtime.onAppFinished = null }
    }
    BackHandler(enabled = true) {
        val app = selected
        val conn = activeConn.value
        if (app == null) {
            onExit()
        } else if (conn != null && conn.status == CarAppConnection.Status.READY) {
            // Let the app pop its own screen; it calls finishCarApp when the stack is empty.
            conn.back()
        } else {
            selected = null
        }
    }

    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        val app = selected
        if (app == null) {
            CarAppsList(
                apps = apps,
                onPick = { selected = it },
                onExit = onExit,
            )
        } else {
            CarAppHosted(
                app = app,
                runtime = runtime,
                activeConn = activeConn,
                onBack = { selected = null },
            )
        }
    }
}

@Composable
private fun CarAppsList(
    apps: List<CarAppInfo>?,
    onPick: (CarAppInfo) -> Unit,
    onExit: () -> Unit,
) {
    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onExit) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = stringResource(R.string.carapps_back_car))
            }
            Text(
                stringResource(R.string.carapps_title),
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onBackground,
                fontWeight = FontWeight.Bold,
            )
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
        when {
            apps == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
            apps.isEmpty() -> Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
                Text(
                    stringResource(R.string.carapps_empty),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            else -> {
                Text(
                    stringResource(R.string.carapps_hint),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 24.dp),
                )
                Spacer(Modifier.height(10.dp))
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(150.dp),
                    contentPadding = PaddingValues(24.dp),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    items(apps, key = { it.service.flattenToString() }) { app ->
                        CarAppTile(app) { onPick(app) }
                    }
                }
            }
        }
    }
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
    activeConn: androidx.compose.runtime.MutableState<CarAppConnection?>,
    onBack: () -> Unit,
) {
    // One connection per opened app; released when the driver leaves it.
    val conn = remember(app.service) { CarAppConnection(runtime.context, app, runtime) }
    DisposableEffect(conn) {
        activeConn.value = conn
        onDispose {
            if (activeConn.value === conn) activeConn.value = null
            conn.release()
        }
    }
    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface).padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = stringResource(R.string.carapps_back_list))
            }
            AppIcon(app.icon, Modifier.size(32.dp))
            Spacer(Modifier.width(10.dp))
            Text(
                app.label,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            CarAppScreen(conn, runtime, Modifier.fillMaxSize())
        }
    }
}
