@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package dev.caraalink.carapp.fauto.host

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AcUnit
import androidx.compose.material.icons.rounded.BlurOn
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.CloudQueue
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Grain
import androidx.compose.material.icons.rounded.HelpOutline
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Smartphone
import androidx.compose.material.icons.rounded.Thunderstorm
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material.icons.rounded.WbSunny
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.caraalink.R
import dev.caraalink.carapp.fauto.assistant.AssistantErrorKind
import dev.caraalink.carapp.fauto.assistant.AssistantPhase
import dev.caraalink.carapp.fauto.assistant.AssistantUiState
import dev.caraalink.carapp.fauto.assistant.ContactEntry
import dev.caraalink.carapp.fauto.assistant.VoiceAssistantController
import dev.caraalink.carapp.fauto.assistant.WeatherIcon
import dev.caraalink.carapp.fauto.assistant.WeatherReport
import dev.caraalink.carapp.fauto.ui.car.carFocusHighlight
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sin

/** Outer gutter around the floating panel (the overlay slot already excludes the rail). */
private val Gutter = 14.dp
private val IceAmber = Color(0xFFFFB547)

/**
 * The built-in voice assistant panel shown over the car screen. It is purely a view over
 * [VoiceAssistantController.state]: listening/answering/result/contacts/unmatched/error phases,
 * weather and contact selection; all speech, execution and auto-dismiss timing live in the controller.
 */
@Composable
internal fun AssistantVoiceBar(controller: VoiceAssistantController, modifier: Modifier, onClose: () -> Unit) {
    val state by controller.state.collectAsState()
    val outer = Modifier.padding(start = Gutter, end = Gutter, bottom = Gutter)
    var appeared by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { appeared = true }
    AnimatedVisibility(
        visible = state.visible && appeared,
        modifier = modifier.fillMaxWidth().then(outer),
        enter = fadeIn(tween(180)) + slideInVertically(tween(220)) { it / 4 },
        exit = fadeOut(tween(140)),
    ) {
        AssistantVoicePanel(controller, state, onClose)
    }
}

@Composable
private fun AssistantVoicePanel(controller: VoiceAssistantController, state: AssistantUiState, onClose: () -> Unit) {
    val config = LocalConfiguration.current
    val compact = config.screenWidthDp < 900
    val maxPanelHeight = config.screenHeightDp.dp * (if (compact) 0.72f else 0.80f)
    val interactive = remember { MutableInteractionSource() }
    val focusRequester = remember { FocusRequester() }
    val shape = RoundedCornerShape(28.dp)
    val colors = MaterialTheme.colorScheme
    val dismiss: () -> Unit = {
        controller.close()
        onClose()
    }
    val panelTitle = stringResource(R.string.assistant_voice_title)
    val cancelText = stringResource(R.string.assistant_voice_cancel)
    val cancelDesc = stringResource(R.string.assistant_voice_cancel_desc)
    val closeText = stringResource(R.string.common_close)
    val closeDesc = stringResource(R.string.assistant_voice_close_desc)
    val horizontal = if (compact) 16.dp else 20.dp
    val vertical = if (compact) 12.dp else 16.dp
    val gap = if (compact) 10.dp else 12.dp

    LaunchedEffect(state.visible) {
        if (state.visible) runCatching { focusRequester.requestFocus() }
    }

    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Column(
            Modifier
                .widthIn(max = 960.dp)
                .fillMaxWidth()
                .heightIn(max = maxPanelHeight)
                .animateContentSize()
                .clip(shape)
                .background(colors.surfaceContainerHighest)
                .border(1.dp, colors.outlineVariant, shape)
                .focusRequester(focusRequester)
                .clickable(interactionSource = interactive, indication = null, onClick = {})
                .focusGroup()
                .semantics {
                    paneTitle = panelTitle
                    liveRegion = LiveRegionMode.Polite
                }
                .padding(horizontal = horizontal, vertical = vertical),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    panelTitle,
                    style = MaterialTheme.typography.labelLarge,
                    color = colors.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                when (state.phase) {
                    AssistantPhase.IDLE, AssistantPhase.LISTENING ->
                        BarPill(cancelText, onClick = dismiss, desc = cancelDesc)
                    AssistantPhase.UNMATCHED, AssistantPhase.ERROR -> Unit
                    else -> BarPill(closeText, onClick = dismiss, desc = closeDesc, icon = Icons.Rounded.Close)
                }
            }
            Spacer(Modifier.height(gap))
            if (state.phase == AssistantPhase.CONTACTS) {
                ContactsSection(state, controller, compact, Modifier.weight(1f, fill = false))
            } else {
                Column(
                    Modifier
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState()),
                ) {
                    when (state.phase) {
                        AssistantPhase.IDLE, AssistantPhase.LISTENING -> ListeningBody(state, compact)
                        AssistantPhase.PROCESSING -> ProcessingBody(state, gap)
                        AssistantPhase.ANSWERING -> AnsweringBody(state, gap)
                        AssistantPhase.RESULT -> ResultBody(state, compact, gap)
                        AssistantPhase.UNMATCHED -> UnmatchedBody(state, controller, dismiss, closeText, closeDesc, gap)
                        AssistantPhase.ERROR -> ErrorBody(state, controller, dismiss, closeText, closeDesc, gap)
                        AssistantPhase.CONTACTS -> Unit
                    }
                }
            }
        }
    }
}

