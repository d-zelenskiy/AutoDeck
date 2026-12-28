package dev.caraalink.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.caraalink.BuildConfig
import dev.caraalink.R
import dev.caraalink.ui.theme.Dash

private const val CREDIT_URL = "https://github.com/d-zelenskiy"
private const val LICENSE_URL = "https://www.gnu.org/licenses/gpl-3.0.html"
private const val SOURCE_URL = "https://github.com/d-zelenskiy/AutoDeck"

@Composable
fun AboutScreen(onBack: () -> Unit) {
    var share by remember { mutableStateOf(false) }
    SubScreen(stringResource(R.string.settings_about), onBack) {
        Column(Modifier.fillMaxWidth().padding(horizontal = LocalDashGutter.current)) {
            Spacer(Modifier.height(12.dp))
            Box(
                Modifier.size(72.dp).background(Dash.GlowTeal, RoundedCornerShape(22.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painterResource(R.drawable.ic_stat_bridge),
                    contentDescription = null,
                    tint = Dash.Teal,
                    modifier = Modifier.size(42.dp),
                )
            }
            Spacer(Modifier.height(16.dp))
            Text(stringResource(R.string.app_name), style = MaterialTheme.typography.headlineMedium, color = Dash.Text)
            Text(BuildConfig.VERSION_NAME, style = MaterialTheme.typography.bodyLarge, color = Dash.Muted)
            Spacer(Modifier.height(20.dp))
            DashTile {
                LinkRow(painterResource(R.drawable.ic_info), stringResource(R.string.about_credit), CREDIT_URL, showDivider = true)
                LinkRow(painterResource(R.drawable.ic_lock), stringResource(R.string.about_license), LICENSE_URL, showDivider = true)
                LinkRow(painterResource(R.drawable.ic_arctic_ui_apps), stringResource(R.string.about_source), SOURCE_URL, showDivider = false)
            }
            Spacer(Modifier.height(12.dp))
            DashTile {
                DashSettingRow(
                    icon = painterResource(R.drawable.ic_share),
                    title = stringResource(R.string.settings_share_app),
                    showDivider = false,
                    onClick = { share = true },
                )
            }
        }
    }
    if (share) ShareAppDialog { share = false }
}

@Composable
private fun LinkRow(icon: androidx.compose.ui.graphics.painter.Painter, label: String, url: String, showDivider: Boolean) {
    val uriHandler = LocalUriHandler.current
    DashSettingRow(
        icon = icon,
        title = label,
        showDivider = showDivider,
        onClick = { runCatching { uriHandler.openUri(url) } },
    )
}
