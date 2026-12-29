package dev.caraalink.aa

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.util.Log
import dev.caraalink.settings.AppSettings

/** Cancellation-safe running state for mic capture: once cancelled, start is refused. */
internal class CaptureGate {
    private var running = false
    private var cancelled = false

    @Synchronized
    fun tryStart(): Boolean {
        if (cancelled || running) return false
        running = true
        return true
    }

    @Synchronized
    fun startFailed() {
        running = false
    }

    /** @return true when an active capture must be torn down; false if not running/already stopped. */
    @Synchronized
    fun cancel(): Boolean {
        cancelled = true
        if (!running) return false
        running = false
        return true
    }

    @Synchronized
    fun canContinue(): Boolean = running && !cancelled
}

/**
 * Captures the phone's mic and streams it to [onChunk] as raw PCM, in the
 * 16kHz/16-bit/mono format advertised in [AaServiceDiscovery]'s mic service.
 * Matches the chunking cadence of openauto's
 * `MediaSourceService::onMediaSourceDataReady` loop (read -> send -> read).
 *
 * Routing follows Settings > Android Auto > "Mic / speaker": with
 * `BT_PREFERRED` or `PHONE_DIRECT` (default), [AudioSource.VOICE_RECOGNITION] follows
 * whatever `AudioManager` currently treats as the active communication
 * device, which is the connected BT headset/car kit's SCO mic when one is
 * present (same as any other app's call audio) and the on-device mic
 * otherwise. `DEVICE_ONLY` explicitly turns Bluetooth SCO off first so a
 * paired BT device can't be picked even if connected.
 */
class AaMicCapture(
    private val context: Context,
    private val onChunk: (ByteArray) -> Unit,
    /** Called (from the capture thread) if capture stops by itself after starting, e.g. a read error. */
    private val onStopped: (() -> Unit)? = null,
) {

    companion object {
        private const val TAG = "AaMicCapture"
        private const val SAMPLE_RATE = 16_000
        // 20ms per chunk at 16kHz/16-bit/mono.
        private const val CHUNK_BYTES = (SAMPLE_RATE / 50) * 2
    }

    private val lock = Any()
    private val gate = CaptureGate()
    private var thread: Thread? = null
    private var record: AudioRecord? = null

    /** @return true when the capture thread was started; false on init failure or when already started/stopped. */
    @SuppressLint("MissingPermission") // caller is responsible for RECORD_AUDIO having been granted
    fun start(): Boolean {
        synchronized(lock) {
            // stop() may have already run while this start was being scheduled.
            if (!gate.tryStart()) return false
            var rec: AudioRecord? = null
            try {
                val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
                if (AppSettings.aaAudioRoute(context) == AppSettings.AaAudioRoute.DEVICE_ONLY) {
                    runCatching { audioManager?.stopBluetoothSco() }
                    runCatching { audioManager?.isBluetoothScoOn = false }
                }
                val minBuf = AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
                if (minBuf <= 0) {
                    Log.w(TAG, "getMinBufferSize failed: $minBuf")
                    gate.startFailed()
                    return false
                }
                val r = AudioRecord(
                    MediaRecorder.AudioSource.VOICE_RECOGNITION,
                    SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    minBuf.coerceAtLeast(CHUNK_BYTES * 4),
                )
                rec = r
                if (r.state != AudioRecord.STATE_INITIALIZED) {
                    Log.w(TAG, "AudioRecord init failed")
                    runCatching { r.release() }
                    rec = null
                    gate.startFailed()
                    return false
                }
                r.startRecording()
                record = r
                val t = Thread({
                    val buf = ByteArray(CHUNK_BYTES)
                    var failed = false
                    while (gate.canContinue()) {
                        val n = try {
                            r.read(buf, 0, buf.size)
                        } catch (e: Throwable) {
                            // stop() may release the record while this thread is entering read().
                            Log.d(TAG, "mic read stopped: ${e.javaClass.simpleName}")
                            failed = true
                            break
                        }
                        if (n < 0) {
                            failed = true
                            break
                        }
                        if (n > 0) runCatching { onChunk(if (n == buf.size) buf.copyOf() else buf.copyOf(n)) }
                    }
                    if (failed) {
                        // Self-stop (read error): claim the record and reset the gate without calling
                        // stop() from this thread, then release the AudioRecord here. If stop()/close()
                        // already claimed the record under the lock, it owns the teardown and we stay quiet.
                        var recToRelease: AudioRecord? = null
                        var notify = false
                        synchronized(lock) {
                            if (record === r) {
                                record = null
                                if (thread === Thread.currentThread()) thread = null
                                notify = gate.canContinue()
                                gate.cancel()
                                recToRelease = r
                            }
                        }
                        recToRelease?.let { rec ->
                            runCatching { rec.stop() }
                            runCatching { rec.release() }
                        }
                        // A stopped capture (stop() cancelled the gate) must not report an error; a read
                        // failure while still running means the mic went away.
                        if (notify) runCatching { onStopped?.invoke() }
                    }
                }, "AaMicCapture").apply { isDaemon = true }
                t.start()
                thread = t
                return true
            } catch (t: Throwable) {
                // AudioRecord/AudioManager failures must not escape to the protocol/executor thread
                // or leave a half-started record behind.
                Log.w(TAG, "mic start failed", t)
                thread?.let { runCatching { it.interrupt() } }
                thread = null
                record = null
                gate.startFailed()
                rec?.let { r ->
                    runCatching { r.stop() }
                    runCatching { r.release() }
                }
                return false
            }
        }
    }

    fun stop() {
        val t: Thread?
        val rec: AudioRecord?
        synchronized(lock) {
            if (!gate.cancel()) return
            t = thread
            thread = null
            rec = record
            record = null
        }
        t?.interrupt()
        runCatching { rec?.stop() }
        runCatching { rec?.release() }
    }
}
