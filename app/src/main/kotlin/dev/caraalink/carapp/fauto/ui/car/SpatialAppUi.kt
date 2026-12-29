package dev.caraalink.carapp.fauto.ui.car

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.caraalink.carapp.fauto.ui.theme.LocalCarDimens
import dev.caraalink.ui.theme.spatial.liquidGlass

/** Shared shapes for the Spatial Glass app surfaces (hoisted so lists don't allocate them per row). */
internal val SpatialOuterShape = RoundedCornerShape(26.dp)
internal val SpatialInnerShape = RoundedCornerShape(18.dp)
internal val SpatialPillShape = RoundedCornerShape(999.dp)

/**
 * Shared glass card for native app screens: liquid glass with the backdrop sampled from the
 * shell's map state, optional press scale and focus ring. Only call when [skin] is non-null.
 */
@Composable
internal fun Modifier.spatialCard(
    skin: SpatialSkin,
    shape: Shape = SpatialOuterShape,
    fill: Color = skin.tokens.fill,
    onClick: (() -> Unit)? = null,
    onClickLabel: String? = null,
    pressScale: Float = 0.95f,
    drawShadow: Boolean = true,
): Modifier {
    val focus = if (onClick != null) Modifier.carFocusHighlight(shape) else Modifier
    return this.then(focus).liquidGlass(
        tokens = skin.tokens,
        shape = shape,
        backdrop = skin.map,
        fill = fill,
        onClick = onClick,
        onClickLabel = onClickLabel,
        pressScale = pressScale,
        drawShadow = drawShadow,
    )
}

/** Shared glass list row (18 dp) over the app scrim/backdrop; selected rows use the brighter chip fill. */
@Composable
internal fun Modifier.spatialRow(
    skin: SpatialSkin,
    onClick: (() -> Unit)? = null,
    selected: Boolean = false,
    onClickLabel: String? = null,
): Modifier = spatialCard(
    skin = skin,
    shape = SpatialInnerShape,
    fill = if (selected) skin.tokens.chipActive else skin.tokens.fill,
    onClick = onClick,
    onClickLabel = onClickLabel,
    pressScale = 0.95f,
    drawShadow = false,
)

/**
 * Glass card/row/tile whose glass surface is a sibling behind the opaque/animated content rather
 * than a layer wrapping it: album art and per-frame animated children (seek bars, spinners,
 * equalizers) draw on top with no backdrop sampling or glass graphics layer in their ancestry.
 * Click/focus/press feedback lives on the outer container.
 */
@Composable
internal fun SpatialGlassSurface(
    skin: SpatialSkin,
    modifier: Modifier = Modifier,
    shape: Shape = SpatialOuterShape,
    fill: Color = skin.tokens.fill,
    onClick: (() -> Unit)? = null,
    onClickLabel: String? = null,
    enabled: Boolean = true,
    pressScale: Float = 0.95f,
    drawShadow: Boolean = true,
    content: @Composable BoxScope.() -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled && onClick != null) pressScale else 1f,
        animationSpec = tween(durationMillis = 90),
        label = "spatialGlassSurfacePress",
    )
    var outer = modifier
    if (onClick != null) {
        outer = outer
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .carFocusHighlight(shape)
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClickLabel = onClickLabel,
                onClick = onClick,
            )
    }
    Box(outer) {
        Box(
            Modifier.matchParentSize().liquidGlass(
                tokens = skin.tokens,
                shape = shape,
                backdrop = skin.map,
                fill = fill,
                onClick = null,
                drawShadow = drawShadow,
                // Keep rim flash feedback in sync without a second scale layer on the glass.
                pressScale = 1f,
                sharedInteractionSource = if (onClick != null) interaction else null,
            ),
        )
        content()
    }
}

/** Foreground / fill pair for glass pills: selected pills use the accent, other pills the glass chip. */
internal fun spatialPillColors(skin: SpatialSkin, selected: Boolean): Pair<Color, Color> =
    if (selected) skin.tokens.accent to skin.tokens.onAccent
    else skin.tokens.chipFill to skin.tokens.ink

/** Glass pill modifier (999 dp radius, press 0.94, focus ring outside the glass fill). */
@Composable
internal fun Modifier.spatialPill(
    skin: SpatialSkin,
    selected: Boolean,
    onClick: () -> Unit,
    enabled: Boolean = true,
    onClickLabel: String? = null,
): Modifier {
    val fill = spatialPillColors(skin, selected).first
    return this
        .carFocusHighlight(SpatialPillShape)
        .liquidGlass(
            tokens = skin.tokens,
            shape = SpatialPillShape,
            backdrop = skin.map,
            fill = fill,
            onClick = onClick,
            onClickLabel = onClickLabel,
            enabled = enabled,
            pressScale = 0.94f,
            drawShadow = false,
            showHighlight = !selected,
        )
}

/**
 * Glass circular button: 76 dp outer touch/focus node with a 64 dp visual glass circle inside
 * (chipFill, press 0.95). The press is shared with the outer clickable so the glass scales and
 * flashes while the focus ring stays outside the glass.
 */
@Composable
internal fun SpatialCircleButton(
    skin: SpatialSkin,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    touchSize: Dp = LocalCarDimens.current.touchTarget,
    visualSize: Dp = 64.dp,
    content: @Composable BoxScope.() -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    Box(
        modifier.size(touchSize).clip(CircleShape)
            .alpha(if (enabled) 1f else 0.38f)
            .carFocusHighlight(CircleShape)
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = enabled,
                onClick = onClick,
            )
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.size(visualSize)
                .liquidGlass(
                    tokens = skin.tokens,
                    shape = CircleShape,
                    backdrop = skin.map,
                    fill = skin.tokens.chipFill,
                    pressScale = 0.95f,
                    drawShadow = false,
                    sharedInteractionSource = interaction,
                ),
            contentAlignment = Alignment.Center,
            content = content,
        )
    }
}

/** Near-opaque panel for keyboards, text compose/reply and overflow/dialog-like surfaces (must never be glass). */
@Composable
internal fun Modifier.spatialSheet(skin: SpatialSkin, shape: Shape = SpatialOuterShape): Modifier =
    this.clip(shape)
        .background(skin.tokens.sheetFill)
        .border(1.dp, skin.tokens.rimColors.first(), shape)

