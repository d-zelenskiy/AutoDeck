package dev.caraalink.carapp.fauto.ui.car

import android.text.format.DateFormat
import androidx.car.app.model.CarIcon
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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.util.Date
import dev.caraalink.R
import dev.caraalink.carapp.fauto.car.Weather
import dev.caraalink.carapp.templates.CarFormat
import dev.caraalink.carapp.templates.maneuverVector

/**
 * Slot shown in the bottom bar while a media app is open, replacing the hidden media/transport
 * controls: weather when known plus an active navigation plate (or a quiet idle plate).
 */
@Composable
internal fun MediaAppBarSlot(
    state: CarUiState,
    actions: CarActions,
    palette: HybridPalette,
    tripIcon: @Composable (CarIcon, Color, String?, Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    BoxWithConstraints(modifier) {
        val slotWidth = maxWidth.value
        val fontScale = LocalDensity.current.fontScale
        val context = LocalContext.current
        val onRoute = stringResource(R.string.dash_on_route)
        val maps = stringResource(R.string.dash_maps)
        val openLabel = stringResource(R.string.dash_nav_plate_open)
        val format = remember(context, onRoute, maps) {
            object : RoutePlateFormat {
                override val onRoute: String = onRoute
                override val mapsLabel: String = maps
                override fun distance(displayDistance: Double, displayUnit: Int): String =
                    CarFormat.distance(displayDistance, displayUnit)
                override fun duration(seconds: Long): String? = CarFormat.duration(seconds)
                override fun arrival(epochMillis: Long): String? {
                    if (epochMillis <= 0L) return null
                    val time = DateFormat.getTimeFormat(context).format(Date(epochMillis))
                    return context.getString(R.string.cluster_arrival_time, time)
                }
            }
        }
        val plate = routePlate(state, format)
        val weather = state.weather
        val plan = barSlotPlan(slotWidth, fontScale, hasGuidance = plate != null, hasWeather = weather != null)
        Box(Modifier.fillMaxHeight(), contentAlignment = Alignment.CenterStart) {
            if ((weather != null && plan.showWeather) || plate != null || plan.showIdle) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    if (weather != null && plan.showWeather) {
                        BarWeatherPill(weather, palette, showCondition = plan.showCondition, compact = plan.tier == BarSlotTier.COMPACT)
                    }
                    if (plate != null) {
                        RouteNoticePlate(plate, plan, state, actions, palette, tripIcon, openLabel, Modifier.weight(1f))
                    } else if (plan.showIdle) {
                        IdleNavPlate(state.navApp(), actions, palette, openLabel, Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

@Composable
internal fun BarWeatherPill(weather: Weather, palette: HybridPalette, showCondition: Boolean, compact: Boolean) {
    val context = LocalContext.current
    val temp = "${weather.temperature}${weather.unit}"
    val condition = weatherCondition(context, weather)
    val description = stringResource(R.string.dash_weather_desc, condition, temp)
    val shape = RoundedCornerShape(28.dp)
    Row(
        Modifier.height(56.dp).clip(shape).background(palette.card2).border(1.dp, palette.line, shape)
            .padding(horizontal = if (compact) 12.dp else 14.dp)
            .clearAndSetSemantics { contentDescription = description },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(weatherIcon(weather), null, tint = palette.text, modifier = Modifier.size(24.dp))
        Spacer(Modifier.width(6.dp))
        Text(temp, style = MaterialTheme.typography.labelLarge, color = palette.text, maxLines = 1)
        if (showCondition) {
            Spacer(Modifier.width(8.dp))
            Text(
                condition,
                style = MaterialTheme.typography.labelMedium,
                color = palette.muted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun RouteNoticePlate(
    plate: RoutePlate,
    plan: BarSlotPlan,
    state: CarUiState,
    actions: CarActions,
    palette: HybridPalette,
    tripIcon: @Composable (CarIcon, Color, String?, Int) -> Unit,
    openLabel: String,
    modifier: Modifier = Modifier,
) {
    val iconTint = if (palette.text.luminance() < 0.5f) palette.accent else lerp(palette.accent, Color.White, 0.25f)
    // Tap the app that actually supplied the winning plate (hosted step vs phone guidance), not
    // whichever source happens to be stored in state.
    val sourcePackage = plate.packageName
    val launchable = sourcePackage?.let { pkg ->
        state.apps.firstOrNull {
            it.packageName == pkg &&
                (it.kind == CarAppKind.NAVIGATION || it.kind == CarAppKind.PROJECTED || it.isNav)
        }
    }
    val target = launchable ?: state.navApp()
    val onClick = { target?.let(actions::openApp) ?: actions.openLauncher() }
    val shape = RoundedCornerShape(22.dp)
    Box(
        modifier.height(76.dp).carFocusHighlight(shape).clickable(onClickLabel = openLabel, onClick = onClick),
        contentAlignment = Alignment.CenterStart,
    ) {
        Row(
            Modifier.fillMaxWidth().height(68.dp).clip(shape).background(palette.card2)
                .border(1.dp, palette.line, shape)
                .padding(start = 10.dp, end = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier.size(plan.badgeSizeDp.dp).clip(CircleShape).background(palette.accent.copy(alpha = 0.22f)),
                contentAlignment = Alignment.Center,
            ) {
                when {
                    plate.kind == RoutePlateKind.PHONE_GUIDANCE && plate.phoneArrow != null -> Image(
                        plate.phoneArrow.asImageBitmap(),
                        null,
                        Modifier.size(28.dp),
                        contentScale = ContentScale.Fit,
                        colorFilter = ColorFilter.tint(iconTint, BlendMode.SrcIn),
                    )
                    plate.kind == RoutePlateKind.PHONE_GUIDANCE -> HybridIcon("nav", iconTint, 28.dp)
                    plate.kind == RoutePlateKind.HOSTED_STEP && plate.maneuverIcon != null ->
                        tripIcon(plate.maneuverIcon, iconTint, plate.packageName, plate.maneuverType)
                    plate.kind == RoutePlateKind.HOSTED_STEP -> Icon(
                        maneuverVector(plate.maneuverType),
                        null,
                        tint = iconTint,
                        modifier = Modifier.size(28.dp),
                    )
                    else -> HybridIcon("nav", iconTint, 28.dp)
                }
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    plate.primary,
                    style = MaterialTheme.typography.labelLarge,
                    color = palette.text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val secondary = if (plan.showSecondary) plate.secondaryFor(wide = plan.showTrailing) else ""
                if (secondary.isNotBlank()) {
                    Spacer(Modifier.height(2.dp))
                    Text(
                        secondary,
                        style = MaterialTheme.typography.labelMedium,
                        color = palette.muted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (plan.showTrailing && plate.trailing.isNotBlank()) {
                Spacer(Modifier.width(10.dp))
                Text(
                    plate.trailing,
                    style = MaterialTheme.typography.labelMedium,
                    color = palette.muted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.widthIn(max = 220.dp),
                )
            }
        }
    }
}

@Composable
private fun IdleNavPlate(
    navApp: CarAppEntry?,
    actions: CarActions,
    palette: HybridPalette,
    openLabel: String,
    modifier: Modifier = Modifier,
) {
    val secondary = navApp?.label ?: stringResource(R.string.dash_maps)
    val shape = RoundedCornerShape(22.dp)
    val onClick = { navApp?.let(actions::openApp) ?: actions.openLauncher() }
    Box(
        modifier.height(76.dp).carFocusHighlight(shape).clickable(onClickLabel = openLabel, onClick = onClick),
        contentAlignment = Alignment.CenterStart,
    ) {
        Row(
            Modifier.fillMaxWidth().height(68.dp).clip(shape).background(palette.card2)
                .border(1.dp, palette.line, shape)
                .padding(start = 10.dp, end = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier.size(48.dp).clip(CircleShape).background(palette.card)
                    .border(1.dp, palette.line, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                HybridIcon("nav", palette.muted, 22.dp)
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    stringResource(R.string.dash_no_route),
                    style = MaterialTheme.typography.labelLarge,
                    color = palette.text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    secondary,
                    style = MaterialTheme.typography.labelMedium,
                    color = palette.muted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
