package dev.caraalink.desktop

import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import dev.caraalink.R
import dev.caraalink.settings.AppSettings
import dev.caraalink.ui.DashSettingRow
import dev.caraalink.ui.DashTile
import dev.caraalink.ui.LocalDashGutter
import dev.caraalink.ui.SubScreen
import dev.caraalink.ui.theme.AaBridgeTheme
import dev.caraalink.ui.theme.Dash
import java.util.concurrent.Executors

/**
 * Phone screen for car apps: which apps the car's home screen shows first (in the order
 * picked), whether the last app reopens, and whether the keyboard opens on the car.
 */
class CarAppsActivity : ComponentActivity() {

    private class App(val label: String, val component: String, val icon: ImageBitmap)

    override fun attachBaseContext(newBase: android.content.Context) {
        super.attachBaseContext(dev.caraalink.settings.AppLocale.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val dark = AppSettings.carLauncherDark(this)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT),
            navigationBarStyle = if (dark) {
                SystemBarStyle.dark(Color.TRANSPARENT)
            } else {
                SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
            },
        )
        setContent {
            AaBridgeTheme {
                var apps by remember { mutableStateOf<List<App>>(emptyList()) }
                var picked by remember { mutableStateOf(AppSettings.carFavorites(this)) }
                var openLast by remember { mutableStateOf(AppSettings.openLastCarApp(this)) }
                var keyboard by remember { mutableStateOf(AppSettings.carKeyboard(this)) }
                remember { loadApps { apps = it } }
                SubScreen(stringResource(R.string.car_apps_title), onBack = { finish() }) {
                    Column(Modifier.fillMaxWidth().padding(horizontal = LocalDashGutter.current)) {
                        Spacer(Modifier.height(8.dp))
                        DashTile {
                            Toggle(
                                iconRes = R.drawable.ic_tune,
                                label = stringResource(R.string.car_open_last),
                                value = openLast,
                                showDivider = true,
                            ) {
                                openLast = it
                                AppSettings.setOpenLastCarApp(this@CarAppsActivity, it)
                            }
                            Toggle(
                                iconRes = R.drawable.ic_arctic_ui_settings,
                                label = stringResource(R.string.car_keyboard),
                                value = keyboard,
                                showDivider = false,
                            ) {
                                keyboard = it
                                AppSettings.setCarKeyboard(this@CarAppsActivity, it)
                            }
                        }
                        Spacer(Modifier.height(16.dp))
                        Text(
                            stringResource(R.string.car_apps_pick),
                            color = Dash.Muted,
                            fontSize = 13.sp,
                            modifier = Modifier.padding(start = 4.dp, bottom = 8.dp),
                        )
                        DashTile {
                            Column(Modifier.fillMaxWidth()) {
                                apps.forEachIndexed { i, app ->
                                    val index = picked.indexOf(app.component)
                                    Row(
                                        Modifier.fillMaxWidth().clickable {
                                            picked = if (index >= 0) picked - app.component else picked + app.component
                                            AppSettings.setCarFavorites(this@CarAppsActivity, picked)
                                        }.padding(horizontal = 14.dp, vertical = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Image(app.icon, contentDescription = null, modifier = Modifier.size(40.dp))
                                        Text(
                                            app.label,
                                            color = Dash.Text,
                                            fontSize = 16.sp,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f).padding(start = 12.dp),
                                        )
                                        // Position on the car, so the order picked is visible.
                                        if (index >= 0) {
                                            Text("${index + 1}", color = Dash.Teal, fontSize = 14.sp, modifier = Modifier.padding(end = 6.dp))
                                        }
                                        Checkbox(
                                            checked = index >= 0,
                                            onCheckedChange = null,
                                            colors = CheckboxDefaults.colors(checkedColor = Dash.Teal),
                                        )
                                    }
                                    if (i != apps.lastIndex) {
                                        Box(
                                            Modifier
                                                .fillMaxWidth()
                                                .padding(start = 14.dp + 40.dp + 12.dp)
                                                .height(1.dp)
                                                .background(Dash.TileBorder),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    @Composable
    private fun Toggle(iconRes: Int, label: String, value: Boolean, showDivider: Boolean, onChange: (Boolean) -> Unit) {
        DashSettingRow(
            icon = painterResource(iconRes),
            title = label,
            showDivider = showDivider,
            showChevron = false,
            trailing = {
                Switch(
                    checked = value,
                    onCheckedChange = onChange,
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = Dash.Background,
                        checkedTrackColor = Dash.Teal,
                        uncheckedThumbColor = Dash.Muted,
                        uncheckedTrackColor = Dash.Track,
                        uncheckedBorderColor = Dash.TileBorder,
                    ),
                )
            },
            onClick = { onChange(!value) },
        )
    }

    private fun loadApps(onLoaded: (List<App>) -> Unit) {
        Executors.newSingleThreadExecutor().execute {
            val pm = packageManager
            val px = (40 * resources.displayMetrics.density).toInt()
            val list = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), PackageManager.MATCH_ALL)
                .filter { it.activityInfo.packageName != packageName }
                .map {
                    App(
                        it.loadLabel(pm).toString(),
                        "${it.activityInfo.packageName}/${it.activityInfo.name}",
                        it.loadIcon(pm).toBitmap(px, px, Bitmap.Config.ARGB_8888).asImageBitmap(),
                    )
                }
                .sortedBy { it.label.lowercase() }
            runOnUiThread { onLoaded(list) }
        }
    }
}
