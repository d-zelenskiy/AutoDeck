package dev.caraalink.carapp.templates

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Backspace
import androidx.compose.material.icons.automirrored.rounded.KeyboardReturn
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.KeyboardCapslock
import androidx.compose.material.icons.rounded.KeyboardHide
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MicOff
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SpaceBar
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import dev.caraalink.R
import dev.caraalink.carapp.LocalCarDimens
import dev.caraalink.carapp.carFocusHighlight
import dev.caraalink.settings.AppLocale
import dev.caraalink.settings.AppSettings
import java.util.Locale
import kotlinx.coroutines.delay

/** Layout of the on-screen keyboard, from InputSignInMethod.KEYBOARD_* or search. */
internal enum class KeyboardMode { Text, Email, Number, Phone }

/** The edit operations the keyboard produces. */
internal interface KeyboardSink {
    fun type(text: String)
    fun backspace()
    fun submit()
    fun hide()
}

private sealed interface Key {
    val weight: Float

    data class Char(val c: String, override val weight: Float = 1f) : Key
    data class Fn(val kind: FnKind, override val weight: Float) : Key
    data class Gap(override val weight: Float) : Key
}

private enum class FnKind { Shift, Backspace, Symbols, Letters, Space, Submit, Hide, Mic, Lang }

private enum class KbdLang { Ru, En }

private enum class VoicePhase { Idle, Starting, Listening, Error }

private enum class VoiceError { NoMatch, NoPermission, Network, Unavailable }

private val LATIN = listOf("qwertyuiop", "asdfghjkl", "zxcvbnm")
private val CYRILLIC = listOf("йцукенгшщзх", "фывапролджэ", "ёячсмитьбю")
private val SYMBOLS = listOf("1234567890", "@#&_-+()/", "*\"':;!?")

/** Holds the voice cleanup callbacks so the latest composition's lambdas can be called from dispose/hide. */
private class VoiceCleanupHolder {
    var release: () -> Unit = {}
    var cancelAndReset: () -> Unit = {}
}

/** Default keyboard layout follows the app language, then the device locale for "system". */
private fun defaultKbdLang(context: Context): KbdLang = when (AppLocale.language(context)) {
    "ru" -> KbdLang.Ru
    "en" -> KbdLang.En
    else -> if (Locale.getDefault().language.startsWith("ru")) KbdLang.Ru else KbdLang.En
}

private fun Bundle?.firstText(): String? =
    this?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.takeIf { it.isNotBlank() }

private fun mapVoiceError(error: Int): VoiceError = when (error) {
    SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> VoiceError.NoMatch
    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> VoiceError.NoPermission
    SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT,
    SpeechRecognizer.ERROR_SERVER, SpeechRecognizer.ERROR_SERVER_DISCONNECTED -> VoiceError.Network
    else -> VoiceError.Unavailable
}

/**
 * A car-sized on-screen keyboard. The app is drawn on a virtual display streamed to the car,
 * where the phone's IME cannot appear, so text entry needs its own keyboard.
 *
 * Text/Email layouts support Russian and Latin, and voice input through an in-process
 * [SpeechRecognizer] when the device has a recognition service.
 */
