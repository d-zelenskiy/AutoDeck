package dev.caraalink.carapp.fauto.notify

import android.text.format.DateUtils
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Reply
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.DoneAll
import androidx.compose.material.icons.rounded.Forum
import androidx.compose.material.icons.rounded.RecordVoiceOver
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.caraalink.R
import dev.caraalink.carapp.fauto.host.CarRuntime
import dev.caraalink.carapp.fauto.media.CircleButton
import dev.caraalink.carapp.fauto.media.Pill
import dev.caraalink.carapp.fauto.media.Placeholder
import dev.caraalink.carapp.fauto.ui.car.AppIcon
import dev.caraalink.carapp.fauto.ui.car.CarAppEntry
import dev.caraalink.carapp.fauto.ui.car.LocalSpatialSkin
import dev.caraalink.carapp.fauto.ui.car.LocalSpatialWindowChrome
import dev.caraalink.carapp.fauto.ui.car.SpatialBarAppIcon
import dev.caraalink.carapp.fauto.ui.car.SpatialBarBack
import dev.caraalink.carapp.fauto.ui.car.SpatialGlassSurface
import dev.caraalink.carapp.fauto.ui.car.SpatialInnerShape
import dev.caraalink.carapp.fauto.ui.car.SpatialOuterShape
import dev.caraalink.carapp.fauto.ui.car.SpatialScreenScaffold
import dev.caraalink.carapp.fauto.ui.car.spatialSheet
import dev.caraalink.carapp.fauto.ui.theme.LocalCarDimens
import dev.caraalink.carapp.templates.CarKeyboard
import dev.caraalink.carapp.templates.CarTextField
import dev.caraalink.carapp.templates.KeyboardMode
import dev.caraalink.carapp.templates.KeyboardSink
import dev.caraalink.ui.AppPermissions
import dev.caraalink.ui.theme.spatial.liquidGlass
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * A messaging app on the car screen, as Android Auto shows it: the conversations of its
 * notifications, read aloud, marked as read, or answered with the car keyboard when parked.
 * Message text is hidden while driving; it is read aloud instead.
 *
 * Only [MessagingHost]'s two members are used, so this binds to any runtime that can provide
 * back handling and a notice.
 */
@Composable
internal fun MessagingScreen(
    app: CarAppEntry,
    driving: Boolean,
    host: MessagingHost,
    modifier: Modifier = Modifier,
    onExit: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    LaunchedEffect(Unit) { CarNotificationListener.rebind(context) }
    val changes by CarNotificationListener.changes.collectAsState()
    LaunchedEffect(changes) {
        if (CarNotificationListener.accessGranted(context) && CarNotificationListener.instance == null) {
            CarNotificationListener.rebind(context)
        }
    }
    val listener = CarNotificationListener.instance
    val conversations by produceState<List<Conversation>?>(null, changes, app.packageName, listener) {
        value = listener?.let { l -> withContext(Dispatchers.IO) { l.conversations(app.packageName) } }
    }
    var openKey by remember(app.id) { mutableStateOf<String?>(null) }
    var replying by remember(app.id) { mutableStateOf(false) }
    val open = conversations?.firstOrNull { it.key == openKey }

    // The car keyboard is for parked use only.
    LaunchedEffect(driving) { if (driving) replying = false }
    // The open conversation went away (read on the phone, or marked as read): back to the list.
    LaunchedEffect(conversations, openKey) { if (openKey != null && conversations != null && open == null) { openKey = null; replying = false } }
    DisposableEffect(app.id) {
        val back: () -> Boolean = {
            when {
                replying -> { replying = false; true }
                openKey != null -> { openKey = null; true }
                else -> false
            }
        }
        host.screenBack = back
        // The next screen installs its own handler before this one fades out: leave that one alone.
        onDispose { if (host.screenBack === back) host.screenBack = null }
    }

    val skin = LocalSpatialSkin.current
    val chrome = LocalSpatialWindowChrome.current
    val backAction: (() -> Unit)? = if (open != null) ({ if (replying) replying = false else openKey = null }) else null
    val body: @Composable () -> Unit = {
        Box(Modifier.fillMaxSize()) {
            when {
                !CarNotificationListener.accessGranted(context) ->
                    Placeholder(
                        stringResource(R.string.msg_no_access), loading = false, icon = Icons.Rounded.Forum,
                        action = {
                            Pill(
                                stringResource(R.string.permission_open_notification_access), selected = true,
                                onClick = { AppPermissions.openNotificationAccess(context) },
                            )
                        },
                    )
                // Access granted, listener not bound (yet): nothing to show, it reconnects.
                listener == null -> Placeholder(stringResource(R.string.msg_listener_not_ready), loading = false, icon = Icons.Rounded.Forum)
                conversations == null -> Placeholder(stringResource(R.string.common_loading), loading = true)
                open != null && replying -> ReplyView(open, onSent = { ok ->
                    replying = false
                    host.notice(open.title, if (ok) context.getString(R.string.msg_reply_sent) else context.getString(R.string.msg_reply_rejected, app.label))
                }, onCancel = { replying = false })
                open != null -> ConversationView(open, driving, onReply = { replying = true }, onMarkedRead = { openKey = null })
                conversations!!.isEmpty() -> Placeholder(stringResource(R.string.msg_no_new_messages, app.label), loading = false, icon = Icons.Rounded.Forum)
                else -> ConversationList(conversations!!, app, driving) { openKey = it.key }
            }
        }
    }
    if (skin != null) {
        val leading: @Composable () -> Unit = when {
            backAction != null -> { { SpatialBarBack(skin, stringResource(R.string.common_back), backAction) } }
            chrome.active || onExit == null -> { { SpatialBarAppIcon(app) } }
            else -> { { SpatialBarBack(skin, stringResource(R.string.common_back)) { onExit() } } }
        }
        SpatialScreenScaffold(
            skin = skin,
            modifier = modifier,
            leading = leading,
            title = open?.title ?: app.label,
            content = { body() },
        )
    } else {
        Column(modifier.background(MaterialTheme.colorScheme.background)) {
            TopBar(app, open?.title, onBack = backAction)
            Box(Modifier.weight(1f).fillMaxWidth()) { body() }
        }
    }
}

