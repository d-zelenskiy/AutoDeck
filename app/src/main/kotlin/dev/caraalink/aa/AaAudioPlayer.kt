package dev.caraalink.aa

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.media.MediaCodec
import android.media.MediaFormat
import android.os.Handler
import android.os.Looper
import android.util.Log
import dev.caraalink.settings.AppSettings
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicBoolean

/** One-way terminal latch: [close] returns true only for the first caller. */
internal class TerminalLatch {
    private val closed = AtomicBoolean(false)
    val isClosed: Boolean get() = closed.get()
    fun close(): Boolean = closed.compareAndSet(false, true)
}

/**
 * Plays the AA media-sink audio channel's AAC-LC stream out the phone's own
 * speaker (or whatever `AudioManager` currently routes to -- same device
 * Android would pick for any other app's audio). Without this the channel
 * negotiates and streams fine but nothing is ever done with the bytes, which
 * is why AA audio was silent regardless of Bluetooth routing: playback was
 * simply never implemented, not a routing bug.
 *
 * AAC-LC needs its AudioSpecificConfig (the codec-config bytes, 2 bytes for
 * the plain LC case) as `csd-0` before the first real frame -- standard
 * MediaCodec usage, not part of the AA protocol itself.
 *
 * Threading: setCodecConfig/feed are serialized on the probe's audio executor.
 * stop() may be called from any thread (main included) and only flips the
 * closed latch; AudioTrack/MediaCodec/HAL teardown runs on a per-instance
 * background thread. The audio-focus listener runs lock-free and is a no-op
 * once closed, so the main thread never waits on codec/track operations.
 */
