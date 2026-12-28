package dev.caraalink.ui

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.ActivityCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import dev.caraalink.R
import dev.caraalink.settings.AppLocale
import dev.caraalink.settings.AppSettings
import dev.caraalink.settings.SettingsActivity
import dev.caraalink.settings.findActivity
import dev.caraalink.ui.theme.Dash
import dev.caraalink.ui.theme.Dash as DashColors
import kotlinx.coroutines.delay

/**
 * Phone Settings, grouped into dashboard tiles on an adaptive grid: car, phone, app and support
 * sections flow into one column on phones and two on tablets (grid cells are at least 340dp and
 * the whole list is capped at 1000dp, centered). Every row keeps its original action, polling,
 * permission and update logic; only the layout and visual language changed.
 */
@Composable
fun SettingsScreen(onBack: () -> Unit, onHelp: () -> Unit, onAbout: () -> Unit, onDiagnostics: () -> Unit) {
    val context = LocalContext.current
    SubScreen(stringResource(R.string.settings), onBack, scrollable = false) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            val gutter = LocalDashGutter.current
            LazyColumn(
                modifier = Modifier.fillMaxHeight().widthIn(max = 640.dp).fillMaxWidth(),
                contentPadding = PaddingValues(start = gutter, top = 4.dp, end = gutter, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp),
            ) {
                item {
                    SettingsSection(stringResource(R.string.settings_group_car)) {
                        DesktopRow()
                        CarAppsRow()
                        ThemeRow()
                        TouchControlRow()
                        AssistantRow()
                        ReadAloudRow()
                    }
                }
                item {
                    SettingsSection(stringResource(R.string.settings_group_phone)) {
                        LanguageRow()
                        PermissionsRows()
                    }
                }
                item {
                    SettingsSection(stringResource(R.string.settings_group_app)) {
                        UpdateRow()
                        SettingsRow(
                            icon = painterResource(R.drawable.ic_info),
                            title = stringResource(R.string.settings_about),
                            showDivider = false,
                            onClick = onAbout,
                        )
                    }
                }
                item {
                    SettingsSection(stringResource(R.string.settings_group_support)) {
                        SettingsRow(
                            icon = painterResource(R.drawable.ic_help),
                            title = stringResource(R.string.help),
                            showDivider = true,
                            onClick = onHelp,
                        )
                        SettingsRow(
                            icon = painterResource(R.drawable.ic_diagnostics),
                            title = stringResource(R.string.settings_diagnostics),
                            showDivider = false,
                            onClick = onDiagnostics,
                        )
                    }
                }
                item {
                    // Separate, quieter tile with a larger gap above it for the advanced screen.
                    Column(Modifier.fillMaxWidth().padding(top = 10.dp)) {
                        DashTile {
                            DashSettingRow(
                                icon = painterResource(R.drawable.ic_tune),
                                title = stringResource(R.string.settings_advanced),
                                supporting = stringResource(R.string.settings_advanced_sub),
                                iconAlpha = 0.6f,
                                quiet = true,
                                showDivider = false,
                                onClick = { context.startActivity(Intent(context, SettingsActivity::class.java)) },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsSection(label: String, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        DashSectionLabel(label, Modifier.padding(start = 4.dp, bottom = 8.dp))
        DashTile(content = content)
    }
}

@Composable
private fun SettingsRow(
    icon: androidx.compose.ui.graphics.painter.Painter,
    title: String,
    showDivider: Boolean,
    onClick: () -> Unit,
) {
    DashSettingRow(
        icon = icon,
        title = title,
        showDivider = showDivider,
        onClick = onClick,
    )
}

@Composable
private fun CarAppsRow() {
    val context = LocalContext.current
    DashSettingRow(
        icon = painterResource(R.drawable.ic_arctic_ui_apps),
        title = stringResource(R.string.car_apps_title),
        supporting = stringResource(R.string.car_apps_sub),
        showDivider = true,
        onClick = { context.startActivity(Intent(context, dev.caraalink.desktop.CarAppsActivity::class.java)) },
    )
}

/** Full-screen apps: Wi‑Fi ADB pairing state, the next step on tap, and a test once ready. */
@Composable
private fun DesktopRow() {
    val context = LocalContext.current
    var status by remember { mutableStateOf(dev.caraalink.desktop.Desktop.status(context)) }
    var adbStatus by remember { mutableStateOf(dev.caraalink.desktop.DirectAdb.status) }
    var showDialog by remember { mutableStateOf(false) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                status = dev.caraalink.desktop.Desktop.status(context)
                adbStatus = dev.caraalink.desktop.DirectAdb.status
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(Unit) {
        while (true) {
            status = dev.caraalink.desktop.Desktop.status(context)
            adbStatus = dev.caraalink.desktop.DirectAdb.status
            delay(400)
        }
    }
    val busy = dev.caraalink.desktop.DirectAdb.busy
    val ready = status == dev.caraalink.desktop.Desktop.Status.READY
    val supporting = if (busy) stringResource(directStepLabel(adbStatus.step)) else stringResource(R.string.settings_desktop_sub)
    DashSettingRow(
        icon = painterResource(R.drawable.ic_car),
        title = stringResource(R.string.settings_desktop),
        supporting = supporting,
        chip = stringResource(if (ready) R.string.desktop_status_ready else R.string.settings_desktop_chip_setup),
        chipTone = if (ready) DashChipTone.OK else DashChipTone.ATTENTION,
        showDivider = true,
        onClick = {
            if (ready && !busy) {
                // Ready: tapping tests the helper here at home, no car needed.
                android.widget.Toast.makeText(context, context.getString(R.string.desktop_testing), android.widget.Toast.LENGTH_SHORT).show()
                val logger = dev.caraalink.diagnostics.DiagnosticLogger(context, "car-apps-test")
                dev.caraalink.desktop.Desktop.selfTest(context, { logger.log(it) }) { ok, text ->
                    logger.log("test result: $text")
                    android.widget.Toast.makeText(
                        context,
                        context.getString(if (ok) R.string.desktop_test_ok else R.string.desktop_test_failed, text),
                        android.widget.Toast.LENGTH_LONG,
                    ).show()
                }
            } else {
                showDialog = true
            }
        },
    )
    if (showDialog) {
        DesktopSetupDialog(
            status = status,
            step = adbStatus.step,
            busy = busy,
            onDismiss = { showDialog = false },
        )
    }
}

@Composable
private fun directStepLabel(step: dev.caraalink.desktop.DirectAdb.Step): Int = when (step) {
    dev.caraalink.desktop.DirectAdb.Step.SEARCHING -> R.string.desktop_adb_step_searching
    dev.caraalink.desktop.DirectAdb.Step.WAIT_CODE -> R.string.desktop_adb_step_wait_code
    dev.caraalink.desktop.DirectAdb.Step.PAIRING -> R.string.desktop_adb_step_pairing
    dev.caraalink.desktop.DirectAdb.Step.CONNECTING -> R.string.desktop_adb_step_connecting
    dev.caraalink.desktop.DirectAdb.Step.VERIFYING -> R.string.desktop_adb_step_verifying
    else -> R.string.desktop_adb_step_searching
}

@Composable
private fun DesktopSetupDialog(
    status: dev.caraalink.desktop.Desktop.Status,
    step: dev.caraalink.desktop.DirectAdb.Step,
    busy: Boolean,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    var manual by remember { mutableStateOf(false) }
    var pairPort by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var connectPort by remember { mutableStateOf("") }
    val needsPairing = status == dev.caraalink.desktop.Desktop.Status.NEEDS_PAIRING
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        BoxWithConstraints(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
            val shape = RoundedCornerShape(20.dp)
            val bodyMaxHeight = maxHeight * 0.7f
            Column(
                Modifier.widthIn(max = 460.dp).fillMaxWidth()
                    .clip(shape)
                    .background(Dash.Tile)
                    .border(1.dp, Dash.TileBorder, shape)
                    .padding(20.dp),
            ) {
                Text(
                    stringResource(if (needsPairing) R.string.desktop_adb_pair_title else R.string.desktop_setup_title),
                    color = Dash.Text,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.ExtraBold,
                    maxLines = 2,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(10.dp))
                Column(
                    Modifier.fillMaxWidth().heightIn(max = bodyMaxHeight).verticalScroll(rememberScrollState()),
                ) {
                    Text(
                        stringResource(if (needsPairing) R.string.desktop_adb_pair_body else R.string.desktop_adb_off_body),
                        color = Dash.Muted,
                        fontSize = 14.sp,
                    )
                    if (busy) {
                        Spacer(Modifier.height(10.dp))
                        Text(stringResource(directStepLabel(step)), color = Dash.Teal, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    }
                    if (needsPairing) {
                        Spacer(Modifier.height(6.dp))
                        DashLink(stringResource(R.string.desktop_adb_manual_toggle), { manual = !manual })
                        if (manual) {
                            Text(stringResource(R.string.desktop_adb_manual_hint), color = Dash.Muted, fontSize = 13.sp)
                            val fieldColors = OutlinedTextFieldDefaults.colors(
                                focusedTextColor = Dash.Text,
                                unfocusedTextColor = Dash.Text,
                                cursorColor = Dash.Teal,
                                focusedBorderColor = Dash.Teal,
                                unfocusedBorderColor = Dash.TileBorder,
                                focusedLabelColor = Dash.Teal,
                                unfocusedLabelColor = Dash.Muted,
                            )
                            OutlinedTextField(
                                value = pairPort,
                                onValueChange = { pairPort = it.filter(Char::isDigit).take(5) },
                                label = { Text(stringResource(R.string.desktop_adb_port_pair)) },
                                singleLine = true,
                                colors = fieldColors,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                            )
                            OutlinedTextField(
                                value = code,
                                onValueChange = { code = it.filter(Char::isDigit).take(6) },
                                label = { Text(stringResource(R.string.desktop_adb_code)) },
                                singleLine = true,
                                colors = fieldColors,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                            )
                            OutlinedTextField(
                                value = connectPort,
                                onValueChange = { connectPort = it.filter(Char::isDigit).take(5) },
                                label = { Text(stringResource(R.string.desktop_adb_port_connect)) },
                                singleLine = true,
                                colors = fieldColors,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                            )
                            DashLink(
                                stringResource(R.string.desktop_adb_connect),
                                onClick = {
                                    val pp = pairPort.toIntOrNull() ?: 0
                                    val cp = connectPort.toIntOrNull() ?: 0
                                    if (pp !in 1..65535) {
                                        android.widget.Toast.makeText(context, R.string.desktop_adb_err_invalid_port, android.widget.Toast.LENGTH_SHORT).show()
                                    } else if (code.length != 6) {
                                        android.widget.Toast.makeText(context, R.string.desktop_adb_err_invalid_code, android.widget.Toast.LENGTH_SHORT).show()
                                    } else {
                                        dev.caraalink.desktop.DirectAdb.startPairing(context, pp, code, cp)
                                        onDismiss()
                                    }
                                },
                            )
                        }
                    }
                    if (dev.caraalink.desktop.DirectAdb.paired(context)) {
                        Spacer(Modifier.height(4.dp))
                        DashLink(
                            stringResource(R.string.desktop_adb_forget),
                            onClick = {
                                dev.caraalink.desktop.DirectAdb.forget(context)
                                android.widget.Toast.makeText(context, R.string.desktop_adb_forgot, android.widget.Toast.LENGTH_SHORT).show()
                                onDismiss()
                            },
                        )
                    }
                }
                Spacer(Modifier.height(10.dp))
                GlowButton(
                    text = stringResource(if (needsPairing) R.string.desktop_adb_connect else R.string.desktop_adb_open_settings),
                    onClick = {
                        if (needsPairing) dev.caraalink.desktop.DirectAdb.startPairing(context)
                        runCatching { context.startActivity(dev.caraalink.desktop.DirectAdb.developerSettingsIntent()) }
                        onDismiss()
                    },
                )
                Spacer(Modifier.height(4.dp))
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    DashLink(stringResource(R.string.cancel), onDismiss)
                }
            }
        }
    }
}

/** Shows whether touch control for the phone screen is on, and opens Android's switch for it. */
@Composable
private fun TouchControlRow() {
    val context = LocalContext.current
    // Re-read when the screen comes back from Android's settings.
    var enabled by remember { mutableStateOf(dev.caraalink.mirror.MirrorInputService.isEnabled(context)) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) enabled = dev.caraalink.mirror.MirrorInputService.isEnabled(context)
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    DashSettingRow(
        icon = painterResource(R.drawable.ic_touch_app),
        title = stringResource(R.string.settings_mirror_touch),
        supporting = stringResource(R.string.settings_mirror_touch_sub),
        chip = stringResource(if (enabled) R.string.settings_on else R.string.settings_off),
        chipTone = if (enabled) DashChipTone.OK else DashChipTone.NEUTRAL,
        showDivider = true,
        onClick = { dev.caraalink.ui.openTouchControlSettings(context) },
    )
}

/** Voice assistant the car's steering-wheel voice button and rail mic open. */
@Composable
private fun AssistantRow() {
    val context = LocalContext.current
    val settings = remember(context) { dev.caraalink.carapp.fauto.Settings(context) }
    var selected by remember { mutableStateOf(settings.assistantPackage) }
    var show by remember { mutableStateOf(false) }
    var assistants by remember { mutableStateOf<List<dev.caraalink.carapp.fauto.host.AssistantApp>?>(null) }
    var phoneDefault by remember { mutableStateOf<String?>(null) }
    var phoneDefaultLabel by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        val loaded = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val carApps = dev.caraalink.carapp.CarAppCatalog.query(context)
            val list = dev.caraalink.carapp.fauto.host.Assistants.query(context, carApps)
            val defPkg = dev.caraalink.carapp.fauto.host.Assistants.phoneDefault(context)
            val defLabel = defPkg?.let { dev.caraalink.carapp.fauto.host.Assistants.label(context, it) ?: it }
            Triple(list, defPkg, defLabel)
        }
        assistants = loaded.first
        phoneDefault = loaded.second
        phoneDefaultLabel = loaded.third
    }
    val sameAsPhoneLabel = stringResource(R.string.assistant_same_as_phone)
    val noDefaultLabel = stringResource(R.string.assistant_no_default)
    val hasCarAppSubtitle = stringResource(R.string.assistant_has_car_app_subtitle)
    val onPhoneSubtitle = stringResource(R.string.assistant_opens_on_phone)
    val supporting = when {
        selected == null -> if (phoneDefault != null) {
            phoneDefaultLabel?.let { "$sameAsPhoneLabel · $it" } ?: sameAsPhoneLabel
        } else noDefaultLabel
        else -> selected?.let { pkg ->
            assistants?.firstOrNull { it.packageName == pkg }?.label
                ?: dev.caraalink.carapp.fauto.host.Assistants.label(context, pkg)
                ?: pkg
        } ?: noDefaultLabel
    }
    DashSettingRow(
        icon = painterResource(R.drawable.ic_arctic_voice_access),
        title = stringResource(R.string.assistant_settings_title),
        supporting = supporting,
        showDivider = true,
        onClick = { show = true },
    )
    if (show) {
        val options: List<DashChoice<String?>> = buildList {
            add(
                DashChoice<String?>(
                    value = null,
                    label = if (phoneDefault != null) sameAsPhoneLabel else noDefaultLabel,
                    supporting = phoneDefaultLabel,
                ),
            )
            assistants.orEmpty().forEach { app ->
                add(
                    DashChoice<String?>(
                        value = app.packageName,
                        label = app.label,
                        supporting = if (app.hasCarApp) hasCarAppSubtitle else onPhoneSubtitle,
                    ),
                )
            }
        }
        DashChoiceDialog(
            title = stringResource(R.string.assistant_settings_title),
            options = options,
            selected = selected,
            onSelect = { pkg ->
                settings.assistantPackage = pkg
                selected = pkg
            },
            onDismiss = { show = false },
        )
    }
}

/** Reads incoming app messages aloud as they arrive (same switch as the car Sound card). */
@Composable
private fun ReadAloudRow() {
    val context = LocalContext.current
    val settings = remember(context) { dev.caraalink.carapp.fauto.Settings(context) }
    var enabled by remember { mutableStateOf(settings.readMessagesAloud) }
    var notificationAccess by remember { mutableStateOf(AppPermissions.notificationAccessGranted(context)) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    fun refresh() {
        enabled = settings.readMessagesAloud
        notificationAccess = AppPermissions.notificationAccessGranted(context)
    }
    // Re-read on return from Android's settings or the car Sound card.
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) refresh()
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    DashSettingRow(
        icon = painterResource(R.drawable.ic_notifications),
        title = stringResource(R.string.msg_toggle_read_aloud_title),
        supporting = if (!notificationAccess) {
            stringResource(R.string.msg_no_access)
        } else {
            stringResource(R.string.msg_toggle_read_aloud_subtitle)
        },
        chip = stringResource(if (enabled) R.string.settings_on else R.string.settings_off),
        chipTone = when {
            !notificationAccess -> DashChipTone.ATTENTION
            enabled -> DashChipTone.OK
            else -> DashChipTone.NEUTRAL
        },
        showDivider = false,
        showChevron = false,
        onClick = {
            val next = !enabled
            settings.readMessagesAloud = next
            enabled = next
        },
    )
}

@Composable
private fun LanguageRow() {
    val context = LocalContext.current
    val current = remember { AppLocale.language(context) }
    var show by remember { mutableStateOf(false) }
    DashSettingRow(
        icon = painterResource(R.drawable.ic_language),
        title = stringResource(R.string.settings_language),
        supporting = languageLabel(current),
        showDivider = true,
        onClick = { show = true },
    )
    if (show) {
        DashChoiceDialog(
            title = stringResource(R.string.settings_language),
            options = AppLocale.choices.map { DashChoice(it, languageLabel(it)) },
            selected = current,
            onSelect = { tag ->
                if (tag != current) {
                    AppLocale.setLanguage(context, tag)
                    context.findActivity()?.recreate()
                }
            },
            onDismiss = { show = false },
        )
    }
}

@Composable
private fun ThemeRow() {
    val context = LocalContext.current
    var current by remember { mutableStateOf(AppSettings.carLauncherTheme(context)) }
    var dark by remember { mutableStateOf(AppSettings.carLauncherDark(context)) }
    var show by remember { mutableStateOf(false) }
    val themeLabel = stringResource(dev.caraalink.desktop.LauncherTheme.all[current.coerceIn(0, 3)].nameRes)
    val modeLabel = stringResource(if (dark) R.string.theme_mode_dark_short else R.string.theme_mode_light_short)
    DashSettingRow(
        icon = painterResource(R.drawable.ic_tune),
        title = stringResource(R.string.settings_car_theme),
        supporting = stringResource(R.string.theme_summary, themeLabel, modeLabel),
        showDivider = true,
        onClick = { show = true },
    )
    if (show) {
        DashThemeDialog(
            title = stringResource(R.string.settings_car_theme),
            themeId = current,
            dark = dark,
            onDarkChange = { value ->
                AppSettings.setCarLauncherDark(context, value)
                dark = value
            },
            onThemeChange = { id ->
                AppSettings.setCarLauncherTheme(context, id)
                current = id
            },
            onDismiss = { show = false },
        )
    }
}

@Composable
private fun languageLabel(tag: String): String = when (tag) {
    "ru" -> stringResource(R.string.language_russian)
    "en" -> stringResource(R.string.language_english)
    else -> stringResource(R.string.language_system)
}

/** Runtime permissions and notification-listener access, with a tap to grant what is still missing. */
@Composable
private fun PermissionsRows() {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var missing by remember { mutableStateOf(AppPermissions.missingRuntime(context)) }
    var runtimeGranted by remember { mutableStateOf(AppPermissions.allRuntimeGranted(context)) }
    var notificationsEnabled by remember { mutableStateOf(AppPermissions.notificationsEnabled(context)) }
    var notificationAccess by remember { mutableStateOf(AppPermissions.notificationAccessGranted(context)) }
    fun refresh() {
        missing = AppPermissions.missingRuntime(context)
        runtimeGranted = AppPermissions.allRuntimeGranted(context)
        notificationsEnabled = AppPermissions.notificationsEnabled(context)
        notificationAccess = AppPermissions.notificationAccessGranted(context)
    }
    val askPermissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        refresh()
    }
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) refresh()
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    DashSettingRow(
        icon = painterResource(R.drawable.ic_lock),
        title = stringResource(R.string.setup_check_permissions_title),
        supporting = if (!notificationsEnabled) stringResource(R.string.permission_notifications_disabled) else null,
        chip = if (runtimeGranted) {
            stringResource(R.string.permissions_all_granted)
        } else {
            stringResource(R.string.permissions_missing_count, missing.size)
        },
        chipTone = if (runtimeGranted) DashChipTone.OK else DashChipTone.ATTENTION,
        showDivider = true,
        onClick = {
            val currentMissing = AppPermissions.missingRuntime(context)
            if (currentMissing.isNotEmpty()) {
                val activity = context.findActivity()
                val permanentlyDenied = currentMissing.any { perm ->
                    activity != null && !ActivityCompat.shouldShowRequestPermissionRationale(activity, perm)
                }
                if (permanentlyDenied) AppPermissions.openAppDetails(context)
                else askPermissions.launch(currentMissing.toTypedArray())
            } else {
                AppPermissions.openAppDetails(context)
            }
        },
    )
    DashSettingRow(
        icon = painterResource(R.drawable.ic_notifications),
        title = stringResource(R.string.setup_check_notification_access_title),
        chip = stringResource(if (notificationAccess) R.string.settings_on else R.string.settings_off),
        chipTone = if (notificationAccess) DashChipTone.OK else DashChipTone.ATTENTION,
        showDivider = false,
        onClick = { AppPermissions.openNotificationAccess(context) },
    )
}
