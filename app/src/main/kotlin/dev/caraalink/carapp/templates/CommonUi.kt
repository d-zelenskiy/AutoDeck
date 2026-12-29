package dev.caraalink.carapp.templates

import android.util.Log
import androidx.car.app.model.Action
import androidx.car.app.model.ActionStrip
import androidx.car.app.model.CarText
import androidx.car.app.model.Header
import androidx.car.app.model.OnClickDelegate
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.caraalink.carapp.LocalCarDimens
import dev.caraalink.carapp.fauto.ui.car.LocalSpatialWindowChrome

private const val TAG = "AareTemplates"

/** The host of the template being rendered (provided by [RenderTemplate]). */
internal val LocalTemplateHost = staticCompositionLocalOf<TemplateHost> { error("RenderTemplate not in the hierarchy") }

/**
 * True when a template is drawn inside a floating card over a map (MapWithContentTemplate and
 * friends) instead of full screen: no own background, tighter header.
 */
internal val LocalInCard = staticCompositionLocalOf { false }

/** Runs a delegate call (binder IPC into the app); a dead or misbehaving app must not crash us. */
internal inline fun safeCall(what: String, block: () -> Unit) {
    try {
        block()
    } catch (e: Exception) {
        Log.w(TAG, "$what failed", e)
    }
}

/** Sends a click, honouring ParkedOnlyOnClickListener while driving. */
internal fun TemplateHost.click(delegate: OnClickDelegate?) {
    if (delegate == null) return
    if (delegate.isParkedOnly && driving) {
        showParkedOnlyMessage()
        return
    }
    safeCall("click") { delegate.sendClick(done) }
}

/** Template header resolved from the new Header model or the deprecated title/headerAction. */
internal class HeaderSpec(
    val title: CarText?,
    val start: Action?,
    val end: List<Action>,
) {
    val isEmpty: Boolean get() = CarText.isNullOrEmpty(title) && start == null && end.isEmpty()
}

internal fun headerSpec(header: Header?, title: CarText? = null, headerAction: Action? = null, strip: ActionStrip? = null) =
    HeaderSpec(
        title = header?.title ?: title,
        start = header?.startHeaderAction ?: headerAction,
        end = mergeHeaderActions(header?.endHeaderActions.orEmpty(), strip?.actions.orEmpty()),
    )

/**
 * Combines Header.endHeaderActions with the deprecated ActionStrip. Apps migrating to the newer
 * Header model often keep populating actionStrip with the same actions for older hosts, so a
 * strip action already present in the header is dropped (one rendered control, not two).
 * Actions that are distinct — including same-looking actions within one source — are preserved.
 */
internal fun mergeHeaderActions(headerEnd: List<Action>, strip: List<Action>): List<Action> {
    if (headerEnd.isEmpty()) return strip
    if (strip.isEmpty()) return headerEnd
    val out = ArrayList<Action>(headerEnd.size + strip.size)
    out.addAll(headerEnd)
    for (action in strip) {
        if (headerEnd.none { sameHeaderAction(it, action) }) out.add(action)
    }
    return out
}

/** Safe identity for a header action: every observable property plus delegate kind must match. */
internal fun sameHeaderAction(a: Action, b: Action): Boolean {
    if (a === b) return true
    if (a.type != b.type) return false
    if (a.title != b.title) return false
    if (a.isEnabled != b.isEnabled) return false
    if (!sameHeaderIcon(a.icon, b.icon)) return false
    return sameHeaderDelegate(a.onClickDelegate, b.onClickDelegate)
}

private fun sameHeaderDelegate(a: OnClickDelegate?, b: OnClickDelegate?): Boolean {
    if (a === b) return true
    if (a == null || b == null) return false
    return a.isParkedOnly == b.isParkedOnly && a.javaClass == b.javaClass
}

/**
 * Compares icons without CarIcon.equals's bitmap blind spot: CarIcon.equals treats any two custom
 * bitmaps as equal, which would hide distinct icon-only actions.
 */
