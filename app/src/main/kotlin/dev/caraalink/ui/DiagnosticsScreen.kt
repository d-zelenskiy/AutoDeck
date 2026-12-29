package dev.caraalink.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.caraalink.R
import dev.caraalink.diagnostics.DiagnosticLogger
import dev.caraalink.diagnostics.LogDiagnostics
import dev.caraalink.diagnostics.LogUploader
import dev.caraalink.ui.theme.Dash
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private sealed interface DiagState {
    data object Loading : DiagState
    data object NoLogs : DiagState
    data class Ready(val report: LogDiagnostics.Report) : DiagState
}

private sealed interface LogUploadState {
    data object Idle : LogUploadState
    data object Uploading : LogUploadState
    data class Success(val url: String) : LogUploadState
    data object Failed : LogUploadState
}

/** Rule-based log check with plain-language advice and log export shortcuts. */
@Composable
fun DiagnosticsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var state by remember { mutableStateOf<DiagState>(DiagState.Loading) }
    var scanToken by remember { mutableStateOf(0) }
    var uploadState by remember { mutableStateOf<LogUploadState>(LogUploadState.Idle) }

    fun startUpload() {
        if (uploadState is LogUploadState.Uploading) return
        uploadState = LogUploadState.Uploading
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                val file = DiagnosticLogger(context, "app").latestLogFile()
                if (!file.exists() || file.length() == 0L) null else LogUploader.upload(file)
            }
            when {
                result == null -> {
                    uploadState = LogUploadState.Idle
                    Toast.makeText(context, R.string.dev_no_logs, Toast.LENGTH_LONG).show()
                }
                result.isSuccess -> {
                    val url = result.getOrThrow()
                    copyLink(context, url)
                    uploadState = LogUploadState.Success(url)
                }
                else -> uploadState = LogUploadState.Failed
            }
        }
    }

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
        Column(Modifier.fillMaxWidth().padding(horizontal = LocalDashGutter.current)) {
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
            Spacer(Modifier.height(12.dp))
            GlowButton(stringResource(R.string.diagnostics_scan_again), { scanToken++ })
            Spacer(Modifier.height(10.dp))
            if (state is DiagState.Ready) {
                val uploading = uploadState is LogUploadState.Uploading
                DashOutlineButton(
                    text = stringResource(
                        if (uploading) R.string.diagnostics_uploading_log else R.string.diagnostics_upload_log,
                    ),
                    onClick = { startUpload() },
                    enabled = !uploading,
                )
                Text(
                    stringResource(R.string.diagnostics_upload_log_hint),
                    color = Dash.Muted,
                    fontSize = 13.sp,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(top = 6.dp, start = 4.dp, end = 4.dp),
                )
                Spacer(Modifier.height(10.dp))
            }
            DashOutlineButton(
                text = stringResource(R.string.diagnostics_share_logs),
                onClick = {
                    scope.launch {
                        runCatching {
                            withContext(Dispatchers.IO) { DiagnosticLogger(context, "app").shareAllLogsIntent() }
                        }.onSuccess { context.startActivity(Intent.createChooser(it, null)) }
                            .onFailure { Toast.makeText(context, it.toString(), Toast.LENGTH_LONG).show() }
                    }
                },
            )
            Spacer(Modifier.height(10.dp))
            DashOutlineButton(
                text = stringResource(R.string.diagnostics_clear_logs),
                onClick = {
                    DiagnosticLogger.clearAll(context)
                    scanToken++
                },
            )
        }
    }

    when (val us = uploadState) {
        LogUploadState.Idle, LogUploadState.Uploading -> Unit
        is LogUploadState.Success -> UploadSuccessDialog(
            url = us.url,
            onCopy = {
                copyLink(context, us.url)
                Toast.makeText(context, R.string.diagnostics_upload_copied, Toast.LENGTH_SHORT).show()
                uploadState = LogUploadState.Idle
            },
            onDismiss = { uploadState = LogUploadState.Idle },
        )
        LogUploadState.Failed -> UploadFailedDialog(
            onRetry = { startUpload() },
            onDismiss = { uploadState = LogUploadState.Idle },
        )
    }
}

private fun copyLink(context: Context, url: String) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    clipboard.setPrimaryClip(ClipData.newPlainText("AutoDeck log link", url))
}

@Composable
private fun UploadSuccessDialog(url: String, onCopy: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.diagnostics_upload_title), fontWeight = FontWeight.Bold) },
        text = {
            Column {
                Text(
                    stringResource(R.string.diagnostics_upload_body),
                    style = MaterialTheme.typography.bodyMedium,
                )
                Spacer(Modifier.height(12.dp))
                Box(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(max = 160.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(Dash.Tile)
                        .border(1.dp, Dash.TileBorder, RoundedCornerShape(12.dp))
                        .padding(12.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    SelectionContainer {
                        Text(
                            text = url,
                            color = Dash.Text,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 13.sp,
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.diagnostics_upload_done), fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onCopy) {
                Text(stringResource(R.string.diagnostics_upload_copy_link))
            }
        },
    )
}

@Composable
private fun UploadFailedDialog(onRetry: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.diagnostics_upload_failed_title), fontWeight = FontWeight.Bold) },
        text = {
            Text(
                stringResource(R.string.diagnostics_upload_failed_body),
                style = MaterialTheme.typography.bodyMedium,
            )
        },
        confirmButton = {
            TextButton(onClick = onRetry) {
                Text(stringResource(R.string.diagnostics_upload_retry), fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.diagnostics_upload_cancel))
            }
        },
    )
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
            Text(title, color = Dash.Text, fontWeight = FontWeight.Bold, fontSize = 16.sp, maxLines = 2)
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
