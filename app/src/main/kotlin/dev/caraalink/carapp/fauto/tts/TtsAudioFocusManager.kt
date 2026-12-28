package dev.caraalink.carapp.fauto.tts

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.util.Log
import kotlin.math.roundToInt

/**
 * Owns the audio focus request for assistant speech. All engines pass [audioAttributes] to both
 * the focus request and their TTS/AudioTrack output so Android routes them identically.
 *
 * Three modes:
 *  - [TtsDuckMode.DUCK]: transient focus that ducks other audio.
 *  - [TtsDuckMode.PAUSE]: transient focus that pauses other audio.
 *  - [TtsDuckMode.SOFTWARE_VOLUME]: transients may-duck focus plus lowering the music stream volume
 *    in software while speaking (restored on release).
 *
 * Every token has a safety timeout so a forgotten release can't leave music ducked/paused forever.
 */
class TtsAudioFocusManager(context: Context) {

    private val appContext = context.applicationContext
    private val audioManager: AudioManager? = appContext.getSystemService(AudioManager::class.java)
    private val main = Handler(Looper.getMainLooper())

    /** Built once and shared with the engines so focus and output use the exact same attributes object. */
    val audioAttributes: AudioAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ASSISTANT)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()

    private val focusListener = AudioManager.OnAudioFocusChangeListener { }

    private val activeTokens = LinkedHashSet<TtsFocusToken>()

    /** A focus hold. [release] is idempotent. */
    class TtsFocusToken internal constructor(
        val mode: TtsDuckMode,
        private val manager: TtsAudioFocusManager,
        internal val request: AudioFocusRequest?,
        @Volatile internal var softwareDuckHeld: Boolean = false,
        @Volatile internal var released: Boolean = false,
    ) {
        fun release() = manager.release(this)
    }

    /** Requests audio focus according to [mode]; never throws. */
    fun acquire(mode: TtsDuckMode): TtsFocusToken {
        val request = runCatching { buildRequest(mode) }.getOrNull()
        val am = audioManager
        if (request != null && am != null) {
            runCatching { am.requestAudioFocus(request) }
        }
        val token = TtsFocusToken(mode, this, request)
        if (mode == TtsDuckMode.SOFTWARE_VOLUME && am != null) {
            token.softwareDuckHeld = true
            SoftwareDuck.acquire(am)
        }
        synchronized(activeTokens) { activeTokens.add(token) }
        armTimeout(token)
        return token
    }

    private fun buildRequest(mode: TtsDuckMode): AudioFocusRequest {
        val gain = when (mode) {
            TtsDuckMode.PAUSE -> AudioManager.AUDIOFOCUS_GAIN_TRANSIENT
            TtsDuckMode.DUCK, TtsDuckMode.SOFTWARE_VOLUME -> AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK
        }
        return AudioFocusRequest.Builder(gain)
            .setAudioAttributes(audioAttributes)
            .setAcceptsDelayedFocusGain(false)
            .setWillPauseWhenDucked(false)
            .setOnAudioFocusChangeListener(focusListener, main)
            .build()
    }

    private val timeoutRunnableFor = HashMap<TtsFocusToken, Runnable>()

    /** (Re)arms the safety timeout that releases [token] if the caller forgets to. */
    fun armTimeout(token: TtsFocusToken, timeoutMs: Long = SAFETY_TIMEOUT_MS) {
        if (token.released) return
        val previous = synchronized(timeoutRunnableFor) { timeoutRunnableFor.remove(token) }
        if (previous != null) main.removeCallbacks(previous)
        val runnable = Runnable {
            synchronized(timeoutRunnableFor) { timeoutRunnableFor.remove(token) }
            release(token)
        }
        synchronized(timeoutRunnableFor) { timeoutRunnableFor[token] = runnable }
        main.postDelayed(runnable, timeoutMs)
    }

    /** Abandons focus, releases any software-duck hold and cancels the timeout. Idempotent. */
    fun release(token: TtsFocusToken?) {
        if (token == null) return
        synchronized(token) {
            if (token.released) return
            token.released = true
        }
        val runnable = synchronized(timeoutRunnableFor) { timeoutRunnableFor.remove(token) }
        if (runnable != null) main.removeCallbacks(runnable)
        synchronized(activeTokens) { activeTokens.remove(token) }
        if (token.softwareDuckHeld) {
            token.softwareDuckHeld = false
            SoftwareDuck.release(audioManager)
        }
        val request = token.request
        if (request != null) {
            runCatching { audioManager?.abandonAudioFocusRequest(request) }
                .onFailure { Log.w(TAG, "abandon focus failed: $it") }
        }
    }

    /** Releases every token currently tracked; tokens acquired concurrently afterwards stay tracked. */
    fun releaseAll() {
        val tokens = synchronized(activeTokens) { activeTokens.toList() }
        tokens.forEach { release(it) }
    }

    /** True while [token] is a live hold owned by this manager. */
    fun isActive(token: TtsFocusToken?): Boolean =
        token != null && !token.released && synchronized(activeTokens) { token in activeTokens }

    companion object {
        private const val TAG = "AutoDeckTtsFocus"
        /** Safety timeout: no speech lasts this long; a stuck duck would be worse than a cut phrase. */
        const val SAFETY_TIMEOUT_MS = 15_000L

        /**
         * Process-wide music-stream ducking shared by every manager instance (controller, voice
         * preview, settings). The original volume is saved once on the first hold, lowered once,
         * and restored only when the last hold is released.
         */
        private object SoftwareDuck {
            private val lock = Any()
            private var holders = 0
            private var originalVolume: Int? = null

            fun acquire(audioManager: AudioManager) {
                synchronized(lock) {
                    if (holders == 0) {
                        runCatching {
                            val current = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
                            if (current > 0) {
                                val target = (current * 0.55f).roundToInt().coerceIn(1, current)
                                if (target < current) {
                                    audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0)
                                    originalVolume = current
                                }
                            }
                        }.onFailure { Log.w(TAG, "software volume duck failed: $it") }
                    }
                    holders++
                }
            }

            fun release(audioManager: AudioManager?) {
                synchronized(lock) {
                    if (holders <= 0) return
                    holders--
                    if (holders == 0) {
                        val original = originalVolume
                        originalVolume = null
                        if (original != null) {
                            runCatching { audioManager?.setStreamVolume(AudioManager.STREAM_MUSIC, original, 0) }
                                .onFailure { Log.w(TAG, "software volume restore failed: $it") }
                        }
                    }
                }
            }
        }
    }
}
