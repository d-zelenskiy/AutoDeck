package dev.caraalink.carapp.fauto.ui.car

import androidx.car.app.navigation.model.Maneuver
import androidx.compose.runtime.staticCompositionLocalOf
import dev.caraalink.ui.theme.spatial.SpatialMapState
import dev.caraalink.ui.theme.spatial.SpatialTokens
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.caraalink.ui.theme.spatial.SpatialTurn

/**
 * Spatial Glass skin available to the shell's chrome and cards while `Settings.STYLE_SPATIAL` is
 * active; null for every other color theme, so they render untouched.
 */
class SpatialSkin(
    val tokens: SpatialTokens,
    val map: SpatialMapState,
)

val LocalSpatialSkin = staticCompositionLocalOf<SpatialSkin?> { null }

/**
 * Spatial window chrome contract for app content rendered inside a Spatial dashboard window:
 * [topEndInset] is the trailing inset that keeps TopBar controls clear of the floating window
 * menu button; inactive/0 outside Spatial windows.
 */
data class SpatialWindowChrome(
    val active: Boolean = false,
    val topEndInset: Dp = 0.dp,
)

val LocalSpatialWindowChrome = staticCompositionLocalOf { SpatialWindowChrome() }

/** Maps an Android Auto navigation maneuver type to the backdrop's stylized route bend. */
internal fun spatialTurnFor(type: Int): SpatialTurn = when (type) {
    Maneuver.TYPE_TURN_NORMAL_LEFT -> SpatialTurn.LEFT
    Maneuver.TYPE_KEEP_LEFT,
    Maneuver.TYPE_TURN_SLIGHT_LEFT,
    Maneuver.TYPE_ON_RAMP_SLIGHT_LEFT,
    Maneuver.TYPE_ON_RAMP_NORMAL_LEFT,
    Maneuver.TYPE_OFF_RAMP_SLIGHT_LEFT,
    Maneuver.TYPE_OFF_RAMP_NORMAL_LEFT,
    Maneuver.TYPE_FORK_LEFT,
    -> SpatialTurn.SLIGHT_LEFT

    Maneuver.TYPE_TURN_SHARP_LEFT,
    Maneuver.TYPE_ON_RAMP_SHARP_LEFT,
    -> SpatialTurn.SHARP_LEFT

    Maneuver.TYPE_TURN_NORMAL_RIGHT -> SpatialTurn.RIGHT
    Maneuver.TYPE_KEEP_RIGHT,
    Maneuver.TYPE_TURN_SLIGHT_RIGHT,
    Maneuver.TYPE_ON_RAMP_SLIGHT_RIGHT,
    Maneuver.TYPE_ON_RAMP_NORMAL_RIGHT,
    Maneuver.TYPE_OFF_RAMP_SLIGHT_RIGHT,
    Maneuver.TYPE_OFF_RAMP_NORMAL_RIGHT,
    Maneuver.TYPE_FORK_RIGHT,
    -> SpatialTurn.SLIGHT_RIGHT

    Maneuver.TYPE_TURN_SHARP_RIGHT,
    Maneuver.TYPE_ON_RAMP_SHARP_RIGHT,
    -> SpatialTurn.SHARP_RIGHT

    Maneuver.TYPE_U_TURN_LEFT,
    Maneuver.TYPE_U_TURN_RIGHT,
    Maneuver.TYPE_ON_RAMP_U_TURN_LEFT,
    Maneuver.TYPE_ON_RAMP_U_TURN_RIGHT,
    -> SpatialTurn.U_TURN

    Maneuver.TYPE_ROUNDABOUT_ENTER_AND_EXIT_CW,
    Maneuver.TYPE_ROUNDABOUT_ENTER_AND_EXIT_CW_WITH_ANGLE,
    Maneuver.TYPE_ROUNDABOUT_ENTER_CW,
    Maneuver.TYPE_ROUNDABOUT_EXIT_CW,
    Maneuver.TYPE_ROUNDABOUT_ENTER_AND_EXIT_CCW,
    Maneuver.TYPE_ROUNDABOUT_ENTER_AND_EXIT_CCW_WITH_ANGLE,
    Maneuver.TYPE_ROUNDABOUT_ENTER_CCW,
    Maneuver.TYPE_ROUNDABOUT_EXIT_CCW,
    -> SpatialTurn.ROUNDABOUT

    Maneuver.TYPE_MERGE_LEFT -> SpatialTurn.MERGE_LEFT
    Maneuver.TYPE_MERGE_RIGHT -> SpatialTurn.MERGE_RIGHT

    Maneuver.TYPE_DESTINATION,
    Maneuver.TYPE_DESTINATION_STRAIGHT,
    Maneuver.TYPE_DESTINATION_LEFT,
    Maneuver.TYPE_DESTINATION_RIGHT,
    -> SpatialTurn.DESTINATION

    // TYPE_STRAIGHT, TYPE_NAME_CHANGE, TYPE_DEPART, TYPE_MERGE_SIDE_UNSPECIFIED, TYPE_UNKNOWN.
    else -> SpatialTurn.STRAIGHT
}
