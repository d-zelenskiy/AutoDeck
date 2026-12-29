package dev.caraalink.ui

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.Signature
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import dev.caraalink.BuildConfig
import dev.caraalink.R
import dev.caraalink.updates.UpdateChecker
import dev.caraalink.updates.isZipIntact
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest
import dev.caraalink.ui.theme.Dash
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.ui.res.painterResource

/** Settings row: checks GitHub Releases for a newer AutoDeck APK and installs it. */
@Composable
fun UpdateRow() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val uriHandler = LocalUriHandler.current
    var checking by remember { mutableStateOf(false) }
    var failure by remember { mutableStateOf<UpdateChecker.Result.Failed?>(null) }
    var available by remember { mutableStateOf<UpdateChecker.Release?>(null) }
    DashSettingRow(
        icon = painterResource(R.drawable.ic_refresh),
        title = stringResource(R.string.settings_update),
        supporting = if (checking) stringResource(R.string.settings_update_checking)
        else stringResource(R.string.settings_update_current, BuildConfig.VERSION_NAME),
        showDivider = true,
        trailing = {
            if (checking) {
                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = Dash.Teal)
            } else {
                Icon(
                    painterResource(R.drawable.ic_refresh),
                    contentDescription = null,
                    tint = Dash.Muted,
                    modifier = Modifier.size(20.dp),
                )
            }
        },
        onClick = {
            if (!checking) {
                checking = true
                scope.launch {
                    when (val result = UpdateChecker.check(BuildConfig.VERSION_NAME)) {
                        is UpdateChecker.Result.Available -> available = result.release
                        is UpdateChecker.Result.UpToDate ->
                            Toast.makeText(context, R.string.update_latest, Toast.LENGTH_SHORT).show()
                        is UpdateChecker.Result.Failed -> failure = result
                    }
                    checking = false
                }
            }
        },
    )
    available?.let { release ->
        UpdateAvailableDialog(release, onDismiss = { available = null })
    }
    failure?.let { failed ->
        AlertDialog(
            onDismissRequest = { failure = null },
            title = { Text(stringResource(R.string.settings_update)) },
            text = {
                Text(when (failed.reason) {
                    UpdateChecker.Failure.RATE_LIMITED -> stringResource(R.string.update_error_rate_limited)
                    UpdateChecker.Failure.NETWORK -> stringResource(R.string.update_error_network)
                    UpdateChecker.Failure.SERVER -> stringResource(R.string.update_error_server)
                    UpdateChecker.Failure.NO_RELEASE -> stringResource(R.string.update_error_no_release)
                })
            },
            confirmButton = {
                TextButton(onClick = { failure = null }) {
                    Text(stringResource(R.string.close), fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    runCatching { uriHandler.openUri(UpdateChecker.RELEASES_URL) }
                    failure = null
                }) { Text(stringResource(R.string.update_open_release)) }
            },
        )
    }
}

