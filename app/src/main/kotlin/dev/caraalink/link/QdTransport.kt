package dev.caraalink.link

import android.content.res.Resources
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.view.MotionEvent
import dev.caraalink.diagnostics.DiagnosticLogger
import dev.caraalink.usb.UsbAccessoryConnection
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/** QDLink (Neusoft) wire format. Legacy `!BIN`/`A6A6` and newer `5A5A` layouts. */
object QdFrames {
    const val CHUNK = 512
    const val HEADER = 16
    const val MAGIC = 0x35413541 // "5A5A"
    const val TYPE_CMD = 0
    const val TYPE_VIDEO = 1
    const val TYPE_TOUCH = 2
    const val TYPE_APP = 13
    const val FORMAT_JSON = 1
    const val FORMAT_H264 = 2

    val BIN_MAGIC = byteArrayOf('!'.code.toByte(), 'B'.code.toByte(), 'I'.code.toByte(), 'N'.code.toByte())
    val A6_MAGIC = byteArrayOf('A'.code.toByte(), '6'.code.toByte(), 'A'.code.toByte(), '6'.code.toByte())
    val NEW_MAGIC = byteArrayOf('5'.code.toByte(), 'A'.code.toByte(), '5'.code.toByte(), 'A'.code.toByte())
    private val MARK = ByteArray(32) { (it + 32).toByte() }

    /** Header + ext + payload, zero-padded to a multiple of 512. totalSize excludes the padding. */
    fun frame(msgType: Int, payloadFormat: Int, payload: ByteArray, ext: ByteArray = ByteArray(0)): ByteArray {
        val total = HEADER + ext.size + payload.size
        return ByteBuffer.allocate((total + CHUNK - 1) / CHUNK * CHUNK)
            .putInt(MAGIC).putInt(total).putShort(ext.size.toShort())
            .put(msgType.toByte()).put(0).put(0).put(payloadFormat.toByte()).put(0).put(0)
            .put(ext).put(payload).array()
    }

    fun json(msgType: Int, text: String) = frame(msgType, FORMAT_JSON, text.toByteArray())

    /** Screen capture extension header: landscape (90), in-app presentation, the car's VIDEO_ARGS echoed. */
    fun videoExt(w: Int, h: Int, encodingType: Int, fps: Int, bitRate: Int, interval: Int): ByteArray =
        ByteBuffer.allocate(32).putShort(32).put(1).put(0).putInt(w).putInt(h).putShort(90).put(1)
            .put(encodingType.toByte()).putInt(fps).putInt(bitRate).putInt(interval).put(1).array()

    /** The old-format AppStatus QDLink sends once before anything else. */
    fun appStatus(sdk: Int): ByteArray = ByteBuffer.allocate(CHUNK).apply {
        put(BIN_MAGIC).putInt(0).putInt(512).putInt(512).putInt(64).putInt(128).putInt(128).putInt(2)
        put(MARK)
        putInt(0).putInt(1).putInt(1).putInt(sdk).putInt(2)
    }.array()

    fun nalType(au: ByteArray): Int {
        val i = if (au.size > 3 && au[2].toInt() == 1) 3 else 4
        return if (au.size > i) au[i].toInt() and 0x1F else -1
    }

    // ---- Legacy !BIN / A6A6 protocol ----

    private fun binHead(dataType: Int, total: Int, request: Int, response: Int, action: Int): ByteBuffer =
        ByteBuffer.allocate(CHUNK).put(BIN_MAGIC)
            .putInt(dataType).putInt(total).putInt(CHUNK).putInt(64)
            .putInt(request).putInt(response).putInt(action)
            .put(MARK).apply { position(64) }

    /** Reply to car cmd 3: phone/SDK and fitted display dimensions (message.p). */
    fun legacyVersionReply(carFrame: ByteArray, sdk: Int, phoneW: Int, phoneH: Int, outAppW: Int, outAppH: Int): ByteArray {
        val out = ByteArray(CHUNK)
        System.arraycopy(carFrame, 0, out, 0, minOf(72, carFrame.size))
        val bb = ByteBuffer.wrap(out)
        bb.putInt(192, sdk)
        bb.putInt(196, phoneW)
        bb.putInt(200, phoneH)
        bb.putInt(204, outAppW)
        bb.putInt(208, outAppH)
        return out
    }

    /** Reply to car cmd 3: UPDATE_NOTIFY status 5 (message.o). */
    fun legacyUpgradeReply(): ByteArray = binHead(0, CHUNK, 128, 128, 2)
        .putInt(0).putInt(13).putInt(5).array()

    /** Reply to car cmd 10 heartbeat: echo header/timestamp/cmd/value with ret=1 at offset 192. */
    fun legacyHeartbeatEcho(carFrame: ByteArray): ByteArray {
        val out = ByteArray(CHUNK)
        System.arraycopy(carFrame, 0, out, 0, minOf(76, carFrame.size))
        ByteBuffer.wrap(out).putInt(192, 1)
        return out
    }

    /** Reply to car cmd 16 MirrorSupport (message.i): ret=1 supported / 2 unsupported. */
    fun legacyMirrorSupportReply(carFrame: ByteArray, supported: Boolean): ByteArray {
        val out = ByteArray(CHUNK)
        System.arraycopy(carFrame, 0, out, 0, minOf(76, carFrame.size))
        ByteBuffer.wrap(out).putInt(192, if (supported) 1 else 2)
        return out
    }