@Composable
internal fun CarKeyboard(mode: KeyboardMode, sink: KeyboardSink, submitIcon: ImageVector, modifier: Modifier = Modifier, keyHeight: Dp = 58.dp) {
    val context = LocalContext.current
    val speechAvailable = remember(context) {
        runCatching { SpeechRecognizer.isRecognitionAvailable(context) }.getOrDefault(false)
    }
    var symbols by remember { mutableStateOf(false) }
    var shift by remember { mutableStateOf(false) }
    var lang by remember {
        mutableStateOf(
            when (AppSettings.carKeyboardLang(context)) {
                "ru" -> KbdLang.Ru
                "en" -> KbdLang.En
                else -> defaultKbdLang(context)
            },
        )
    }

    var voicePhase by remember { mutableStateOf(VoicePhase.Idle) }
    var voiceError by remember { mutableStateOf<VoiceError?>(null) }
    var partial by remember { mutableStateOf("") }
    var recognizer by remember { mutableStateOf<SpeechRecognizer?>(null) }
    // Done was pressed: stopListening() is in flight and we wait for onResults/onError (or the timeout).
    var stopping by remember { mutableStateOf(false) }
    var stopToken by remember { mutableStateOf(0) }

    val cleanupHold = remember { VoiceCleanupHolder() }
    val currentSink = rememberUpdatedState(sink)
    val guardedSink = remember {
        object : KeyboardSink {
            override fun type(text: String) = currentSink.value.type(text)
            override fun backspace() = currentSink.value.backspace()
            override fun submit() = currentSink.value.submit()
            override fun hide() {
                cleanupHold.cancelAndReset()
                currentSink.value.hide()
            }
        }
    }

    fun releaseOnly() {
        val r = recognizer
        recognizer = null
        if (r != null) {
            runCatching { r.cancel() }
            runCatching { r.destroy() }
        }
    }

    fun cancelVoiceSilently() {
        releaseOnly()
        stopping = false
        voicePhase = VoicePhase.Idle
        voiceError = null
        partial = ""
    }

    fun finishWith(text: String?) {
        releaseOnly()
        stopping = false
        if (!text.isNullOrEmpty()) guardedSink.type(text)
        voicePhase = VoicePhase.Idle
        voiceError = null
        partial = ""
    }

    fun failWith(error: VoiceError) {
        releaseOnly()
        stopping = false
        voiceError = error
        voicePhase = VoicePhase.Error
    }

    fun startVoice() {
        releaseOnly()
        stopping = false
        partial = ""
        voiceError = null
        voicePhase = VoicePhase.Starting
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            failWith(VoiceError.NoPermission)
            return
        }
        val sr = try {
            SpeechRecognizer.createSpeechRecognizer(context)
        } catch (t: Throwable) {
            failWith(VoiceError.Unavailable)
            return
        }
        recognizer = sr
        sr.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
                if (recognizer === sr) voicePhase = VoicePhase.Listening
            }

            override fun onBeginningOfSpeech() = Unit
            override fun onRmsChanged(rmsdB: Float) = Unit
            override fun onBufferReceived(buffer: ByteArray?) = Unit
            override fun onEndOfSpeech() = Unit

            override fun onError(error: Int) {
                if (recognizer !== sr) return
                failWith(mapVoiceError(error))
            }

            override fun onResults(results: Bundle?) {
                if (recognizer !== sr) return
                finishWith(results.firstText() ?: partial)
            }

            override fun onPartialResults(partialResults: Bundle?) {
                if (recognizer !== sr) return
                partialResults.firstText()?.let { partial = it }
            }

            override fun onEvent(eventType: Int, params: Bundle?) = Unit
        })
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, if (lang == KbdLang.Ru) "ru-RU" else "en-US")
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
        }
        try {
            sr.startListening(intent)
        } catch (t: Throwable) {
            failWith(VoiceError.Unavailable)
        }
    }

    cleanupHold.release = { releaseOnly() }
    cleanupHold.cancelAndReset = { cancelVoiceSilently() }
    DisposableEffect(Unit) {
        onDispose { cleanupHold.release() }
    }
    // Done waits for the final result; if the recognizer never answers, fall back to the latest partial.
    LaunchedEffect(stopping, stopToken) {
        if (stopping) {
            delay(1500)
            if (stopping) finishWith(partial)
        }
    }

    val rows: List<List<Key>> = when (mode) {
        KeyboardMode.Number, KeyboardMode.Phone -> listOf(
            listOf(Key.Char("1"), Key.Char("2"), Key.Char("3"), Key.Fn(FnKind.Backspace, 1f)),
            listOf(Key.Char("4"), Key.Char("5"), Key.Char("6"), Key.Fn(FnKind.Submit, 1f)),
            listOf(Key.Char("7"), Key.Char("8"), Key.Char("9"), Key.Fn(FnKind.Hide, 1f)),
            listOf(Key.Char(if (mode == KeyboardMode.Phone) "+" else "."), Key.Char("0"), Key.Char(if (mode == KeyboardMode.Phone) "#" else "-"), Key.Gap(1f)),
        )
        else -> {
            val alphabet = when (lang) {
                KbdLang.Ru -> CYRILLIC
                KbdLang.En -> LATIN
            }
            val src = if (symbols) SYMBOLS else alphabet
            val r1 = src[0].map { Key.Char(it.toString()) }
            val r2 = listOf(Key.Gap(0.5f)) + src[1].map { Key.Char(it.toString()) } + listOf(Key.Gap(0.5f))
            val r3 = listOf(Key.Fn(if (symbols) FnKind.Letters else FnKind.Shift, 1.5f)) +
                src[2].map { Key.Char(it.toString()) } + listOf(Key.Fn(FnKind.Backspace, 1.5f))
            val email = mode == KeyboardMode.Email
            val bottom = buildList {
                add(Key.Fn(if (symbols) FnKind.Letters else FnKind.Symbols, 1.2f))
                if (!symbols) add(Key.Fn(FnKind.Lang, 1.0f))
                add(Key.Char(if (email) "@" else ",", 1.0f))
                add(Key.Fn(FnKind.Space, 3.2f))
                add(if (email) Key.Char(".com", 1.2f) else Key.Char(".", 1.0f))
                if (speechAvailable) add(Key.Fn(FnKind.Mic, 1.0f))
                add(Key.Fn(FnKind.Hide, 1.0f))
                add(Key.Fn(FnKind.Submit, 1.4f))
            }
            listOf(r1, r2, r3, bottom)
        }
    }
    val scheme = MaterialTheme.colorScheme
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val charSize = when {
            maxWidth >= 760.dp -> 28.sp
            maxWidth >= 560.dp -> 24.sp
            else -> 20.sp
        }
        // Bottom-row labels use their own scale so «?123»/«РУ»/«EN»/«АБВ» never clip on narrow panes.
        val bottomLabelSize = when {
            maxWidth >= 760.dp -> 22.sp
            maxWidth >= 560.dp -> 19.sp
            else -> 17.sp
        }
        val compactSymbols = maxWidth < 700.dp
        Column(
            Modifier.fillMaxWidth().background(scheme.surfaceContainerLow).padding(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (voicePhase != VoicePhase.Idle) {
                VoicePanel(
                    phase = voicePhase,
                    error = voiceError,
                    partial = partial,
                    keyHeight = keyHeight,
                    scheme = scheme,
                    onCancel = { cancelVoiceSilently() },
                    onRetry = { startVoice() },
                    onDone = {
                        if (!stopping) {
                            stopping = true
                            stopToken += 1
                            val r = recognizer
                            if (r == null) {
                                finishWith(partial)
                            } else {
                                runCatching { r.stopListening() }.onFailure { finishWith(partial) }
                            }
                        }
                    },
                    onClose = { cancelVoiceSilently() },
                )
            } else {
                rows.forEach { row ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        row.forEach { key ->
                            val m = Modifier.weight(key.weight).height(keyHeight)
                            when (key) {
                                is Key.Gap -> Spacer(m)
                                is Key.Char -> {
                                    val label = if (shift && !symbols) key.c.uppercase() else key.c
                                    KeyCap(m, scheme.surfaceContainerHighest, onClick = {
                                        guardedSink.type(label)
                                        shift = false
                                    }) {
                                        Text(
                                            label,
                                            style = MaterialTheme.typography.headlineSmall,
                                            fontSize = charSize,
                                            lineHeight = charSize * 1.15f,
                                            color = scheme.onSurface,
                                            maxLines = 1,
                                            softWrap = false,
                                            overflow = TextOverflow.Clip,
                                            textAlign = TextAlign.Center,
                                        )
                                    }
                                }
                                is Key.Fn -> {
                                    val listening = voicePhase == VoicePhase.Starting || voicePhase == VoicePhase.Listening
                                    val (bg, fg) = when {
                                        key.kind == FnKind.Submit -> scheme.primary to scheme.onPrimary
                                        key.kind == FnKind.Shift && shift -> scheme.primaryContainer to scheme.onPrimaryContainer
                                        else -> scheme.surfaceContainerHigh to scheme.onSurface
                                    }
                                    when (key.kind) {
                                        FnKind.Shift -> KeyCap(m, bg, {
                                            shift = !shift
                                        }, desc = stringResource(R.string.kbd_shift)) {
                                            Icon(fnIcon(key.kind, submitIcon), null, tint = fg, modifier = Modifier.size(30.dp))
                                        }
                                        FnKind.Backspace -> KeyCap(m, bg, {
                                            guardedSink.backspace()
                                        }, desc = stringResource(R.string.kbd_backspace)) {
                                            Icon(fnIcon(key.kind, submitIcon), null, tint = fg, modifier = Modifier.size(30.dp))
                                        }
                                        FnKind.Symbols -> KeyCap(m, bg, {
                                            symbols = true
                                        }) {
                                            val label = stringResource(if (compactSymbols) R.string.kbd_symbols_compact else R.string.kbd_symbols_label)
                                            Text(
                                                label,
                                                style = MaterialTheme.typography.labelLarge,
                                                fontSize = bottomLabelSize,
                                                lineHeight = bottomLabelSize * 1.2f,
                                                fontWeight = FontWeight.Medium,
                                                color = fg,
                                                maxLines = 1,
                                                softWrap = false,
                                            )
                                        }
                                        FnKind.Letters -> KeyCap(m, bg, {
                                            symbols = false
                                        }) {
                                            val label = stringResource(
                                                if (lang == KbdLang.Ru) R.string.kbd_letters_cyrillic else R.string.kbd_letters_latin,
                                            )
                                            Text(
                                                label,
                                                style = MaterialTheme.typography.labelLarge,
                                                fontSize = bottomLabelSize,
                                                lineHeight = bottomLabelSize * 1.2f,
                                                fontWeight = FontWeight.Medium,
                                                color = fg,
                                                maxLines = 1,
                                                softWrap = false,
                                            )
                                        }
                                        FnKind.Space -> KeyCap(m, bg, {
                                            guardedSink.type(" ")
                                        }, desc = stringResource(R.string.kbd_space)) {
                                            Icon(fnIcon(key.kind, submitIcon), null, tint = fg, modifier = Modifier.size(30.dp))
                                        }
                                        FnKind.Submit -> KeyCap(m, bg, {
                                            guardedSink.submit()
                                        }, desc = stringResource(R.string.kbd_submit)) {
                                            Icon(fnIcon(key.kind, submitIcon), null, tint = fg, modifier = Modifier.size(30.dp))
                                        }
                                        FnKind.Hide -> KeyCap(m, bg, {
                                            guardedSink.hide()
                                        }, desc = stringResource(R.string.kbd_hide)) {
                                            Icon(fnIcon(key.kind, submitIcon), null, tint = fg, modifier = Modifier.size(30.dp))
                                        }
                                        FnKind.Mic -> {
                                            val micTint = when {
                                                voicePhase == VoicePhase.Error -> scheme.error
                                                listening -> scheme.primary
                                                else -> scheme.onSurface
                                            }
                                            KeyCap(m, scheme.surfaceContainerHigh, {
                                                startVoice()
                                            }, desc = stringResource(R.string.kbd_voice_start)) {
                                                Icon(Icons.Rounded.Mic, null, tint = micTint, modifier = Modifier.size(28.dp))
                                            }
                                        }
                                        FnKind.Lang -> {
                                            val currentLabel = stringResource(
                                                if (lang == KbdLang.Ru) R.string.kbd_lang_ru_label else R.string.kbd_lang_en_label,
                                            )
                                            val currentName = stringResource(if (lang == KbdLang.Ru) R.string.kbd_layout_ru else R.string.kbd_layout_en)
                                            val targetName = stringResource(if (lang == KbdLang.Ru) R.string.kbd_layout_en else R.string.kbd_layout_ru)
                                            val switchDesc = stringResource(R.string.kbd_lang_switch, currentName, targetName)
                                            KeyCap(m, scheme.surfaceContainerHigh, {
                                                val next = if (lang == KbdLang.Ru) KbdLang.En else KbdLang.Ru
                                                lang = next
                                                shift = false
                                                AppSettings.setCarKeyboardLang(context, if (next == KbdLang.Ru) "ru" else "en")
                                            }, desc = switchDesc) {
                                                Text(
                                                    currentLabel,
                                                    style = MaterialTheme.typography.labelLarge,
                                                    fontSize = bottomLabelSize,
                                                    lineHeight = bottomLabelSize * 1.2f,
                                                    fontWeight = FontWeight.Medium,
                                                    color = fg,
                                                    maxLines = 1,
                                                    softWrap = false,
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
        }
    }
}

@Composable
private fun VoicePanel(
    phase: VoicePhase,
    error: VoiceError?,
    partial: String,
    keyHeight: Dp,
    scheme: ColorScheme,
    onCancel: () -> Unit,
    onRetry: () -> Unit,
    onDone: () -> Unit,
    onClose: () -> Unit,
) {
    val errorMessage = when (error) {
        VoiceError.NoMatch -> R.string.kbd_voice_no_match
        VoiceError.NoPermission -> R.string.kbd_voice_no_permission
        VoiceError.Network -> R.string.kbd_voice_network
        VoiceError.Unavailable, null -> R.string.kbd_voice_unavailable
    }
    Column(
        Modifier.fillMaxWidth().height(keyHeight * 4 + 6.dp * 3),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Column(
            Modifier.weight(1f).fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            if (phase == VoicePhase.Error) {
                Row(
                    Modifier.clip(RoundedCornerShape(20.dp)).background(scheme.errorContainer).padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Icon(Icons.Rounded.MicOff, null, tint = scheme.error, modifier = Modifier.size(28.dp))
                    Text(
                        stringResource(errorMessage),
                        style = MaterialTheme.typography.titleMedium,
                        color = scheme.onErrorContainer,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center,
                    )
                }
            } else {
                Row(
                    Modifier.heightIn(min = 56.dp).clip(RoundedCornerShape(percent = 50))
                        .background(scheme.primaryContainer).padding(start = 12.dp, end = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    PulsingMic(scheme)
                    Text(
                        stringResource(R.string.kbd_voice_listening),
                        style = MaterialTheme.typography.titleMedium,
                        color = scheme.onPrimaryContainer,
                        maxLines = 1,
                        softWrap = false,
                    )
                    val cancelShape = RoundedCornerShape(percent = 50)
                    Box(
                        Modifier.heightIn(min = 44.dp).clip(cancelShape)
                            .carFocusHighlight(cancelShape).clickable(onClick = onCancel)
                            .padding(horizontal = 14.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            stringResource(R.string.kbd_voice_cancel),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Medium,
                            color = scheme.onPrimaryContainer,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
                if (partial.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        partial,
                        style = MaterialTheme.typography.titleMedium,
                        color = scheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                    )
                }
            }
        }
        Row(Modifier.fillMaxWidth().height(keyHeight), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (phase == VoicePhase.Error) {
                if (error != VoiceError.NoPermission) {
                    PanelButton(
                        Modifier.weight(1f), scheme.surfaceContainerHigh, scheme.onSurface,
                        stringResource(R.string.kbd_voice_retry), onRetry,
                    )
                }
                PanelButton(
                    Modifier.weight(1f), scheme.primary, scheme.onPrimary,
                    stringResource(R.string.kbd_voice_close), onClose,
                )
            } else {
                PanelButton(
                    Modifier.weight(1f), scheme.surfaceContainerHigh, scheme.onSurface,
                    stringResource(R.string.kbd_voice_retry), onRetry,
                )
                PanelButton(
                    Modifier.weight(1f), scheme.primary, scheme.onPrimary,
                    stringResource(R.string.kbd_voice_ready), onDone,
                )
            }
        }
    }
}

@Composable
private fun PulsingMic(scheme: ColorScheme) {
    val pulse by rememberInfiniteTransition(label = "voicePulse").animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(900), RepeatMode.Restart),
        label = "voicePulse",
    )
    Box(Modifier.size(36.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val radius = size.minDimension / 2f * (0.55f + 0.45f * pulse)
            drawCircle(
                color = scheme.primary.copy(alpha = 0.65f * (1f - pulse)),
                radius = radius,
                style = Stroke(width = 2.dp.toPx()),
            )
        }
        Icon(Icons.Rounded.Mic, null, tint = scheme.primary, modifier = Modifier.size(28.dp))
    }
}

@Composable
private fun PanelButton(modifier: Modifier, bg: Color, fg: Color, text: String, onClick: () -> Unit) {
    val shape = RoundedCornerShape(14.dp)
    Box(
        modifier.clip(shape).background(bg).carFocusHighlight(shape).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium, color = fg, maxLines = 1, softWrap = false)
    }
}

private fun fnIcon(kind: FnKind, submit: ImageVector): ImageVector = when (kind) {
    FnKind.Shift -> Icons.Rounded.KeyboardCapslock
    FnKind.Backspace -> Icons.AutoMirrored.Rounded.Backspace
    FnKind.Space -> Icons.Rounded.SpaceBar
    FnKind.Submit -> submit
    FnKind.Hide -> Icons.Rounded.KeyboardHide
    else -> Icons.AutoMirrored.Rounded.KeyboardReturn
}

@Composable
private fun KeyCap(modifier: Modifier, bg: Color, onClick: () -> Unit, desc: String? = null, content: @Composable () -> Unit) {
    val shape = RoundedCornerShape(14.dp)
    val described = if (desc != null) Modifier.semantics { contentDescription = desc } else Modifier
    Box(
        modifier.clip(shape).background(bg).then(described)
            .carFocusHighlight(shape).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { content() }
}

/**
 * A read-only text field look: the text (or hint), a blinking caret while the keyboard is open,
 * and a clear button. Tapping it asks for the keyboard via [onFocus].
 */
@Composable
internal fun CarTextField(
    value: String,
    hint: String,
    editing: Boolean,
    onFocus: () -> Unit,
    onClear: () -> Unit,
    modifier: Modifier = Modifier,
    leadingIcon: ImageVector? = Icons.Rounded.Search,
    password: Boolean = false,
    error: Boolean = false,
) {
    val scheme = MaterialTheme.colorScheme
    val d = LocalCarDimens.current
    // animate only while editing: the car display is a video stream, idle frames are free
    val caretAlpha = if (editing) {
        val alpha by rememberInfiniteTransition(label = "caret").animateFloat(
            initialValue = 1f,
            targetValue = 0f,
            animationSpec = infiniteRepeatable(tween(530), RepeatMode.Reverse),
            label = "caret",
        )
        alpha
    } else {
        1f
    }
    val border = when {
        error -> scheme.error
        editing -> scheme.primary
        else -> Color.Transparent
    }
    Row(
        modifier.height(d.touchTarget - 4.dp).clip(RoundedCornerShape(percent = 50)).background(border)
            .padding(2.dp).clip(RoundedCornerShape(percent = 50)).background(scheme.surfaceContainerHigh)
            .carFocusHighlight(RoundedCornerShape(percent = 50)).clickable(onClick = onFocus).padding(start = 22.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (leadingIcon != null) {
            Icon(leadingIcon, null, tint = scheme.onSurfaceVariant, modifier = Modifier.size(32.dp))
            Spacer(Modifier.width(14.dp))
        }
        val shown = if (password) "•".repeat(value.length) else value
        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
            if (shown.isEmpty() && !editing) {
                Text(hint, style = MaterialTheme.typography.titleMedium, color = scheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            } else {
                // keep the end (where the caret is) visible for long text
                Text(
                    shown.takeLast(60),
                    style = MaterialTheme.typography.titleMedium,
                    color = scheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Clip,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (editing) Box(Modifier.padding(start = 2.dp).width(3.dp).height(30.dp).alpha(caretAlpha).background(scheme.primary))
                if (shown.isEmpty()) {
                    Text(hint, style = MaterialTheme.typography.titleMedium, color = scheme.onSurfaceVariant.copy(alpha = 0.6f), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 8.dp))
                }
            }
        }
        if (value.isNotEmpty()) {
            Box(
                Modifier.size(56.dp).clip(RoundedCornerShape(percent = 50))
                    .carFocusHighlight(CircleShape).clickable(onClick = onClear),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Rounded.Close, stringResource(R.string.common_clear), tint = scheme.onSurfaceVariant, modifier = Modifier.size(28.dp))
            }
        }
    }
}
