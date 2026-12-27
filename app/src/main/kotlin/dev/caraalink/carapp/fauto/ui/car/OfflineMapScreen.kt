package dev.caraalink.carapp.fauto.ui.car

import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.caraalink.R
import java.io.File

/**
 * Where F-Auto keeps downloaded offline map files and which are present. The mapsforge renderer
 * is not shipped in this port, so only the file bookkeeping and the launcher screen remain.
 */
object OfflineMaps {
    fun dir(context: Context): File = File(context.getExternalFilesDir(null), "offline-maps").apply { mkdirs() }

    /** The downloaded country maps, newest-looking first (by name). */
    fun downloaded(context: Context): List<File> =
        dir(context).listFiles { f -> f.isFile && f.name.endsWith(".map") }?.sortedBy { it.name } ?: emptyList()

    fun hasAny(context: Context): Boolean = downloaded(context).isNotEmpty()
}

/**
 * The "Offline Maps" navigation screen. Without a downloaded map it points the user to the
 * download screen in settings; with one it shows [OfflineMapView]'s placeholder because the
 * mapsforge engine is not included in this build.
 */
@Composable
fun OfflineMapScreen(modifier: Modifier) {
    val context = LocalContext.current
    val mapFile = remember { OfflineMaps.downloaded(context).firstOrNull() }
    if (mapFile == null) {
        Box(modifier.fillMaxSize().padding(28.dp), contentAlignment = Alignment.Center) {
            Text(
                stringResource(R.string.offline_map_none),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
        return
    }
    OfflineMapView(mapFile, 0.0, 0.0, modifier = modifier.fillMaxSize())
}