    /** Reply to car cmd 5 LAND_MODE_REQ (message.h). */
    fun legacyLandModeReply(carFrame: ByteArray, orientation: Int, authority: Int): ByteArray {
        val out = ByteArray(CHUNK)
        System.arraycopy(carFrame, 0, out, 0, minOf(76, carFrame.size))
        ByteBuffer.wrap(out).putInt(192, orientation).putInt(196, authority)
        return out
    }

    /** Speech args (message.m) sent after a legacy screen config. */
    fun legacySpeechArgsFrame(): ByteArray = binHead(12, CHUNK, 16, 16, 0)
        .putInt(1).putInt(16000).putInt(1).putInt(16).array()

    /** Outgoing legacy H.264 frame: 512-byte message.l header + Annex-B payload, padded to 512. */
    fun legacyVideoFrame(
        template: ByteArray?,
        payload: ByteArray,
        captureW: Int,
        captureH: Int,
        carW: Int,
        carH: Int,
        phoneW: Int,
        phoneH: Int,
        encodingType: Int,
        fps: Int,
        bitRate: Int,
        interval: Int,
        angle: Int = 90,
        orientation: Int = 1,
    ): ByteArray {
        val total = (CHUNK + payload.size + CHUNK - 1) / CHUNK * CHUNK
        val out = ByteArray(total)
        if (template != null && template.size >= CHUNK) {
            System.arraycopy(template, 0, out, 0, CHUNK)
        } else {
            ByteBuffer.wrap(out).put(BIN_MAGIC).putInt(1).putInt(total).putInt(CHUNK).putInt(64)
                .putInt(28).putInt(88).putInt(0).put(MARK)
        }
        val bb = ByteBuffer.wrap(out)
        val templateAction = if (template != null && template.size >= 32) ByteBuffer.wrap(template).getInt(28) else 0
        bb.putInt(4, 1)
        bb.putInt(8, total)
        bb.putInt(12, CHUNK)
        bb.putInt(16, 64)
        bb.putInt(20, 28)
        bb.putInt(24, 88)
        bb.putInt(28, templateAction)
        bb.putInt(64, captureW).putInt(68, captureH)
        bb.putInt(80, encodingType)
        bb.putInt(92, payload.size)
        bb.putInt(100, phoneW).putInt(104, phoneH)
        bb.putInt(116, carW).putInt(120, carH)
        bb.putInt(132, 3)
        bb.putInt(136, angle).putInt(140, orientation)
        bb.putInt(148, 1920).putInt(152, 1080)
        bb.putInt(180, fps).putInt(184, bitRate).putInt(188, interval)
        bb.putInt(204, 2)
        System.arraycopy(payload, 0, out, CHUNK, payload.size)
        return out
    }

    /** CRC16/XMODEM (poly 0x1021, init 0), used by A6A6 frames. */
    fun crc16(data: ByteArray, len: Int = data.size): Int {
        var crc = 0
        for (i in 0 until len) {
            crc = crc xor ((data[i].toInt() and 0xFF) shl 8)
            repeat(8) {
                crc = if (crc and 0x8000 != 0) ((crc shl 1) xor 0x1021) and 0xFFFF else (crc shl 1) and 0xFFFF
            }
        }
        return crc
    }

    /** A6A6 ASCII frame: header + length-prefixed data items + CRC16. */
    fun a6a6(appId: String, logicId: String, data: List<String> = emptyList(), flowId: Int = 0): ByteArray {
        val app = appId.toByteArray(Charsets.US_ASCII)
        val logic = logicId.toByteArray(Charsets.US_ASCII)
        val items = data.map { it.toByteArray(Charsets.UTF_8) }
        var total = 4 + 2 + 8 + 2 + app.size + 2 + logic.size + 2
        for (item in items) total += 8 + item.size
        total += 4
        val out = ByteArrayOutputStream(total)
        fun ascii(s: String) = out.write(s.toByteArray(Charsets.US_ASCII))
        ascii("A6A6")
        ascii(String.format(Locale.US, "%02x", flowId and 0xFF))
        ascii(String.format(Locale.US, "%08x", total))
        ascii(String.format(Locale.US, "%02x", app.size))
        out.write(app)
        ascii(String.format(Locale.US, "%02x", logic.size))
        out.write(logic)
        ascii(String.format(Locale.US, "%02x", items.size))
        for (item in items) {
            ascii(String.format(Locale.US, "%08x", item.size))
            out.write(item)
        }
        val body = out.toByteArray()
        ascii(String.format(Locale.US, "%04x", crc16(body)))
        return out.toByteArray()
    }

    fun phoneInitOk() = a6a6("QDRIVE_ASSISTANT", "phoneinitok")
    fun needUpgrade() = a6a6("QDRIVE_ASSISTANT", "NEEDUPGRADE", listOf(SSP_INT_1))
    fun phoneReady() = a6a6("QDRIVE_ASSISTANT", "phoneready")
    fun phoneReadyNew() = a6a6("QDRIVE_ASSISTANT", "phonereadynew")

    private const val SSP_INT_1 = """{"D":1,"T":"i","V":[{"D":0,"T":"i","V":1}]}"""

