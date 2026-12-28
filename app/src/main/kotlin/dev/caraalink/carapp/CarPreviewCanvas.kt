package dev.caraalink.carapp

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp

// The real 1280x720 head-unit frame is rendered by CarDisplay at 213 dpi, i.e. about 961x540 dp.
// The preview uses the same logical size so it shows the same clipping/overflow as the car.
const val CAR_PREVIEW_WIDTH_DP = 961f
const val CAR_PREVIEW_HEIGHT_DP = 540f

/**
 * Phone-side preview only: lays the car shell out at the same logical dp size as the real
 * 720p head unit and scales it down to fit any phone window, centered with black bars. The real
 * car Presentation keeps the head unit's own resolution and does not go through this wrapper.
 */
@Composable
fun CarPreviewCanvas(
    modifier: Modifier = Modifier,
    onDensityChanged: (Int) -> Unit = {},
    content: @Composable () -> Unit,
) {
    BoxWithConstraints(
        modifier = modifier.fillMaxSize().background(Color.Black),
        contentAlignment = Alignment.Center,
    ) {
        val scale = CarDisplayGeometry.previewScale(
            maxWidth.value, maxHeight.value, CAR_PREVIEW_WIDTH_DP, CAR_PREVIEW_HEIGHT_DP,
        )
        val base = LocalDensity.current
        val effectiveDpi = CarDisplayGeometry.previewDensityDpi(base.density, scale)
        val currentOnDensityChanged by rememberUpdatedState(onDensityChanged)
        LaunchedEffect(effectiveDpi) { currentOnDensityChanged(effectiveDpi) }
        CompositionLocalProvider(
            // Scale layout and type together, so a car-sized canvas fits the phone without overflow.
            LocalDensity provides Density(base.density * scale, fontScale = 1f),
        ) {
            Box(
                Modifier
                    .width(CAR_PREVIEW_WIDTH_DP.dp)
                    .height(CAR_PREVIEW_HEIGHT_DP.dp),
            ) {
                content()
            }
        }
    }
}
