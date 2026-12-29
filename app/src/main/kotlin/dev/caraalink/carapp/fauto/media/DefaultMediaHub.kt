package dev.caraalink.carapp.fauto.media

import android.content.ComponentName
import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Default notification listener component. The host runtime must declare a matching
 * `NotificationListenerService` in its manifest; pass its [ComponentName] to [MediaHub] to use
 * another one, or null to track only our own media connection.
 */
const val DEFAULT_SESSION_LISTENER_CLASS = "dev.caraalink.carapp.fauto.notify.CarNotificationListener"

/**
 * Creates the media hub for a car session. Call on the main thread; [scope] bounds its lifetime
 * (cancelling it stops background work), but call [MediaHub.release] to disconnect cleanly.
 *
 * [sessionListener] is the NotificationListenerService component whose notification access lets
 * us see other apps' media sessions ([DefaultMediaHub.sessionAccess]); null disables that.
 */
fun MediaHub(
    context: Context,
    scope: CoroutineScope,
    sessionListener: ComponentName? = ComponentName(context, DEFAULT_SESSION_LISTENER_CLASS),
): MediaHub = DefaultMediaHub(context, scope, sessionListener)

/**
 * The [MediaHub]: [MediaDiscovery] for the app list, one [MediaConnection] to the selected app,
 * a [SessionTracker] for every other session, and [pickSource] to decide what "now playing" and
 * the transport buttons follow.
 */