    /** Wrap an A6A6 message into the legacy !BIN dataType=3 envelope. */
    fun wrapA6A6(a6: ByteArray): ByteArray {
        val pad = (CHUNK - a6.size % CHUNK) % CHUNK
        val total = CHUNK + a6.size + pad
        val out = ByteArray(total)
        ByteBuffer.wrap(out).put(BIN_MAGIC).putInt(3).putInt(total).putInt(CHUNK).putInt(64)
            .putInt(64).putInt(0).putInt(2).put(MARK).putInt(a6.size).putInt(0)
        System.arraycopy(a6, 0, out, CHUNK, a6.size)
        return out
    }

    data class A6Message(val flowId: Int, val appId: String, val logicId: String, val data: List<String>, val crcOk: Boolean)

    fun parseA6A6(payload: ByteArray): A6Message? = runCatching {
        if (payload.size < 18) return@runCatching null
        for (i in A6_MAGIC.indices) if (payload[i] != A6_MAGIC[i]) return@runCatching null
        fun hexAt(index: Int, len: Int): Int? {
            if (len <= 0 || index < 0 || index > payload.size - len) return null
            var v = 0
            for (i in index until index + len) {
                val c = payload[i].toInt() and 0xFF
                val d = when (c) {
                    in '0'.code..'9'.code -> c - '0'.code
                    in 'a'.code..'f'.code -> c - 'a'.code + 10
                    in 'A'.code..'F'.code -> c - 'A'.code + 10
                    else -> return null
                }
                v = v * 16 + d
            }
            return v
        }
        val total = hexAt(6, 8) ?: return@runCatching null
        if (total != payload.size) return@runCatching null
        val appLen = hexAt(14, 2) ?: return@runCatching null
        var p = 16
        if (appLen > payload.size - p) return@runCatching null
        val appId = String(payload, p, appLen, Charsets.UTF_8)
        p += appLen
        val logicLen = hexAt(p, 2) ?: return@runCatching null
        p += 2
        if (logicLen > payload.size - p) return@runCatching null
        val logicId = String(payload, p, logicLen, Charsets.UTF_8)
        p += logicLen
        val dataCount = hexAt(p, 2) ?: return@runCatching null
        p += 2
        val data = ArrayList<String>(minOf(dataCount, 255))
        repeat(dataCount) {
            val len = hexAt(p, 8) ?: return@runCatching null
            p += 8
            if (len > payload.size - p) return@runCatching null
            data += String(payload, p, len, Charsets.UTF_8)
            p += len
        }
        if (4 > payload.size - p) return@runCatching null
        val expected = hexAt(p, 4) ?: return@runCatching null
        val actual = crc16(payload, p)
        A6Message(hexAt(4, 2) ?: 0, appId, logicId, data, expected == actual)
    }.getOrNull()
}

/**
 * Reassembles car frames from 512-byte reads. Accepts both legacy `!BIN` (including
 * multi-block `dataType=3` A6A6 envelopes) and newer `5A5A` frames. Zeros between
 * frames are padding; anything else before a magic is reported as junk.
 */
class QdReader(
    private val onFrame: (msgType: Int, payloadFormat: Int, payload: ByteArray) -> Unit,
    private val onLegacy: (frame: ByteArray) -> Unit,
    private val onA6A6: (payload: ByteArray) -> Unit,
    private val onJunk: (ByteArray) -> Unit,
) {
    /** Compatibility constructor for callers/tests that only parse newer 5A5A frames. */
    constructor(
        onFrame: (msgType: Int, payloadFormat: Int, payload: ByteArray) -> Unit,
        onJunk: (ByteArray) -> Unit,
    ) : this(onFrame, {}, {}, onJunk)

    private var buf = ByteArray(0)

    fun feed(data: ByteArray, len: Int) {
        buf += data.copyOf(len)
        while (true) {
            var start = 0
            while (start < buf.size && buf[start] == 0.toByte()) start++
            if (start > 0) buf = buf.copyOfRange(start, buf.size)
            if (buf.size < 4) return
            when {
                startsWith(QdFrames.NEW_MAGIC) -> {
                    if (buf.size < QdFrames.HEADER) return
                    val bb = ByteBuffer.wrap(buf)
                    val total = bb.getInt(4)
                    val ext = bb.getShort(8).toInt() and 0xFFFF
                    if (total < QdFrames.HEADER + ext || total > MAX_FRAME) {
                        onJunk(buf.copyOf(QdFrames.HEADER))
                        buf = buf.copyOfRange(4, buf.size)
                        continue
                    }
                    if (buf.size < total) return
                    onFrame(buf[10].toInt() and 0xFF, buf[13].toInt() and 0xFF,
                        buf.copyOfRange(QdFrames.HEADER + ext, total))
                    buf = buf.copyOfRange(total, buf.size)
                }
                startsWith(QdFrames.BIN_MAGIC) -> {
                    if (buf.size < 16) return
                    val total = ByteBuffer.wrap(buf).getInt(8)
                    if (total < QdFrames.CHUNK || total > MAX_FRAME) {
                        onJunk(buf.copyOf(minOf(16, buf.size)))
                        buf = buf.copyOfRange(4, buf.size)
                        continue
                    }
                    if (buf.size < total) return
                    onLegacy(buf.copyOf(total))
                    buf = buf.copyOfRange(total, buf.size)
                }
                startsWith(QdFrames.A6_MAGIC) -> {
                    if (buf.size < 14) return
                    val total = String(buf, 6, 8, Charsets.US_ASCII).toIntOrNull(16)
                    if (total == null || total < 14 || total > MAX_FRAME) {
                        onJunk(buf.copyOf(minOf(14, buf.size)))
                        buf = buf.copyOfRange(4, buf.size)
                        continue
                    }
                    if (buf.size < total) return
                    onA6A6(buf.copyOf(total))
                    buf = buf.copyOfRange(total, buf.size)
                }
                else -> {
                    val magic = indexOfMagic(0)
                    if (magic < 0) {
                        onJunk(buf)
                        buf = ByteArray(0)
                        return
                    }
                    if (magic > 0) onJunk(buf.copyOfRange(0, magic))
                    buf = buf.copyOfRange(magic, buf.size)
                }
            }
        }
    }

    private fun startsWith(magic: ByteArray): Boolean {
        if (buf.size < magic.size) return false
        for (i in magic.indices) if (buf[i] != magic[i]) return false
        return true
    }

    private fun indexOfMagic(from: Int): Int {
        for (i in from..buf.size - 4) {
            for (magic in MAGICS) {
                var ok = true
                for (j in magic.indices) if (buf[i + j] != magic[j]) { ok = false; break }
                if (ok) return i
            }
        }
        return -1
    }

    companion object {
        private const val MAX_FRAME = 4 * 1024 * 1024
        private val MAGICS = arrayOf(QdFrames.NEW_MAGIC, QdFrames.BIN_MAGIC, QdFrames.A6_MAGIC)
    }
}

