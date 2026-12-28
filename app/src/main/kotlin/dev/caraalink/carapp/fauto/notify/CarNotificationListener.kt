package dev.caraalink.carapp.fauto.notify

import android.app.Notification
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.graphics.Bitmap
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Bundle
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.telecom.TelecomManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.RemoteInput
import androidx.core.graphics.drawable.toBitmap
import dev.caraalink.R
import dev.caraalink.carapp.fauto.tts.AutoDeckTtsController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update

/** One conversation, from a messaging app's MessagingStyle notification. */
class Conversation(
    /** The notification's key. */
    val key: String,
    val packageName: String,
    /** The contact or group name. */
    val title: String,
    /** Oldest first. */
    val messages: List<Line>,
    val icon: Bitmap?,
    val timeMs: Long,
    val markRead: PendingIntent?,
    /** The reply action, with its RemoteInput. */
    val reply: NotificationCompat.Action?,
    /** The source app's display label, or "" if it could not be resolved. */
    val appLabel: String = "",
    /** The source app's icon (64x64), or null if it could not be loaded. */
    val appIcon: Bitmap? = null,
) {
    /** [fromUser]: written by the phone's owner (a reply), not by the contact. */
    class Line(val sender: String, val text: String, val timeMs: Long, val fromUser: Boolean = false)

    val canReply: Boolean get() = reply?.remoteInputs?.isNotEmpty() == true

    /** What is read aloud: the latest messages, each with its sender. */
    fun spoken(): String = messages.takeLast(5).joinToString(". ") { if (it.sender.isNotEmpty() && it.sender != title) "${it.sender}: ${it.text}" else it.text }
        .let { "$title. $it" }
}

/**
 * Messages in the car. Conversations posted as MessagingStyle notifications (what Android Auto
 * reads too) appear as banners on the car screen, with "Read aloud" and "Mark as read", and in
 * each messaging app's screen (see MessagingScreen). Navigation apps' guidance notifications
 * become [guidance], for the dashboard and the instrument cluster.
 *
 * Also what lets the media hub see other apps' media sessions (notification access).
 *
 * Manifest: the service must be declared with
 * `android:permission="android.permission.BIND_NOTIFICATION_LISTENER_SERVICE"` and the
 * `android.service.notification.NotificationListenerService` intent filter.
 */
