package dev.caraalink.media

import android.content.ComponentName
import android.content.Context
import android.media.AudioManager
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.SystemClock
import android.util.Log
import android.view.KeyEvent
import dev.caraalink.carapp.fauto.notify.CarNotificationListener
import java.util.concurrent.Executors

/**
 * Silences whatever is playing on the phone when AutoDeck disconnects or is turned off.
 *
 * Releasing our own MediaBrowser/MediaController or stopping the AA audio sink is not
 * enough on its own: a media app keeps its own playback after its controller goes away
 * (and on Android Auto the projected app is what requested the audio we decoded).
 * Pausing every active playing [android.media.session.MediaSession] stops music and
 * video sound across the AA, desktop and standalone car screens; when notification
 * access is missing (active sessions unreadable) the standard pause media key is sent
 * to the current media button session instead. All binder work is off the main thread.
 */
object PlaybackStopper {
    private const val TAG = "PlaybackStopper"

    internal val PLAYING_STATES = setOf(
        PlaybackState.STATE_PLAYING,
        PlaybackState.STATE_BUFFERING,
        PlaybackState.STATE_CONNECTING,
        PlaybackState.STATE_FAST_FORWARDING,
        PlaybackState.STATE_REWINDING,
    )

    /** Serialized background worker: binder calls here never block the caller/main thread. */
    private val worker = Executors.newSingleThreadExecutor { r ->
        Thread(r, "PlaybackStopper").apply { isDaemon = true }
    }

    /** True when [state] means the session is producing (or about to produce) sound. */
    internal fun isPlaying(state: Int?): Boolean = state != null && state in PLAYING_STATES

    /** Whether a session advertising [actions] can be asked to pause. Unknown (0) is assumed to support it. */
    internal fun canPause(actions: Long): Boolean =
        actions == 0L || (actions and (PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE)) != 0L

    /**
     * Decide whether the pause media key fallback is needed. Only useful when session access
     * was unavailable, or a playing session was found that we could not pause; when every
     * playing session was paused (or none was playing) the key is redundant.
     */
    internal fun needsPauseKeyFallback(sessionsReadable: Boolean, playingSessions: Int, pausedSessions: Int): Boolean =
        !sessionsReadable || (playingSessions > 0 && pausedSessions < playingSessions)

    /** Fire-and-forget: pauses every active playing media session on a background worker. */
    fun pauseActiveMedia(context: Context) {
        val app = context.applicationContext ?: context
        runCatching { worker.execute { runCatching { pauseActiveMediaNow(app) }.onFailure { Log.d(TAG, "pause failed: $it") } } }
    }

    private fun pauseActiveMediaNow(app: Context) {
        var sessionsReadable = false
        var playingSessions = 0
        var pausedSessions = 0
        runCatching {
            val manager = app.getSystemService(MediaSessionManager::class.java) ?: return@runCatching
            val listener = ComponentName(app, CarNotificationListener::class.java)
            val controllers = manager.getActiveSessions(listener)
            sessionsReadable = true
            for (controller in controllers) {
                if (controller.packageName == app.packageName) continue
                val state = controller.playbackState ?: continue
                if (!isPlaying(state.state)) continue
                playingSessions++
                if (!canPause(state.actions)) continue
                val paused = runCatching { controller.transportControls.pause() }.isSuccess
                if (paused) pausedSessions++
            }
        }.onFailure { Log.d(TAG, "active sessions unavailable, using media key: $it") }
        if (needsPauseKeyFallback(sessionsReadable, playingSessions, pausedSessions)) dispatchPauseKey(app)
    }

    private fun dispatchPauseKey(context: Context) {
        runCatching {
            val am = context.getSystemService(AudioManager::class.java) ?: return
            val now = SystemClock.uptimeMillis()
            am.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PAUSE, 0))
            am.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_PAUSE, 0))
        }.onFailure { Log.d(TAG, "pause media key failed: $it") }
    }
}
