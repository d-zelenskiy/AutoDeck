package dev.caraalink.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.caraalink.R
import dev.caraalink.desktop.Desktop
import dev.caraalink.mirror.MirrorInputService
import dev.caraalink.settings.AppSettings
import dev.caraalink.ui.theme.Dash

/** User-facing name of a mode; shared by Home's mode card and the mode sheet. */
@Composable
fun carModeName(mode: CarMode): String = when (mode) {
    CarMode.ANDROID_AUTO -> stringResource(R.string.mode_android_auto)
    CarMode.CAR_APPS_DESKTOP -> stringResource(R.string.car_desktop)
    CarMode.PHONE_SCREEN -> stringResource(R.string.car_mirror)
    CarMode.STANDALONE -> stringResource(R.string.mode_standalone_name)
}

/** Short, plain-language description of what the mode shows on the car screen. */
@Composable
fun carModeDescription(mode: CarMode): String = when (mode) {
    CarMode.ANDROID_AUTO -> stringResource(R.string.mode_android_auto_desc)
    CarMode.CAR_APPS_DESKTOP -> stringResource(R.string.mode_car_apps_desc)
    CarMode.PHONE_SCREEN -> stringResource(R.string.mode_phone_screen_desc)
    CarMode.STANDALONE -> stringResource(R.string.mode_standalone_desc)
}