/** Dialog for a known newer release: release notes, download and install. Also used by the auto-check on app open. */
@Composable
internal fun UpdateAvailableDialog(release: UpdateChecker.Release, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val uriHandler = LocalUriHandler.current
    var downloading by remember { mutableStateOf(false) }
    var validating by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var corrupt by remember { mutableStateOf(false) }
    var downloaded by remember { mutableStateOf<File?>(null) }

    fun failCorrupt(file: File?) {
        runCatching { file?.delete() }
        downloaded = null
        corrupt = true
        error = null
    }

    AlertDialog(
        onDismissRequest = { if (!downloading && !validating) onDismiss() },
        title = { Text(stringResource(R.string.update_available_title, release.version)) },
        text = {
            Column {
                if (release.notes.isNotBlank()) {
                    Text(
                        release.notes,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.heightIn(max = 280.dp).verticalScroll(rememberScrollState()),
                    )
                    Spacer(Modifier.height(10.dp))
                }
                if (downloading) {
                    Text(stringResource(R.string.update_downloading), color = MaterialTheme.colorScheme.primary)
                } else if (corrupt) {
                    Text(stringResource(R.string.update_file_corrupt), color = MaterialTheme.colorScheme.error)
                } else if (error != null) {
                    Text(stringResource(R.string.update_download_failed, error!!), color = MaterialTheme.colorScheme.error)
                } else if (downloaded != null) {
                    Text(stringResource(R.string.update_ready), color = MaterialTheme.colorScheme.primary)
                }
            }
        },
        confirmButton = {
            when {
                release.apkUrl == null -> TextButton(onClick = {
                    runCatching { uriHandler.openUri(release.pageUrl) }
                    onDismiss()
                }) { Text(stringResource(R.string.update_open_release), fontWeight = FontWeight.Bold) }
                downloaded != null -> TextButton(
                    enabled = !downloading && !validating,
                    onClick = {
                        val file = downloaded ?: return@TextButton
                        validating = true
                        scope.launch {
                            try {
                                val valid = withContext(Dispatchers.IO) {
                                    runCatching { isValidUpdateApk(context, file) }.getOrDefault(false)
                                }
                                if (valid) {
                                    installApk(context, file)
                                } else {
                                    failCorrupt(file)
                                }
                            } finally {
                                validating = false
                            }
                        }
                    },
                ) { Text(stringResource(R.string.update_install), fontWeight = FontWeight.Bold) }
                else -> TextButton(
                    enabled = !downloading && !validating,
                    onClick = {
                        downloading = true
                        error = null
                        corrupt = false
                        scope.launch {
                            try {
                                val file = withContext(Dispatchers.IO) {
                                    val downloadedFile = UpdateChecker.download(
                                        release.apkUrl,
                                        File(context.cacheDir, "updates/AutoDeck-update.apk"),
                                    )
                                    if (!runCatching { isValidUpdateApk(context, downloadedFile) }.getOrDefault(false)) {
                                        runCatching { downloadedFile.delete() }
                                        null
                                    } else {
                                        downloadedFile
                                    }
                                }
                                if (file == null) {
                                    downloading = false
                                    downloaded = null
                                    corrupt = true
                                    return@launch
                                }
                                downloaded = file
                                downloading = false
                                installApk(context, file)
                            } catch (e: UpdateChecker.HttpStatusException) {
                                downloading = false
                                error = when (e.code) {
                                    403, 429 -> context.getString(R.string.update_error_rate_limited)
                                    404 -> context.getString(R.string.update_error_no_release)
                                    else -> context.getString(R.string.update_error_server)
                                }
                            } catch (e: Exception) {
                                downloading = false
                                error = e.message ?: e.javaClass.simpleName
                            }
                        }
                    },
                ) { Text(stringResource(R.string.update_download), fontWeight = FontWeight.Bold) }
            }
        },
        dismissButton = {
            TextButton(enabled = !downloading && !validating, onClick = onDismiss) { Text(stringResource(R.string.close)) }
        },
    )
}

/**
 * Rejects damaged APKs and APKs that are not this app signed with the installed app's key.
 * The package installer only reports a generic failure for those, and a corrupted download
 * would otherwise keep being retried from the same cached file.
 */
@Suppress("DEPRECATION")
internal fun isValidUpdateApk(context: Context, file: File): Boolean {
    if (!isZipIntact(file)) return false
    val pm = context.packageManager
    val archive = pm.getPackageArchiveInfo(file.absolutePath, PackageManager.GET_SIGNING_CERTIFICATES) ?: return false
    if (archive.packageName != context.packageName) return false
    val archiveInfo = archive.signingInfo ?: return false
    val installedInfo = try {
        pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES).signingInfo
    } catch (e: PackageManager.NameNotFoundException) {
        return false
    } ?: return false
    val archiveSigners = archiveInfo.apkContentsSigners.orEmpty().map { it.fingerprint() }.toSet()
    val installedSigners = installedInfo.apkContentsSigners.orEmpty().map { it.fingerprint() }.toSet()
    return archiveSigners.isNotEmpty() && archiveSigners == installedSigners
}

private fun Signature.fingerprint(): String =
    MessageDigest.getInstance("SHA-256").digest(toByteArray()).joinToString("") { "%02x".format(it) }

private fun installApk(context: Context, file: File) {
    if (!context.packageManager.canRequestPackageInstalls()) {
        Toast.makeText(context, R.string.update_install_permission, Toast.LENGTH_LONG).show()
        runCatching {
            context.startActivity(
                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }
        return
    }
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    val intent = Intent(Intent.ACTION_VIEW)
        .setDataAndType(uri, "application/vnd.android.package-archive")
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
    runCatching { context.startActivity(intent) }
        .onFailure { Toast.makeText(context, it.toString(), Toast.LENGTH_LONG).show() }
}
