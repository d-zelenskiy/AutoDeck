package dev.caraalink.aa

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PcmWriterTest {

    @Test
    fun `partial write keeps the remainder for the next call`() {
        val writer = PcmWriter()
        val written = ArrayList<Byte>()
        var budget = 3
        val sink: (ByteArray, Int, Int) -> Int = { buf, off, size ->
            val n = minOf(size, budget)
            for (i in off until off + n) written.add(buf[i])
            budget -= n
            n
        }
        assertTrue(writer.write(byteArrayOf(1, 2, 3, 4, 5), sink))
        assertArrayEquals(byteArrayOf(1, 2, 3), written.toByteArray())
        budget = 10
        assertTrue(writer.write(byteArrayOf(6), sink))
        assertArrayEquals(byteArrayOf(1, 2, 3, 4, 5, 6), written.toByteArray())
    }

    @Test
    fun `full sink retains tail and drops new frame whole instead of stalling`() {
        val writer = PcmWriter()
        var full = true
        val sink: (ByteArray, Int, Int) -> Int = { buf, off, size -> if (full) 0 else size }
        // First frame queued whole as pending (write returned 0).
        assertTrue(writer.write(byteArrayOf(1, 2), sink))
        // Next frame is dropped whole while the tail still cannot be written.
        assertFalse(writer.write(byteArrayOf(3, 4), sink))
        // Space returns: pending tail is flushed before accepting a new frame.
        val out = ArrayList<Byte>()
        full = false
        val collect: (ByteArray, Int, Int) -> Int = { buf, off, size ->
            for (i in off until off + size) out.add(buf[i])
            size
        }
        assertTrue(writer.write(byteArrayOf(5), collect))
        assertEquals(listOf<Byte>(1, 2, 5), out)
    }

    @Test
    fun `negative sink result drops the tail and resets`() {
        val writer = PcmWriter()
        var error = true
        val sink: (ByteArray, Int, Int) -> Int = { buf, off, size -> if (error) -1 else size }
        assertFalse(writer.write(byteArrayOf(1, 2), sink))
        error = false
        val out = ArrayList<Byte>()
        val collect: (ByteArray, Int, Int) -> Int = { buf, off, size ->
            for (i in off until off + size) out.add(buf[i])
            size
        }
        assertTrue(writer.write(byteArrayOf(3), collect))
        assertEquals(listOf<Byte>(3), out)
    }
}