private fun sameHeaderIcon(a: androidx.car.app.model.CarIcon?, b: androidx.car.app.model.CarIcon?): Boolean {
    if (a === b) return true
    if (a == null || b == null) return false
    if (a.type != b.type || a.tint != b.tint) return false
    if (a.type != androidx.car.app.model.CarIcon.TYPE_CUSTOM) return true
    val ia = runCatching { a.icon }.getOrNull() ?: return runCatching { b.icon }.getOrNull() == null
    val ib = runCatching { b.icon }.getOrNull() ?: return false
    if (ia === ib) return true
    if (ia.type != ib.type) return false
    return when (ia.type) {
        androidx.core.graphics.drawable.IconCompat.TYPE_RESOURCE ->
            runCatching { ia.resPackage == ib.resPackage && ia.resId == ib.resId }.getOrDefault(false)
        androidx.core.graphics.drawable.IconCompat.TYPE_URI,
        androidx.core.graphics.drawable.IconCompat.TYPE_URI_ADAPTIVE_BITMAP ->
            runCatching { ia.uri == ib.uri }.getOrDefault(false)
        androidx.core.graphics.drawable.IconCompat.TYPE_BITMAP,
        androidx.core.graphics.drawable.IconCompat.TYPE_ADAPTIVE_BITMAP -> {
            val ba = runCatching { ia.bitmap }.getOrNull()
            val bb = runCatching { ib.bitmap }.getOrNull()
            ba != null && bb != null && ba.width == bb.width && ba.height == bb.height && ba.sameAs(bb)
        }
        else -> false
    }
}

/**
 * Full-screen frame shared by the non-map templates: header bar, content, and the template's
 * floating actions at the bottom end (ListTemplate/GridTemplate "fab" actions).
 */
@Composable
internal fun TemplateScaffold(
    header: HeaderSpec,
    modifier: Modifier = Modifier,
    fabActions: List<Action> = emptyList(),
    headerExtra: (@Composable RowScope.() -> Unit)? = null,
    content: @Composable BoxScope.() -> Unit,
) {
    val inCard = LocalInCard.current
    val bg = if (inCard) Modifier else Modifier.background(MaterialTheme.colorScheme.background)
    Column(modifier.fillMaxSize().then(bg)) {
        if (!header.isEmpty || headerExtra != null) HeaderBar(header, headerExtra)
        Box(Modifier.weight(1f).fillMaxWidth()) {
            content()
            if (fabActions.isNotEmpty()) {
                val pad = if (LocalCompact.current) 8.dp else if (inCard) 12.dp else 24.dp
                FloatingActions(fabActions, Modifier.align(Alignment.BottomEnd).padding(pad))
            }
        }
    }
}

/** Header bar: start action (back / app icon), title, then end actions and action strip. */
@Composable
internal fun HeaderBar(header: HeaderSpec, extra: (@Composable RowScope.() -> Unit)? = null) {
    if (LocalCompact.current) {
        CompactHeaderBar(header, extra)
        return
    }
    val d = LocalCarDimens.current
    val inCard = LocalInCard.current
    val windowChrome = LocalSpatialWindowChrome.current
    val endInset = if (windowChrome.active) windowChrome.topEndInset else 0.dp
    Row(
        Modifier.fillMaxWidth().height(d.touchTarget + if (inCard) 8.dp else 20.dp)
            .padding(start = if (inCard) 8.dp else 16.dp, end = (if (inCard) 8.dp else 16.dp) + endInset),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (header.start != null) {
            ActionView(header.start, ActionLook.Header)
            Spacer(Modifier.width(8.dp))
        } else {
            Spacer(Modifier.width(if (inCard) 12.dp else 16.dp))
        }
        CarTextView(
            header.title,
            Modifier.weight(1f),
            style = if (inCard) MaterialTheme.typography.titleLarge else MaterialTheme.typography.headlineSmall,
            color = MaterialTheme.colorScheme.onSurface,
        )
        if (CarText.isNullOrEmpty(header.title)) Spacer(Modifier.weight(1f))
        extra?.invoke(this)
        if (header.end.isNotEmpty()) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                header.end.forEach { ActionView(it, ActionLook.Strip) }
            }
        }
    }
}

private fun isCompactIdentityHeader(header: HeaderSpec, appLabel: String): Boolean {
    val titleText = header.title?.plain()?.trim().orEmpty()
    val start = header.start
    val startIdentity = start == null || start.type == Action.TYPE_APP_ICON
    val titleIdentity = titleText.isEmpty() || titleText.equals(appLabel.trim(), ignoreCase = true)
    return startIdentity && titleIdentity && header.end.isEmpty()
}

