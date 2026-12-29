package dev.caraalink.carapp.fauto.media

import android.content.Context
import android.graphics.Bitmap
import android.media.AudioManager
import android.media.browse.MediaBrowser as FwBrowser
import android.media.session.MediaController as FwController
import android.os.Bundle
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.KeyEvent
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import androidx.media3.session.CommandButton
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaBrowser
import androidx.media3.session.MediaConstants
import androidx.media3.session.MediaController
import androidx.media3.session.MediaLibraryService.LibraryParams
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionError
import androidx.media3.session.SessionToken
import android.support.v4.media.MediaBrowserCompat as LegacyBrowser
import com.google.common.util.concurrent.MoreExecutors
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.cancellation.CancellationException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import dev.caraalink.R

/**
 * Our one media3 [MediaBrowser] connection to [app], which works for media3 MediaLibraryService
 * and legacy MediaBrowserService(Compat) apps alike. Main thread only.
 *
 * Legacy apps also get a framework [FwBrowser] next to it, for what media3 cannot do the way
 * Android Auto does: ask for the root with Android Auto's hints, and play with playFromMediaId.
 * Legacy search uses a direct public support [LegacyBrowser] connection (like Android Auto), not
 * media3's fragile two-phase legacy search bridge or its repackaged legacy classes: the support
 * class names (`android.support.v4.media.*`) are the Parcelable names target apps can unmarshal.
 *
 * It reconnects when the app's process dies, exposes the library root and paged browse/search,
 * and is a [PlaybackSource] for the now-playing view.
 */
