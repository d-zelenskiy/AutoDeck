package dev.caraalink.ui

import android.content.Intent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.RadioButton
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.input.KeyboardType
import kotlinx.coroutines.delay
import dev.caraalink.settings.AppSettings
import dev.caraalink.ui.theme.Dash
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.sp
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.caraalink.R
import dev.caraalink.settings.AppLocale
import dev.caraalink.settings.SettingsActivity
import dev.caraalink.settings.findActivity

/** Page with a back arrow and a title; Settings, Help and About share it. */
@Composable
fun SubScreen(title: String, onBack: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Surface(Modifier.fillMaxSize().dashGlow(Dash.GlowIdle), color = Color.Transparent, contentColor = Dash.Text) {
        Column(Modifier.fillMaxSize().systemBarsPadding()) {
            Row(Modifier.padding(horizontal = 8.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = null, tint = Dash.Teal) }
                Spacer(Modifier.width(2.dp))
                Text(title.uppercase(), color = Dash.Teal, fontSize = 14.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 1.5.sp)
            }
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), content = content)
        }
    }
}

@Composable
fun SettingsScreen(onBack: () -> Unit, onHelp: () -> Unit, onAbout: () -> Unit, onDiagnostics: () -> Unit) {
    val context = LocalContext.current
    var share by remember { mutableStateOf(false) }
    SubScreen(stringResource(R.string.settings), onBack) {
        DashGroup {
            DesktopRow()
            SettingsRow(painterResource(R.drawable.ic_apps), stringResource(R.string.car_apps_title)) {
                context.startActivity(Intent(context, dev.caraalink.desktop.CarAppsActivity::class.java))
            }
            TouchControlRow()
            LanguageRow()
            ThemeRow()
            UpdateRow()
            SettingsRow(painterResource(R.drawable.ic_diagnostics), stringResource(R.string.settings_diagnostics), onDiagnostics)
            SettingsRow(painterResource(R.drawable.ic_help), stringResource(R.string.help), onHelp)
            SettingsRow(painterResource(R.drawable.ic_share), stringResource(R.string.settings_share_app)) {
                share = true
            }
            SettingsRow(rememberVectorPainter(Icons.Rounded.Info), stringResource(R.string.settings_about), onAbout)
            SettingsRow(painterResource(R.drawable.ic_tune), stringResource(R.string.settings_advanced)) {
                context.startActivity(Intent(context, SettingsActivity::class.java))
            }
        }
    }
    if (share) ShareAppDialog { share = false }
}

/** The remembered car, with Forget; hidden when there is none. */
@Composable
private fun WirelessCarRow() {
    val context = LocalContext.current
    var car by remember { mutableStateOf(AppSettings.wirelessCar(context)) }
    val name = car?.name ?: return
    DashGroup {
        ListItem(
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
            headlineContent = { Text(stringResource(R.string.settings_wireless_car), style = MaterialTheme.typography.bodyLarge) },
            supportingContent = { Text(name) },
            leadingContent = { Icon(painterResource(R.drawable.ic_car), contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
            trailingContent = {
                TextButton(onClick = {
                    AppSettings.setWirelessCar(context, null)
                    car = null
                }) { Text(stringResource(R.string.settings_forget), fontWeight = FontWeight.Bold) }
            },
        )
    }
}

/** A dashboard tile holding a few rows. */
@Composable
private fun DashGroup(content: @Composable ColumnScope.() -> Unit) {
    val shape = RoundedCornerShape(18.dp)
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp).clip(shape).background(Dash.Tile).border(1.dp, Dash.TileBorder, shape),
        content = content,
    )
}