class CarNotificationListener : NotificationListenerService() {

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(dev.caraalink.settings.AppLocale.wrap(newBase))
    }
    /** The newest message seen per notification key (bounded), so re-posts aren't shown again. */
    private val forwarded = object : LinkedHashMap<String, Conversation.Line>() {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Conversation.Line>?) = size > 256
    }
    /** The dialer notification that named [caller]: only its removal clears the name. */
    private var callerKey: String? = null

    override fun onListenerConnected() {
        if (!runtimeActive) {
            // A late or system-triggered bind with no car runtime alive: don't stay bound.
            runCatching { requestUnbind() }.onFailure { Log.w(TAG, "late listener unbind failed: $it") }
            return
        }
        instance = this
        _changes.update { it + 1 }
        refreshGuidance()
    }

    override fun onListenerDisconnected() {
        // The runtime's stop() looks up `instance`, which is cleared below; free TTS here so
        // the engine/scope isn't leaked after a system disconnect.
        runCatching { stopSpeaking() }
        shutdown()
        instance = null
        _guidance.value = null
        // Its removal would not reach us any more.
        callerKey = null
        _caller.value = null
    }

    override fun onDestroy() {
        shutdown()
        instance = null
        super.onDestroy()
    }

    /** Stops speech and releases the TTS engines; called when the last car runtime stops. */
    fun shutdown() {
        val controller = ttsController
        ttsController = null
        val scope = ttsScope
        ttsScope = null
        if (controller != null) {
            runCatching { controller.stop() }
            runCatching { controller.release() }
        }
        runCatching { scope?.cancel() }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        _changes.update { it + 1 }
        if (sbn.key == callerKey) { callerKey = null; _caller.value = null }
        if (sbn.key == _guidance.value?.key) refreshGuidance()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        _changes.update { it + 1 }
        // The dialer's call notification names the caller (no call log permission needed for that).
        // Only the dialer's: the car shows this name for the cellular call, so any other app could spoof it.
        if (sbn.notification.category == Notification.CATEGORY_CALL && isDialer(sbn.packageName)) {
            sbn.notification.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.takeIf { it.isNotBlank() }?.let {
                _caller.value = it
                callerKey = sbn.key
            }
            return
        }
        if (sbn.packageName != packageName && PhoneGuidance.isGuidance(sbn)) {
            PhoneGuidance.from(this, sbn)?.let { _guidance.value = it }
            return
        }
        val sink = sink ?: return
        val c = parse(sbn) ?: return
        val last = c.messages.last()
        // Apps re-post the whole conversation on every change: after the user's own reply, when
        // marked read, or just refreshed. Only a last message other than the one already seen is
        // news (not "newer": senders' clocks differ), and never one the user wrote (an auto-reply
        // would otherwise show as from the contact).
        val prev = forwarded[sbn.key]
        if (prev != null && last.timeMs == prev.timeMs && last.text == prev.text && last.sender == prev.sender) return
        forwarded[sbn.key] = last
        if (last.fromUser) return
        val app = runCatching { packageManager.getApplicationLabel(packageManager.getApplicationInfo(sbn.packageName, 0)).toString() }.getOrDefault(sbn.packageName)
        val effectiveAppLabel = c.appLabel.ifEmpty { app }
        val effectiveSender = last.sender.ifEmpty { c.title }
        val spokenText = last.text
        val actions = buildList<Pair<String, () -> Unit>> {
            add(getString(R.string.msg_action_read_aloud) to {
                controller().speakText(spokenText, sender = effectiveSender, appLabel = effectiveAppLabel)
            })
            c.markRead?.let { pi -> add(getString(R.string.msg_action_mark_read) to { runCatching { pi.send() } }) }
        }
        val title = if (last.sender.isNotEmpty() && last.sender != c.title) "${c.title} · ${last.sender}" else c.title.ifEmpty { c.appLabel.ifEmpty { app } }
        val group = NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(sbn.notification)?.isGroupConversation == true
        sink(Message(
            sbn.key, title, last.text, c.icon, actions, group,
            readAloud = { controller().speakText(spokenText, sender = effectiveSender, appLabel = effectiveAppLabel) },
            announce = { controller().announce(effectiveSender, spokenText, effectiveAppLabel) },
            appLabel = c.appLabel,
            appIcon = c.appIcon,
        ))
    }

    /**
     * The default dialer, the system one (some phones post the call notification from it), or any app
     * of the system image: on Samsung and some AOSP ROMs a separate in-call UI posts it
     * (com.samsung.android.incallui, com.android.incallui), and no installed app can pass for one.
     */
    private fun isDialer(pkg: String): Boolean = runCatching {
        val telecom = getSystemService(TelecomManager::class.java) ?: return@runCatching false
        if (pkg == telecom.defaultDialerPackage) return@runCatching true
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && pkg == telecom.systemDialerPackage) return@runCatching true
        val flags = packageManager.getApplicationInfo(pkg, 0).flags
        (flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) != 0
    }.getOrDefault(false)

    /** The conversations currently in the notification shade, newest first; all apps if [packageName] is null. */
    fun conversations(packageName: String? = null): List<Conversation> =
        runCatching { activeNotifications }.getOrNull().orEmpty()
            .filter { packageName == null || it.packageName == packageName }
            .mapNotNull(::parse)
            .sortedByDescending { it.timeMs }

    fun readAloud(c: Conversation) = controller().speakText(c.spoken(), sender = c.title, appLabel = c.appLabel)

    /** Marks a seeded conversation's latest line as already forwarded, so a repost isn't shown twice. */
    fun markSeen(c: Conversation) {
        c.messages.lastOrNull()?.let { forwarded[c.key] = it }
    }

    /** The newest guidance notification still showing, if any. */
    private fun refreshGuidance() {
        _guidance.value = runCatching { activeNotifications }.getOrNull().orEmpty()
            .filter { it.packageName != packageName && PhoneGuidance.isGuidance(it) }
            .maxByOrNull { it.postTime }
            ?.let { PhoneGuidance.from(this, it) }
    }

    /** Sends [text] through the conversation's reply action. False if it has none or it failed. */
    fun reply(c: Conversation, text: String): Boolean {
        val action = c.reply ?: return false
        val inputs = action.remoteInputs?.takeIf { it.isNotEmpty() } ?: return false
        val intent = Intent()
        RemoteInput.addResultsToIntent(inputs, intent, Bundle().apply { inputs.forEach { putCharSequence(it.resultKey, text) } })
        val pi = action.actionIntent ?: return false
        return runCatching { pi.send(this, 0, intent) }.isSuccess
    }

    private fun parse(sbn: StatusBarNotification): Conversation? {
        val n = sbn.notification
        if (sbn.packageName == packageName) return null
        if (n.flags and (Notification.FLAG_GROUP_SUMMARY or Notification.FLAG_ONGOING_EVENT or Notification.FLAG_FOREGROUND_SERVICE) != 0) return null
        // Persistent/service/navigation/transport notifications are not conversations; some apps
        // (e.g. maps) attach MessagingStyle-like extras to them (e.g. "Connected to car").
        if (n.category in NON_MESSAGE_CATEGORIES) return null
        val style = NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(n) ?: return null
        val lines = style.messages.mapNotNull { m ->
            val text = m.text?.toString() ?: return@mapNotNull null
            // A null sender is the user, per MessagingStyle; some apps name the user instead.
            val p = m.person
            val fromUser = p == null || p === style.user || (p.key != null && p.key == style.user.key) ||
                (p.key == null && p.name != null && p.name.toString() == style.user.name?.toString())
            Conversation.Line(p?.name?.toString() ?: "", text, m.timestamp, fromUser)
        }
        if (lines.isEmpty()) return null
        val title = style.conversationTitle?.toString()
            ?: lines.lastOrNull { it.sender.isNotEmpty() && !it.fromUser }?.sender
            ?: n.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString() ?: ""
        val appLabel = appLabelFor(sbn.packageName)
        val appIcon = appIconFor(sbn.packageName)
        return Conversation(
            key = sbn.key,
            packageName = sbn.packageName,
            title = title,
            messages = lines,
            icon = (n.getLargeIcon() ?: n.smallIcon)?.let { loadIcon(it, sbn.packageName) },
            timeMs = lines.last().timeMs.takeIf { it > 0 } ?: sbn.postTime,
            markRead = actionWith(n, NotificationCompat.Action.SEMANTIC_ACTION_MARK_AS_READ)?.actionIntent,
            reply = actionWith(n, NotificationCompat.Action.SEMANTIC_ACTION_REPLY)
                ?: (0 until NotificationCompat.getActionCount(n)).asSequence().mapNotNull { NotificationCompat.getAction(n, it) }
                    .firstOrNull { !it.remoteInputs.isNullOrEmpty() },
            appLabel = appLabel,
            appIcon = appIcon,
        )
    }

    /** Small cache of source-app metadata so re-parsed conversations don't query the PackageManager repeatedly. */
    private data class AppMeta(val label: String, val icon: Bitmap?)

    private val appMetaCache = object : LinkedHashMap<String, AppMeta>() {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, AppMeta>?) = size > 32
    }

    private fun appMeta(pkg: String): AppMeta = synchronized(appMetaCache) {
        appMetaCache.getOrPut(pkg) {
            val label = runCatching {
                packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
            }.getOrDefault("")
            val icon = runCatching {
                packageManager.getApplicationIcon(pkg).toBitmap(64, 64)
            }.getOrNull()
            AppMeta(label, icon)
        }
    }

    private fun appLabelFor(pkg: String): String = appMeta(pkg).label

    private fun appIconFor(pkg: String): Bitmap? = appMeta(pkg).icon

    private fun actionWith(n: Notification, semantic: Int): NotificationCompat.Action? {
        val count = NotificationCompat.getActionCount(n)
        for (i in 0 until count) {
            val a = NotificationCompat.getAction(n, i) ?: continue
            if (a.semanticAction == semantic) return a
        }
        return null
    }

    /** Icons are loaded with our identity, so a URI icon must pass the same owner check as media art. */
    private fun loadIcon(icon: Icon, owner: String): Bitmap? = runCatching {
        require(NotifyIcons.iconAllowed(this, icon, owner))
        icon.loadDrawable(this)?.toBitmap(96, 96)
    }.getOrNull()

    private var ttsController: AutoDeckTtsController? = null
    private var ttsScope: CoroutineScope? = null

    /** Lazily owns the TTS controller and its coroutine scope for the listener's lifetime. */
    private fun controller(): AutoDeckTtsController {
        ttsController?.let { return it }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        ttsScope = scope
        return AutoDeckTtsController(this, scope).also { ttsController = it }
    }

    /** Stops any message currently being read aloud and drops any pending announcement. */
    fun stopSpeaking() {
        ttsController?.stop()
    }

    /** Speaks a built-in assistant reply as raw text (no message preprocessing or intro). */
    fun speakAssistantReply(text: String, onComplete: (Boolean) -> Unit = {}) {
        controller().speakReply(text, onComplete = onComplete)
    }

    /** Stops assistant/message speech without needing a running listener instance. */
    fun stopAssistantSpeech() {
        ttsController?.stop()
    }

    /** A conversation update for the car screen. */
    class Message(
        val key: String,
        val title: String,
        val text: String,
        val icon: Bitmap?,
        val actions: List<Pair<String, () -> Unit>>,
        val group: Boolean,
        /** Reads the message aloud immediately (manual "Read aloud"). */
        val readAloud: () -> Unit,
        /** Automatic read-aloud path: debounces/groups bursts from the same sender. */
        val announce: () -> Unit = readAloud,
        /** The source app's display label, or "". */
        val appLabel: String = "",
        /** The source app's icon (64x64), or null. */
        val appIcon: Bitmap? = null,
    )

    companion object {
        private const val TAG = "AutoDeckNotify"
        private val NON_MESSAGE_CATEGORIES = setOf(
            Notification.CATEGORY_NAVIGATION,
            Notification.CATEGORY_SERVICE,
            Notification.CATEGORY_PROGRESS,
            Notification.CATEGORY_TRANSPORT,
            Notification.CATEGORY_CALL,
            Notification.CATEGORY_EVENT,
        )
        @Volatile var instance: CarNotificationListener? = null
            private set

        /** Set by the car session while connected; called on the main thread. */
        @Volatile var sink: ((Message) -> Unit)? = null

        private val _guidance = MutableStateFlow<PhoneGuidance?>(null)
        /** Turn-by-turn from a navigation app running on the phone (Google Maps, Waze…). */
        val guidance: StateFlow<PhoneGuidance?> = _guidance

        /** Whether the user gave AutoDeck notification access (the listener may still be unbound). */
        fun accessGranted(context: Context): Boolean =
            NotificationManagerCompat.getEnabledListenerPackages(context).contains(context.packageName)

        /** True while at least one car runtime owns the listener (set by [enable] / cleared by [release]). */
        @Volatile private var runtimeActive = false

        /**
         * Access is granted but Android hasn't bound the listener (it can stay unbound after an
         * update or after the last runtime asked it to unbind): ask for it again. Harmless when
         * it's already connected. Never binds outside a runtime lifetime, so the listener can't
         * keep the process alive on its own.
         */
        fun rebind(context: Context) {
            if (!runtimeActive) return
            if (!accessGranted(context)) return
            // Unconditional request: the previous runtime's unbind may not have finished yet.
            runCatching { requestRebind(component(context)) }
                .onFailure { Log.w(TAG, "listener rebind failed: $it") }
        }

        private fun component(context: Context) = ComponentName(context, CarNotificationListener::class.java)

        /**
         * A car runtime is starting: remember that the listener is wanted and ask the system to
         * bind it. The component is never disabled (doing so revokes the user's notification
         * access on some OEM ROMs); only the binding is released when the last runtime stops.
         */
        fun enable(context: Context) {
            runtimeActive = true
            rebind(context)
        }

        /**
         * The last car runtime stopped: ask the live service to unbind (so the notification
         * manager drops its binding and doesn't keep the process alive) while keeping the user's
         * notification access grant and the component enabled. The next runtime rebinds it.
         */
        fun disable() {
            runtimeActive = false
            val current = instance
            if (current != null) runCatching { current.requestUnbind() }
                .onFailure { Log.w(TAG, "listener unbind failed: $it") }
            instance = null
        }

        private val _caller = MutableStateFlow<String?>(null)
        /** Who is calling or on the line, from the dialer's call notification. */
        val caller: StateFlow<String?> = _caller

        private val _changes = MutableStateFlow(0)
        /** Bumped whenever a notification is posted or removed: the cue to re-read [conversations]. */
        val changes: StateFlow<Int> = _changes
    }
}
