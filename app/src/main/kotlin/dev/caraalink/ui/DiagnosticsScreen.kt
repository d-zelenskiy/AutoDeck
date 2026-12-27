package dev.caraalink.ui

import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.caraalink.R
import dev.caraalink.diagnostics.DiagnosticLogger
import dev.caraalink.diagnostics.LogDiagnostics
import dev.caraalink.ui.theme.Dash
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private sealed interface DiagState {
    data object Loading : DiagState
    data object NoLogs : DiagState
    data class Ready(val report: LogDiagnostics.Report) : DiagState
}

/** Rule-based log check with plain-language advice and log export shortcuts. */
@Composable
fun DiagnosticsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var state by remember { mutableStateOf<DiagState>(DiagState.Loading) }
    var scanToken by remember { mutableStateOf(0) }

    LaunchedEffect(scanToken) {
        state = DiagState.Loading
        state = withContext(Dispatchers.IO) {
            val file = DiagnosticLogger(context, "app").latestLogFile()
            if (!file.exists() || file.length() == 0L) {
                DiagState.NoLogs
            } else {
                val text = runCatching { file.readLines().takeLast(4000).joinToString("\n") }.getOrDefault("")
                if (text.isBlank()) DiagState.NoLogs else DiagState.Ready(LogDiagnostics.analyze(text))
            }
        }
    }

    SubScreen(stringResource(R.string.settings_diagnostics), onBack) {
        Column(Modifier.padding(horizontal = 16.dp)) {
            Text(
                stringResource(R.string.diagnostics_intro),
                style = MaterialTheme.typography.bodyMedium,
                color = Dash.Muted,
                modifier = Modifier.padding(bottom = 12.dp),
            )
            when (val s = state) {
                DiagState.Loading -> Text(stringResource(R.string.diagnostics_checking), color = Dash.Muted)
                DiagState.NoLogs -> DiagCard(
                    title = stringResource(R.string.diagnostics_no_logs),
                    body = stringResource(R.string.diagnostics_no_logs_body),
                    tone = Tone.NEUTRAL,
                )
                is DiagState.Ready -> {
                    if (s.report.healthy) {
                        DiagCard(
                            title = stringResource(R.string.diagnostics_healthy),
                            body = stringResource(R.string.diagnostics_healthy_body),
                            tone = Tone.OK,
                        )
                    } else {
                        for (f in s.report.findings) {
                            DiagCard(
                                title = stringResource(findingTitle(f.id)),
                                body = stringResource(findingAdvice(f.id)) + "\n" + stringResource(R.string.diagnostics_matches, f.count),
                                tone = if (f.severity == LogDiagnostics.Severity.ERROR) Tone.ERROR else Tone.WARN,
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            OutlinedButton(onClick = { scanToken++ }, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.diagnostics_scan_again))
            }
            Spacer(Modifier.height(6.dp))
            OutlinedButton(
                onClick = {
                    scope.launch {
                        runCatching {
                            withContext(Dispatchers.IO) { DiagnosticLogger(context, "app").shareAllLogsIntent() }
                        }.onSuccess { context.startActivity(Intent.createChooser(it, null)) }
                            .onFailure { Toast.makeText(context, it.toString(), Toast.LENGTH_LONG).show() }
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            ) { Text(stringResource(R.string.diagnostics_share_logs)) }
            Spacer(Modifier.height(6.dp))
            OutlinedButton(
                onClick = {
                    DiagnosticLogger.clearAll(context)
                    scanToken++
                },
                modifier = Modifier.fillMaxWidth(),
            ) { Text(stringResource(R.string.diagnostics_clear_logs)) }
            Spacer(Modifier.height(24.dp))
        }
    }
}

private enum class Tone { OK, WARN, ERROR, NEUTRAL }

@Composable
private fun DiagCard(title: String, body: String, tone: Tone) {
    val border = when (tone) {
        Tone.OK -> Dash.Teal.copy(alpha = 0.6f)
        Tone.WARN -> Dash.Amber.copy(alpha = 0.7f)
        Tone.ERROR -> Dash.Orange.copy(alpha = 0.8f)
        Tone.NEUTRAL -> Dash.TileBorder
    }
    val shape = RoundedCornerShape(16.dp)
    Column(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 5.dp)
            .clip(shape)
            .background(Dash.Tile)
            .border(1.dp, border, shape)
            .padding(16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, color = Dash.Text, fontWeight = FontWeight.Bold, fontSize = 16.sp)
        }
        Spacer(Modifier.height(6.dp))
        Text(body, color = Dash.Muted, style = MaterialTheme.typography.bodyMedium)
    }
}

private fun findingTitle(id: String): Int = when (id) {
    "usb_permission" -> R.string.diag_usb_permission_title
    "aa_server_off" -> R.string.diag_aa_server_off_title
    "aa_no_video" -> R.string.diag_aa_no_video_title
    "aa_stalled" -> R.string.diag_aa_stalled_title
    "encoder" -> R.string.diag_encoder_title
    "usb_io" -> R.string.diag_usb_io_title
    "wireless" -> R.string.diag_wireless_title
    "shizuku" -> R.string.diag_shizuku_title
    "crash" -> R.string.diag_crash_title
    else -> R.string.diag_generic_title
}

private fun findingAdvice(id: String): Int = when (id) {
    "usb_permission" -> R.string.diag_usb_permission_advice
    "aa_server_off" -> R.string.diag_aa_server_off_advice
    "aa_no_video" -> R.string.diag_aa_no_video_advice
    "aa_stalled" -> R.string.diag_aa_stalled_advice
    "encoder" -> R.string.diag_encoder_advice
    "usb_io" -> R.string.diag_usb_io_advice
    "wireless" -> R.string.diag_wireless_advice
    "shizuku" -> R.string.diag_shizuku_advice
    "crash" -> R.string.diag_crash_advice
    else -> R.string.diag_generic_advice
}