/** Full-screen apps: Wi‑Fi ADB pairing state, the next step on tap, and a test once ready. */
@Composable
private fun DesktopRow() {
    val context = LocalContext.current
    var status by remember { mutableStateOf(dev.caraalink.desktop.Desktop.status(context)) }
    var adbStatus by remember { mutableStateOf(dev.caraalink.desktop.DirectAdb.status) }
    var showDialog by remember { mutableStateOf(false) }
    val lifecycle = androidx.compose.ui.platform.LocalLifecycleOwner.current.lifecycle
    androidx.compose.runtime.DisposableEffect(lifecycle) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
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
    ListItem(
        headlineContent = { Text(stringResource(R.string.settings_desktop), style = MaterialTheme.typography.bodyLarge) },
        supportingContent = {
            val suffix = when {
                busy -> " · " + stringResource(directStepLabel(adbStatus.step))
                status == dev.caraalink.desktop.Desktop.Status.READY -> " · " + stringResource(R.string.desktop_tap_to_test)
                else -> ""
            }
            Text(stringResource(dev.caraalink.ui.desktopStatusLabel(status)) + suffix)
        },
        leadingContent = { Icon(painterResource(R.drawable.ic_car), contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = Modifier.clickable {
            if (status == dev.caraalink.desktop.Desktop.Status.READY && !busy) {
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
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(stringResource(if (needsPairing) R.string.desktop_adb_pair_title else R.string.desktop_setup_title))
        },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(stringResource(if (needsPairing) R.string.desktop_adb_pair_body else R.string.desktop_adb_off_body))
                if (busy) {
                    Spacer(Modifier.height(10.dp))
                    Text(stringResource(directStepLabel(step)), color = MaterialTheme.colorScheme.primary)
                }
                if (needsPairing) {
                    Spacer(Modifier.height(8.dp))
                    TextButton(onClick = { manual = !manual }) { Text(stringResource(R.string.desktop_adb_manual_toggle)) }
                    if (manual) {
                        Text(stringResource(R.string.desktop_adb_manual_hint), fontSize = 13.sp)
                        OutlinedTextField(
                            value = pairPort,
                            onValueChange = { pairPort = it.filter(Char::isDigit).take(5) },
                            label = { Text(stringResource(R.string.desktop_adb_port_pair)) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                        )
                        OutlinedTextField(
                            value = code,
                            onValueChange = { code = it.filter(Char::isDigit).take(6) },
                            label = { Text(stringResource(R.string.desktop_adb_code)) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                        )
                        OutlinedTextField(
                            value = connectPort,
                            onValueChange = { connectPort = it.filter(Char::isDigit).take(5) },
                            label = { Text(stringResource(R.string.desktop_adb_port_connect)) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                        )
                        TextButton(onClick = {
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
                        }) { Text(stringResource(R.string.desktop_adb_connect), fontWeight = FontWeight.Bold) }
                    }
                }
                if (dev.caraalink.desktop.DirectAdb.paired(context)) {
                    Spacer(Modifier.height(6.dp))
                    TextButton(onClick = {
                        dev.caraalink.desktop.DirectAdb.forget(context)
                        android.widget.Toast.makeText(context, R.string.desktop_adb_forgot, android.widget.Toast.LENGTH_SHORT).show()
                        onDismiss()
                    }) { Text(stringResource(R.string.desktop_adb_forget)) }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                if (needsPairing) dev.caraalink.desktop.DirectAdb.startPairing(context)
                runCatching { context.startActivity(dev.caraalink.desktop.DirectAdb.developerSettingsIntent()) }
                onDismiss()
            }) {
                Text(
                    stringResource(if (needsPairing) R.string.desktop_adb_connect else R.string.desktop_adb_open_settings),
                    fontWeight = FontWeight.Bold,
                )
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

/** Shows whether touch control for the phone screen is on, and opens Android's switch for it. */
@Composable
private fun TouchControlRow() {
    val context = LocalContext.current
    // Re-read when the screen comes back from Android's settings.
    var enabled by remember { mutableStateOf(dev.caraalink.mirror.MirrorInputService.isEnabled(context)) }
    val lifecycle = androidx.compose.ui.platform.LocalLifecycleOwner.current.lifecycle
    androidx.compose.runtime.DisposableEffect(lifecycle) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) enabled = dev.caraalink.mirror.MirrorInputService.isEnabled(context)
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    ListItem(
        headlineContent = { Text(stringResource(R.string.settings_mirror_touch), style = MaterialTheme.typography.bodyLarge) },
        supportingContent = { Text(stringResource(if (enabled) R.string.settings_on else R.string.settings_off)) },
        leadingContent = { Icon(painterResource(R.drawable.ic_touch_app), contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = Modifier.clickable { dev.caraalink.ui.openTouchControlSettings(context) },
    )
}

@Composable
private fun LanguageRow() {
    val context = LocalContext.current
    val current = remember { AppLocale.language(context) }
    var show by remember { mutableStateOf(false) }
    ListItem(
        headlineContent = { Text(stringResource(R.string.settings_language), style = MaterialTheme.typography.bodyLarge) },
        supportingContent = { Text(languageLabel(current)) },
        leadingContent = { Icon(painterResource(R.drawable.ic_language), contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = Modifier.clickable { show = true },
    )
    if (show) {
        AlertDialog(
            onDismissRequest = { show = false },
            title = { Text(stringResource(R.string.settings_language)) },
            text = {
                Column {
                    AppLocale.choices.forEach { tag ->
                        Row(
                            Modifier.fillMaxWidth().clickable {
                                show = false
                                if (tag != current) {
                                    AppLocale.setLanguage(context, tag)
                                    context.findActivity()?.recreate()
                                }
                            }.padding(vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = tag == current, onClick = null)
                            Spacer(Modifier.width(8.dp))
                            Text(languageLabel(tag))
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { show = false }) { Text(stringResource(R.string.close)) }
            },
        )
    }
}

@Composable
private fun ThemeRow() {
    val context = LocalContext.current
    var current by remember { mutableStateOf(AppSettings.carLauncherTheme(context)) }
    var show by remember { mutableStateOf(false) }
    val themeLabel = stringResource(dev.caraalink.desktop.LauncherTheme.all[current.coerceIn(0, 3)].nameRes)
    ListItem(
        headlineContent = { Text(stringResource(R.string.settings_car_theme), style = MaterialTheme.typography.bodyLarge) },
        supportingContent = { Text(themeLabel) },
        leadingContent = { Icon(painterResource(R.drawable.ic_tune), contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = Modifier.clickable { show = true },
    )
    if (show) {
        AlertDialog(
            onDismissRequest = { show = false },
            title = { Text(stringResource(R.string.settings_car_theme)) },
            text = {
                Column {
                    dev.caraalink.desktop.LauncherTheme.all.forEach { theme ->
                        Row(
                            Modifier.fillMaxWidth().clickable {
                                AppSettings.setCarLauncherTheme(context, theme.id)
                                current = theme.id
                                show = false
                            }.padding(vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = theme.id == current, onClick = null)
                            Spacer(Modifier.width(8.dp))
                            Text(stringResource(theme.nameRes))
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { show = false }) { Text(stringResource(R.string.close)) }
            },
        )
    }
}

@Composable
private fun languageLabel(tag: String): String = when (tag) {
    "ru" -> stringResource(R.string.language_russian)
    "en" -> stringResource(R.string.language_english)
    "ar" -> stringResource(R.string.language_arabic)
    else -> stringResource(R.string.language_system)
}

@Composable
private fun SettingsRow(icon: Painter, label: String, onClick: () -> Unit) {
    ListItem(
        headlineContent = { Text(label, style = MaterialTheme.typography.bodyLarge) },
        leadingContent = { Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = Modifier.clickable(onClick = onClick),
    )
}
