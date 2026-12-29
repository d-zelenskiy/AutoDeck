package dev.caraalink.carapp.fauto.ui.car

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.CallLog
import android.provider.ContactsContract
import android.telephony.TelephonyManager
import android.text.format.DateUtils
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.material.icons.automirrored.rounded.Backspace
import androidx.compose.material.icons.automirrored.rounded.CallMade
import androidx.compose.material.icons.automirrored.rounded.CallMissed
import androidx.compose.material.icons.automirrored.rounded.CallReceived
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.CallEnd
import androidx.compose.material.icons.rounded.Dialpad
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import dev.caraalink.MainActivity
import dev.caraalink.R
import dev.caraalink.carapp.fauto.car.Calls
import dev.caraalink.carapp.fauto.host.CarRuntime
import dev.caraalink.carapp.fauto.ui.theme.LocalCarDimens
import dev.caraalink.ui.theme.spatial.liquidGlass

/** One number to call: a recent call or a contact. */
private class Callee(val name: String, val number: String, val detail: String, val type: Int = 0)

private enum class PhoneTab(val labelRes: Int) { RECENTS(R.string.phone_tab_recents), CONTACTS(R.string.phone_tab_contacts), KEYPAD(R.string.phone_tab_keypad) }

/** Shared Spatial bar leading: window root shows the phone app icon, fullscreen/nested shows back. */
@Composable
private fun PhoneBarLeading(
    skin: SpatialSkin,
    app: CarAppEntry?,
    window: Boolean,
    onBack: () -> Unit,
) {
    if (window) {
        if (app != null) {
            SpatialBarAppIcon(app)
        } else {
            Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                Icon(Icons.Rounded.Call, null, tint = skin.tokens.ink, modifier = Modifier.size(44.dp))
            }
        }
    } else {
        SpatialBarBack(skin, stringResource(R.string.common_back), onBack)
    }
}

private val PERMISSIONS = listOf(Manifest.permission.CALL_PHONE, Manifest.permission.ANSWER_PHONE_CALLS,
    Manifest.permission.READ_CALL_LOG, Manifest.permission.READ_CONTACTS, Manifest.permission.READ_PHONE_STATE)

private fun Context.hasPhonePermissions() =
    PERMISSIONS.all { checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }

/**
 * Calls from the car, like Android Auto's phone app: recent calls, favourite contacts and a
 * keypad (parked only). Calls are placed by Android's telephony, so their sound goes through the
 * car's Bluetooth hands-free link as usual.
 *
 * [duskLayout] shows a row of favourite contacts over a two-column recents grid — matching
 * `CarUI/dusk-8in.html`'s Phone screen — instead of the Classic layout's tabs. That mockup drops
 * the keypad tab entirely (favourites cover dialling a known contact); a small keypad button next
 * to "Recents" keeps dialling an arbitrary number reachable without it, while parked.
 */
