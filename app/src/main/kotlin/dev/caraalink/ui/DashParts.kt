package dev.caraalink.ui

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.caraalink.R
import dev.caraalink.ui.theme.Dash

enum class RingMode { IDLE, SPIN, FULL, ALERT }

/** The dashboard's soft light behind the ring; its colour follows the status. */
fun Modifier.dashGlow(glow: Color): Modifier = background(Dash.Background).drawBehind {
    drawRect(Brush.radialGradient(listOf(glow, Dash.Background), center = Offset(size.width / 2, size.height * 0.3f), radius = size.width * 1.1f))
}

/** Uppercase dashboard overline, with trailing tracking offset so it stays optically centred. */
@Composable
fun DashOverline(
    text: String,
    color: Color,
    modifier: Modifier = Modifier,
    fontSize: TextUnit = 11.sp,
    textAlign: TextAlign = TextAlign.Center,
) {
    Text(
        text.uppercase(),
        color = color,
        fontSize = fontSize,
        fontWeight = FontWeight.ExtraBold,
        letterSpacing = 1.4.sp,
        textAlign = textAlign,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier.offset(x = 0.7.dp),
    )
}

enum class OrbMode { IDLE, SPIN, FULL }

/** The compact status orb: orb-local glow, icon-only centre, and no alarm colour on Home. */
@Composable
fun StatusOrb(
    mode: OrbMode,
    icon: Painter,
    modifier: Modifier = Modifier,
    iconTint: Color = if (mode == OrbMode.IDLE) Dash.Muted else Dash.Text,
) {
    val motion = rememberInfiniteTransition(label = "orb")
    val angle by motion.animateFloat(0f, 360f, infiniteRepeatable(tween(1400, easing = LinearEasing)), label = "orb-spin")
    val breath by motion.animateFloat(0.55f, 1f, infiniteRepeatable(tween(1800), RepeatMode.Reverse), label = "orb-breath")
    Box(modifier.size(104.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val stroke = 6.5.dp.toPx()
            val inset = 8.dp.toPx()
            val arcSize = Size(size.width - inset * 2, size.height - inset * 2)
            val topLeft = Offset(inset, inset)
            val glowCenter = Offset(size.width / 2, size.height / 2)
            val glowColor = if (mode == OrbMode.IDLE) Dash.GlowIdle else Dash.GlowTeal
            val glowAlpha = when (mode) {
                OrbMode.IDLE -> 0.75f
                OrbMode.SPIN -> 0.7f
                OrbMode.FULL -> 0.85f * breath
            }
            // Orb-local radial light, clipped to the orb itself instead of the whole screen.
            drawCircle(
                brush = Brush.radialGradient(listOf(glowColor, Color.Transparent), center = glowCenter, radius = size.minDimension * 0.5f),
                radius = size.minDimension * 0.5f,
                alpha = glowAlpha,
            )
            drawArc(Dash.Track, 0f, 360f, false, topLeft, arcSize, style = Stroke(stroke))
            val brush = Brush.sweepGradient(listOf(Dash.Teal, Dash.Cyan, Dash.Teal))
            if (mode == OrbMode.IDLE) {
                drawArc(brush, 0f, 360f, false, topLeft, arcSize, alpha = 0.24f, style = Stroke(stroke, cap = StrokeCap.Round))
                return@Canvas
            }
            val sweep = if (mode == OrbMode.SPIN) 95f else 360f
            val arcGlow = if (mode == OrbMode.SPIN) 0.35f else 0.3f * breath
            rotate(if (mode == OrbMode.SPIN) angle else -90f) {
                drawArc(brush, 0f, sweep, false, topLeft, arcSize, alpha = arcGlow * 0.5f, style = Stroke(stroke * 3f, cap = StrokeCap.Round))
                drawArc(brush, 0f, sweep, false, topLeft, arcSize, alpha = arcGlow, style = Stroke(stroke * 1.8f, cap = StrokeCap.Round))
                drawArc(brush, 0f, sweep, false, topLeft, arcSize, style = Stroke(stroke, cap = StrokeCap.Round))
            }
        }
        Icon(icon, contentDescription = null, tint = iconTint, modifier = Modifier.size(36.dp))
    }
}

/** The status ring: spins while searching, fills and breathes when connected, turns amber when it needs the driver. */
@Composable
fun StatusRing(mode: RingMode, icon: Painter, label: String, modifier: Modifier = Modifier) {
    val motion = rememberInfiniteTransition(label = "ring")
    val angle by motion.animateFloat(0f, 360f, infiniteRepeatable(tween(1400, easing = LinearEasing)), label = "spin")
    val breath by motion.animateFloat(0.55f, 1f, infiniteRepeatable(tween(1800), RepeatMode.Reverse), label = "breath")
    val colors = if (mode == RingMode.ALERT) listOf(Dash.Amber, Dash.Orange, Dash.Amber) else listOf(Dash.Teal, Dash.Cyan, Dash.Teal)
    val labelColor = when (mode) {
        RingMode.IDLE -> Dash.Muted
        RingMode.ALERT -> Dash.Amber
        else -> Dash.Teal
    }
    Box(modifier.size(176.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val width = 11.dp.toPx()
            val inset = 14.dp.toPx()
            val arcSize = Size(size.width - inset * 2, size.height - inset * 2)
            val topLeft = Offset(inset, inset)
            drawArc(Dash.Track, 0f, 360f, false, topLeft, arcSize, style = Stroke(width))
            if (mode == RingMode.IDLE) return@Canvas
            val brush = Brush.sweepGradient(colors)
            val sweep = if (mode == RingMode.SPIN) 95f else 360f
            val glowAlpha = if (mode == RingMode.SPIN) 0.35f else 0.3f * breath
            rotate(if (mode == RingMode.SPIN) angle else -90f) {
                // Wide faint strokes under the ring read as glow without a blur pass.
                drawArc(brush, 0f, sweep, false, topLeft, arcSize, alpha = glowAlpha * 0.5f, style = Stroke(width * 3.2f, cap = StrokeCap.Round))
                drawArc(brush, 0f, sweep, false, topLeft, arcSize, alpha = glowAlpha, style = Stroke(width * 1.9f, cap = StrokeCap.Round))
                drawArc(brush, 0f, sweep, false, topLeft, arcSize, style = Stroke(width, cap = StrokeCap.Round))
            }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(icon, contentDescription = null, tint = if (mode == RingMode.IDLE) Dash.Muted else Dash.Text, modifier = Modifier.size(46.dp))
            Spacer(Modifier.height(6.dp))
            Text(label.uppercase(), color = labelColor, fontSize = 11.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 2.sp)
        }
    }
}