/**
 * QDLink transport on the accessory fd, feeding the same [MirrorHost] as CarbitLink.
 * Supports both the legacy !BIN/A6A6 handshake and the newer 5A5A JSON protocol.
 */
class QdTransport(
    private val conn: UsbAccessoryConnection,
    private val logger: DiagnosticLogger,
    private val host: MirrorHost,
    private val onClosed: (String) -> Unit,
) : CarTransport {

    private val queue = LinkedBlockingQueue<Queued>()
    private val backlog = AtomicInteger()
    private val closed = AtomicBoolean()
    private var writer: Thread? = null
    private var timer: Thread? = null
    private val startedAt = System.currentTimeMillis()
    @Volatile private var lastReadAt = startedAt
    @Volatile private var reads = 0
    @Volatile private var writeSince = 0L
    @Volatile private var carInfo = false
    private var appStatusResends = 0
    private var appStatusAt = startedAt
    @Volatile private var whitelist = false
    private var whitelistWanted = false
    @Volatile private var carW = 800
    @Volatile private var carH = 480
    @Volatile private var captureW = 0
    @Volatile private var captureH = 0
    @Volatile private var encodingType = 3
    @Volatile private var fps = 0
    @Volatile private var bitRate = 0
    @Volatile private var interval = 0
    @Volatile private var effFps = 24
    @Volatile private var effBitRate = 4_000_000
    @Volatile private var effInterval = 0
    @Volatile private var effEncodingType = 3
    private var configured = false
    private var touches = 0
    @Volatile private var framesSent = 0L
    @Volatile private var videoBytes = 0L
    @Volatile private var legacy = false
    private var videoWanted = false
    @Volatile private var headerTemplate: ByteArray? = null
    @Volatile private var phoneLong = 0
    @Volatile private var phoneShort = 0
    private var legacyHeartbeats = 0
    private val mainHandler = Handler(Looper.getMainLooper())
    private val video = VideoStream()

    fun start() {
        val a = conn.accessory
        logger.log("QD accessory: manufacturer=${a.manufacturer} model=${a.model} version=${a.version} " +
            "description=${a.description} uri=${a.uri} serial=${runCatching { a.serial }.getOrNull()}")
        writer = thread(name = "QDLink-writer", isDaemon = true) {
            Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_DISPLAY)
            writeLoop()
        }
        logger.log("QD TX: AppStatus (!BIN)")
        send(QdFrames.appStatus(Build.VERSION.SDK_INT))
        thread(name = "QDLink-reader", isDaemon = true) {
            Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_DISPLAY)
            readLoop()
        }
        timer = thread(name = "QDLink-timer", isDaemon = true) { timerLoop() }
    }

    override fun stop(reason: String) {
        if (!closed.compareAndSet(false, true)) return
        logger.log("QD session closed: $reason (reads=$reads videoFrames=$framesSent)")
        writer?.interrupt()
        timer?.interrupt()
        mainHandler.removeCallbacksAndMessages(null)
        conn.close()
        onClosed(reason)
    }

    private fun send(frame: ByteArray, video: Boolean = false) {
        if (closed.get()) return
        backlog.addAndGet(frame.size)
        if (!queue.offer(Queued(frame, video))) backlog.addAndGet(-frame.size)
    }

    private fun sendJson(msgType: Int, text: String, log: Boolean = true) {
        if (log) logger.log("QD TX: $text")
        send(QdFrames.json(msgType, text))
    }

    private fun sendCmd(name: String, para: JSONObject? = null) =
        sendJson(QdFrames.TYPE_CMD, JSONObject().put("CMD", name).apply { if (para != null) put("PARA", para) }.toString())

    private fun sendA6A6(label: String, frame: ByteArray) {
        if (closed.get()) return
        logger.log("QD TX A6A6 $label: ${String(frame, Charsets.US_ASCII)}")
        send(QdFrames.wrapA6A6(frame))
    }

    private fun writeLoop() {
        try {
            while (!closed.get()) {
                val f = queue.take()
                writeSince = System.currentTimeMillis()
                conn.output.write(f.bytes)
                writeSince = 0L
                backlog.addAndGet(-f.bytes.size)
            }
        } catch (_: InterruptedException) {
        } catch (e: IOException) {
            stop("write failed: ${e.message?.removePrefix("write failed: ")}")
        }
    }

    private fun readLoop() {
        val buf = ByteArray(QdFrames.CHUNK)
        val reader = QdReader(
            ::onFrame,
            ::onLegacyFrame,
            ::onA6A6,
        ) { junk -> logger.logBytes("QD RX junk", junk, minOf(junk.size, 64)) }
        try {
            while (!closed.get()) {
                val n = conn.input.read(buf)
                if (n < 0) {
                    stop("read failed: end of stream")
                    return
                }
                if (n == 0) continue
                lastReadAt = System.currentTimeMillis()
                if (++reads <= RAW_READS_LOGGED) logger.logBytes("QD RX raw #$reads", buf, minOf(n, 64))
                try {
                    reader.feed(buf, n)
                } catch (e: RuntimeException) {
                    stop("parse error: ${e.message ?: e.javaClass.simpleName}")
                    return
                }
            }
        } catch (e: IOException) {
            stop("read failed: ${e.message?.removePrefix("read failed: ")}")
        }
    }

    private fun timerLoop() {
        var tick = 0
        var silent = false
        try {
            while (!closed.get()) {
                Thread.sleep(1000)
                tick++
                // QDLink: heartbeat every 3 s, the first after 1 s, in both legacy and newer sessions.
                if (tick % 3 == 1) sendJson(QdFrames.TYPE_CMD, """{"CMD":"HEARTBEAT"}""", log = tick == 1)
                if (!legacy && whitelist) sendJson(QdFrames.TYPE_APP, WHITELIST_ON, log = false)
                val silentMs = System.currentTimeMillis() - lastReadAt
                if (silentMs >= SILENCE_MS && !silent) {
                    silent = true
                    logger.log("QD: no bytes from the car for ${silentMs / 1000}s (reads=$reads)")
                } else if (silentMs < SILENCE_MS && silent) {
                    silent = false
                    logger.log("QD: the car is sending again")
                }
                if (tick % 10 == 0) logger.log("QD stats: reads=$reads videoFrames=$framesSent videoBytes=$videoBytes backlog=${backlog.get()}")
                watchdog(System.currentTimeMillis(), startedAt, lastReadAt, reads > 0, carInfo, writeSince)?.let {
                    stop(it)
                    return
                }
            }
        } catch (_: InterruptedException) {
        }
    }

    // ---- Newer 5A5A protocol ----

    private fun onFrame(msgType: Int, payloadFormat: Int, payload: ByteArray) {
        when {
            payloadFormat == QdFrames.FORMAT_JSON -> {
                val text = String(payload, Charsets.UTF_8)
                logger.log("QD RX type=$msgType: $text")
                if (msgType == QdFrames.TYPE_CMD) {
                    runCatching { onCommand(JSONObject(text)) }.onFailure { logger.log("QD command failed: $it") }
                }
            }
            msgType == QdFrames.TYPE_TOUCH -> onTouch(payload)
            else -> logger.logBytes("QD RX type=$msgType format=$payloadFormat size=${payload.size}", payload, minOf(payload.size, 64))
        }
    }

    private fun onCommand(msg: JSONObject) {
        val para = msg.optJSONObject("PARA") ?: JSONObject()
        when (msg.optString("CMD")) {
            "HEARTBEAT" -> if (!carInfo) resendAppStatus()
            "CAR_INFO" -> {
                carInfo = true
                val w = para.optInt("CarWidth")
                val h = para.optInt("CarHeight")
                if (w > 0 && h > 0) {
                    carW = even(maxOf(w, h))
                    carH = even(minOf(w, h))
                }
                whitelistWanted = para.optJSONObject("CarFeature")?.optInt("legal_app_watch") == 1
                sendCmd("PHONE_INFO", phoneInfo(w, h, para.optInt("MirrorTypeReq")))
                sendCmd("UPDATE_NOTIFY", JSONObject().put("UpdateStatus", 5))
            }
            "VIDEO_SUP_REQ" -> {
                sendCmd("VIDEO_SUP_RSP", JSONObject().put("VideoFormat", 3).put("VideoSupport", 1))
                whitelist = whitelistWanted
            }
            "VIDEO_ARGS" -> {
                encodingType = para.optInt("EncodingType").takeIf { it > 0 } ?: 3
                fps = para.optInt("FrameRate")
                bitRate = para.optInt("BitRate")
                interval = para.optInt("FrameInterval")
                sendCmd("SPEECH_ARGS", JSONObject().put("EncodingType", 1).put("SampleRate", 16000)
                    .put("ChannelConfig", 1).put("AudioFormat", 16))
                configure()
            }
            "VIDEO_CTRL" -> if (para.optInt("PlayStatus") == 1) {
                videoWanted = true
                if (!configured) configure()
                host.onDataStreamOpen(video)
            }
            "KEY_FRAME_REQ" -> host.onStartVideo()
            "LAND_MODE_REQ" -> sendCmd("LAND_MODE_RSP", JSONObject().put("Orientation", para.optInt("Orientation"))
                .put("Authority", 1).put("StatusArg", 0))
        }
    }

    /** The car is alive but missed our AppStatus: send it again, a few times at most. */
    private fun resendAppStatus() {
        val now = System.currentTimeMillis()
        if (appStatusResends >= APP_STATUS_RESENDS || now - appStatusAt < APP_STATUS_GAP_MS) return
        appStatusResends++
        appStatusAt = now
        logger.log("QD TX: AppStatus again ($appStatusResends/$APP_STATUS_RESENDS), the car sends heartbeats but no handshake")
        send(QdFrames.appStatus(Build.VERSION.SDK_INT))
    }

    // ---- Legacy !BIN / A6A6 protocol ----

    private fun onLegacyFrame(frame: ByteArray) {
        legacy = true
        carInfo = true
        val bb = ByteBuffer.wrap(frame)
        val dataType = bb.getInt(4)
        val action = bb.getInt(28)
        when (dataType) {
            0 -> if (action == 1) {
                onLegacyCommand(frame, action)
            } else {
                logger.log("QD RX !BIN cmd action=$action (ignored)")
            }
            1 -> onLegacyCaptureConfig(frame, action)
            3 -> {
                if (action == 1 && frame.size >= 512 + 4) {
                    val len = bb.getInt(64)
                    if (len in 1..(frame.size - 512)) {
                        onA6A6(frame.copyOfRange(512, 512 + len))
                    }
                } else {
                    logger.log("QD RX !BIN dataType=3 action=$action total=${frame.size}")
                }
            }
            10 -> onLegacyTouch(frame)
            12 -> logger.log("QD RX !BIN speech action=$action total=${frame.size}")
            else -> logger.log("QD RX !BIN dataType=$dataType action=$action total=${frame.size}")
        }
    }

    private fun onLegacyCommand(frame: ByteArray, action: Int) {
        val bb = ByteBuffer.wrap(frame)
        val cmd = bb.getInt(68)
        when (cmd) {
            3 -> {
                val w = bb.getInt(128)
                val h = bb.getInt(132)
                if (w > 0 && h > 0) {
                    carW = even(maxOf(w, h))
                    carH = even(minOf(w, h))
                }
                ensurePhoneDims()
                val aspect = phoneLong.toFloat() / phoneShort
                val (outW, outH) = if (carW.toFloat() / carH > aspect) {
                    even((carH * aspect).toInt()) to carH
                } else {
                    carW to even((carW / aspect).toInt())
                }
                logger.log("QD RX !BIN cmd=3 car=${carW}x$carH phone=${phoneLong}x$phoneShort out=${outW}x$outH")
                send(QdFrames.legacyVersionReply(frame, Build.VERSION.SDK_INT, phoneLong, phoneShort, outW, outH))
                send(QdFrames.legacyUpgradeReply())
                logger.log("QD TX !BIN cmd=3 version reply + cmd=13 upgrade reply")
            }
            10 -> {
                if (bb.getInt(72) == 1) {
                    if (legacyHeartbeats++ < 3) logger.log("QD RX !BIN heartbeat, echoing")
                    send(QdFrames.legacyHeartbeatEcho(frame))
                }
            }
            16 -> {
                logger.log("QD RX !BIN cmd=16 MirrorSupport -> ret=1")
                send(QdFrames.legacyMirrorSupportReply(frame, supported = true))
                mainHandler.postDelayed({
                    if (closed.get()) return@postDelayed
                    sendA6A6("phoneready", QdFrames.phoneReady())
                    mainHandler.postDelayed({
                        if (!closed.get()) sendA6A6("phonereadynew", QdFrames.phoneReadyNew())
                    }, 300L)
                }, 300L)
            }
            12 -> {
                val value = bb.getInt(72)
                logger.log("QD RX !BIN cmd=12 PlayStatus=$value")
                if (value == 1) {
                    videoWanted = true
                    if (!configured) configure()
                    host.onDataStreamOpen(video)
                }
            }
            17 -> {
                logger.log("QD RX !BIN cmd=17 reset SPS/PPS")
                video.resetParameterSets()
            }
            5 -> {
                val orientation = bb.getInt(72)
                logger.log("QD RX !BIN cmd=5 land mode=$orientation")
                send(QdFrames.legacyLandModeReply(frame, orientation, authority = 1))
            }
            20 -> logger.log("QD RX !BIN cmd=20 (app callback)")
            else -> logger.log("QD RX !BIN cmd=$cmd action=$action")
        }
    }

    private fun onLegacyCaptureConfig(frame: ByteArray, action: Int) {
        val bb = ByteBuffer.wrap(frame)
        if (action == 18) {
            val f = bb.getInt(64)
            val b = bb.getInt(68)
            val i = bb.getInt(72)
            if (f > 0) { fps = f; effFps = f }
            if (b > 0) { bitRate = b; effBitRate = b }
            if (i > 0) { interval = i; effInterval = i }
            logger.log("QD RX !BIN capture update fps=$fps bitRate=$bitRate interval=$interval")
            return
        }
        val w = bb.getInt(64)
        val h = bb.getInt(68)
        if (w > 0) captureW = even(w)
        if (h > 0) captureH = even(h)
        val enc = bb.getInt(80)
        if (enc > 0) encodingType = enc
        val oCapW = bb.getInt(116).takeIf { it > 0 }
        val oCapH = bb.getInt(120).takeIf { it > 0 }
        val f = bb.getInt(180)
        val b = bb.getInt(184)
        val i = bb.getInt(188)
        fps = if (f > 0) f else 24
        val cw = captureW.takeIf { it > 0 } ?: 800
        val ch = captureH.takeIf { it > 0 } ?: 480
        val bw = oCapW ?: cw
        val bh = oCapH ?: ch
        bitRate = if (b > 0) b else (bw.toLong() * bh * 3L).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        interval = if (i > 0) i else 4
        headerTemplate = frame.copyOf(QdFrames.CHUNK)
        logger.log("QD RX !BIN capture config ${cw}x$ch type=$encodingType fps=$fps bitRate=$bitRate interval=$interval action=$action")
        send(QdFrames.legacySpeechArgsFrame())
        if (configured || videoWanted) {
            configured = false
            configure()
            video.resetParameterSets()
        }
    }

    private fun onA6A6(payload: ByteArray) {
        val msg = QdFrames.parseA6A6(payload)
        if (msg == null) {
            logger.log("QD RX A6A6 malformed (${payload.size}B)")
            return
        }
        logger.log("QD RX A6A6 ${msg.appId}/${msg.logicId} crc=${msg.crcOk} data=${msg.data.joinToString(" | ")}")
        if (!msg.crcOk) return
        carInfo = true
        legacy = true
        when (msg.logicId) {
            "HUINFO" -> {
                val values = runCatching {
                    val obj = JSONObject(msg.data.first())
                    val arr = obj.getJSONArray("V")
                    (0 until arr.length()).map { arr.getJSONObject(it).optString("V") }
                }.getOrNull()
                logger.log("QD HUINFO: ${values?.joinToString(" | ") ?: msg.data.joinToString(" | ")}")
                mainHandler.postDelayed({
                    if (closed.get()) return@postDelayed
                    sendA6A6("phoneinitok", QdFrames.phoneInitOk())
                    sendA6A6("NEEDUPGRADE", QdFrames.needUpgrade())
                }, 500L)
            }
            "HEARTBEAT", "heartbeat" -> Unit
            else -> Unit
        }
    }

    private fun onLegacyTouch(frame: ByteArray) {
        if (frame.size < 72) return
        val bb = ByteBuffer.wrap(frame)
        val actionCode = bb.getShort(66).toInt() and 0xFFFF
        val x = bb.getShort(68).toInt()
        val y = bb.getShort(70).toInt()
        val ev = when (actionCode) {
            0x8000 -> MotionEvent.ACTION_DOWN
            0x8001 -> MotionEvent.ACTION_MOVE
            else -> MotionEvent.ACTION_UP
        }
        if (touches++ < TOUCHES_LOGGED) logger.log("QD touch legacy code=${actionCode} x=$x y=$y -> $ev")
        host.onTouch(ev, x, y)
    }

    @Synchronized
    private fun ensurePhoneDims() {
        if (phoneLong > 0 && phoneShort > 0) return
        val dm = Resources.getSystem().displayMetrics
        val long = maxOf(dm.widthPixels, dm.heightPixels)
        val short = minOf(dm.widthPixels, dm.heightPixels)
        phoneLong = if (long > 0) long else 1920
        phoneShort = if (short > 0) short else 1080
    }

    private fun configure() {
        configured = true
        val w = captureW.takeIf { it > 0 } ?: if (legacy) 800 else carW
        val h = captureH.takeIf { it > 0 } ?: if (legacy) 480 else carH
        val f = fps.takeIf { it > 0 } ?: 24
        val b = bitRate.takeIf { it > 0 } ?: if (legacy) (w.toLong() * h * 3L).coerceAtMost(Int.MAX_VALUE.toLong()).toInt() else 4_000_000
        effFps = f
        effBitRate = b
        effInterval = interval
        effEncodingType = encodingType
        logger.log("QD video: ${w}x$h fps=$f bitRate=$b (car asked fps=$fps bitRate=$bitRate interval=$interval type=$encodingType)")
        host.onCaptureConfig(CaptureConfig(w, h, f, 1, b, 0, 0, 0, align = 2))
    }

    private fun phoneInfo(w: Int, h: Int, mirrorType: Int): JSONObject {
        val dm = Resources.getSystem().displayMetrics
        val long = maxOf(dm.widthPixels, dm.heightPixels)
        val short = minOf(dm.widthPixels, dm.heightPixels)
        val phoneAspect = long.toFloat() / short
        val (mw, mh) = if (carW.toFloat() / carH > phoneAspect) even((carH * phoneAspect).toInt()) to carH
            else carW to even((carW / phoneAspect).toInt())
        return JSONObject().put("PhoneWidth", long).put("PhoneHeight", short).put("MirrorWidth", mw).put("MirrorHeight", mh)
            .put("PhoneWidthInApp", w).put("PhoneHeightInApp", h).put("MirrorWidthInApp", w).put("MirrorHeightInApp", h)
            .put("MirrorTypeSupport", mirrorType).put("Platform", 0).put("PlatformVersion", Build.VERSION.SDK_INT.toString())
            .put("Version", QDLINK_VERSION).put("PhoneBrand", Build.MANUFACTURER).put("PhoneModel", Build.MODEL)
            .put("PhoneUUID", "").put("PhoneName", "").put("PhoneFeature", JSONObject().put("PassistMobileNum", ""))
            .put("PhoneSystemTime", 0)
    }

    private fun onTouch(p: ByteArray) {
        if (p.size < 15) {
            logger.logBytes("QD RX short touch", p, p.size)
            return
        }
        val bb = ByteBuffer.wrap(p)
        val action = bb.getInt(0)
        val fingerAction = p[6].toInt() and 0xFF
        val x = bb.getFloat(7)
        val y = bb.getFloat(11)
        if (!x.isFinite() || !y.isFinite()) return
        if (touches++ < TOUCHES_LOGGED) logger.log("QD touch action=$action fingers=${p[4].toInt() and 0xFF} id=${p[5].toInt() and 0xFF} fingerAction=$fingerAction x=$x y=$y")
        // 1.9.8 reads the per-finger action (1 down, 2 up, 3 move); 1.4.4 passed the int as an Android action.
        val ev = when (fingerAction) {
            1 -> MotionEvent.ACTION_DOWN
            2 -> MotionEvent.ACTION_UP
            3 -> MotionEvent.ACTION_MOVE
            else -> action.takeIf { it in 0..2 } ?: return
        }
        host.onTouch(ev, x.toInt(), y.toInt())
    }

    /** CarSession hands over int32 LE length + Annex-B frames, as on CarbitLink's data channel. */
    private inner class VideoStream : MirrorStream {
        override val localId = 0
        override val closed get() = this@QdTransport.closed.get()
        private var parameterSets: ByteArray? = null
        @Volatile private var legacySpsSent = false

        fun resetParameterSets() {
            legacySpsSent = false
        }

        override fun write(data: ByteArray) {
            val bb = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
            while (bb.remaining() >= 4) {
                val n = bb.int
                if (n <= 0 || n > bb.remaining()) return
                val au = ByteArray(n).also { bb.get(it) }
                val type = QdFrames.nalType(au)
                if (type == 7 || type == 8) {
                    parameterSets = if (type == 8 && parameterSets != null) parameterSets!! + au else au
                    legacySpsSent = false
                    continue
                }
                if (legacy) {
                    val ps = parameterSets
                    if (!legacySpsSent && ps != null) {
                        send(legacyVideoFrame(ps), video = false)
                        legacySpsSent = true
                    }
                    send(legacyVideoFrame(au), video = true)
                } else {
                    parameterSets?.let { send(newVideoFrame(it), video = true) }
                    send(newVideoFrame(au), video = true)
                }
                framesSent++
                videoBytes += n
                if (framesSent <= 3) logger.log("QD video frame #$framesSent ($n bytes, nal $type, legacy=$legacy)")
            }
        }

        private fun newVideoFrame(au: ByteArray) = QdFrames.frame(QdFrames.TYPE_VIDEO, QdFrames.FORMAT_H264, au,
            QdFrames.videoExt(carW, carH, effEncodingType, effFps, effBitRate, effInterval))

        private fun legacyVideoFrame(au: ByteArray): ByteArray {
            ensurePhoneDims()
            val w = captureW.takeIf { it > 0 } ?: carW
            val h = captureH.takeIf { it > 0 } ?: carH
            return QdFrames.legacyVideoFrame(headerTemplate, au, w, h, carW, carH, phoneLong, phoneShort,
                effEncodingType, effFps, effBitRate, effInterval, 90, 1)
        }

        override fun backlogAgeMs() = queue.peek()?.ageMs() ?: 0L

        // Heartbeats and replies stay queued; only video is dropped.
        override fun clearBacklog() {
            queue.removeIf { q -> q.video.also { if (it) backlog.addAndGet(-q.bytes.size) } }
        }
    }

    companion object {
        const val MANUFACTURER = "Neusoft"
        private const val QDLINK_VERSION = "1.9.8"
        private const val RAW_READS_LOGGED = 12
        private const val TOUCHES_LOGGED = 200
        private const val SILENCE_MS = 5_000L
        private const val WHITELIST_ON = """{"AppID":"Mirror","FunctionID":"WhitelistAppOn","Para":{"WhitelistAppOn":1}}"""

        private const val APP_STATUS_RESENDS = 3
        private const val APP_STATUS_GAP_MS = 2_500L
        // Timings from Shams-eldin's Emgrand Auto, tuned on QDLink cars.
        private const val SILENT_CLOSE_MS = 15_000L
        private const val STUCK_CLOSE_MS = 10_000L
        private const val STUCK_TALKING_CLOSE_MS = 20_000L
        private const val CAR_TALKING_MS = 5_000L
        private const val HANDSHAKE_MS = 12_000L

        /** Why to end a session the car stopped serving, so the service can reopen it; null while it's healthy. */
        internal fun watchdog(now: Long, startedAt: Long, lastReadAt: Long, carSpoke: Boolean, carInfo: Boolean, writeSince: Long): String? {
            val silent = now - lastReadAt
            val stuck = if (writeSince == 0L) 0L else now - writeSince
            return when {
                carSpoke && silent >= SILENT_CLOSE_MS -> "watchdog: no bytes from the car for ${silent / 1000}s"
                stuck >= STUCK_CLOSE_MS && (silent >= CAR_TALKING_MS || stuck >= STUCK_TALKING_CLOSE_MS) ->
                    "watchdog: a write has been stuck for ${stuck / 1000}s"
                !carInfo && now - startedAt >= HANDSHAKE_MS -> "watchdog: no handshake after ${HANDSHAKE_MS / 1000}s"
                else -> null
            }
        }

        private fun even(v: Int): Int {
            if (v <= 0) return 0
            val capped = minOf(v, 8192)
            return if (capped % 2 != 0) minOf(capped + 1, 8192) else capped
        }
    }
}