class DefaultMediaHub(
    context: Context,
    scope: CoroutineScope,
    sessionListener: ComponentName? = ComponentName(context, DEFAULT_SESSION_LISTENER_CLASS),
) : MediaHub {
    private val context = context.applicationContext
    private val scope = CoroutineScope(scope.coroutineContext + SupervisorJob(scope.coroutineContext[Job]) + Dispatchers.Main.immediate)

    internal val art = ArtLoader(this.context)
    private val discovery = MediaDiscovery(this.context, this.scope)
    private val tracker = SessionTracker(this.context, this.scope, art, sessionListener)

    private val _connection = MutableStateFlow<MediaConnection?>(null)
    internal val connection: StateFlow<MediaConnection?> = _connection.asStateFlow()

    /** Browse/now-playing UI state of the current connection, kept while the screen is away. */
    private var ui: MediaUi? = null

    private val _current = MutableStateFlow<PlaybackSource?>(null)
    private val _playback = MutableStateFlow<PlaybackInfo?>(null)
    /** Spatial active media package: when non-null only that app's sources may drive transport. */
    private val _targetPackage = MutableStateFlow<String?>(null)

    override val apps: StateFlow<List<MediaApp>> = discovery.apps

    /** Apps declaring `<uses name="media"/>` for Android Auto; [apps] also has the others. */
    override val carApps: StateFlow<List<MediaApp>> = discovery.carMediaApps

    /** False while we lack notification access, i.e. only our own connection is tracked. */
    val sessionAccess: StateFlow<Boolean> = tracker.available

    /** Active system media sessions, for apps whose MediaBrowser refuses third-party hosts. */
    internal val sessionSources: StateFlow<List<SessionSource>> get() = tracker.sources

    override val playback: StateFlow<PlaybackInfo?> = _playback.asStateFlow()

    override val activeApp: MediaApp? get() = _connection.value?.app

    init {
        discovery.start()
        tracker.start()
        scope.launch { followSources() }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private suspend fun followSources() {
        // A failed connection (restricted app) may still report metadata, but it cannot drive transport.
        val ours: Flow<List<Triple<PlaybackSource, SourceState, Boolean>>> = _connection.flatMapLatest { c ->
            if (c == null) flowOf(emptyList())
            else combine(c.state, c.status) { st, status ->
                listOf(Triple(c, st, status is MediaConnection.Status.Failed))
            }
        }
        val others: Flow<List<Triple<PlaybackSource, SourceState, Boolean>>> = tracker.sources.flatMapLatest { list ->
            if (list.isEmpty()) flowOf(emptyList())
            else combine(list.map { s -> s.state.map { s as PlaybackSource to it } }) { pairs ->
                pairs.map { (s, st) -> Triple(s, st, false) }
            }
        }
        combine(ours, others, _targetPackage) { a, b, targetPkg -> (a + b) to targetPkg }.collect { (all, targetPkg) ->
            val candidates = all.map { (s, st, failed) -> st.candidate(s, failed) }
            // Spatial: only the active media window app may be "current" / now-playing, so a
            // different app that happens to be playing can never steal the transport/voice target.
            val scoped = if (targetPkg != null) candidates.filter { it.packageName == targetPkg } else candidates
            val key = pickSource(scoped, _current.value?.key)
            val pick = all.firstOrNull { it.first.key == key }
            _current.value = pick?.first
            _playback.value = pick?.second?.info
        }
    }

    override fun setTargetPackage(packageName: String?) {
        if (_targetPackage.value != packageName) _targetPackage.value = packageName
    }

    override fun isTransportPlaying(): Boolean =
        target()?.state?.value?.isPlayingNow() == true

    override fun select(app: MediaApp) {
        val c = _connection.value
        if (c != null && c.app.service == app.service) {
            c.connect()
            return
        }
        // one connection at a time; the old app keeps playing and shows up through the tracker
        c?.release()
        ui = null
        _connection.value = MediaConnection(context, scope, app, art, sessionLookup = {
            // Restricted apps refuse our MediaBrowser commands, but their system session still works.
            tracker.sources.value.firstOrNull { it.packageName == app.packageName }
        }).also { it.connect() }
    }

    override suspend fun awaitConnection(timeoutMs: Long): Boolean {
        val c = _connection.value ?: return false
        if (awaitSettled(c.status, timeoutMs)) return true
        if (!c.connected) return false
        // Connected but the root failed (restricted app): usable only through its system session.
        if (c.status.value !is MediaConnection.Status.Failed) return true
        return tracker.sources.value.any { it.packageName == c.packageName }
    }

    internal fun uiFor(c: MediaConnection): MediaUi = ui?.takeIf { it.connection === c } ?: MediaUi(c, scope).also { ui = it }

    /** A failed connection (restricted app) cannot drive transport even if it reports metadata. */
    private fun usable(source: PlaybackSource): Boolean =
        source !is MediaConnection || source.status.value !is MediaConnection.Status.Failed

    /** Transport goes to what is shown as playing, else to our connection, else a usable session. */
    private fun target(): PlaybackSource? {
        val targetPkg = _targetPackage.value
        if (targetPkg != null) {
            // Spatial: never fall back to another app's playing session; use only the active
            // window app's connection or its own session (mirroring restricted-app handling below).
            _current.value?.takeIf { it.packageName == targetPkg && usable(it) }?.let { return it }
            val c = _connection.value?.takeIf { it.packageName == targetPkg }
            if (c != null) {
                if (usable(c)) return c
                return tracker.sources.value.firstOrNull { it.packageName == targetPkg } ?: c
            }
            return tracker.sources.value.firstOrNull { it.packageName == targetPkg }
        }
        _current.value?.takeIf(::usable)?.let { return it }
        val c = _connection.value
        if (c != null) {
            if (usable(c)) return c
            // Restricted/failed connection: only its own package's session may drive transport;
            // otherwise keep the connection for its pending/key fallback, never another app's
            // session (the connection was selected deliberately).
            return tracker.sources.value.firstOrNull { it.packageName == c.packageName } ?: c
        }
        val sessions = tracker.sources.value
        if (sessions.isEmpty()) return null
        val key = pickSource(sessions.map { it.state.value.candidate(it) }, null)
        return sessions.firstOrNull { it.key == key } ?: sessions.firstOrNull()
    }

    override fun playPause() {
        target()?.playPause()
    }

    override fun next() {
        target()?.next()
    }

    override fun previous() {
        target()?.previous()
    }

    override fun pause() {
        target()?.pause()
    }

    override fun pauseAll() {
        // Releasing a MediaBrowser/MediaController does not pause the app: it keeps playing on its own.
        val sources = buildList {
            _current.value?.let(::add)
            _connection.value?.let(::add)
            addAll(tracker.sources.value)
        }
        for (source in pauseTargets(sources)) {
            runCatching { source.pause() }
        }
    }

    @Composable
    override fun Screen(app: MediaApp, driving: Boolean, modifier: Modifier, onExit: () -> Unit) =
        MediaAppScreen(this, app, driving, modifier, onExit)

    override fun release() {
        pauseAll()
        discovery.release()
        tracker.release()
        _connection.value?.release()
        _connection.value = null
        ui = null
        _current.value = null
        _playback.value = null
        _targetPackage.value = null
        scope.cancel()
    }
}

/** True once [status] is [MediaConnection.Status.Ready]; false if it fails first or stays connecting for [timeoutMs]. */
internal suspend fun awaitSettled(status: Flow<MediaConnection.Status>, timeoutMs: Long): Boolean =
    withTimeoutOrNull(timeoutMs) { status.firstOrNull { it !is MediaConnection.Status.Connecting } } is MediaConnection.Status.Ready
