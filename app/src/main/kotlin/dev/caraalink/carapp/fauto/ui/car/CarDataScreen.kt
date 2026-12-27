package dev.caraalink.carapp.fauto.ui.car

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.caraalink.R

/**
 * A read-only diagnostics screen on the car. The F-Auto AAP telemetry backend (`CarData` and
 * `ProjectionService`) is not part of this port, so the screen keeps its launcher entry and the
 * GPS speedometer, and shows the same "not connected" empty state for the vehicle data rows.
 */
@Composable
internal fun CarDataScreen(modifier: Modifier) {
    val gpsSpeed by rememberGpsSpeedKmh()
    Column(modifier.fillMaxSize()) {
        SpeedGauge(
            speedKmh = gpsSpeed,
            accent = MaterialTheme.colorScheme.primary,
            ring = MaterialTheme.colorScheme.onSurface,
            soft = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.fillMaxWidth().height(220.dp).padding(top = 20.dp),
        )
        Box(Modifier.weight(1f).fillMaxWidth()) {
            FautoPlaceholder(stringResource(R.string.car_data_not_connected), loading = false)
        }
    }
}