enum class Lamp { ON, OFF, ALERT }

/** One indicator light, like a car's instrument cluster: teal when fine, amber when it needs the driver, dim when off. */
@Composable
fun Telltale(icon: Painter, label: String, lamp: Lamp, onClick: (() -> Unit)? = null) {
    val color = when (lamp) {
        Lamp.ON -> Dash.Teal
        Lamp.ALERT -> Dash.Amber
        Lamp.OFF -> Dash.Muted.copy(alpha = 0.5f)
    }
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = if (onClick != null) {
            Modifier.clip(RoundedCornerShape(12.dp)).clickable(onClick = onClick).padding(4.dp)
        } else {
            Modifier
        },
    ) {
        Box(
            Modifier.size(48.dp).drawBehind {
                if (lamp != Lamp.OFF) drawCircle(Brush.radialGradient(listOf(color.copy(alpha = 0.3f), Color.Transparent)))
            },
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(24.dp))
        }
        Text(label.uppercase(), color = if (lamp == Lamp.OFF) Dash.Muted.copy(alpha = 0.8f) else Dash.Muted, fontSize = 10.sp, letterSpacing = 1.sp, fontWeight = FontWeight.Bold)
    }
}

/** The main action when things are fine: a teal outline that glows. */
@Composable
fun GlowButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier
            .fillMaxWidth()
            .heightIn(min = 54.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(Dash.Teal.copy(alpha = 0.07f))
            .border(BorderStroke(1.5.dp, Dash.Teal.copy(alpha = 0.85f)), RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, color = Dash.Teal, fontSize = 15.sp, fontWeight = FontWeight.ExtraBold, textAlign = TextAlign.Center)
    }
}

/** The main action when something needs the driver. */
@Composable
fun AmberButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier
            .fillMaxWidth()
            .heightIn(min = 54.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(Brush.horizontalGradient(listOf(Dash.Amber, Dash.Orange)))
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, color = Dash.OnAlert, fontSize = 15.sp, fontWeight = FontWeight.ExtraBold, textAlign = TextAlign.Center)
    }
}

/** Neutral dashboard tile button with a quiet border; expands for long/RTL labels. */
@Composable
fun TileButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    val shape = RoundedCornerShape(16.dp)
    Box(
        modifier
            .fillMaxWidth()
            .heightIn(min = 54.dp)
            .clip(shape)
            .background(Dash.Tile)
            .border(BorderStroke(1.5.dp, Dash.Teal.copy(alpha = 0.32f)), shape)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text,
            color = if (enabled) Dash.Text else Dash.Muted,
            fontSize = 15.sp,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** The quiet secondary action under the main one; at least 48dp tall for touch. */
@Composable
fun DashLink(text: String, onClick: () -> Unit) {
    Box(
        Modifier
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text,
            color = Dash.Teal,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** "AA BRIDGE" wordmark with the support button and the settings gear. */
@Composable
fun DashTopBar(onOpenSettings: () -> Unit) {
    val context = LocalContext.current
    Row(
        Modifier.fillMaxWidth().padding(start = 24.dp, end = 12.dp, top = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(Modifier.weight(1f).padding(end = 8.dp)) {
            Text(stringResource(R.string.app_name).uppercase(), color = Dash.Teal, fontSize = 13.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 1.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            val pill = RoundedCornerShape(50)
            Box(
                Modifier
                    .heightIn(min = 44.dp)
                    .clip(pill)
                    .border(1.dp, Dash.Teal.copy(alpha = 0.45f), pill)
                    .clickable(role = Role.Button, onClickLabel = stringResource(R.string.main_support)) {
                        try {
                            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(DASH_SUPPORT_URL)))
                        } catch (_: ActivityNotFoundException) {
                            Toast.makeText(context, context.getString(R.string.main_support_failed, DASH_SUPPORT_URL), Toast.LENGTH_LONG).show()
                        } catch (_: Throwable) {
                            Toast.makeText(context, context.getString(R.string.main_support_failed, DASH_SUPPORT_URL), Toast.LENGTH_LONG).show()
                        }
                    }
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    stringResource(R.string.main_support),
                    color = Dash.Teal,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            IconButton(onClick = onOpenSettings) {
                Icon(Icons.Rounded.Settings, contentDescription = stringResource(R.string.settings), tint = Dash.Teal)
            }
        }
    }
}

private const val DASH_SUPPORT_URL = "https://pay.cloudtips.ru/p/03133133"
