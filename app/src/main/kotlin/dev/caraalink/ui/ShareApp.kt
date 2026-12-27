package dev.caraalink.ui

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import dev.caraalink.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Public download link shared with other people. */
const val APP_SHARE_URL = "https://github.com/d-zelenskiy/AutoDeck/releases/latest"

private fun shareIntent(context: Context) =
    Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_SUBJECT, context.getString(R.string.share_app_subject))
        putExtra(Intent.EXTRA_TEXT, context.getString(R.string.share_app_text, APP_SHARE_URL))
    }

/** Opens the system share sheet with the app link as text. Returns false if no share sheet could open. */
fun shareApp(context: Context): Boolean = runCatching {
    context.startActivity(Intent.createChooser(shareIntent(context), context.getString(R.string.share_app_chooser)))
}.onFailure {
    Toast.makeText(context, R.string.share_app_failed, Toast.LENGTH_SHORT).show()
}.isSuccess

private fun generateQr(text: String, sizePx: Int = 640): Bitmap {
    val matrix = QRCodeWriter().encode(
        text,
        BarcodeFormat.QR_CODE,
        sizePx,
        sizePx,
        mapOf(
            // ISO/IEC 18004 requires a 4-module quiet zone so any camera can scan the shared PNG.
            EncodeHintType.MARGIN to 4,
            EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M,
        ),
    )
    val pixels = IntArray(matrix.width * matrix.height)
    for (y in 0 until matrix.height) {
        val row = y * matrix.width
        for (x in 0 until matrix.width) {
            pixels[row + x] = if (matrix.get(x, y)) android.graphics.Color.BLACK else android.graphics.Color.WHITE
        }
    }
    return Bitmap.createBitmap(pixels, matrix.width, matrix.height, Bitmap.Config.ARGB_8888)
}

private fun qrShareIntent(context: Context, bitmap: Bitmap): Intent? {
    val dir = File(context.cacheDir, "share").apply { mkdirs() }
    val file = File(dir, "autodeck-qr.png")
    val written = file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    if (!written) return null
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    return Intent(Intent.ACTION_SEND).apply {
        type = "image/png"
        putExtra(Intent.EXTRA_STREAM, uri)
        putExtra(Intent.EXTRA_TEXT, context.getString(R.string.share_app_text, APP_SHARE_URL))
        clipData = ClipData.newUri(context.contentResolver, "AutoDeck QR", uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
}

/** Share sheet choice: send the link as text or send the QR code image with the link. */
@Composable
fun ShareAppDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val qr = remember(APP_SHARE_URL) { generateQr(APP_SHARE_URL) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.share_app_title), fontWeight = FontWeight.Bold) },
        text = {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Image(
                    bitmap = qr.asImageBitmap(),
                    contentDescription = stringResource(R.string.share_app_qr_desc),
                    filterQuality = FilterQuality.None,
                    modifier = Modifier.size(220.dp).background(Color.White, RoundedCornerShape(16.dp)).padding(10.dp),
                )
                Spacer(Modifier.height(12.dp))
                Text(
                    APP_SHARE_URL,
                    fontSize = 13.sp,
                    textAlign = TextAlign.Center,
                    color = androidx.compose.material3.MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = {
                if (shareApp(context)) onDismiss()
            }) { Text(stringResource(R.string.share_app_send_link), fontWeight = FontWeight.Bold) }
        },
        dismissButton = {
            TextButton(onClick = {
                scope.launch {
                    val intent = withContext(Dispatchers.IO) {
                        runCatching { qrShareIntent(context, qr) }.getOrNull()
                    }
                    val started = intent != null && runCatching {
                        context.startActivity(Intent.createChooser(intent, context.getString(R.string.share_app_chooser)))
                    }.isSuccess
                    if (started) {
                        onDismiss()
                    } else {
                        Toast.makeText(context, R.string.share_app_failed, Toast.LENGTH_SHORT).show()
                    }
                }
            }) { Text(stringResource(R.string.share_app_send_qr)) }
        },
    )
}
