package dev.caraalink.carapp.fauto.ui.car

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PauseCircle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.caraalink.R
import dev.caraalink.carapp.fauto.host.CarRuntime

/**
 * Hosts an ordinary phone app on the car screen in F-Auto. The privileged launcher (Shizuku/root
 * virtual-display host) is not part of this port, so the screen keeps its entry, driving-pause
 * rule and non-Android-Auto reminder, and shows an unavailable placeholder instead.
 */
@Suppress("UNUSED_PARAMETER")
@Composable
internal fun StandaloneAppScreen(
    runtime: CarRuntime,
    driving: Boolean,
    packageName: String,
    navigation: Boolean,
    modifier: Modifier,
) {
    val paused = driving && !navigation
    Box(modifier.background(Color.Black)) {
        if (paused) {
            FautoPlaceholder(stringResource(R.string.standalone_paused_driving), loading = false, icon = Icons.Rounded.PauseCircle)
        } else {
            FautoPlaceholder(stringResource(R.string.common_unsupported_screen), loading = false, icon = Icons.Rounded.PauseCircle)
            if (!navigation) {
                Text(
                    stringResource(R.string.standalone_not_native),
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White.copy(alpha = 0.7f),
                    textAlign = TextAlign.Center,
                    modifier = Modifier.align(Alignment.TopCenter).fillMaxWidth()
                        .background(Color.Black.copy(alpha = 0.35f)).padding(horizontal = 12.dp, vertical = 3.dp),
                )
            }
        }
    }
}