@Composable
internal fun PhoneScreen(runtime: CarRuntime, modifier: Modifier, duskLayout: Boolean = false) {
    val context = LocalContext.current
    val driving = runtime.ui.drivingRestricted
    var phonePermissions by remember { mutableStateOf(context.hasPhonePermissions()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(2_000)
            phonePermissions = context.hasPhonePermissions()
        }
    }
    val skin = LocalSpatialSkin.current
    val chrome = LocalSpatialWindowChrome.current
    val phoneApp = runtime.ui.apps.firstOrNull { it.kind == CarAppKind.PHONE }
    val phoneTitle = phoneApp?.label ?: stringResource(R.string.setup_app_entry_phone)
    if (!phonePermissions) {
        val allowAction: @Composable () -> Unit = {
            CarPill(stringResource(R.string.permission_allow_on_phone), selected = true, onClick = {
                runCatching {
                    context.startActivity(
                        Intent(context, MainActivity::class.java)
                            .putExtra(MainActivity.EXTRA_REQUEST_PERMISSIONS, true)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    )
                }
            })
        }
        if (skin != null) {
            SpatialScreenScaffold(
                skin = skin,
                modifier = modifier,
                leading = { PhoneBarLeading(skin, phoneApp, chrome.active) { runtime.back() } },
                title = phoneTitle,
                content = {
                    FautoPlaceholder(
                        stringResource(R.string.phone_permissions_placeholder), loading = false,
                        icon = Icons.Rounded.Call,
                        modifier = Modifier.fillMaxSize(),
                        action = allowAction,
                    )
                },
            )
        } else {
            FautoPlaceholder(
                stringResource(R.string.phone_permissions_placeholder), loading = false,
                icon = Icons.Rounded.Call,
                modifier = modifier.background(MaterialTheme.colorScheme.background),
                action = allowAction,
            )
        }
        return
    }
    var tab by remember { mutableStateOf(PhoneTab.RECENTS) }
    var reload by remember { mutableIntStateOf(0) }
    // While a call is on, show it with a hang-up button; poll: no listener survives the screen anyway.
    val inCall by produceState(false) {
        while (true) { value = Calls.state(context) != TelephonyManager.CALL_STATE_IDLE; delay(1_500) }
    }
    LaunchedEffect(inCall) { if (!inCall) reload++ }
    val callingTitle = context.getString(R.string.phone_notice_calling_title)
    val call: (Callee) -> Unit = { c ->
        // An empty tel: places no call; it would only show a "Calling" banner with no name.
        if (c.number.isNotBlank()) {
            Calls.place(context, c.number)
            runtime.notice(callingTitle, c.name.ifBlank { c.number })
        }
    }

    val rootModifier = if (skin != null) modifier else modifier.background(MaterialTheme.colorScheme.background)
    if (duskLayout) {
        var showKeypad by remember { mutableStateOf(false) }
        val duskBody: @Composable () -> Unit = {
            Column(Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 16.dp)) {
                if (inCall && Calls.canEnd) InCallCard { Calls.end(context) }
                if (showKeypad && !driving) {
                    Row(Modifier.fillMaxWidth().padding(bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.phone_tab_keypad), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                        CarPill(stringResource(R.string.phone_tab_recents), selected = false, onClick = { showKeypad = false })
                    }
                    Box(Modifier.weight(1f).fillMaxWidth()) { Keypad { number -> call(Callee("", number, "")) } }
                } else {
                    val contacts by produceState<List<Callee>?>(null, reload) { value = withContext(Dispatchers.IO) { contacts(context) } }
                    val recents by produceState<List<Callee>?>(null, reload) { value = withContext(Dispatchers.IO) { recents(context) } }
                    DuskFavoritesRow(contacts, call)
                    Row(Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.phone_tab_recents), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
                        if (!driving) {
                            Box(Modifier.size(LocalCarDimens.current.touchTarget).clip(CircleShape).clickable { showKeypad = true }, contentAlignment = Alignment.Center) {
                                Icon(Icons.Rounded.Dialpad, stringResource(R.string.phone_tab_keypad), tint = MaterialTheme.colorScheme.primary)
                            }
                        }
                    }
                    Box(Modifier.weight(1f).fillMaxWidth()) { CalleeGrid(recents, stringResource(R.string.phone_no_recent_calls), call) }
                }
            }
        }
        if (skin != null) {
            SpatialScreenScaffold(
                skin = skin,
                modifier = modifier,
                leading = {
                    PhoneBarLeading(skin, phoneApp, chrome.active) {
                        if (showKeypad) showKeypad = false else runtime.back()
                    }
                },
                title = if (showKeypad) stringResource(R.string.phone_tab_keypad) else phoneTitle,
                content = { duskBody() },
            )
        } else {
            Box(rootModifier) { duskBody() }
        }
        return
    }

    val activeTab = if (driving && tab == PhoneTab.KEYPAD) PhoneTab.RECENTS else tab
    if (skin != null) {
        val keypad = activeTab == PhoneTab.KEYPAD
        val leading: @Composable () -> Unit = if (keypad) {
            { SpatialBarBack(skin, stringResource(R.string.common_back)) { tab = PhoneTab.RECENTS } }
        } else {
            { PhoneBarLeading(skin, phoneApp, chrome.active) { runtime.back() } }
        }
        val barTabs: (@Composable RowScope.() -> Unit)? = if (!keypad) {
            {
                PhoneTab.entries.forEach { t ->
                    if (t != PhoneTab.KEYPAD || !driving) {
                        SpatialBarTab(
                            skin = skin,
                            label = stringResource(t.labelRes),
                            selected = activeTab == t,
                            onClick = { tab = t },
                        )
                    }
                }
            }
        } else {
            null
        }
        SpatialScreenScaffold(
            skin = skin,
            modifier = rootModifier,
            leading = leading,
            title = if (keypad) stringResource(R.string.phone_tab_keypad) else null,
            tabs = barTabs,
            content = {
                Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
                    if (inCall && Calls.canEnd) InCallCard { Calls.end(context) }
                    Box(Modifier.weight(1f).fillMaxWidth()) {
                        when (activeTab) {
                            PhoneTab.RECENTS -> {
                                val recents by produceState<List<Callee>?>(null, reload) { value = withContext(Dispatchers.IO) { recents(context) } }
                                CalleeList(recents, stringResource(R.string.phone_no_recent_calls), call)
                            }
                            PhoneTab.CONTACTS -> {
                                val contacts by produceState<List<Callee>?>(null, reload) { value = withContext(Dispatchers.IO) { contacts(context) } }
                                CalleeList(contacts, stringResource(R.string.phone_no_contacts), call)
                            }
                            PhoneTab.KEYPAD -> Keypad { number -> call(Callee("", number, "")) }
                        }
                    }
                }
            },
        )
        return
    }
    val tabsScroll = if (chrome.active) Modifier.horizontalScroll(rememberScrollState()) else Modifier
    val tabsEnd = if (chrome.active) chrome.topEndInset else 0.dp
    Column(rootModifier.padding(horizontal = 24.dp)) {
        Row(
            Modifier.fillMaxWidth().then(tabsScroll)
                .padding(start = 0.dp, top = 16.dp, end = tabsEnd, bottom = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            PhoneTab.entries.forEach { t ->
                if (t != PhoneTab.KEYPAD || !driving) CarPill(stringResource(t.labelRes), selected = activeTab == t, onClick = { tab = t })
            }
        }
        if (inCall && Calls.canEnd) InCallCard { Calls.end(context) }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when (activeTab) {
                PhoneTab.RECENTS -> {
                    val recents by produceState<List<Callee>?>(null, reload) { value = withContext(Dispatchers.IO) { recents(context) } }
                    CalleeList(recents, stringResource(R.string.phone_no_recent_calls), call)
                }
                PhoneTab.CONTACTS -> {
                    val contacts by produceState<List<Callee>?>(null, reload) { value = withContext(Dispatchers.IO) { contacts(context) } }
                    CalleeList(contacts, stringResource(R.string.phone_no_contacts), call)
                }
                PhoneTab.KEYPAD -> Keypad { number -> call(Callee("", number, "")) }
            }
        }
    }
}

