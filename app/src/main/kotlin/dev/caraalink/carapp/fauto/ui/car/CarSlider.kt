package dev.caraalink.carapp.fauto.ui.car

import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt

/**
 * Custom Classic slider: 20sp Medium label, 18sp SemiBold value (min 64dp), 8dp rounded track with
 * chrome.accent active / chrome.tileFill inactive, 28dp accent thumb with a 3dp cardFill ring,
 * 56dp touch row, D-pad left/right stepping and slider semantics for screen readers.
 */
@Composable
internal fun CarSlider(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    step: Float,
    valueText: String,
    modifier: Modifier = Modifier,
    supporting: String? = null,
    endpoints: String? = null,
    enabled: Boolean = true,
    onValueChange: (Float) -> Unit,
    onValueChangeFinished: () -> Unit,
) {
    val chrome = LocalCarSettingsChrome.current
    val span = (range.endInclusive - range.start).coerceAtLeast(0.0001f)
    val coerced = value.coerceIn(range.start, range.endInclusive)
    val fraction = ((coerced - range.start) / span).coerceIn(0f, 1f)
    val intervals = ((span / step).roundToInt()).coerceAtLeast(1)
    val snap: (Float) -> Float = remember(range, step) {
        { raw: Float ->
            (range.start + ((raw - range.start) / step).roundToInt() * step)
                .coerceIn(range.start, range.endInclusive)
        }
    }
    val latestOnChange by rememberUpdatedState(onValueChange)
    val latestOnFinish by rememberUpdatedState(onValueChangeFinished)
    val focusShape = RoundedCornerShape(16.dp)
    val trackShape = RoundedCornerShape(4.dp)

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                label,
                color = chrome.text,
                fontSize = 20.sp,
                lineHeight = 26.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text(
                valueText,
                color = chrome.text,
                fontSize = 18.sp,
                lineHeight = 24.sp,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.End,
                modifier = Modifier.widthIn(min = 64.dp).padding(start = 8.dp),
            )
        }
        BoxWithConstraints(
            Modifier
                .fillMaxWidth()
                .height(56.dp)
                .clip(focusShape)
                .carFocusHighlight(focusShape)
                .semantics {
                    this.contentDescription = label
                    this.stateDescription = valueText
                    this.progressBarRangeInfo = ProgressBarRangeInfo(
                        current = coerced,
                        range = range.start..range.endInclusive,
                        steps = intervals - 1,
                    )
                    setProgress { target ->
                        latestOnChange(snap(target))
                        latestOnFinish()
                        true
                    }
                }
                .onKeyEvent { event ->
                    if (event.type == KeyEventType.KeyDown) {
                        when (event.key) {
                            Key.DirectionLeft -> {
                                latestOnChange(snap(coerced - step))
                                latestOnFinish()
                                true
                            }
                            Key.DirectionRight -> {
                                latestOnChange(snap(coerced + step))
                                latestOnFinish()
                                true
                            }
                            else -> false
                        }
                    } else {
                        false
                    }
                }
                .focusable(enabled = enabled)
                .pointerInput(range, step, enabled) {
                    if (!enabled) return@pointerInput
                    detectTapGestures { offset ->
                        val width = size.width.coerceAtLeast(1).toFloat()
                        latestOnChange(snap(range.start + (offset.x / width) * span))
                        latestOnFinish()
                    }
                }
                .pointerInput(range, step, enabled) {
                    if (!enabled) return@pointerInput
                    detectHorizontalDragGestures(
                        onDragStart = { offset ->
                            val width = size.width.coerceAtLeast(1).toFloat()
                            latestOnChange(snap(range.start + (offset.x / width) * span))
                        },
                        onHorizontalDrag = { change, _ ->
                            change.consume()
                            val width = size.width.coerceAtLeast(1).toFloat()
                            latestOnChange(snap(range.start + (change.position.x / width) * span))
                        },
                        onDragEnd = { latestOnFinish() },
                        onDragCancel = { latestOnFinish() },
                    )
                },
            contentAlignment = Alignment.CenterStart,
        ) {
            Box(
                Modifier.fillMaxWidth().height(8.dp).clip(trackShape).background(chrome.tileFill),
            ) {
                Box(
                    Modifier.fillMaxWidth(fraction).fillMaxHeight().background(chrome.accent),
                )
            }
            val thumbSize = 28.dp
            Box(
                Modifier
                    .offset(x = (maxWidth - thumbSize) * fraction)
                    .size(thumbSize)
                    .clip(CircleShape)
                    .background(chrome.cardFill)
                    .padding(3.dp)
                    .clip(CircleShape)
                    .background(chrome.accent),
            )
        }
        if (endpoints != null) {
            Text(
                endpoints,
                color = chrome.muted,
                fontSize = 16.sp,
                lineHeight = 20.sp,
                fontWeight = FontWeight.Normal,
                modifier = Modifier.padding(horizontal = 2.dp),
            )
        }
        if (supporting != null) {
            SupportingText(supporting, chrome)
        }
    }
}
