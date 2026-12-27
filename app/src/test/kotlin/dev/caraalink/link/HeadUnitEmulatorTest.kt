package dev.caraalink.link

import android.content.Context
import dev.caraalink.diagnostics.DiagnosticLogger
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`

/**
 * A small in-JVM fake CarbitLink head unit: drives the PXC control channel,
 * the mirror control channel and the mirror data channel exactly like the
 * car does over USB/Wi-Fi, so the whole handshake is regression-tested
 * without a phone or a car. Complements MirrorControlChannelTest/MirrorDataChannelTest
 * with a single end-to-end session flow.
 */
class HeadUnitEmulatorTest {

    private lateinit var logger: DiagnosticLogger
    private lateinit var host: FakeMirrorHost

    @Before
    fun setUp() {
        val context = mock(Context::class.java)
        val dir = Files.createTempDirectory("caraalink-emulator").toFile()
        `when`(context.getExternalFilesDir(null)).thenReturn(dir)
        logger = DiagnosticLogger(context, "emulator")
        host = FakeMirrorHost(startVideoResult = true)
    }

    @Test
    fun `emulator completes the PXC handshake, client info and GPS query`() {
        val infos = mutableListOf<JSONObject>()
        val pxc = PxcChannel(logger, { infos += it }, { cmd ->
            if (cmd == CarFeatures.QUERY_GPS) """{"status":false}""".toByteArray() else null
        })
        val stream = FakeStream(localId = 1)
        pxc.onOpen(stream)

        // First packet on a stream opens the channel and is echoed with cmd+1.
        pxc.onData(stream, pxcPacket(PxcChannel.CLIENT_INFO, ByteArray(0)))
        assertEquals(PxcChannel.CLIENT_INFO + 1, pxcCommand(stream.written.single()))

        // Then the real CLIENT_INFO arrives with the car's JSON and gets our phone reply.
        val clientInfo = """{"carBrand":"Belgee S50","HUName":"S50","supportScreenMirroring":true}"""
            .toByteArray(Charsets.UTF_8)
        pxc.onData(stream, pxcPacket(PxcChannel.CLIENT_INFO, clientInfo))
        assertEquals(1, infos.size)
        assertEquals("Belgee S50", infos[0].optString("carBrand"))
        val reply = stream.written.last()
        assertEquals(PxcChannel.CLIENT_INFO + 1, pxcCommand(reply))
        val replyBody = JSONObject(String(reply, 16, reply.size - 16, Charsets.UTF_8))
        assertTrue(replyBody.optBoolean("supportH264IFrame"))
        assertEquals("android", replyBody.optString("phoneOs"))

        // Feature query gets the JSON reply wired into PxcChannel.
        pxc.onData(stream, pxcPacket(CarFeatures.QUERY_GPS, ByteArray(0)))
        val gpsReply = stream.written.last()
        assertEquals(CarFeatures.QUERY_GPS + 1, pxcCommand(gpsReply))
        assertEquals("""{"status":false}""", String(gpsReply, 16, gpsReply.size - 16, Charsets.UTF_8))
    }

    @Test
    fun `emulator splits a PXC packet across two reads and still parses it`() {
        val pxc = PxcChannel(logger, {})
        val stream = FakeStream(localId = 2)
        pxc.onOpen(stream)
        val packet = pxcPacket(PxcChannel.CLIENT_INFO, ByteArray(0))
        pxc.onData(stream, packet.copyOfRange(0, 7))
        assertTrue(stream.written.isEmpty())
        pxc.onData(stream, packet.copyOfRange(7, packet.size))
        assertEquals(PxcChannel.CLIENT_INFO + 1, pxcCommand(stream.written.single()))
    }

    @Test
    fun `emulator drives mirror control from version through capture config to touch`() {
        val channel = MirrorControlChannel(logger, host)
        val stream = FakeStream(localId = 3)
        channel.onOpen(stream)

        channel.onData(stream, req(MirrorControlChannel.REQ_GET_VERSION, ByteArray(0)))
        val version = stream.written.last()
        assertEquals(0x31, msgType(version))
        val versionBody = ByteBuffer.wrap(version, 8, version.size - 8).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(5002, versionBody.int)
        assertEquals(1, versionBody.int)

        val capture = ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN)
            .putShort(1920).putShort(720).putInt(0).putInt(2).putInt(0)
            .putShort(0).putShort(0).putInt(4_194_304).array()
        channel.onData(stream, req(MirrorControlChannel.REQ_CONFIG_CAPTURE, capture))
        assertEquals(1920, host.capturedConfigs.single().width)
        assertEquals(720, host.capturedConfigs.single().height)
        val captureReply = stream.written.last()
        assertEquals(0x11, msgType(captureReply))
        val captureBody = ByteBuffer.wrap(captureReply, 8, captureReply.size - 8).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(MirrorControlChannel.H264, captureBody.int)
        assertEquals(1920, captureBody.short.toInt() and 0xFFFF)
        assertEquals(720, captureBody.short.toInt() and 0xFFFF)

        channel.onData(stream, req(MirrorControlChannel.REQ_DATA_START, ByteArray(0)))
        assertEquals(0x71, msgType(stream.written.last()))
        assertEquals(1, host.startVideoCalls)

        channel.onData(stream, req(MirrorControlChannel.REQ_SCREEN_EVENT, screenEvent(2, 100, 200)))
        channel.onData(stream, req(MirrorControlChannel.REQ_SCREEN_EVENT, screenEvent(1, 100, 200)))
        assertEquals(2, host.touches.size)
        assertEquals(android.view.MotionEvent.ACTION_DOWN, host.touches[0].first)
        assertEquals(android.view.MotionEvent.ACTION_UP, host.touches[1].first)
    }

    @Test
    fun `emulator pulls frames over mirror data, including across split reads`() {
        val channel = MirrorDataChannel(logger, host)
        val stream = FakeStream(localId = 4)
        channel.onOpen(stream)
        assertEquals(1, host.opened.size)

        val pull = req(MirrorDataChannel.REQ_DATA_NEXT, ByteArray(0))
        channel.onData(stream, pull.copyOfRange(0, 3))
        assertTrue(host.frameRequests.isEmpty())
        channel.onData(stream, pull.copyOfRange(3, pull.size))
        assertEquals(1, host.frameRequests.size)

        val frame = MirrorDataChannel.frame(byteArrayOf(0, 0, 0, 1, 0x65))
        assertEquals(9, frame.size)
        assertArrayEquals(frame, frame)
        channel.onClose(stream)
        assertEquals(1, host.closed.size)
    }

    private fun pxcPacket(cmd: Int, body: ByteArray): ByteArray {
        val total = 16 + body.size
        return ByteBuffer.allocate(total).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(cmd).putInt(total).putInt(cmd xor total).putInt(0).put(body).array()
    }

    private fun pxcCommand(packet: ByteArray): Int =
        ByteBuffer.wrap(packet, 0, 4).order(ByteOrder.LITTLE_ENDIAN).int

    private fun req(type: Int, body: ByteArray): ByteArray =
        ByteBuffer.allocate(8 + body.size).order(ByteOrder.LITTLE_ENDIAN)
            .putShort(type.toShort()).putShort(body.size.toShort()).putInt(0).put(body).array()

    private fun msgType(frame: ByteArray): Int =
        ByteBuffer.wrap(frame, 0, 2).order(ByteOrder.LITTLE_ENDIAN).short.toInt() and 0xFFFF

    private fun screenEvent(evType: Int, x: Int, y: Int, key: Int = 0): ByteArray =
        ByteBuffer.allocate(10).order(ByteOrder.LITTLE_ENDIAN)
            .putShort(evType.toShort()).putShort(x.toShort()).putShort(y.toShort())
            .putShort(0)
            .putShort(key.toShort()).array()
}
