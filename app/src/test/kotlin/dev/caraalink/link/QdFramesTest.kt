package dev.caraalink.link

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class QdFramesTest {
    private fun hex(s: String) = s.split(" ").map { it.toInt(16).toByte() }.toByteArray()

    @Test
    fun framesMatchTheProtocolNotes() {
        val hb = QdFrames.json(QdFrames.TYPE_CMD, """{"CMD":"HEARTBEAT"}""")
        assertEquals(512, hb.size)
        assertArrayEquals(hex("35 41 35 41 00 00 00 23 00 00 00 00 00 01 00 00"), hb.copyOf(16))

        val ext = QdFrames.videoExt(1280, 720, 3, 30, 4_000_000, 2)
        val video = QdFrames.frame(QdFrames.TYPE_VIDEO, QdFrames.FORMAT_H264, ByteArray(1000), ext)
        assertEquals(1536, video.size)
        val expected = "35 41 35 41 00 00 04 18 00 20 01 00 00 02 00 00 " +
            "00 20 01 00 00 00 05 00 00 00 02 d0 00 5a 01 03 " +
            "00 00 00 1e 00 3d 09 00 00 00 00 02 01 00 00 00"
        assertArrayEquals(hex(expected), video.copyOf(48))
    }

    @Test
    fun readerHandlesPaddedSplitAndUnpaddedFrames() {
        val got = mutableListOf<Pair<Int, Int>>()
        val junk = mutableListOf<Int>()
        val reader = QdReader({ type, _, payload -> got += type to payload.size }) { junk += it.size }
        val padded = QdFrames.frame(QdFrames.TYPE_VIDEO, QdFrames.FORMAT_H264, ByteArray(700))
        reader.feed(padded.copyOfRange(0, 512), 512)
        reader.feed(padded.copyOfRange(512, 1024), 512)
        val small = QdFrames.json(QdFrames.TYPE_CMD, """{"CMD":"CAR_INFO"}""")
        val unpadded = small.copyOf(16 + 18)
        reader.feed(hex("01 02") + unpadded + unpadded, 4 + 2 * unpadded.size)
        assertEquals(listOf(1 to 700, 0 to 18, 0 to 18), got)
        assertEquals(listOf(2), junk)
    }

    @Test
    fun watchdogEndsOnlySessionsTheCarStoppedServing() {
        fun w(now: Long, lastRead: Long = now, spoke: Boolean = true, info: Boolean = true, writeSince: Long = 0) =
            QdTransport.watchdog(now, startedAt = 0, lastReadAt = lastRead, carSpoke = spoke, carInfo = info, writeSince = writeSince)
        assertNull(w(60_000, lastRead = 46_000))
        assertNotNull(w(60_000, lastRead = 45_000))
        // A car that never spoke is left to the handshake timeout.
        assertNull(w(60_000, lastRead = 0, spoke = false))
        // A stuck write survives while the car still talks, up to 20 s.
        assertNull(w(60_000, writeSince = 49_000))
        assertNotNull(w(60_000, writeSince = 49_000, lastRead = 54_000))
        assertNotNull(w(60_000, writeSince = 39_000))
        assertNull(w(11_000, info = false))
        assertNotNull(w(12_000, info = false))
    }

    @Test
    fun legacyA6A6FramesMatchTheCaptures() {
        assertEquals("A6A6000000003310QDRIVE_ASSISTANT0bphoneinitok00dc49", String(QdFrames.phoneInitOk(), Charsets.US_ASCII))
        assertEquals("A6A6000000003210QDRIVE_ASSISTANT0aphoneready0098c2", String(QdFrames.phoneReady(), Charsets.US_ASCII))
        assertEquals("A6A6000000003510QDRIVE_ASSISTANT0dphonereadynew002a25", String(QdFrames.phoneReadyNew(), Charsets.US_ASCII))
        val need = String(QdFrames.needUpgrade(), Charsets.US_ASCII)
        assertEquals("A6A6000000006610QDRIVE_ASSISTANT0bNEEDUPGRADE010000002b{" +
            "\"D\":1,\"T\":\"i\",\"V\":[{\"D\":0,\"T\":\"i\",\"V\":1}]}f000", need)

        val hu = "A6A600000000e610QDRIVE_ASSISTANT06HUINFO01000000b0" +
            "{\"D\":1,\"T\":\"(sssss)\",\"V\":[{\"D\":0,\"T\":\"s\",\"V\":\"1.3.2\"},{\"D\":0,\"T\":\"s\",\"V\":\"00C\"},{\"D\":0,\"T\":\"s\",\"V\":\"254\"},{\"D\":0,\"T\":\"s\",\"V\":\"107\"},{\"D\":0,\"T\":\"s\",\"V\":\"{\\\"platform\\\":\\\"0\\\"}\"}]}79a3"
        val msg = QdFrames.parseA6A6(hu.toByteArray(Charsets.US_ASCII))
        assertNotNull(msg)
        assertEquals("QDRIVE_ASSISTANT", msg!!.appId)
        assertEquals("HUINFO", msg.logicId)
        assertTrue(msg.crcOk)
        assertEquals(1, msg.data.size)

        val hb = "A6A6000000002a09HEARTBEAT09heartbeat0061b4"
        val hbMsg = QdFrames.parseA6A6(hb.toByteArray(Charsets.US_ASCII))
        assertNotNull(hbMsg)
        assertEquals("HEARTBEAT", hbMsg!!.appId)
        assertEquals("heartbeat", hbMsg.logicId)
        assertTrue(hbMsg.crcOk)

        // A6A6 item lengths are byte counts, so UTF-8 payloads must round-trip.
        val utf8 = QdFrames.a6a6("QDRIVE_ASSISTANT", "HUINFO", listOf("Привет"))
        val utf8Msg = QdFrames.parseA6A6(utf8)
        assertNotNull(utf8Msg)
        assertEquals(listOf("Привет"), utf8Msg!!.data)
        assertTrue(utf8Msg.crcOk)
    }

    @Test
    fun legacyReaderHandlesBinWrapperAndMultiBlockA6A6() {
        val legacy = mutableListOf<Int>()
        val a6 = mutableListOf<String>()
        val junk = mutableListOf<Int>()
        val reader = QdReader({ _, _, _ -> }, { frame -> legacy += frame.size }, { payload -> a6 += String(payload) },
            { junk += it.size })
        val hu = "A6A6000000002a09HEARTBEAT09heartbeat0061b4".toByteArray(Charsets.US_ASCII)
        val wrapped = QdFrames.wrapA6A6(hu)
        assertEquals(1024, wrapped.size)
        // Split exactly across the two 512-byte USB reads.
        reader.feed(wrapped.copyOfRange(0, 512), 512)
        assertTrue(a6.isEmpty())
        reader.feed(wrapped.copyOfRange(512, 1024), 512)
        assertEquals(listOf(1024), legacy)
        assertTrue(a6.isEmpty())
        assertTrue(junk.isEmpty())
        // A bare A6A6 frame is also accepted directly.
        reader.feed(hu, hu.size)
        assertEquals(listOf(String(hu)), a6)
    }

    @Test
    fun legacyRepliesMatchQdLinkLayouts() {
        val carFrame = ByteArray(512)
        java.nio.ByteBuffer.wrap(carFrame).put("!BIN".toByteArray())
            .putInt(0).putInt(512).putInt(512).putInt(64).putInt(128).putInt(128).putInt(1)
        for (i in 0 until 32) carFrame[32 + i] = (i + 32).toByte()
        java.nio.ByteBuffer.wrap(carFrame).putInt(68, 3).putInt(128, 1920).putInt(132, 590)

        val p = QdFrames.legacyVersionReply(carFrame, 35, 2400, 1080, 1312, 590)
        assertEquals(512, p.size)
        val pb = java.nio.ByteBuffer.wrap(p)
        assertEquals(3, pb.getInt(68))
        assertEquals(35, pb.getInt(192))
        assertEquals(2400, pb.getInt(196))
        assertEquals(1080, pb.getInt(200))
        assertEquals(1312, pb.getInt(204))
        assertEquals(590, pb.getInt(208))

        val hb = QdFrames.legacyHeartbeatEcho(carFrame)
        assertEquals(1, java.nio.ByteBuffer.wrap(hb).getInt(192))

        val mi = QdFrames.legacyMirrorSupportReply(carFrame, true)
        assertEquals(1, java.nio.ByteBuffer.wrap(mi).getInt(192))
        val land = QdFrames.legacyLandModeReply(carFrame, 90, 1)
        assertEquals(90, java.nio.ByteBuffer.wrap(land).getInt(192))
        assertEquals(1, java.nio.ByteBuffer.wrap(land).getInt(196))
    }

    @Test
    fun legacyVideoFrameHasBinHeaderAndPaddedPayload() {
        val payload = ByteArray(700) { 1 }
        val out = QdFrames.legacyVideoFrame(null, payload, 1920, 590, 1920, 590, 2400, 1080, 3, 30, 4_000_000, 4)
        assertEquals(1536, out.size)
        val bb = java.nio.ByteBuffer.wrap(out)
        assertEquals(1, bb.getInt(4))
        assertEquals(1536, bb.getInt(8))
        assertEquals(512, bb.getInt(12))
        assertEquals(28, bb.getInt(20))
        assertEquals(88, bb.getInt(24))
        assertEquals(1920, bb.getInt(64))
        assertEquals(590, bb.getInt(68))
        assertEquals(700, bb.getInt(92))
        assertEquals(2400, bb.getInt(100))
        assertEquals(1080, bb.getInt(104))
        assertEquals(30, bb.getInt(180))
        assertEquals(4_000_000, bb.getInt(184))
        assertEquals(4, bb.getInt(188))
        assertEquals(2, bb.getInt(204))
        assertEquals(1, out[512].toInt())
        assertEquals(0, out[512 + 700].toInt())
    }

    @Test
    fun malformedA6A6IsRejectedWithoutThrowing() {
        val bad = listOf(
            "A6A6-1000000ff10X06Y00-1",
            "A6A6zzzzzzzz",
            "A6A60000000010ff00",
            "A6A6000000001410QDRIVE_ASSISTANT",
        )
        for (text in bad) assertNull(QdFrames.parseA6A6(text.toByteArray(Charsets.US_ASCII)))
    }

    @Test
    fun readerResyncsPastInvalidHeaders() {
        val got = mutableListOf<Int>()
        val junk = mutableListOf<Int>()
        val reader = QdReader({ _, _, payload -> got += payload.size }, { junk += it.size })
        val badBin = ByteArray(16)
        System.arraycopy("!BIN".toByteArray(), 0, badBin, 0, 4)
        // totalSize = 0 -> invalid header
        val good = QdFrames.json(QdFrames.TYPE_CMD, """{"CMD":"CAR_INFO"}""")
        val unpadded = good.copyOf(16 + 18)
        reader.feed(badBin + unpadded, badBin.size + unpadded.size)
        assertEquals(listOf(18), got)
        assertTrue(junk.isNotEmpty())
    }
}