// ------------------------------------------------------------------ listening

@Composable
private fun ListeningBody(state: AssistantUiState, compact: Boolean) {
    val listening = stringResource(R.string.assistant_voice_listening)
    val hasPartial = state.partial.isNotBlank()
    Row(verticalAlignment = Alignment.CenterVertically) {
        ListeningIndicator(state.rmsDb, compact)
        Spacer(Modifier.width(if (compact) 10.dp else 14.dp))
        Text(
            text = if (hasPartial) state.partial else listening,
            style = if (hasPartial) MaterialTheme.typography.titleLarge else MaterialTheme.typography.titleMedium,
            color = if (hasPartial) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).semantics {
                stateDescription = if (hasPartial) state.partial else listening
            },
        )
    }
}

@Composable
private fun ListeningIndicator(rmsDb: Float, compact: Boolean) {
    val transition = rememberInfiniteTransition(label = "assistantVoiceIndicator")
    val pulse by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(900), RepeatMode.Reverse),
        label = "pulse",
    )
    val wave by transition.animateFloat(
        initialValue = 0f,
        targetValue = (2f * PI).toFloat(),
        animationSpec = infiniteRepeatable(tween(1500, easing = LinearEasing), RepeatMode.Restart),
        label = "wave",
    )
    val raw = ((rmsDb + 2f) / 12f).coerceIn(0f, 1f)
    val smooth by animateFloatAsState(targetValue = raw, animationSpec = tween(120), label = "rms")
    val primary = MaterialTheme.colorScheme.primary
    val waveformDesc = stringResource(R.string.assistant_voice_waveform_desc)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(64.dp), contentAlignment = Alignment.Center) {
            Box(
                Modifier
                    .size(64.dp)
                    .scale(0.82f + 0.22f * pulse)
                    .background(primary.copy(alpha = 0.24f * (1f - 0.55f * pulse)), CircleShape),
            )
            Box(
                Modifier
                    .size(52.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.Rounded.Mic,
                    null,
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.size(28.dp),
                )
            }
        }
        Spacer(Modifier.width(if (compact) 6.dp else 10.dp))
        Canvas(
            Modifier
                .size(width = 72.dp, height = 40.dp)
                .semantics { contentDescription = waveformDesc },
        ) {
            val count = 5
            val barWidth = size.width / (count + (count - 1) * 0.7f)
            val barGap = barWidth * 0.7f
            val total = barWidth * count + barGap * (count - 1)
            val startX = (size.width - total) / 2f
            val envelope = floatArrayOf(0.4f, 0.72f, 1f, 0.68f, 0.42f)
            val level = 0.25f + 0.75f * smooth
            for (i in 0 until count) {
                val wobble = 0.72f + 0.28f * sin(wave + i * 0.85f)
                val fraction = (envelope[i] * level * wobble).coerceIn(0f, 1f)
                val barHeight = size.height * (0.16f + 0.84f * fraction)
                val x = startX + i * (barWidth + barGap)
                drawRoundRect(
                    color = primary.copy(alpha = 0.55f + 0.45f * fraction),
                    topLeft = Offset(x, (size.height - barHeight) / 2f),
                    size = Size(barWidth, barHeight),
                    cornerRadius = CornerRadius(barWidth / 2f),
                )
            }
        }
    }
}