class AaAudioPlayer(
    private val context: Context,
    private val sampleRate: Int,
    private val channelCount: Int,
    /** True only for the on-phone Car Preview session -- see AaServiceDiscovery.configFromSettings(). */
    private val preview: Boolean = false,
) {

    companion object {
        private const val TAG = "AaAudioPlayer"
    }

    private val lock = Any()
    private val latch = TerminalLatch()
    val isClosed: Boolean get() = latch.isClosed

    private var codec: MediaCodec? = null
    @Volatile private var track: AudioTrack? = null
    @Volatile private var trackStarted = false
    private val bufferInfo = MediaCodec.BufferInfo()
    private var lastCsd0: ByteArray? = null
    private val logger = dev.caraalink.diagnostics.DiagnosticLogger(context, "aa-audio")
    private var focusRequest: AudioFocusRequest? = null
    @Volatile private var pausedByFocus = false
    private val pcmWriter = PcmWriter()

    private class DetachedMedia(val codec: MediaCodec?, val track: AudioTrack?, val focus: AudioFocusRequest?)

    /**
     * No-ops if [csd0] matches what's already configured and a decoder is
     * already running. AA can resend codec config defensively (e.g. a short
     * voice-prompt stream starting while music is already playing) even
     * when nothing actually changed; tearing down and recreating the
     * decoder/track every time that happens was killing whatever was
     * already mid-playback and never resuming it.
     */
    fun setCodecConfig(csd0: ByteArray) {
        if (latch.isClosed) return
        val same = synchronized(lock) { codec != null && track != null && csd0.contentEquals(lastCsd0) }
        if (same) return
        val old = synchronized(lock) {
            lastCsd0 = csd0
            takeMediaLocked()
        }
        releaseMedia(old)
        if (latch.isClosed) return

        val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, sampleRate, channelCount).apply {
            setByteBuffer("csd-0", ByteBuffer.wrap(csd0))
        }
        val c = runCatching {
            MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_AUDIO_AAC).apply {
                configure(format, null, null, 0)
                start()
            }
        }.onFailure {
            Log.w(TAG, "decoder init failed", it)
            logger.log("AAC decoder init failed: $it")
        }.getOrNull() ?: return

        val channelMask = if (channelCount >= 2) AudioFormat.CHANNEL_OUT_STEREO else AudioFormat.CHANNEL_OUT_MONO
        val minBuf = AudioTrack.getMinBufferSize(sampleRate, channelMask, AudioFormat.ENCODING_PCM_16BIT)
        val t = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build(),
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(sampleRate)
                    .setChannelMask(channelMask)
                    .build(),
            )
            .setBufferSizeInBytes(minBuf.coerceAtLeast(4096) * 2)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
        // Routing: preview always uses the phone's own speaker; a real session prefers a
        // connected A2DP device when "BT preferred" is on, else the built-in speaker.
        if (preview) {
            val am = context.getSystemService(AudioManager::class.java)
            val speaker = am?.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
                ?.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
            if (speaker != null) {
                runCatching { t.preferredDevice = speaker }
                logger.log("AA audio (preview) -> built-in speaker (forced)")
            } else {
                logger.log("AA audio (preview) -> default routing (no built-in speaker device found)")
            }
        } else {
            val am = context.getSystemService(AudioManager::class.java)
            val devices = am?.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            val a2dp = if (AppSettings.aaAudioRoute(context) == AppSettings.AaAudioRoute.BT_PREFERRED) {
                devices?.firstOrNull { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP }
            } else null
            when {
                a2dp != null -> {
                    runCatching { t.preferredDevice = a2dp }
                    logger.log("AA audio -> Bluetooth A2DP (${a2dp.productName})")
                }
                else -> {
                    val speaker = devices?.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
                    if (speaker != null) {
                        runCatching { t.preferredDevice = speaker }
                        logger.log("AA audio -> built-in speaker (no A2DP device found/wanted)")
                    } else {
                        logger.log("AA audio -> default routing (no built-in speaker device found)")
                    }
                }
            }
        }
        runCatching {
            val am = context.getSystemService(AudioManager::class.java)
            val vol = am?.getStreamVolume(AudioManager.STREAM_MUSIC)
            val max = am?.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
            logger.log("AA audio: STREAM_MUSIC volume = $vol/$max")
        }
        // NOT t.play() here -- see feed(): starting before real PCM exists leaves the track
        // spinning empty and underrunning repeatedly. Start lazily on the first PCM frame.

        val installed = synchronized(lock) {
            if (latch.isClosed) {
                false
            } else {
                codec = c
                track = t
                trackStarted = false
                pausedByFocus = false
                pcmWriter.reset()
                true
            }
        }
        if (!installed) {
            runCatching { c.stop() }; runCatching { c.release() }
            runCatching { t.release() }
            return
        }
        requestFocus()
    }

    /**
     * Holds Android audio focus while AA audio plays, so system/other apps duck or yield instead of
     * stealing playback on screen unlock. Transient losses are ignored (music keeps playing) and
     * ducking only lowers the volume. The listener never takes [lock]: it runs on the main thread
     * and must not wait on codec/track/HAL operations; it is a no-op once [latch] is closed.
     */
    private fun requestFocus() {
        abandonFocus()
        if (latch.isClosed) return
        val am = context.getSystemService(AudioManager::class.java) ?: return
        val listener = AudioManager.OnAudioFocusChangeListener { change ->
            if (latch.isClosed) return@OnAudioFocusChangeListener
            val t = track ?: return@OnAudioFocusChangeListener
            when (change) {
                AudioManager.AUDIOFOCUS_GAIN -> {
                    if (latch.isClosed) return@OnAudioFocusChangeListener
                    pausedByFocus = false
                    runCatching {
                        t.setVolume(1f)
                        if (trackStarted && t.playState != AudioTrack.PLAYSTATE_PLAYING) t.play()
                    }
                }
                AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> runCatching { t.setVolume(0.25f) }
                AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {}
                AudioManager.AUDIOFOCUS_LOSS -> {
                    pausedByFocus = true
                    runCatching { if (trackStarted) t.pause() }
                    logger.log("AA audio focus lost (paused)")
                }
            }
        }
        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
            .build()
        val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(attrs)
            .setAcceptsDelayedFocusGain(false)
            .setWillPauseWhenDucked(false)
            .setOnAudioFocusChangeListener(listener, Handler(Looper.getMainLooper()))
            .build()
        val result = runCatching { am.requestAudioFocus(req) }.getOrDefault(AudioManager.AUDIOFOCUS_REQUEST_FAILED)
        if (result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
            val kept = synchronized(lock) {
                if (latch.isClosed) {
                    false
                } else {
                    focusRequest = req
                    true
                }
            }
            if (kept) {
                logger.log("AA audio focus granted")
            } else {
                // stop() closed the latch while the request was in flight: don't leave focus held.
                runCatching { am.abandonAudioFocusRequest(req) }
            }
        } else {
            logger.log("AA audio focus request result=$result")
        }
    }

    private fun abandonFocus() {
        val req = synchronized(lock) { focusRequest.also { focusRequest = null } } ?: return
        runCatching { context.getSystemService(AudioManager::class.java)?.abandonAudioFocusRequest(req) }
    }

    fun feed(aacFrame: ByteArray) {
        synchronized(lock) {
            if (latch.isClosed) return
            val c = codec ?: return
            val t = track ?: return
            // Frames are stale while paused.
            if (pausedByFocus) return
            try {
                val inIndex = c.dequeueInputBuffer(10_000)
                if (inIndex >= 0) {
                    val buffer = c.getInputBuffer(inIndex) ?: return
                    buffer.clear()
                    buffer.put(aacFrame)
                    c.queueInputBuffer(inIndex, 0, aacFrame.size, 0, 0)
                }
                var outIndex = c.dequeueOutputBuffer(bufferInfo, 0)
                while (outIndex >= 0) {
                    val out = c.getOutputBuffer(outIndex)
                    if (out != null && bufferInfo.size > 0) {
                        val pcm = ByteArray(bufferInfo.size)
                        out.get(pcm)
                        // Lazy start: the first real PCM is the signal there's actually something to play.
                        if (!trackStarted) {
                            t.play()
                            trackStarted = true
                        } else if (!pausedByFocus && t.playState != AudioTrack.PLAYSTATE_PLAYING) {
                            // Recover from an underrun/route switch without fighting a focus pause.
                            runCatching { t.play() }
                        }
                        // Non-blocking: never stall the caller/lock on a full audio buffer; a partial
                        // write keeps its tail for the next frame instead of chopping the frame.
                        pcmWriter.write(pcm) { buf, offset, size ->
                            t.write(buf, offset, size, AudioTrack.WRITE_NON_BLOCKING)
                        }
                    }
                    c.releaseOutputBuffer(outIndex, false)
                    outIndex = c.dequeueOutputBuffer(bufferInfo, 0)
                }
            } catch (e: Exception) {
                Log.w(TAG, "feed failed", e)
            }
        }
    }

    /** Terminal stop: the latch takes effect immediately; resource teardown happens off-thread. */
    fun stop() {
        if (!latch.close()) return
        runCatching {
            Thread({ runCatching { releaseAll() } }, "AaAudioPlayer-release").apply {
                isDaemon = true
                start()
            }
        }.onFailure { runCatching { releaseAll() } }
    }

    private fun releaseAll() {
        val media = synchronized(lock) { takeMediaLocked() }
        releaseMedia(media)
    }

    /** Caller holds [lock]. Detaches state only; HAL/codec release happens outside the lock. */
    private fun takeMediaLocked(): DetachedMedia {
        pausedByFocus = false
        trackStarted = false
        val c = codec
        codec = null
        val t = track
        track = null
        val f = focusRequest
        focusRequest = null
        pcmWriter.reset()
        return DetachedMedia(c, t, f)
    }

    private fun releaseMedia(media: DetachedMedia) {
        media.focus?.let { req ->
            runCatching { context.getSystemService(AudioManager::class.java)?.abandonAudioFocusRequest(req) }
        }
        media.track?.let { t ->
            runCatching { t.pause() }; runCatching { t.stop() }; runCatching { t.release() }
        }
        media.codec?.let { c ->
            runCatching { c.stop() }; runCatching { c.release() }
        }
    }
}