/** A row of favourite (starred) contacts as round avatars — the Dusk layout's top section, like `dusk-8in.html`'s Favorites row. */
@Composable
private fun DuskFavoritesRow(contacts: List<Callee>?, onCall: (Callee) -> Unit) {
    if (contacts.isNullOrEmpty()) return
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(bottom = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        contacts.take(8).forEach { c ->
            Column(
                Modifier.width(76.dp).clip(RoundedCornerShape(16.dp)).clickable { onCall(c) },
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(Modifier.size(68.dp).clip(CircleShape).background(MaterialTheme.colorScheme.secondaryContainer), contentAlignment = Alignment.Center) {
                    Text(c.name.ifBlank { c.number }.take(1).uppercase(), style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSecondaryContainer)
                }
                Spacer(Modifier.height(8.dp))
                Text(c.name.ifBlank { c.number }, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/** Two calls per row, like `dusk-8in.html`'s Recents grid — reuses [CalleeRow] in pairs instead of [CalleeList]'s single column. */
@Composable
private fun CalleeGrid(list: List<Callee>?, empty: String, onCall: (Callee) -> Unit) {
    val skin = LocalSpatialSkin.current
    when {
        list == null -> FautoPlaceholder(stringResource(R.string.common_loading), loading = true)
        list.isEmpty() -> FautoPlaceholder(empty, loading = false, icon = Icons.Rounded.Person)
        else -> LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(if (skin != null) 8.dp else 4.dp),
        ) {
            items(list.chunked(2)) { pair ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    pair.forEach { c -> CalleeRow(c, Modifier.weight(1f), onCall) }
                    if (pair.size < 2) Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun InCallCard(onHangUp: () -> Unit) {
    val skin = LocalSpatialSkin.current
    if (skin != null) {
        Row(
            Modifier.fillMaxWidth().padding(bottom = 12.dp)
                .liquidGlass(skin.tokens, SpatialOuterShape, skin.map, fill = skin.tokens.navCardFill)
                .padding(horizontal = 20.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Rounded.Call, null, tint = skin.tokens.ink)
            Spacer(Modifier.width(14.dp))
            Text(stringResource(R.string.phone_call_in_progress), style = MaterialTheme.typography.titleMedium, color = skin.tokens.ink, modifier = Modifier.weight(1f))
            Box(Modifier.size(LocalCarDimens.current.touchTarget).clip(CircleShape).background(Color(0xFFD32F2F)).clickable(onClick = onHangUp),
                contentAlignment = Alignment.Center) {
                Icon(Icons.Rounded.CallEnd, stringResource(R.string.phone_action_hang_up), tint = Color.White)
            }
        }
        return
    }
    Row(
        Modifier.fillMaxWidth().padding(bottom = 12.dp).clip(RoundedCornerShape(24.dp))
            .background(MaterialTheme.colorScheme.primaryContainer).padding(horizontal = 20.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Rounded.Call, null, tint = MaterialTheme.colorScheme.onPrimaryContainer)
        Spacer(Modifier.width(14.dp))
        Text(stringResource(R.string.phone_call_in_progress), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onPrimaryContainer, modifier = Modifier.weight(1f))
        Box(Modifier.size(LocalCarDimens.current.touchTarget).clip(CircleShape).background(Color(0xFFD32F2F)).clickable(onClick = onHangUp),
            contentAlignment = Alignment.Center) {
            Icon(Icons.Rounded.CallEnd, stringResource(R.string.phone_action_hang_up), tint = Color.White)
        }
    }
}

@Composable
private fun CalleeList(list: List<Callee>?, empty: String, onCall: (Callee) -> Unit) {
    val skin = LocalSpatialSkin.current
    when {
        list == null -> FautoPlaceholder(stringResource(R.string.common_loading), loading = true)
        list.isEmpty() -> FautoPlaceholder(empty, loading = false, icon = Icons.Rounded.Person)
        else -> LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = 16.dp),
            verticalArrangement = if (skin != null) Arrangement.spacedBy(8.dp) else Arrangement.Top,
        ) {
            items(list) { c -> CalleeRow(c, Modifier.fillMaxWidth(), onCall) }
        }
    }
}

@Composable
private fun CalleeRow(c: Callee, modifier: Modifier, onCall: (Callee) -> Unit) {
    val skin = LocalSpatialSkin.current
    val content: @Composable RowScope.() -> Unit = {
        val icon = when (c.type) {
            CallLog.Calls.MISSED_TYPE, CallLog.Calls.REJECTED_TYPE -> Icons.AutoMirrored.Rounded.CallMissed
            CallLog.Calls.OUTGOING_TYPE -> Icons.AutoMirrored.Rounded.CallMade
            CallLog.Calls.INCOMING_TYPE -> Icons.AutoMirrored.Rounded.CallReceived
            else -> Icons.Rounded.Person
        }
        val missed = c.type == CallLog.Calls.MISSED_TYPE
        Box(Modifier.size(52.dp).clip(CircleShape).background(MaterialTheme.colorScheme.secondaryContainer), contentAlignment = Alignment.Center) {
            Icon(icon, null, tint = if (missed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSecondaryContainer)
        }
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(c.name.ifBlank { c.number }, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                color = if (missed) MaterialTheme.colorScheme.error else (skin?.tokens?.ink ?: MaterialTheme.colorScheme.onSurface))
            if (c.detail.isNotBlank()) Text(c.detail, style = MaterialTheme.typography.bodyMedium,
                color = skin?.tokens?.inkSecondary ?: MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        }
        Icon(Icons.Rounded.Call, stringResource(R.string.common_call), tint = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(horizontal = 12.dp))
    }
    if (skin != null) {
        SpatialGlassSurface(
            skin = skin,
            modifier = modifier,
            shape = SpatialInnerShape,
            fill = skin.tokens.fill,
            onClick = { onCall(c) },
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
            modifier.heightIn(min = LocalCarDimens.current.touchTarget).clip(RoundedCornerShape(20.dp))
                .clickable { onCall(c) }.padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            content = content,
        )
    }
}

@Composable
private fun Keypad(onCall: (String) -> Unit) {
    var number by remember { mutableStateOf("") }
    val skin = LocalSpatialSkin.current
    val keys = listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "*", "0", "#")
    BoxWithConstraints(Modifier.fillMaxSize()) {
        // 4 rows of keys must fit even inside the short Strada app area: shrink keys instead of
        // clipping the bottom row. In Spatial the glass pane adds 10 dp vertical padding, so
        // subtract it before dividing the height (non-spatial padding is 0).
        val gap = 8.dp
        val panePadding = if (skin != null) 10.dp else 0.dp
        val keyH = ((maxHeight - panePadding * 2 - gap * 3) / 4).coerceIn(42.dp, 72.dp)
        val compact = maxHeight < 260.dp
        Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(end = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(number.ifEmpty { " " }, style = MaterialTheme.typography.displaySmall,
                    color = skin?.tokens?.ink ?: Color.Unspecified, maxLines = 1)
                Spacer(Modifier.height(if (compact) 12.dp else 24.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(20.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (skin != null) {
                        SpatialCircleButton(
                            skin = skin,
                            label = stringResource(R.string.phone_keypad_delete),
                            onClick = { number = number.dropLast(1) },
                            touchSize = LocalCarDimens.current.touchTarget,
                            visualSize = 64.dp,
                        ) {
                            Icon(Icons.AutoMirrored.Rounded.Backspace, null, tint = skin.tokens.ink)
                        }
                    } else {
                        Box(Modifier.size(LocalCarDimens.current.touchTarget).clip(CircleShape).clickable { number = number.dropLast(1) }, contentAlignment = Alignment.Center) {
                            Icon(Icons.AutoMirrored.Rounded.Backspace, stringResource(R.string.phone_keypad_delete))
                        }
                    }
                    Box(Modifier.size(LocalCarDimens.current.touchTarget + 8.dp).clip(CircleShape).background(Color(0xFF2E7D32))
                        .clickable(enabled = number.isNotEmpty()) { onCall(number) }, contentAlignment = Alignment.Center) {
                        Icon(Icons.Rounded.Call, stringResource(R.string.common_call), tint = Color.White)
                    }
                }
            }
            val keysContent: @Composable () -> Unit = {
                keys.chunked(3).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
                        row.forEach { k ->
                            if (skin != null) {
                                Box(
                                    Modifier.weight(1f).height(keyH)
                                        .carFocusHighlight(SpatialInnerShape)
                                        .liquidGlass(
                                            tokens = skin.tokens,
                                            shape = SpatialInnerShape,
                                            backdrop = skin.map,
                                            fill = skin.tokens.chipFill,
                                            onClick = { if (number.length < 20) number += k },
                                            pressScale = 0.94f,
                                            drawShadow = false,
                                        ),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(k, style = MaterialTheme.typography.headlineSmall, color = skin.tokens.ink)
                                }
                            } else {
                                Box(Modifier.weight(1f).height(keyH).clip(RoundedCornerShape(18.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh)
                                    .clickable { if (number.length < 20) number += k }, contentAlignment = Alignment.Center) {
                                    Text(k, style = MaterialTheme.typography.headlineSmall)
                                }
                            }
                        }
                    }
                }
            }
            if (skin != null) {
                Box(Modifier.weight(1f)) {
                    Box(
                        Modifier.matchParentSize().liquidGlass(
                            tokens = skin.tokens,
                            shape = SpatialOuterShape,
                            backdrop = skin.map,
                            fill = skin.tokens.orbiterFill,
                            onClick = null,
                        ),
                    )
                    Column(
                        Modifier.fillMaxWidth().padding(panePadding),
                        verticalArrangement = Arrangement.spacedBy(gap),
                    ) { keysContent() }
                }
            } else {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(gap)) {
                    keysContent()
                }
            }
        }
    }
}

// ---------------------------------------------------------------- call history and contacts

private fun recents(context: Context): List<Callee> = runCatching {
    val out = ArrayList<Callee>()
    val seen = HashSet<String>()
    context.contentResolver.query(CallLog.Calls.CONTENT_URI,
        arrayOf(CallLog.Calls.NUMBER, CallLog.Calls.CACHED_NAME, CallLog.Calls.TYPE, CallLog.Calls.DATE),
        null, null, "${CallLog.Calls.DATE} DESC")?.use { c ->
        while (c.moveToNext() && out.size < 30) {
            // Withheld and unknown callers have an empty number, not null: nothing to call back.
            val number = c.getString(0)?.takeIf { it.isNotBlank() } ?: continue
            if (!seen.add(number)) continue
            val ago = DateUtils.getRelativeTimeSpanString(c.getLong(3), System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString()
            out += Callee(c.getString(1).orEmpty(), number, ago, c.getInt(2))
        }
    }
    out
}.getOrDefault(emptyList())

/** Favourite (starred) contacts, or all of them if there are none. */
private fun contacts(context: Context): List<Callee> = runCatching {
    fun query(starred: Boolean): List<Callee> {
        val out = ArrayList<Callee>()
        val seen = HashSet<String>()
        context.contentResolver.query(ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
            arrayOf(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER,
                ContactsContract.CommonDataKinds.Phone.TYPE, ContactsContract.CommonDataKinds.Phone.LABEL),
            if (starred) "${ContactsContract.CommonDataKinds.Phone.STARRED} = 1" else null, null,
            "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} COLLATE NOCASE ASC")?.use { c ->
            while (c.moveToNext() && out.size < 200) {
                val name = c.getString(0).orEmpty()
                val number = c.getString(1)?.takeIf { it.isNotBlank() } ?: continue
                if (!seen.add(name + number.filter(Char::isDigit))) continue
                val type = ContactsContract.CommonDataKinds.Phone.getTypeLabel(context.resources, c.getInt(2), c.getString(3)).toString()
                out += Callee(name, number, "$type · $number")
            }
        }
        return out
    }
    query(starred = true).ifEmpty { query(starred = false) }
}.getOrDefault(emptyList())