@OptIn(UnstableApi::class)
internal class MediaConnection(
    private val context: Context,
    parent: CoroutineScope,
    val app: MediaApp,
    private val art: ArtLoader,
    /**
     * The app's system media session, if any, used when the browser refuses transport commands
     * (restricted apps) or is not connected yet. Must not return this connection.
     */
    private val sessionLookup: () -> PlaybackSource? = { null },
) : PlaybackSource {

    sealed interface Status {
        data object Connecting : Status
        data class Ready(val root: MediaItem, val hints: StyleHints, val searchSupported: Boolean) : Status
        data class Failed(val error: MediaError) : Status
    }

    override val key = "browser:${app.packageName}"
    override val packageName: String = app.packageName
    override val isConnection = true

    private val scope = CoroutineScope(parent.coroutineContext + SupervisorJob(parent.coroutineContext[Job]) + Dispatchers.Main.immediate)
    private val _status = MutableStateFlow<Status>(Status.Connecting)
    val status: StateFlow<Status> = _status.asStateFlow()
    private val _state = MutableStateFlow(SourceState())
    override val state: StateFlow<SourceState> = _state.asStateFlow()

    private var browser: MediaBrowser? = null

    /** Our browser is connected; [status] may still be [Status.Connecting] (root loading) or [Status.Failed] (root failed). */
    val connected: Boolean get() = browser?.isConnected == true

    /** The app is a media3 MediaLibraryService, from its manifest (not [MediaBrowser.getConnectedToken]). */
    private var library = false

    /**
     * Legacy apps: connected with [rootHints] for the root and its extras, which media3 cannot give
     * (its getLibraryRoot makes its own connection, with hints of its own); its session token is
     * for [play]. Lives as long as [browser]; null when it could not connect.
     */
    private var legacyBrowser: FwBrowser? = null
    private var legacyController: FwController? = null

    /**
     * Direct support-browser connection for Android Auto-style legacy search (lazy).
     * Uses the public `androidx.media` support [LegacyBrowser] (classic `android.support.v4.media`
     * package): its Binder `SearchResultReceiver` Parcelable class name matches what legacy media
     * apps (and Android Auto) expect, unlike media3's repackaged `androidx.media3.session.legacy`
     * classes that target apps cannot unmarshal.
     */
    private var searchBrowser: LegacyBrowser? = null
    private var legacyConnectCont: CancellableContinuation<Boolean>? = null
    private var legacyConnectBrowser: LegacyBrowser? = null
    private var legacyReplyCont: CancellableContinuation<LegacySearchReply>? = null
    private var legacyReplyBrowser: LegacyBrowser? = null
    private val legacySearchMutex = Mutex()

    /** Parent ids subscribed to (see [watch]); [pendingSubscriptions] are not acknowledged yet. */
    private var watched = emptySet<String>()
    private val pendingSubscriptions = HashSet<String>()

    /** Told the parent id when the app says the children of a [watch]ed node changed. */
    var childrenChanged: ((String) -> Unit)? = null

    private var connectJob: Job? = null
    private var reconnects = 0
    private var released = false
    private val searchDone = MutableSharedFlow<String>(extraBufferCapacity = 8)

    private var artKey: String? = null
    private var artBitmap: Bitmap? = null
    private var artJob: Job? = null
    private var notice: MediaError? = null
    private var noticeJob: Job? = null

    /** Connects if not connected or connecting; safe to call often. */
    fun connect() {
        if (released || connectJob?.isActive == true || browser?.isConnected == true) return
        connectJob = scope.launch { doConnect() }
    }

    /** User asked to try again: reload the root if connected, else reconnect. */
    fun retry() {
        reconnects = 0
        val b = browser
        if (b != null && b.isConnected) {
            connectJob?.cancel()
            connectJob = scope.launch { loadRoot(b) }
        } else {
            connect()
        }
    }

    private suspend fun doConnect() {
        _status.value = Status.Connecting
        val future = try {
            val token = SessionToken(context, app.service)
            library = token.type == SessionToken.TYPE_LIBRARY_SERVICE
            MediaBrowser.Builder(context, token)
                .setConnectionHints(rootHints())
                .setListener(listener)
                .setApplicationLooper(Looper.getMainLooper())
                .buildAsync()
        } catch (e: IllegalArgumentException) {
            // the service is gone (app updated or disabled since discovery)
            fail(context.getString(R.string.media_error_no_service, app.label))
            return
        }
        val b = try {
            withTimeout(CONNECT_TIMEOUT_MS) { future.await() }
        } catch (e: TimeoutCancellationException) {
            MediaController.releaseFuture(future)
            fail(context.getString(R.string.media_error_not_responding, app.label))
            return
        } catch (e: CancellationException) {
            MediaController.releaseFuture(future)
            throw e
        } catch (e: Exception) {
            // SecurityException: the app rejected us (caller validation); not worth retrying alone
            Log.w(TAG, "connect ${app.packageName} failed: $e")
            MediaController.releaseFuture(future)
            fail(context.getString(if (e is SecurityException) R.string.media_error_refused else R.string.media_error_connect, app.label), restricted = e is SecurityException)
            return
        }
        if (released) {
            b.release()
            return
        }
        browser = b
        b.addListener(playerListener)
        watched.forEach { subscribe(b, it) }
        applyPending(b)
        updateState()
        loadRoot(b)
    }

    private suspend fun loadRoot(b: MediaBrowser) {
        if (!library) {
            // Legacy apps: the root as Android Auto gets it; children still come through media3
            // (its connection was made with the same hints, given as connection hints).
            val fw = legacyBrowser?.takeIf { it.isConnected } ?: connectLegacy()
            if (browser !== b) return
            if (fw != null) {
                val extras = fw.extras
                val root = MediaItem.Builder()
                    .setMediaId(fw.root)
                    .setMediaMetadata(MediaMetadata.Builder().setIsBrowsable(true).setIsPlayable(false).setExtras(extras).build())
                    .build()
                val search = extras?.getBoolean(MediaKeys.SEARCH_SUPPORTED, false) == true
                reconnects = 0
                _status.value = Status.Ready(root, hintsOf(extras), search)
                return
            }
            // no framework connection: media3's root. Without params it sends no
            // EXTRA_RECENT/OFFLINE/SUGGESTED (LibraryParams always add them, even false, and VLC
            // then answers with its one-item "suggested" root), but no other hint either.
        }
        val params = if (library) LibraryParams.Builder().setExtras(libraryHints()).build() else null
        val result = try {
            b.getLibraryRoot(params).await()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (browser === b) fail(context.getString(R.string.media_error_open, app.label))
            return
        }
        if (browser !== b) return
        val root = result.value
        if (result.resultCode != LibraryResult.RESULT_SUCCESS || root == null) {
            _status.value = Status.Failed(errorOf(result))
            return
        }
        reconnects = 0
        // root hints may come in the result's params (media3, legacy root extras) or on the root item
        val extras = Bundle()
        result.params?.extras?.let(extras::putAll)
        root.mediaMetadata.extras?.let(extras::putAll)
        // media3 apps grant the search command; legacy apps say it in their root extras
        val search = if (library) b.isSessionCommandAvailable(SessionCommand.COMMAND_CODE_LIBRARY_SEARCH)
        else extras.getBoolean(MediaKeys.SEARCH_SUPPORTED, false)
        _status.value = Status.Ready(root, hintsOf(extras), search)
    }

    /** Connects [legacyBrowser] with Android Auto's [rootHints]; null when the app refuses or hangs. */
    private suspend fun connectLegacy(): FwBrowser? {
        dropLegacy()
        val connected = withTimeoutOrNull(CONNECT_TIMEOUT_MS) {
            suspendCancellableCoroutine<Boolean> { cont ->
                val callback = object : FwBrowser.ConnectionCallback() {
                    override fun onConnected() {
                        if (cont.isActive) cont.resume(true)
                    }

                    override fun onConnectionFailed() {
                        if (cont.isActive) cont.resume(false)
                    }
                }
                // kept in the field at once, so whatever cancels us (onLost, release) disconnects it
                legacyBrowser = FwBrowser(context, app.service, callback, rootHints()).also { it.connect() }
            }
        } == true
        if (!connected) {
            Log.w(TAG, "framework browser for ${app.packageName} did not connect; using media3's root")
            dropLegacy()
        }
        return legacyBrowser
    }

    private fun dropLegacy() {
        dropLegacySearch()
        legacyBrowser?.disconnect()
        legacyBrowser = null
        legacyController = null
    }

    /**
     * Disconnects the legacy search browser owned by a call (`only`, when given) and fails any
     * pending continuations for it immediately. With [only] set, a stale call can never tear down
     * a newer search's browser.
     */
    private fun dropLegacySearch(only: LegacyBrowser? = null) {
        if (only != null) {
            if (searchBrowser === only) searchBrowser = null
            failPendingLegacySearch(only)
            runCatching { only.disconnect() }
            return
        }
        val sb = searchBrowser
        searchBrowser = null
        failPendingLegacySearch(null)
        runCatching { sb?.disconnect() }
    }

    private fun failPendingLegacySearch(only: LegacyBrowser?) {
        val connectCont = legacyConnectCont
        if (connectCont != null && (only == null || legacyConnectBrowser === only)) {
            legacyConnectCont = null
            legacyConnectBrowser = null
            if (connectCont.isActive) connectCont.resume(false)
        }
        val replyCont = legacyReplyCont
        if (replyCont != null && (only == null || legacyReplyBrowser === only)) {
            legacyReplyCont = null
            legacyReplyBrowser = null
            if (replyCont.isActive) replyCont.resumeWithException(RetryableSearchException(searchError()))
        }
    }

    /** Connection loss after connect(): fail any pending search immediately as retryable. */
    private fun onLegacySearchBrowserLost(browser: LegacyBrowser?) {
        if (browser == null) return
        if (searchBrowser === browser) searchBrowser = null
        failPendingLegacySearch(browser)
        runCatching { browser.disconnect() }
    }

    private fun fail(message: String, restricted: Boolean = false) {
        _status.value = Status.Failed(MediaError(message, restricted = restricted))
    }

    /** The error for a list that failed without the app saying why. */
    fun loadListError() = MediaError(context.getString(R.string.media_error_load_list))

    /** The generic search failure (also the search level's fallback error). */
    fun searchError() = MediaError(context.getString(R.string.media_error_search_app, app.label))

    private class RetryableSearchException(val error: MediaError) : Exception(error.message)

    private fun isDisconnectedResult(result: LibraryResult<*>): Boolean {
        val code = result.resultCode
        val se = result.sessionError?.code
        return code == LibraryResult.RESULT_ERROR_SESSION_DISCONNECTED ||
            se == SessionError.ERROR_SESSION_DISCONNECTED
    }

    private fun searchErrorOf(result: LibraryResult<*>): MediaError {
        val code = result.resultCode
        val se = result.sessionError?.code
        val searchSpecific = code == LibraryResult.RESULT_ERROR_SESSION_DISCONNECTED ||
            code == LibraryResult.RESULT_ERROR_NOT_SUPPORTED ||
            se == SessionError.ERROR_SESSION_DISCONNECTED ||
            se == SessionError.ERROR_NOT_SUPPORTED
        return if (searchSpecific) searchError() else errorOf(result)
    }

    /** Reconnects/reloads root (bounded) before retrying a search whose session dropped. */
    private suspend fun awaitSearchReady(): Boolean {
        if (browser?.isConnected != true) {
            val dead = browser
            if (dead != null) {
                runCatching { dead.release() }
                browser = null
                dropLegacy()
            }
            reconnects = 0
            connect()
        } else {
            retry()
        }
        // A root load may spawn a replacement reconnect job, so keep joining the latest
        // connectJob until it settles or the timeout expires.
        withTimeoutOrNull(CONNECT_TIMEOUT_MS) {
            while (true) {
                val job = connectJob ?: break
                job.join()
                if (connectJob === job) break
            }
        }
        return browser?.isConnected == true && _status.value is Status.Ready
    }

    /** One page of [parentId]'s children. Throws [BrowseException]. */
    suspend fun children(parentId: String, page: Int, pageSize: Int): List<MediaItem> {
        val b = connected()
        val result = try {
            b.getChildren(parentId, page, pageSize, null).await()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            throw BrowseException(loadListError())
        }
        if (result.resultCode != LibraryResult.RESULT_SUCCESS) throw BrowseException(errorOf(result))
        return result.value.orEmpty()
    }

    /**
     * Searches: media3 delivers results in two steps, `search()` then `onSearchResultChanged`, then
     * `getSearchResult()`. Some apps never notify, so we fetch anyway after a short wait.
     */
    suspend fun search(query: String, pageSize: Int): List<MediaItem> {
        if (browser?.isConnected != true && !awaitSearchReady()) {
            throw BrowseException(searchError())
        }
        return if (!library) {
            // Legacy MediaBrowserService(Compat): direct Android Auto-style support browser search.
            // Serialize so a stale/cancelled search can never disconnect a newer search's browser.
            legacySearchMutex.withLock {
                try {
                    legacySearchOnce(query, pageSize)
                } catch (e: RetryableSearchException) {
                    if (!awaitSearchReady()) throw BrowseException(e.error)
                    try {
                        legacySearchOnce(query, pageSize)
                    } catch (retry: RetryableSearchException) {
                        throw BrowseException(retry.error)
                    }
                }
            }
        } else {
            try {
                searchOnce(query, pageSize)
            } catch (e: RetryableSearchException) {
                if (!awaitSearchReady()) throw BrowseException(e.error)
                try {
                    searchOnce(query, pageSize)
                } catch (retry: RetryableSearchException) {
                    throw BrowseException(retry.error)
                }
            }
        }
    }

    private sealed interface LegacySearchReply {
        data class Found(val items: List<LegacyBrowser.MediaItem>) : LegacySearchReply
        data object Failed : LegacySearchReply
    }

    /**
     * Connects the direct support MediaBrowserCompat for legacy search with Android Auto's
     * non-null root hints (same keys as [rootHints], no synthetic SEARCH_SUPPORTED key). Lazy:
     * only called when search actually runs; failures map to searchError without touching the
     * browse connection/status.
     */
    private suspend fun connectLegacySearch(): LegacyBrowser? {
        searchBrowser?.takeIf { it.isConnected }?.let { return it }
        dropLegacySearch()
        var created: LegacyBrowser? = null
        val connected = try {
            withTimeoutOrNull(CONNECT_TIMEOUT_MS) {
                suspendCancellableCoroutine<Boolean> { cont ->
                    var owned: LegacyBrowser? = null
                    val callback = object : LegacyBrowser.ConnectionCallback() {
                        override fun onConnected() {
                            if (legacyConnectCont === cont) {
                                legacyConnectCont = null
                                legacyConnectBrowser = null
                            }
                            if (cont.isActive) cont.resume(true)
                        }

                        override fun onConnectionFailed() = onLegacySearchBrowserLost(owned)

                        override fun onConnectionSuspended() = onLegacySearchBrowserLost(owned)
                    }
                    legacyConnectCont = cont
                    cont.invokeOnCancellation {
                        if (legacyConnectCont === cont) {
                            legacyConnectCont = null
                            legacyConnectBrowser = null
                        }
                    }
                    try {
                        val browser = LegacyBrowser(context, app.service, callback, rootHints())
                        owned = browser
                        created = browser
                        legacyConnectBrowser = browser
                        searchBrowser = browser
                        browser.connect()
                    } catch (e: Exception) {
                        legacyConnectCont = null
                        legacyConnectBrowser = null
                        Log.w(TAG, "legacy search browser for ${app.packageName} failed: $e")
                        if (cont.isActive) cont.resume(false)
                    }
                }
            }
        } catch (e: CancellationException) {
            created?.let { dropLegacySearch(only = it) }
            throw e
        }
        val sb = created ?: searchBrowser
        if (connected != true || sb == null || !sb.isConnected) {
            Log.w(TAG, "legacy search browser for ${app.packageName} did not connect")
            dropLegacySearch(only = sb)
            return null
        }
        return sb
    }

    private suspend fun legacySearchOnce(query: String, pageSize: Int): List<MediaItem> {
        val sb = connectLegacySearch() ?: throw RetryableSearchException(searchError())
        val reply = try {
            withTimeoutOrNull(SEARCH_TIMEOUT_MS) {
                suspendCancellableCoroutine<LegacySearchReply> { cont ->
                    val callback = object : LegacyBrowser.SearchCallback() {
                        override fun onSearchResult(query: String, extras: Bundle?, items: List<LegacyBrowser.MediaItem>) {
                            if (legacyReplyCont === cont) {
                                legacyReplyCont = null
                                legacyReplyBrowser = null
                            }
                            if (cont.isActive) cont.resume(LegacySearchReply.Found(items))
                        }

                        override fun onError(query: String, extras: Bundle?) {
                            if (legacyReplyCont === cont) {
                                legacyReplyCont = null
                                legacyReplyBrowser = null
                            }
                            if (cont.isActive) cont.resume(LegacySearchReply.Failed)
                        }
                    }
                    legacyReplyCont = cont
                    legacyReplyBrowser = sb
                    cont.invokeOnCancellation {
                        if (legacyReplyCont === cont) {
                            legacyReplyCont = null
                            legacyReplyBrowser = null
                        }
                    }
                    try {
                        sb.search(query, Bundle.EMPTY, callback)
                    } catch (e: Exception) {
                        if (legacyReplyCont === cont) {
                            legacyReplyCont = null
                            legacyReplyBrowser = null
                        }
                        Log.w(TAG, "legacy search call for ${app.packageName} failed: $e")
                        if (cont.isActive) cont.resumeWithException(e)
                    }
                }
            }
        } catch (e: CancellationException) {
            // Cancelled refresh/back: disconnect only this call's browser so no stale callback lingers.
            dropLegacySearch(only = sb)
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "legacy search for ${app.packageName} failed: $e")
            dropLegacySearch(only = sb)
            throw RetryableSearchException(searchError())
        }
        return when (reply) {
            is LegacySearchReply.Found -> {
                // Copy all fields on main, then bound the page and convert/compress icons off-main.
                val limit = pageSize.coerceIn(1, MAX_LEGACY_SEARCH_RESULTS)
                val data = reply.items.take(limit).map { it.toSearchData() }
                withContext(Dispatchers.Default) {
                    data.mapNotNull { item ->
                        runCatching { item.toMedia3Item() }
                            .onFailure { Log.w(TAG, "legacy search item conversion failed: $it") }
                            .getOrNull()
                    }
                }
            }
            LegacySearchReply.Failed -> {
                if (!sb.isConnected) {
                    dropLegacySearch(only = sb)
                    throw RetryableSearchException(searchError())
                }
                throw BrowseException(searchError())
            }
            null -> {
                // Timed out: if the browser itself dropped it is retryable; always release this call's
                // browser so no pending service callback lingers.
                val stillConnected = sb.isConnected
                dropLegacySearch(only = sb)
                if (!stillConnected) throw RetryableSearchException(searchError())
                throw BrowseException(searchError())
            }
        }
    }

    private data class LegacySearchItemData(
        val mediaId: String,
        val title: String?,
        val subtitle: String?,
        val description: String?,
        val extras: Bundle?,
        val artworkUri: android.net.Uri?,
        val icon: Bitmap?,
        val browsable: Boolean,
        val playable: Boolean,
    )

    /** Copy platform/parcelable fields on the main thread before converting in the background. */
    private fun LegacyBrowser.MediaItem.toSearchData(): LegacySearchItemData {
        val desc = description
        return LegacySearchItemData(
            mediaId = mediaId ?: desc?.mediaId ?: "",
            title = desc?.title?.toString(),
            subtitle = desc?.subtitle?.toString(),
            description = desc?.description?.toString(),
            extras = desc?.extras?.let { Bundle(it) },
            artworkUri = desc?.iconUri,
            icon = desc?.iconBitmap,
            browsable = isBrowsable,
            playable = isPlayable,
        )
    }

    private fun LegacySearchItemData.toMedia3Item(): MediaItem {
        val metadata = MediaMetadata.Builder()
            .setIsBrowsable(browsable)
            .setIsPlayable(playable)
        title?.let { metadata.setTitle(it) }
        subtitle?.let { metadata.setSubtitle(it) }
        description?.let { metadata.setDescription(it) }
        extras?.let { metadata.setExtras(it) }
        artworkUri?.let { metadata.setArtworkUri(it) }
        legacyArtworkData(icon)?.let { metadata.setArtworkData(it) }
        return MediaItem.Builder()
            .setMediaId(mediaId)
            .setMediaMetadata(metadata.build())
            .build()
    }

    /** Bounded bitmap-to-bytes conversion for legacy search item icons (PNG with alpha, else JPEG). */
    private fun legacyArtworkData(bitmap: Bitmap?): ByteArray? {
        if (bitmap == null || bitmap.isRecycled || bitmap.width <= 0 || bitmap.height <= 0) return null
        return runCatching {
            val maxPx = MediaKeys.ART_SIZE_PX
            val scaled = if (bitmap.width > maxPx || bitmap.height > maxPx) {
                val scale = minOf(maxPx.toFloat() / bitmap.width, maxPx.toFloat() / bitmap.height)
                Bitmap.createScaledBitmap(
                    bitmap,
                    (bitmap.width * scale).toInt().coerceAtLeast(1),
                    (bitmap.height * scale).toInt().coerceAtLeast(1),
                    true,
                )
            } else {
                bitmap
            }
            try {
                val out = java.io.ByteArrayOutputStream()
                if (scaled.hasAlpha()) {
                    scaled.compress(Bitmap.CompressFormat.PNG, 100, out)
                } else {
                    scaled.compress(Bitmap.CompressFormat.JPEG, 88, out)
                }
                var bytes = out.toByteArray()
                if (bytes.isEmpty() || bytes.size > MAX_LEGACY_ART_BYTES) {
                    out.reset()
                    scaled.compress(Bitmap.CompressFormat.JPEG, 82, out)
                    bytes = out.toByteArray()
                }
                bytes.takeIf { it.isNotEmpty() && it.size <= MAX_LEGACY_ART_BYTES }
            } finally {
                if (scaled !== bitmap) scaled.recycle()
            }
        }.getOrNull()
    }

    private suspend fun searchOnce(query: String, pageSize: Int): List<MediaItem> = coroutineScope {
        val b = connected()
        val notified = async(start = CoroutineStart.UNDISPATCHED) {
            withTimeoutOrNull(SEARCH_NOTIFY_TIMEOUT_MS) { searchDone.first { it == query } }
        }
        val started = try {
            b.search(query, null).await()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            notified.cancel()
            val err = searchError()
            if (browser?.isConnected != true) throw RetryableSearchException(err)
            throw BrowseException(err)
        }
        if (started.resultCode != LibraryResult.RESULT_SUCCESS) {
            notified.cancel()
            val err = searchErrorOf(started)
            if (isDisconnectedResult(started)) throw RetryableSearchException(err)
            throw BrowseException(err)
        }
        notified.await()
        val result = try {
            b.getSearchResult(query, 0, pageSize, null).await()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val err = searchError()
            if (browser?.isConnected != true) throw RetryableSearchException(err)
            throw BrowseException(err)
        }
        if (result.resultCode != LibraryResult.RESULT_SUCCESS) {
            val err = searchErrorOf(result)
            if (isDisconnectedResult(result)) throw RetryableSearchException(err)
            throw BrowseException(err)
        }
        result.value.orEmpty()
    }

    /**
     * Plays a browse item the way Android Auto does: we hand the app only the chosen item and it
     * builds the queue itself (rest of the album, playlist...). Passing our own list as the queue
     * would bypass the app's logic and make it resolve every item.
     *
     * Legacy apps get playFromMediaId, like from Android Auto (search results too): media3 would
     * turn an item with a media URI into playFromUri/prepareFromUri, which many apps ignore.
     * media3 apps resolve the item in onAddMediaItems/onSetMediaItems.
     */
    fun play(item: MediaItem) {
        val b = browser ?: return connect()
        val legacy = legacyController()
        if (legacy != null) {
            legacy.transportControls.playFromMediaId(item.mediaId, null)
            return
        }
        b.setMediaItem(item)
        // playWhenReady before prepare, so the app starts as soon as it is ready
        b.play()
        b.prepare()
    }

    /** A framework controller of the legacy app's session, from [legacyBrowser]'s token. */
    private fun legacyController(): FwController? {
        if (library) return null
        val fw = legacyBrowser?.takeIf { it.isConnected } ?: return null
        legacyController?.let { return it }
        return try {
            FwController(context, fw.sessionToken).also { legacyController = it }
        } catch (e: RuntimeException) {
            Log.w(TAG, "no session controller for ${app.packageName}: $e")
            null
        }
    }

    /**
     * Subscribes to exactly [ids] (the levels on screen), so the app can tell us when their children
     * change ([childrenChanged]): a library scan finishing, a sign-in... Kept across reconnects.
     */
    fun watch(ids: Set<String>) {
        val wanted = ids.filterTo(HashSet()) { it.isNotEmpty() } // media3 throws on empty ids
        val b = browser?.takeIf { it.isConnected }
        if (b != null) {
            (watched - wanted).forEach {
                pendingSubscriptions -= it
                b.unsubscribe(it)
            }
            (wanted - watched).forEach { subscribe(b, it) }
        }
        watched = wanted
    }

    /**
     * Legacy apps answer a subscription with the children right away, which media3 reports as a
     * change: until the subscription is acknowledged, a "change" is only that first answer.
     */
    private fun subscribe(b: MediaBrowser, parentId: String) {
        pendingSubscriptions += parentId
        val future = b.subscribe(parentId, null)
        future.addListener({ if (browser === b) pendingSubscriptions -= parentId }, MoreExecutors.directExecutor())
    }

    private fun connected(): MediaBrowser =
        browser?.takeIf { it.isConnected } ?: throw BrowseException(MediaError(context.getString(R.string.media_error_not_connected, app.label)))

    // ------------------------------------------------------------- transport (PlaybackSource)

    /** Play/pause requested while the browser was connecting: true play, false pause, null none. */
    private var pendingPlay: Boolean? = null
    /** Next/previous taps requested while the browser was connecting; applied after connect. */
    private var pendingNext = 0
    private var pendingPrevious = 0

    override fun playPause() {
        val b = browser?.takeIf { it.isConnected }
        if (b == null) {
            // Connecting: remember the play request and apply it once the browser is connected.
            pendingPlay = true
            connect()
            return
        }
        pendingPlay = null
        if (Util.handlePlayPauseButtonAction(b)) return
        // Restricted session / command unavailable: prefer the same-package system session; a
        // global play key is only a last resort to start a restricted app that isn't playing yet.
        val session = sessionFallback()
        if (session != null) {
            session.playPause()
        } else if (!b.isPlaying) {
            dispatchMediaKey(KeyEvent.KEYCODE_MEDIA_PLAY)
        }
    }

    override fun pause() {
        val b = browser?.takeIf { it.isConnected }
        if (b == null) {
            if (connectJob?.isActive == true) pendingPlay = false
            sessionFallback()?.pause()
            return
        }
        if (b.isCommandAvailable(Player.COMMAND_PLAY_PAUSE)) {
            pendingPlay = null
            b.pause()
            return
        }
        sessionFallback()?.pause()
    }

    override fun next() {
        val b = browser?.takeIf { it.isConnected }
        if (b == null) {
            pendingNext++
            connect()
            return
        }
        if (b.isCommandAvailable(Player.COMMAND_SEEK_TO_NEXT) ||
            b.isCommandAvailable(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)) {
            b.seekToNext()
            return
        }
        sessionFallback()?.next()
    }

    override fun previous() {
        val b = browser?.takeIf { it.isConnected }
        if (b == null) {
            pendingPrevious++
            connect()
            return
        }
        if (b.isCommandAvailable(Player.COMMAND_SEEK_TO_PREVIOUS) ||
            b.isCommandAvailable(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)) {
            b.seekToPrevious()
            return
        }
        sessionFallback()?.previous()
    }

    override fun seekTo(positionMs: Long) {
        browser?.seekTo(positionMs)
    }

    override fun skipTo(entry: QueueEntry) {
        browser?.seekToDefaultPosition(entry.id.toInt())
    }

    /** Applies play/pause and skip taps asked for while [doConnect] was still connecting [b]. */
    private fun applyPending(b: MediaBrowser) {
        pendingPlay?.let { pending ->
            pendingPlay = null
            val canPlayPause = b.isCommandAvailable(Player.COMMAND_PLAY_PAUSE)
            if (pending) {
                if (canPlayPause) {
                    b.play()
                    if (b.playbackState == Player.STATE_IDLE && b.isCommandAvailable(Player.COMMAND_PREPARE)) b.prepare()
                } else {
                    playFallback()
                }
            } else {
                if (canPlayPause) b.pause() else pauseFallback()
            }
        }
        val previousCount = pendingPrevious
        pendingPrevious = 0
        repeat(previousCount) {
            if (b.isCommandAvailable(Player.COMMAND_SEEK_TO_PREVIOUS) ||
                b.isCommandAvailable(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)) {
                b.seekToPrevious()
            } else {
                sessionFallback()?.previous()
            }
        }
        val nextCount = pendingNext
        pendingNext = 0
        repeat(nextCount) {
            if (b.isCommandAvailable(Player.COMMAND_SEEK_TO_NEXT) ||
                b.isCommandAvailable(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)) {
                b.seekToNext()
            } else {
                sessionFallback()?.next()
            }
        }
    }

    private fun playFallback() {
        val session = sessionFallback()
        if (session != null) {
            if (!session.state.value.isPlayingNow()) session.playPause()
        } else {
            // Starting a restricted app may need the media button before its session appears.
            dispatchMediaKey(KeyEvent.KEYCODE_MEDIA_PLAY)
        }
    }

    private fun pauseFallback() {
        // Never send a global pause key here: with a connection selected it could pause another app.
        sessionFallback()?.pause()
    }

    private fun sessionFallback(): PlaybackSource? = sessionLookup()?.takeIf { it !== this }

    /** Last-resort transport: send a media button key to the active system session. */
    private fun dispatchMediaKey(keyCode: Int) {
        val am = context.getSystemService(AudioManager::class.java) ?: return
        runCatching {
            am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
            am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
        }
    }

    // ------------------------------------------------------------- state

    private val playerListener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) = updateState()
    }

    private val listener = object : MediaBrowser.Listener {
        override fun onDisconnected(controller: MediaController) = onLost(controller)

        override fun onSearchResultChanged(browser: MediaBrowser, query: String, itemCount: Int, params: LibraryParams?) {
            searchDone.tryEmit(query)
        }

        override fun onChildrenChanged(browser: MediaBrowser, parentId: String, itemCount: Int, params: LibraryParams?) {
            if (browser !== this@MediaConnection.browser || parentId !in watched || parentId in pendingSubscriptions) return
            childrenChanged?.invoke(parentId)
        }

        override fun onCustomLayoutChanged(controller: MediaController, layout: MutableList<CommandButton>) = updateState()

        override fun onAvailableSessionCommandsChanged(controller: MediaController, commands: androidx.media3.session.SessionCommands) = updateState()

        /** Non-fatal errors the app sends to controllers (e.g. "sign in"); shown for a while. */
        override fun onError(controller: MediaController, sessionError: SessionError) {
            val (label, intent) = errorAction(sessionError.extras)
            notice = MediaError(sessionError.message.takeIf { it.isNotBlank() && it != DEFAULT_SESSION_MESSAGE }
                ?: errorText(context, sessionError.code, app.label), label, intent)
            updateState()
            noticeJob?.cancel()
            noticeJob = scope.launch {
                delay(NOTICE_MS)
                notice = null
                updateState()
            }
        }
    }

    /** The app's process died or it dropped us: reconnect with backoff, as long as we are wanted. */
    private fun onLost(controller: MediaController) {
        if (controller !== browser) return
        Log.i(TAG, "${app.packageName} disconnected")
        browser = null
        // a root load still running for the dead connection must not overwrite the status later
        connectJob?.cancel()
        controller.release()
        dropLegacy()
        pendingSubscriptions.clear()
        updateState()
        if (released) return
        if (reconnects >= MAX_RECONNECTS) {
            fail(context.getString(R.string.media_error_stopped, app.label))
            return
        }
        _status.value = Status.Connecting
        val wait = 1_000L shl reconnects++
        connectJob = scope.launch {
            delay(wait)
            doConnect()
        }
    }

    private fun updateState() {
        val b = browser
        if (b == null || !b.isConnected) {
            _state.value = SourceState(error = notice)
            return
        }
        val md = b.mediaMetadata
        val hasMedia = b.currentMediaItem != null || md.title != null
        val info = if (!hasMedia) null else PlaybackInfo(
            packageName = packageName,
            title = (md.title ?: md.displayTitle ?: "").toString(),
            artist = (md.artist ?: md.albumArtist ?: md.subtitle ?: "").toString(),
            album = (md.albumTitle ?: "").toString(),
            art = artFor(md),
            playing = b.isPlaying,
            positionMs = b.currentPosition.coerceAtLeast(0),
            durationMs = b.duration.takeIf { it != C.TIME_UNSET }?.coerceAtLeast(0) ?: 0,
            sampledAtMs = SystemClock.elapsedRealtime(),
        )
        val error = b.playerError?.let { e ->
            val (label, intent) = errorAction(e.extras)
            MediaError(e.message?.takeIf { it.isNotBlank() } ?: errorText(context, e.errorCode, app.label), label, intent)
        } ?: notice
        _state.value = SourceState(
            info = info,
            showPause = !Util.shouldShowPlayButton(b),
            canPrevious = b.isCommandAvailable(Player.COMMAND_SEEK_TO_PREVIOUS),
            canNext = b.isCommandAvailable(Player.COMMAND_SEEK_TO_NEXT),
            canSeek = b.isCommandAvailable(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM) && b.isCurrentMediaItemSeekable,
            actions = actionsOf(b),
            queue = queueOf(b),
            error = error,
        )
    }

    /** Current art, loading it in the background when the metadata points at new art. */
    private fun artFor(md: MediaMetadata): Bitmap? {
        val key = ArtLoader.artKey(md.artworkUri, md.artworkData, packageName, MediaKeys.ART_SIZE_PX)
        if (key == artKey) return artBitmap
        artKey = key
        artBitmap = art.cached(key)
        artJob?.cancel()
        if (key != null && artBitmap == null) {
            val uri = md.artworkUri
            val data = md.artworkData
            artJob = scope.launch {
                val bmp = art.art(uri, data, packageName)
                if (artKey == key && bmp != null) {
                    artBitmap = bmp
                    updateState()
                }
            }
        }
        return artBitmap
    }

    /** App buttons beyond play/pause/previous/next (like, shuffle, speed...). */
    @Suppress("DEPRECATION")
    private fun actionsOf(b: MediaBrowser): List<CustomAction> =
        b.customLayout
            .filter { it.isEnabled && it.sessionCommand != null }
            .filterNot { MediaActionLabels.isTransportDuplicate(it.displayName) }
            .take(MAX_ACTIONS)
            .map { button ->
                val own = CommandButton.getIconResIdForIconConstant(button.icon)
                val icon = when {
                    own != 0 -> IconRef(null, own)
                    button.iconResId != 0 -> IconRef(packageName, button.iconResId)
                    button.iconUri != null -> IconRef(packageName, 0, button.iconUri)
                    else -> null
                }
                val command = button.sessionCommand!!
                CustomAction(
                    id = command.customAction,
                    label = (button.displayName as CharSequence?)?.toString().orEmpty(),
                    icon = icon,
                    run = { browser?.sendCustomCommand(command, android.os.Bundle.EMPTY) },
                )
            }

    /** The play queue around the current item (huge playlists are cut). */
    private fun queueOf(b: MediaBrowser): List<QueueEntry> {
        if (!b.isCommandAvailable(Player.COMMAND_GET_TIMELINE)) return emptyList()
        val timeline = b.currentTimeline
        if (timeline.isEmpty || timeline.windowCount < 2) return emptyList()
        val current = b.currentMediaItemIndex
        val start = (current - QUEUE_BEFORE).coerceAtLeast(0)
        val end = (start + MAX_QUEUE).coerceAtMost(timeline.windowCount)
        val window = Timeline.Window()
        return (start until end).map { i ->
            val item = timeline.getWindow(i, window).mediaItem
            QueueEntry(i.toLong(), item.titleText, item.subtitleText, i == current)
        }
    }

    private fun errorOf(result: LibraryResult<*>): MediaError {
        val se = result.sessionError
        val code = result.resultCode
        val message = se?.message?.takeIf { it.isNotBlank() && it != DEFAULT_SESSION_MESSAGE } ?: errorText(context, code, app.label)
        val (label, intent) = errorAction(se?.extras)
        val restricted = code == SessionError.ERROR_PERMISSION_DENIED || se?.code == SessionError.ERROR_PERMISSION_DENIED
        return MediaError(message, label, intent, restricted)
    }

    /** Disconnects for good. */
    fun release() {
        released = true
        pendingPlay = null
        pendingNext = 0
        pendingPrevious = 0
        scope.cancel()
        browser?.release()
        browser = null
        dropLegacy()
        childrenChanged = null
    }

    companion object {
        private const val TAG = "AareMedia"
        private const val CONNECT_TIMEOUT_MS = 10_000L
        private const val SEARCH_NOTIFY_TIMEOUT_MS = 3_000L
        private const val SEARCH_TIMEOUT_MS = 10_000L
        private const val MAX_LEGACY_ART_BYTES = 512 * 1024
        private const val MAX_LEGACY_SEARCH_RESULTS = 200
        private const val NOTICE_MS = 10_000L
        private const val MAX_RECONNECTS = 5
        private const val MAX_ACTIONS = 4
        private const val MAX_QUEUE = 200
        private const val QUEUE_BEFORE = 20

        /** media3's placeholder message when a session sends an error without one. */
        private const val DEFAULT_SESSION_MESSAGE = "no error message provided"

        private val TRANSPORT_COMMANDS = setOf(
            Player.COMMAND_PLAY_PAUSE,
            Player.COMMAND_SEEK_TO_PREVIOUS, Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM,
            Player.COMMAND_SEEK_TO_NEXT, Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
        )

        /** What Android Auto tells media apps about itself, as connection and root hints. */
        fun rootHints() = Bundle().apply {
            putInt(MediaKeys.ROOT_CHILDREN_LIMIT, MediaKeys.ROOT_CHILDREN_LIMIT_VALUE)
            putInt(MediaKeys.ROOT_CHILDREN_SUPPORTED_FLAGS, MediaKeys.FLAG_BROWSABLE)
            putInt(MediaKeys.MEDIA_ART_SIZE_PIXELS, MediaKeys.ART_SIZE_PX)
            putInt(MediaKeys.CUSTOM_BROWSER_ACTION_LIMIT, 0)
            // No EXTRA_RECENT/OFFLINE/SUGGESTED: Android Auto only sends them to ask for those special
            // roots, and some apps (VLC) only check that the key is there, not its value.
        }

        /** Android Auto's root params for media3 apps: the same, but browsable-only as media3's boolean. */
        fun libraryHints() = rootHints().apply {
            remove(MediaKeys.ROOT_CHILDREN_SUPPORTED_FLAGS)
            putBoolean(MediaConstants.EXTRA_KEY_ROOT_CHILDREN_BROWSABLE_ONLY, true)
        }
    }
}