// ------------------------------------------------------------------ processing / answering / result

@Composable
private fun ProcessingBody(state: AssistantUiState, gap: Dp) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        IndicatorCircle(MaterialTheme.colorScheme.surfaceContainerHigh) {
            CircularProgressIndicator(
                modifier = Modifier.size(36.dp),
                color = MaterialTheme.colorScheme.primary,
                strokeWidth = 3.dp,
            )
        }
        Spacer(Modifier.width(gap))
        Column(Modifier.weight(1f)) {
            Text(
                stringResource(R.string.assistant_voice_thinking),
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (state.heard.isNotBlank()) {
                Text(
                    state.heard,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun AnsweringBody(state: AssistantUiState, gap: Dp) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        IndicatorCircle(MaterialTheme.colorScheme.primaryContainer) {
            Icon(
                Icons.Rounded.VolumeUp,
                null,
                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier.size(30.dp),
            )
        }
        Spacer(Modifier.width(gap))
        Column(Modifier.weight(1f)) {
            Text(
                stringResource(R.string.assistant_voice_answering),
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            state.message?.takeIf { it.isNotBlank() }?.let { message ->
                Text(
                    message,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun ResultBody(state: AssistantUiState, compact: Boolean, gap: Dp) {
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IndicatorCircle(MaterialTheme.colorScheme.primaryContainer) {
                Icon(
                    Icons.Rounded.CheckCircle,
                    null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(34.dp),
                )
            }
            Spacer(Modifier.width(gap))
            Column(Modifier.weight(1f)) {
                if (state.heard.isNotBlank()) {
                    Text(
                        "\u201C${state.heard}\u201D",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                state.message?.takeIf { it.isNotBlank() }?.let { message ->
                    Text(
                        message,
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        state.weather?.let { weather ->
            Spacer(Modifier.height(if (compact) 10.dp else 14.dp))
            WeatherCard(weather)
        }
    }
}

@Composable
private fun IndicatorCircle(container: Color, content: @Composable () -> Unit) {
    Box(
        Modifier
            .size(56.dp)
            .clip(CircleShape)
            .background(container),
        contentAlignment = Alignment.Center,
    ) { content() }
}

// ------------------------------------------------------------------ weather

@Composable
private fun WeatherCard(weather: WeatherReport) {
    val shape = RoundedCornerShape(20.dp)
    val colors = MaterialTheme.colorScheme
    val temp = formatTemp(weather.temperatureC)
    val summary = "$temp, ${weather.description}"
    val description = stringResource(R.string.assistant_voice_weather_desc, weather.place, summary)
    val feels = stringResource(R.string.assistant_voice_weather_feels, formatTemp(weather.apparentC))
    val minC = weather.minC
    val maxC = weather.maxC
    val range = if (minC != null && maxC != null) {
        stringResource(R.string.assistant_voice_weather_range, formatTemp(minC), formatTemp(maxC))
    } else {
        null
    }
    val iceLabel = stringResource(R.string.assistant_voice_weather_ice)
    Column(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(colors.surfaceContainerHigh)
            .border(1.dp, colors.outlineVariant, shape)
            .clearAndSetSemantics { contentDescription = description }
            .padding(16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(56.dp)
                    .clip(CircleShape)
                    .background(colors.primaryContainer),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    weatherImage(weather.icon),
                    null,
                    tint = colors.onPrimaryContainer,
                    modifier = Modifier.size(32.dp),
                )
            }
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    weather.place,
                    style = MaterialTheme.typography.labelLarge,
                    color = colors.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(
                        temp,
                        style = MaterialTheme.typography.headlineMedium,
                        color = colors.onSurface,
                        maxLines = 1,
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(
                        weather.description,
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(bottom = 4.dp),
                    )
                }
                Text(
                    feels,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (range != null) {
                    Text(
                        range,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        if (weather.iceWarning) {
            Spacer(Modifier.height(12.dp))
            Row(
                Modifier
                    .clip(RoundedCornerShape(14.dp))
                    .background(IceAmber.copy(alpha = 0.16f))
                    .border(1.dp, IceAmber.copy(alpha = 0.5f), RoundedCornerShape(14.dp))
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Rounded.AcUnit, null, tint = IceAmber, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text(
                    iceLabel,
                    style = MaterialTheme.typography.labelLarge,
                    color = IceAmber,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

private fun weatherImage(icon: WeatherIcon): ImageVector = when (icon) {
    WeatherIcon.CLEAR -> Icons.Rounded.WbSunny
    WeatherIcon.CLOUDY -> Icons.Rounded.Cloud
    WeatherIcon.PARTLY_CLOUDY -> Icons.Rounded.CloudQueue
    WeatherIcon.FOG -> Icons.Rounded.BlurOn
    WeatherIcon.RAIN -> Icons.Rounded.Grain
    WeatherIcon.SNOW -> Icons.Rounded.AcUnit
    WeatherIcon.STORM -> Icons.Rounded.Thunderstorm
    WeatherIcon.UNKNOWN -> Icons.Rounded.CloudQueue
}

private fun formatTemp(celsius: Double): String {
    val value = celsius.roundToInt()
    val sign = if (value < 0) "\u2212" else ""
    return "$sign${abs(value)}°C"
}

// ------------------------------------------------------------------ contacts

@Composable
private fun ContactsSection(
    state: AssistantUiState,
    controller: VoiceAssistantController,
    compact: Boolean,
    modifier: Modifier = Modifier,
) {
    Column(modifier) {
        Text(
            stringResource(R.string.assistant_voice_contacts_title),
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            stringResource(R.string.assistant_voice_contacts_count, state.contacts.size),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (state.heard.isNotBlank()) {
            Text(
                "\u201C${state.heard}\u201D",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
        Spacer(Modifier.height(if (compact) 8.dp else 10.dp))
        LazyColumn(
            Modifier
                .fillMaxWidth()
                .weight(1f, fill = false)
                .heightIn(max = 260.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(vertical = 2.dp),
        ) {
            items(state.contacts, key = { it.id }) { contact ->
                ContactRow(contact, onClick = { controller.selectContact(contact) })
            }
        }
    }
}

@Composable
private fun ContactRow(contact: ContactEntry, onClick: () -> Unit) {
    val shape = RoundedCornerShape(20.dp)
    val colors = MaterialTheme.colorScheme
    val callLabel = stringResource(R.string.assistant_voice_contact_call, contact.name)
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .clip(shape)
            .background(colors.surfaceContainerHigh)
            .border(1.dp, colors.outlineVariant, shape)
            .carFocusHighlight(shape)
            .clickable(role = Role.Button, onClickLabel = callLabel, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(44.dp)
                .clip(CircleShape)
                .background(colors.primaryContainer),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                initials(contact.name),
                style = MaterialTheme.typography.titleMedium,
                color = colors.onPrimaryContainer,
                maxLines = 1,
            )
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                contact.name,
                style = MaterialTheme.typography.titleMedium,
                color = colors.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                contact.number,
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(10.dp))
        Icon(Icons.Rounded.Call, null, tint = colors.primary, modifier = Modifier.size(26.dp))
    }
}

private fun initials(name: String): String {
    val letters = name.trim()
        .split(Regex("\\s+"))
        .filter { it.isNotEmpty() }
        .take(2)
        .mapNotNull { it.firstOrNull()?.uppercaseChar() }
        .joinToString("")
    return letters.ifEmpty { "?" }
}

// ------------------------------------------------------------------ unmatched / error

@Composable
private fun UnmatchedBody(
    state: AssistantUiState,
    controller: VoiceAssistantController,
    dismiss: () -> Unit,
    closeText: String,
    closeDesc: String,
    gap: Dp,
) {
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IndicatorCircle(MaterialTheme.colorScheme.surfaceContainerHigh) {
                Icon(
                    Icons.Rounded.HelpOutline,
                    null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(32.dp),
                )
            }
            Spacer(Modifier.width(gap))
            Column(Modifier.weight(1f)) {
                Text(
                    stringResource(R.string.assistant_voice_unmatched_title),
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (state.heard.isNotBlank()) {
                    Text(
                        "\u201C${state.heard}\u201D",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        Spacer(Modifier.height(14.dp))
        HintBlock()
        Spacer(Modifier.height(14.dp))
        ActionRow {
            BarPill(
                stringResource(R.string.assistant_voice_action_open_on_phone),
                onClick = { controller.openOnPhone() },
                selected = true,
                icon = Icons.Rounded.Smartphone,
            )
            BarPill(closeText, onClick = dismiss, desc = closeDesc)
        }
    }
}

@Composable
private fun HintBlock() {
    val shape = RoundedCornerShape(20.dp)
    val colors = MaterialTheme.colorScheme
    Column(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(colors.surfaceContainerHigh)
            .border(1.dp, colors.outlineVariant, shape)
            .padding(horizontal = 14.dp, vertical = 12.dp),
    ) {
        Text(
            stringResource(R.string.assistant_voice_hint_title),
            style = MaterialTheme.typography.labelLarge,
            color = colors.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(8.dp))
        FlowRow(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            HintChip(stringResource(R.string.assistant_voice_example_route))
            HintChip(stringResource(R.string.assistant_voice_example_weather))
            HintChip(stringResource(R.string.assistant_voice_example_call))
            HintChip(stringResource(R.string.assistant_voice_example_music))
            HintChip(stringResource(R.string.assistant_voice_example_reply))
            HintChip(stringResource(R.string.assistant_voice_example_app))
        }
    }
}

@Composable
private fun HintChip(text: String) {
    val shape = RoundedCornerShape(14.dp)
    Text(
        text,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceContainerHighest)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape)
            .padding(horizontal = 12.dp, vertical = 8.dp),
    )
}

@Composable
private fun ErrorBody(
    state: AssistantUiState,
    controller: VoiceAssistantController,
    dismiss: () -> Unit,
    closeText: String,
    closeDesc: String,
    gap: Dp,
) {
    val retryable = isRetryable(state.errorKind)
    val message = state.message?.takeIf { it.isNotBlank() }
        ?: stringResource(errorMessageRes(state.errorKind))
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IndicatorCircle(MaterialTheme.colorScheme.surfaceContainerHigh) {
                Icon(
                    Icons.Rounded.ErrorOutline,
                    null,
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(34.dp),
                )
            }
            Spacer(Modifier.width(gap))
            Text(
                message,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 4,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
        }
        Spacer(Modifier.height(14.dp))
        ActionRow {
            if (retryable) {
                BarPill(
                    stringResource(R.string.assistant_voice_retry),
                    onClick = { controller.retry() },
                    selected = true,
                    icon = Icons.Rounded.Refresh,
                )
            }
            BarPill(
                stringResource(R.string.assistant_voice_action_open_on_phone),
                onClick = { controller.openOnPhone() },
                selected = !retryable,
                icon = Icons.Rounded.Smartphone,
            )
            BarPill(closeText, onClick = dismiss, desc = closeDesc)
        }
    }
}

private fun isRetryable(kind: AssistantErrorKind?): Boolean = when (kind) {
    AssistantErrorKind.NO_PERMISSION,
    AssistantErrorKind.NO_CONTACTS,
    AssistantErrorKind.NO_MESSAGE,
    AssistantErrorKind.NO_NAV -> false
    else -> true
}

private fun errorMessageRes(kind: AssistantErrorKind?): Int = when (kind) {
    AssistantErrorKind.NO_MATCH -> R.string.assistant_voice_no_match
    AssistantErrorKind.NO_PERMISSION -> R.string.assistant_voice_no_permission
    AssistantErrorKind.NETWORK -> R.string.assistant_voice_network
    else -> R.string.assistant_voice_unavailable
}

// ------------------------------------------------------------------ shared

@Composable
private fun ActionRow(content: @Composable () -> Unit) {
    FlowRow(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) { content() }
}

/** A 56dp-minimum pill action; unlike the media [dev.caraalink.carapp.fauto.media.Pill] it can carry a description. */
@Composable
private fun BarPill(
    text: String,
    onClick: () -> Unit,
    selected: Boolean = false,
    icon: ImageVector? = null,
    desc: String? = null,
) {
    val shape = RoundedCornerShape(28.dp)
    val bg = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh
    val fg = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface
    Row(
        Modifier
            .heightIn(min = 56.dp)
            .clip(shape)
            .background(bg)
            .carFocusHighlight(shape)
            .clickable(role = Role.Button, onClickLabel = text, onClick = onClick)
            .semantics { if (desc != null) contentDescription = desc }
            .padding(horizontal = 20.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        if (icon != null) {
            Icon(icon, null, tint = fg, modifier = Modifier.size(24.dp))
            Spacer(Modifier.width(8.dp))
        }
        Text(
            text,
            style = MaterialTheme.typography.labelLarge,
            color = fg,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
