package dev.caraalink.carapp.fauto.ui.car

import android.text.format.DateUtils
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ClearAll
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Notifications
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.caraalink.R
import dev.caraalink.carapp.fauto.media.Pill
import dev.caraalink.carapp.fauto.ui.car.spatialPill
import kotlinx.coroutines.delay
import dev.caraalink.carapp.fauto.media.Placeholder
import dev.caraalink.carapp.fauto.notify.CarNotificationListener
import dev.caraalink.ui.AppPermissions
import dev.caraalink.ui.theme.spatial.liquidGlass

/** The notification centre: the latest messages, newest first, with their actions. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun NotificationsScreen(ui: CarUiState, modifier: Modifier, onBack: (() -> Unit)? = null) {
    LaunchedEffect(Unit) { ui.unseen = 0 }
    val context = LocalContext.current
    val changes by CarNotificationListener.changes.collectAsState()
    LaunchedEffect(Unit) { CarNotificationListener.rebind(context) }
    LaunchedEffect(changes) {
        if (CarNotificationListener.accessGranted(context) && CarNotificationListener.instance == null) {
            CarNotificationListener.rebind(context)
        }
    }
    val driving = ui.drivingRestricted
    val skin = LocalSpatialSkin.current
    val chrome = LocalSpatialWindowChrome.current
    val palette = remember(ui.shellStyle, ui.night, skin != null) {
        val p = paletteFor(ui.shellStyle, ui.night)
        if (skin != null) p else p.forClassic()
    }
    val rootModifier = if (skin != null) modifier else modifier.background(palette.bg)
    // Key-triggered focus restoration: when a close button is activated by the rotary controller or
    // D-pad, focus moves to the neighbouring card's close button after this one is removed.
    var focusedDismissKey by remember { mutableStateOf<String?>(null) }
    var pendingFocusKey by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(pendingFocusKey) {
        if (pendingFocusKey != null) {
            delay(500)
            if (pendingFocusKey != null) pendingFocusKey = null
        }
    }
    val dismiss: (CarNotice) -> Unit = { n ->
        val index = ui.history.indexOfFirst { it.key == n.key }
        if (index >= 0) {
            val nextKey = if (focusedDismissKey == n.key) {
                ui.history.getOrNull(index + 1)?.key ?: ui.history.getOrNull(index - 1)?.key
            } else {
                null
            }
            ui.history.removeAt(index)
            if (focusedDismissKey == n.key) {
                focusedDismissKey = null
                pendingFocusKey = nextKey
            }
        }
    }
    val accessGranted = CarNotificationListener.accessGranted(context)
    val clearAll: () -> Unit = {
        focusedDismissKey = null
        pendingFocusKey = null
        ui.history.clear()
    }
    val placeholderAccess: @Composable (Modifier) -> Unit = { m ->
        Placeholder(
            stringResource(R.string.notif_no_access), loading = false, icon = Icons.Rounded.Notifications,
            modifier = m,
            action = {
                Pill(
                    stringResource(R.string.permission_open_notification_access), selected = true,
                    onClick = { AppPermissions.openNotificationAccess(context) },
                )
            },
        )
    }
    val emptyPlaceholder: @Composable (Modifier) -> Unit = { m ->
        Placeholder(stringResource(R.string.notif_empty), loading = false, icon = Icons.Rounded.Notifications, modifier = m)
    }
    val notificationList: @Composable (Modifier) -> Unit = { m ->
        LazyColumn(
            m,
            contentPadding = PaddingValues(horizontal = 24.dp, vertical = if (skin != null) 8.dp else 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (skin == null) {
                item {
                    Row(
                        Modifier.padding(end = if (chrome.active) chrome.topEndInset else 0.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(stringResource(R.string.notif_title), style = MaterialTheme.typography.headlineSmall,
                            color = Color.Unspecified, modifier = Modifier.weight(1f))
                        Pill(stringResource(R.string.notif_clear_all), selected = false, onClick = clearAll)
                    }
                }
            }
            items(ui.history, key = { it.key }) { n ->
                val dismissFocus = remember(n.key) { FocusRequester() }
                NotificationCard(
                    n, driving, palette,
                    dismissFocus = dismissFocus,
                    requestDismissFocus = pendingFocusKey == n.key,
                    onDismissFocusRequested = { if (pendingFocusKey == n.key) pendingFocusKey = null },
                    onDismissFocusChanged = { focused ->
                        if (focused) {
                            if (CarFocusVisibility.keyInput) focusedDismissKey = n.key
                        } else if (focusedDismissKey == n.key) {
                            focusedDismissKey = null
                        }
                    },
                    onDismiss = { dismiss(n) },
                )
            }
        }
    }
    if (skin == null) {
        if (!accessGranted) {
            placeholderAccess(rootModifier)
            return
        }
        if (ui.history.isEmpty()) {
            emptyPlaceholder(rootModifier)
            return
        }
        notificationList(rootModifier)
        return
    }
    val spatialSkin = skin
    val notifApp = ui.apps.firstOrNull { it.kind == CarAppKind.NOTIFICATIONS }
    val leading: @Composable () -> Unit = when {
        chrome.active || onBack == null -> {
            {
                if (notifApp != null) {
                    SpatialBarAppIcon(notifApp)
                } else {
                    Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                        Icon(Icons.Rounded.Notifications, null, tint = spatialSkin.tokens.ink, modifier = Modifier.size(40.dp))
                    }
                }
            }
        }
        else -> { { SpatialBarBack(spatialSkin, stringResource(R.string.common_back)) { onBack() } } }
    }
    BoxWithConstraints(modifier) {
        val wide = maxWidth >= 436.dp
        val hasItems = accessGranted && ui.history.isNotEmpty()
        SpatialScreenScaffold(
            skin = spatialSkin,
            modifier = Modifier.fillMaxSize(),
            leading = leading,
            title = stringResource(R.string.notif_title),
            primary = if (!wide && hasItems) {
                SpatialBarAction(
                    icon = Icons.Rounded.ClearAll,
                    label = stringResource(R.string.notif_clear_all),
                    onClick = clearAll,
                )
            } else {
                null
            },
            accentChip = if (wide && hasItems) {
                {
                    Box(
                        Modifier.height(56.dp).spatialPill(spatialSkin, selected = false, onClick = clearAll)
                            .padding(horizontal = 14.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            stringResource(R.string.notif_clear_all),
                            color = spatialSkin.tokens.ink,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            } else {
                null
            },
            accentChipWidth = 160.dp,
            content = {
                when {
                    !accessGranted -> placeholderAccess(Modifier.fillMaxSize())
                    ui.history.isEmpty() -> emptyPlaceholder(Modifier.fillMaxSize())
                    else -> notificationList(Modifier.fillMaxSize())
                }
            },
        )
    }
}

/** One notification in the centre: source app bar, title/preview, and actions. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NotificationCard(
    n: CarNotice,
    driving: Boolean,
    palette: HybridPalette,
    dismissFocus: FocusRequester,
    requestDismissFocus: Boolean,
    onDismissFocusRequested: () -> Unit,
    onDismissFocusChanged: (Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    val skin = LocalSpatialSkin.current
    val shape = if (skin != null) SpatialOuterShape else RoundedCornerShape(24.dp)
    val dismissInteraction = remember { MutableInteractionSource() }
    val time = DateUtils.getRelativeTimeSpanString(
        n.timeMs, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS, DateUtils.FORMAT_ABBREV_RELATIVE,
    ).toString()
    val hasSource = n.sourceLabel.isNotBlank() || n.sourceIcon != null
    val sourceLabel = when {
        n.sourceLabel.isNotBlank() -> n.sourceLabel
        n.sourceIcon != null -> stringResource(R.string.notif_unknown_app)
        else -> ""
    }
    LaunchedEffect(requestDismissFocus) {
        if (requestDismissFocus) {
            runCatching { dismissFocus.requestFocus() }
            onDismissFocusRequested()
        }
    }
    val cardModifier = if (skin != null) {
        Modifier.fillMaxWidth()
            .liquidGlass(skin.tokens, shape, skin.map, fill = skin.tokens.fill, onClick = null)
            .padding(start = 16.dp, end = 12.dp, top = 8.dp, bottom = 16.dp)
    } else {
        Modifier.fillMaxWidth()
            .clip(shape)
            .background(palette.card)
            .border(1.dp, palette.line, shape)
            .padding(start = 16.dp, end = 12.dp, top = 8.dp, bottom = 16.dp)
    }
    Column(cardModifier) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (hasSource) {
                if (n.sourceIcon != null) {
                    Image(
                        n.sourceIcon.asImageBitmap(), null,
                        Modifier.size(20.dp).clip(RoundedCornerShape(5.dp)),
                        contentScale = ContentScale.Crop,
                    )
                } else {
                    Box(
                        Modifier.size(20.dp).clip(RoundedCornerShape(5.dp)).background(palette.card2),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Rounded.Notifications, null, tint = palette.muted, modifier = Modifier.size(14.dp))
                    }
                }
                Spacer(Modifier.width(6.dp))
                Text(
                    sourceLabel,
                    style = MaterialTheme.typography.labelMedium,
                    color = palette.muted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            } else {
                Spacer(Modifier.weight(1f))
            }
            Text(
                time,
                style = MaterialTheme.typography.bodySmall,
                color = palette.muted,
                maxLines = 1,
                softWrap = false,
            )
            Spacer(Modifier.width(8.dp))
            val dismissClick = if (skin != null) {
                Modifier.clickable(
                    interactionSource = dismissInteraction,
                    indication = null,
                    role = Role.Button,
                    onClick = onDismiss,
                )
            } else {
                Modifier.clickable(role = Role.Button, onClick = onDismiss)
            }
            Box(
                Modifier.size(48.dp)
                    .clip(CircleShape)
                    .carFocusHighlight(CircleShape)
                    .focusRequester(dismissFocus)
                    .onFocusChanged { onDismissFocusChanged(it.isFocused) }
                    .then(dismissClick),
                contentAlignment = Alignment.Center,
            ) {
                if (skin != null) {
                    Box(
                        Modifier.size(40.dp)
                            .liquidGlass(
                                tokens = skin.tokens,
                                shape = CircleShape,
                                backdrop = skin.map,
                                fill = skin.tokens.chipFill,
                                pressScale = 0.95f,
                                drawShadow = false,
                                sharedInteractionSource = dismissInteraction,
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            Icons.Rounded.Close,
                            contentDescription = stringResource(R.string.notif_dismiss),
                            tint = skin.tokens.inkSecondary,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                } else {
                    Box(
                        Modifier.size(40.dp)
                            .clip(CircleShape)
                            .background(palette.card2)
                            .border(1.dp, palette.line, CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            Icons.Rounded.Close,
                            contentDescription = stringResource(R.string.notif_dismiss),
                            tint = palette.muted,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        Column(Modifier.fillMaxWidth()) {
            if (n.title.isNotBlank() && n.title != n.sourceLabel) {
                Text(
                    n.title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Medium,
                    color = palette.text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            // While driving the text stays hidden: it can be read aloud.
            Text(
                if (driving && n.message) stringResource(R.string.notif_new_message_placeholder) else n.text,
                style = MaterialTheme.typography.bodyMedium,
                color = palette.muted,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (n.actions.isNotEmpty()) {
            FlowRow(
                Modifier.fillMaxWidth().padding(top = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                n.actions.forEach { (label, act) -> Pill(label, selected = false, onClick = act) }
            }
        }
    }
}

/** The bell next to the clock, with the number of unseen notifications. */
@Composable
internal fun NotificationBell(ui: CarUiState, onClick: () -> Unit) {
    Box(Modifier.size(40.dp).clip(CircleShape).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
        Icon(Icons.Rounded.Notifications, stringResource(R.string.notif_title), tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(22.dp))
        if (ui.unseen > 0) {
            Box(Modifier.align(Alignment.TopEnd).size(18.dp).clip(CircleShape).background(MaterialTheme.colorScheme.error),
                contentAlignment = Alignment.Center) {
                Text(if (ui.unseen > 9) stringResource(R.string.notif_unseen_overflow) else "${ui.unseen}", color = Color.White, fontSize = 10.sp)
            }
        }
    }
}