/** Compact header: 48/48/52 min height, 8 dp padding, 16/18/20 sp single-line title, max 1 trailing action. */
@Composable
private fun CompactHeaderBar(header: HeaderSpec, extra: (@Composable RowScope.() -> Unit)?) {
    val host = LocalTemplateHost.current
    val tier = LocalCompactTier.current
    val m = compactDimens(tier)
    val windowChrome = LocalSpatialWindowChrome.current
    val endInset = if (windowChrome.active) windowChrome.topEndInset else 0.dp
    val identity = isCompactIdentityHeader(header, host.appLabel)
    if (identity && extra == null) return
    val titleSp = compactHeaderTitleSp(tier)
    val start = header.start?.takeUnless { it.type == Action.TYPE_APP_ICON }
    val trailing = header.end.firstOrNull()
    val trailingTitled = trailing != null && trailing.type != Action.TYPE_BACK && trailing.type != Action.TYPE_PAN &&
        trailing.type != Action.TYPE_MEDIA_PLAYBACK && trailing.type != Action.TYPE_APP_ICON &&
        !CarText.isNullOrEmpty(trailing.title)
    val showTitle = !identity && !CarText.isNullOrEmpty(header.title)
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val controlGap = 4.dp
        val startWidth = if (start != null) COMPACT_ACTION_DP.dp + controlGap else 0.dp
        val extraWidth = if (extra != null) COMPACT_ACTION_DP.dp + controlGap else 0.dp
        // Keep room for the single-line title before letting a titled trailing pill grow;
        // a titled pill still fits its icon + ellipsized label without clipping.
        val minTitle = if (showTitle) 64.dp else 0.dp
        val minTrailing = if (trailingTitled) 72.dp else COMPACT_ACTION_DP.dp
        val trailingMax = if (trailing != null && showTitle) {
            (maxWidth - m.headerPadding - endInset - m.headerPadding - startWidth - extraWidth - minTitle)
                .coerceIn(minTrailing, COMPACT_ACTION_MAX_DP.dp)
        } else {
            COMPACT_ACTION_MAX_DP.dp
        }
        Row(
            Modifier.fillMaxWidth().heightIn(min = m.headerMinHeight)
                .padding(start = m.headerPadding, end = m.headerPadding + endInset),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (start != null) {
                ActionView(start, ActionLook.Header)
                Spacer(Modifier.width(controlGap))
            }
            if (!identity) {
                CarTextView(
                    header.title,
                    Modifier.weight(1f),
                    style = MaterialTheme.typography.titleMedium.copy(
                        fontSize = titleSp.sp,
                        lineHeight = (titleSp + 4).sp,
                        fontWeight = FontWeight.SemiBold,
                    ),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                )
                if (CarText.isNullOrEmpty(header.title)) Spacer(Modifier.weight(1f))
            } else {
                Spacer(Modifier.weight(1f))
            }
            // Extra controls (e.g. content refresh) stay visible alongside the one end action.
            extra?.invoke(this)
            if (trailing != null) {
                if (extra != null) Spacer(Modifier.width(controlGap))
                ActionView(trailing, ActionLook.Strip, Modifier.widthIn(max = trailingMax))
            }
        }
    }
}

/** Centered spinner for isLoading templates and items. */
@Composable
internal fun LoadingBox(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        CircularProgressIndicator(Modifier.size(56.dp), color = MaterialTheme.colorScheme.primary, strokeWidth = 5.dp)
    }
}

/** Centered calm message, for empty lists and unsupported content. */
@Composable
internal fun EmptyMessage(text: CarText?, fallback: String, modifier: Modifier = Modifier, icon: ImageVector? = null) {
    val compact = LocalCompact.current
    Column(
        modifier.fillMaxSize().padding(if (compact) 16.dp else 32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (icon != null) {
            Icon(icon, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(if (compact) 32.dp else 48.dp))
            Spacer(Modifier.height(if (compact) 8.dp else 16.dp))
        }
        val style = if (compact) {
            MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp, lineHeight = 18.sp)
        } else MaterialTheme.typography.titleMedium
        if (CarText.isNullOrEmpty(text)) {
            Text(fallback, style = style, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
        } else {
            CarTextView(text, style = style, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 3, textAlign = TextAlign.Center)
        }
    }
}

/** A rounded tonal card, the basic surface of the car UI (same look as the dashboard cards). */
@Composable
internal fun CarCard(modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    val r = LocalCarDimens.current.cardRadius
    Box(modifier.clip(RoundedCornerShape(r)).background(MaterialTheme.colorScheme.surfaceContainer), content = content)
}

/** Horizontal padding of full-screen content, aligned with the header title. */
internal val ContentPadding = PaddingValues(start = 24.dp, end = 24.dp, bottom = 24.dp)