/**
 * Bottom sheet for choosing what is on the car screen. All modes are visible; the two manual
 * modes are marked unavailable until the car is connected. Once connected the auto-start switch
 * appears too.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ModeSheet(
    connected: Boolean,
    activeMode: CarMode,
    standaloneDefault: Boolean,
    serverRunning: Boolean,
    onDismiss: () -> Unit,
    onDefaultChange: (Boolean) -> Unit,
    onSelectMode: (CarMode) -> Unit,
) {
    val context = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val selectedMode = if (connected) activeMode else startingCarMode(standaloneDefault)
    val modes = CarMode.values().toList()
    val desktopStatus = remember(connected, activeMode) { Desktop.status(context) }
    val mirrorTouchEnabled = remember(connected, activeMode) { MirrorInputService.isEnabled(context) }
    val showShizukuHint = remember(desktopStatus) {
        AppSettings.usedCarApps(context) && desktopStatus == Desktop.Status.DEBUGGING_OFF
    }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = Dash.Sheet,
        contentColor = Dash.Text,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        dragHandle = { BottomSheetDefaults.DragHandle(color = Dash.Muted.copy(alpha = 0.5f)) },
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 18.dp),
        ) {
            Text(
                stringResource(R.string.mode_sheet_title),
                color = Dash.Text,
                fontSize = 20.sp,
                fontWeight = FontWeight.ExtraBold,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                stringResource(if (connected) R.string.mode_sheet_subtitle else R.string.mode_sheet_subtitle_waiting),
                color = Dash.Muted,
                style = MaterialTheme.typography.bodyMedium,
            )
            Spacer(Modifier.height(16.dp))
            Column(
                Modifier.fillMaxWidth().selectableGroup(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                modes.forEach { mode ->
                    val manual = mode == CarMode.CAR_APPS_DESKTOP || mode == CarMode.PHONE_SCREEN
                    val available = connected || !manual
                    ModeRow(
                        mode = mode,
                        selected = available && mode == selectedMode,
                        enabled = available,
                        onClick = { onSelectMode(mode) },
                        alphaBadge = mode == CarMode.STANDALONE,
                        chip = when {
                            !available -> stringResource(R.string.mode_sheet_after_connect)
                            mode == CarMode.ANDROID_AUTO -> if (!serverRunning) stringResource(R.string.aa_row_needs_prepare) else null
                            mode == CarMode.CAR_APPS_DESKTOP -> if (desktopStatus != Desktop.Status.READY) stringResource(R.string.mode_car_apps_setup_chip) else null
                            mode == CarMode.PHONE_SCREEN -> if (!mirrorTouchEnabled) stringResource(R.string.mode_mirror_access_chip) else null
                            else -> null
                        },
                        hint = if (mode == CarMode.CAR_APPS_DESKTOP && showShizukuHint) stringResource(R.string.shizuku_hint) else null,
                        onHintClick = if (mode == CarMode.CAR_APPS_DESKTOP && showShizukuHint) {
                            {
                                onDismiss()
                                Desktop.fixNextStep(context)
                            }
                        } else {
                            null
                        },
                    )
                }
            }
            if (connected) {
                Spacer(Modifier.height(16.dp))
                Box(Modifier.fillMaxWidth().height(1.dp).background(Dash.TileBorder))
                val autoMode = when (selectedMode) {
                    CarMode.ANDROID_AUTO -> false
                    CarMode.STANDALONE -> true
                    else -> null
                }
                val switchEnabled = autoMode != null
                val checked = if (autoMode != null) standaloneDefault == autoMode else false
                Row(
                    Modifier.fillMaxWidth().padding(top = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            stringResource(R.string.mode_sheet_default),
                            color = if (switchEnabled) Dash.Text else Dash.Muted,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 15.sp,
                        )
                        Text(
                            stringResource(R.string.mode_sheet_default_hint),
                            color = Dash.Muted,
                            fontSize = 12.sp,
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Switch(
                        checked = checked,
                        enabled = switchEnabled,
                        onCheckedChange = { value ->
                            if (autoMode != null) onDefaultChange(if (value) autoMode else !autoMode)
                        },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = Dash.Background,
                            checkedTrackColor = Dash.Teal,
                            uncheckedThumbColor = Dash.Muted,
                            uncheckedTrackColor = Dash.Track,
                            uncheckedBorderColor = Dash.TileBorder,
                            disabledCheckedThumbColor = Dash.Muted,
                            disabledCheckedTrackColor = Dash.Track,
                            disabledUncheckedThumbColor = Dash.Muted,
                            disabledUncheckedTrackColor = Dash.Track,
                            disabledUncheckedBorderColor = Dash.TileBorder,
                        ),
                    )
                }
                Spacer(Modifier.height(10.dp))
                Text(
                    stringResource(R.string.mode_sheet_manual_only_hint),
                    color = Dash.Muted,
                    fontSize = 13.sp,
                )
            } else {
                Spacer(Modifier.height(14.dp))
                Text(
                    stringResource(R.string.mode_sheet_waiting_hint),
                    color = Dash.Muted,
                    fontSize = 13.sp,
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ModeRow(
    mode: CarMode,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    alphaBadge: Boolean,
    chip: String?,
    hint: String?,
    onHintClick: (() -> Unit)?,
) {
    val shape = RoundedCornerShape(18.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 76.dp)
            .clip(shape)
            .background(if (selected) Dash.Teal.copy(alpha = 0.08f) else Color.Transparent)
            .border(1.dp, if (selected) Dash.Teal.copy(alpha = 0.45f) else Dash.TileBorder, shape)
            .selectable(selected = selected, enabled = enabled, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(
            selected = selected,
            onClick = null,
            enabled = enabled,
            colors = RadioButtonDefaults.colors(
                selectedColor = Dash.Teal,
                unselectedColor = Dash.Muted,
                disabledSelectedColor = Dash.Teal.copy(alpha = 0.5f),
                disabledUnselectedColor = Dash.Muted.copy(alpha = 0.5f),
            ),
        )
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f)) {
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    carModeName(mode),
                    color = if (enabled) Dash.Text else Dash.Muted,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (alphaBadge) AlphaBadge()
                if (chip != null) ModeChip(chip)
            }
            Spacer(Modifier.height(2.dp))
            Text(
                carModeDescription(mode),
                color = if (enabled) Dash.Muted else Dash.Muted.copy(alpha = 0.65f),
                fontSize = 13.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (hint != null) {
                Spacer(Modifier.height(4.dp))
                val hintModifier = if (onHintClick != null) {
                    Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(onClick = onHintClick)
                        .padding(vertical = 6.dp)
                } else {
                    Modifier.padding(vertical = 6.dp)
                }
                Text(
                    hint,
                    color = Dash.Amber,
                    fontSize = 12.sp,
                    modifier = hintModifier,
                )
            }
        }
    }
}

@Composable
private fun AlphaBadge() {
    Text(
        stringResource(R.string.carapps_alpha_badge),
        color = Dash.Teal,
        fontSize = 10.sp,
        fontWeight = FontWeight.ExtraBold,
        letterSpacing = 0.8.sp,
        maxLines = 1,
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(Dash.Teal.copy(alpha = 0.12f))
            .padding(horizontal = 6.dp, vertical = 2.dp),
    )
}

@Composable
private fun ModeChip(text: String) {
    val shape = RoundedCornerShape(6.dp)
    Text(
        text,
        color = Dash.Muted,
        fontSize = 11.sp,
        fontWeight = FontWeight.Bold,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier
            .clip(shape)
            .background(Dash.Track)
            .border(1.dp, Dash.TileBorder, shape)
            .padding(horizontal = 6.dp, vertical = 2.dp),
    )
}