/**
 * Entry point for the ported F-Auto runtime (`dev.caraalink.carapp.fauto.host.CarRuntime`),
 * which already exposes `screenBack` and `notice(title, text)`.
 */
@Composable
internal fun MessagingScreen(
    app: CarAppEntry,
    driving: Boolean,
    runtime: CarRuntime,
    modifier: Modifier = Modifier,
    onExit: (() -> Unit)? = null,
) {
    val host = remember(runtime) {
        object : MessagingHost {
            override var screenBack: (() -> Boolean)?
                get() = runtime.screenBack
                set(value) { runtime.screenBack = value }
            override fun notice(title: String, text: String) = runtime.notice(title, text)
        }
    }
    MessagingScreen(app, driving, host, modifier, onExit)
}

@Composable
private fun TopBar(app: CarAppEntry, title: String?, onBack: (() -> Unit)?) {
    val d = LocalCarDimens.current
    val skin = LocalSpatialSkin.current
    val chrome = LocalSpatialWindowChrome.current
    val content: @Composable RowScope.() -> Unit = {
        if (onBack != null) CircleButton(Icons.AutoMirrored.Rounded.ArrowBack, stringResource(R.string.common_back), onClick = onBack)
        else Box(Modifier.size(d.touchTarget), contentAlignment = Alignment.Center) { AppIcon(app, 48) }
        Spacer(Modifier.width(12.dp))
        Text(title ?: app.label, style = MaterialTheme.typography.headlineSmall,
            color = if (skin != null) skin.tokens.ink else Color.Unspecified,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
    if (skin != null) {
        Box(
            Modifier.fillMaxWidth().height(d.touchTarget + 16.dp)
                .padding(start = 12.dp, end = 12.dp + (if (chrome.active) chrome.topEndInset else 0.dp), top = 8.dp),
        ) {
            Row(
                Modifier.fillMaxWidth().height(84.dp)
                    .liquidGlass(skin.tokens, SpatialOuterShape, skin.map, fill = skin.tokens.fill, drawShadow = false)
                    .padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                content = content,
            )
        }
    } else {
        Row(
            Modifier.fillMaxWidth().height(d.touchTarget + 16.dp).padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            content = content,
        )
    }
}

@Composable
private fun ConversationList(list: List<Conversation>, app: CarAppEntry, driving: Boolean, onOpen: (Conversation) -> Unit) {
    val skin = LocalSpatialSkin.current
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = if (skin != null) Arrangement.spacedBy(8.dp) else Arrangement.Top,
    ) {
        items(list, key = { it.key }) { c ->
            val content: @Composable RowScope.() -> Unit = {
                Avatar(c, app)
                Spacer(Modifier.width(16.dp))
                Column(Modifier.weight(1f)) {
                    Text(c.title, style = MaterialTheme.typography.titleMedium,
                        color = skin?.tokens?.ink ?: Color.Unspecified,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    val preview = if (driving) messageCount(c.messages.size) else c.messages.last().text
                    Text(preview, style = MaterialTheme.typography.bodyMedium,
                        color = skin?.tokens?.inkSecondary ?: MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Spacer(Modifier.width(12.dp))
                Text(ago(c.timeMs), style = MaterialTheme.typography.bodySmall,
                    color = skin?.tokens?.inkSecondary ?: MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (skin != null) {
                SpatialGlassSurface(
                    skin = skin,
                    modifier = Modifier.fillMaxWidth(),
                    shape = SpatialInnerShape,
                    fill = skin.tokens.fill,
                    onClick = { onOpen(c) },
                    pressScale = 0.95f,
                    drawShadow = false,
                ) {
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = LocalCarDimens.current.touchTarget)
                            .padding(horizontal = 8.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        content = content,
                    )
                }
            } else {
                Row(
                    Modifier.fillMaxWidth().heightIn(min = LocalCarDimens.current.touchTarget).clip(RoundedCornerShape(20.dp))
                        .clickable { onOpen(c) }.padding(horizontal = 8.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    content = content,
                )
            }
        }
    }
}

@Composable
private fun ConversationView(c: Conversation, driving: Boolean, onReply: () -> Unit, onMarkedRead: () -> Unit) {
    val listener = CarNotificationListener.instance
    val skin = LocalSpatialSkin.current
    Column(Modifier.fillMaxSize().padding(horizontal = 24.dp)) {
        val paneModifier = Modifier.weight(1f).fillMaxWidth()
        val paneContent: @Composable () -> Unit = {
            if (driving) {
                Placeholder(stringResource(R.string.msg_reading_aloud_hint, messageCount(c.messages.size)), loading = false, icon = Icons.Rounded.RecordVoiceOver)
            } else {
                LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp), contentPadding = PaddingValues(vertical = 8.dp)) {
                    items(c.messages) { m ->
                        val bubbleModifier = if (skin != null) {
                            Modifier.liquidGlass(skin.tokens, SpatialInnerShape, skin.map, fill = skin.tokens.chipFill, drawShadow = false)
                                .padding(16.dp)
                        } else {
                            Modifier.clip(RoundedCornerShape(20.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh).padding(16.dp)
                        }
                        Column(bubbleModifier) {
                            if (m.sender.isNotEmpty() && m.sender != c.title) {
                                Text(m.sender, style = MaterialTheme.typography.labelLarge,
                                    color = skin?.tokens?.accent ?: MaterialTheme.colorScheme.primary)
                            }
                            Text(m.text, style = MaterialTheme.typography.bodyLarge,
                                color = skin?.tokens?.ink ?: Color.Unspecified)
                        }
                    }
                }
            }
        }
        if (skin != null) {
            Box(paneModifier) {
                Box(
                    Modifier.matchParentSize().liquidGlass(
                        tokens = skin.tokens,
                        shape = SpatialOuterShape,
                        backdrop = skin.map,
                        fill = skin.tokens.orbiterFill,
                        onClick = null,
                    ),
                )
                Box(Modifier.fillMaxSize().padding(16.dp)) { paneContent() }
            }
        } else {
            Box(paneModifier) { paneContent() }
        }
        Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Pill(stringResource(R.string.msg_action_read_aloud), selected = true, icon = Icons.Rounded.RecordVoiceOver, onClick = { listener?.readAloud(c) })
            c.markRead?.let { pi -> Pill(stringResource(R.string.msg_action_mark_read), selected = false, icon = Icons.Rounded.DoneAll, onClick = { runCatching { pi.send() }; onMarkedRead() }) }
            if (c.canReply && !driving) Pill(stringResource(R.string.msg_action_reply), selected = false, icon = Icons.AutoMirrored.Rounded.Reply, onClick = onReply)
        }
    }
}

@Composable
private fun ReplyView(c: Conversation, onSent: (Boolean) -> Unit, onCancel: () -> Unit) {
    var draft by remember(c.key) { mutableStateOf("") }
    val skin = LocalSpatialSkin.current
    val sink = remember(c.key) {
        object : KeyboardSink {
            override fun type(text: String) { draft += text }
            override fun backspace() { draft = draft.dropLast(1) }
            override fun submit() {
                if (draft.isBlank()) return
                onSent(CarNotificationListener.instance?.reply(c, draft.trim()) == true)
            }
            override fun hide() = onCancel()
        }
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val keyH = ((maxHeight - 76.dp - 50.dp) / 4).coerceIn(34.dp, 58.dp)
        val columnModifier = if (skin != null) {
            Modifier.fillMaxSize().padding(horizontal = 24.dp).spatialSheet(skin)
        } else {
            Modifier.fillMaxSize().padding(horizontal = 24.dp)
        }
        Column(columnModifier) {
            CarTextField(draft, stringResource(R.string.msg_reply_hint, c.title), editing = true, onFocus = {}, onClear = { draft = "" }, leadingIcon = null)
            Spacer(Modifier.weight(1f))
            CarKeyboard(KeyboardMode.Text, sink, Icons.AutoMirrored.Rounded.Send, Modifier.padding(bottom = 8.dp), keyHeight = keyH)
        }
    }
}

@Composable
private fun Avatar(c: Conversation, app: CarAppEntry) {
    val icon = c.icon
    if (icon != null) Image(icon.asImageBitmap(), null, Modifier.size(56.dp).clip(CircleShape))
    else if (LocalSpatialSkin.current != null) {
        Box(
            Modifier.size(56.dp).clip(CircleShape).background(MaterialTheme.colorScheme.secondaryContainer),
            contentAlignment = Alignment.Center,
        ) { AppIcon(app, 48) }
    } else {
        Box(Modifier.size(56.dp), contentAlignment = Alignment.Center) { AppIcon(app, 48) }
    }
}

@Composable
private fun messageCount(n: Int) = if (n == 1) stringResource(R.string.msg_message_count_one) else stringResource(R.string.msg_message_count_many, n)

private fun ago(timeMs: Long): String =
    DateUtils.getRelativeTimeSpanString(timeMs, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS, DateUtils.FORMAT_ABBREV_RELATIVE).toString()
