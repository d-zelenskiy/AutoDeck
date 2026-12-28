package dev.caraalink.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.caraalink.R
import dev.caraalink.settings.AppSettings
import dev.caraalink.ui.theme.Dash

@Composable
fun HelpScreen(onBack: () -> Unit, onRunSetup: () -> Unit) {
    val context = LocalContext.current
    SubScreen(stringResource(R.string.help), onBack) {
        Column(Modifier.fillMaxWidth().padding(horizontal = LocalDashGutter.current)) {
            HelpCard(R.string.help_blank_q, R.string.help_blank_a, showMenu = true)
            HelpCard(R.string.help_tap_q, R.string.help_tap_a, showMenu = true)
            HelpCard(R.string.help_sound_q, R.string.help_sound_a, showMenu = false)
            HelpCard(R.string.help_wifi_q, R.string.help_wifi_a, showMenu = false)
            HelpCard(R.string.help_apps_q, R.string.help_apps_a, showMenu = false)
            HelpCard(R.string.help_ask_q, R.string.help_ask_a, showMenu = false)
            Spacer(Modifier.height(8.dp))
            DashOutlineButton(
                text = stringResource(R.string.help_setup_again),
                onClick = {
                    AppSettings.setSetupComplete(context, false)
                    AppSettings.setDevModeConfirmed(context, false)
                    onRunSetup()
                },
            )
        }
    }
}

@Composable
private fun HelpCard(question: Int, answer: Int, showMenu: Boolean) {
    Column(Modifier.fillMaxWidth().padding(bottom = 12.dp)) {
        DashTile {
            Column(Modifier.padding(16.dp)) {
                Text(
                    stringResource(question),
                    color = Dash.Text,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    stringResource(answer),
                    style = MaterialTheme.typography.bodyMedium,
                    color = Dash.Muted,
                )
                if (showMenu) {
                    Spacer(Modifier.height(12.dp))
                    MenuHint(stringResource(R.string.menu_start_server))
                }
            }
        }
    }
}
