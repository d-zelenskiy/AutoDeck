package dev.caraalink.updates

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ZipIntegrityTest {
    private fun makeZip(file: File, stored: ByteArray, deflated: ByteArray) {
        ZipOutputStream(file.outputStream()).use { out ->
            val crc = CRC32().apply { update(stored) }
            out.putNextEntry(
                ZipEntry("stored.bin").apply {
                    method = ZipEntry.STORED
                    size = stored.size.toLong()
                    compressedSize = stored.size.toLong()
                    this.crc = crc.value
                },
            )
            out.write(stored)
            out.closeEntry()
            out.putNextEntry(ZipEntry("deflated.bin"))
            out.write(deflated)
            out.closeEntry()
        }
    }

    private fun indexOf(haystack: ByteArray, needle: ByteArray): Int {
        outer@ for (i in 0..haystack.size - needle.size) {
            for (j in needle.indices) {
                if (haystack[i + j] != needle[j]) continue@outer
            }
            return i
        }
        return -1
    }

    @Test fun acceptsIntactZip() {
        val file = File.createTempFile("intact", ".zip")
        try {
            makeZip(
                file,
                "stored payload ".repeat(100).toByteArray(),
                ByteArray(4096) { ((it * 37 + 11) and 0xFF).toByte() },
            )
            assertTrue(isZipIntact(file))
        } finally {
            file.delete()
        }
    }

    @Test fun rejectsCorruptedStoredEntry() {
        val file = File.createTempFile("corrupt-stored", ".zip")
        try {
            val stored = "unique-stored-payload-for-zip-test".repeat(20).toByteArray()
            makeZip(file, stored, ByteArray(1024) { ((it * 13 + 5) and 0xFF).toByte() })
            assertTrue(isZipIntact(file))
            // Corrupt a byte inside the stored entry payload; the central directory stays intact.
            val bytes = file.readBytes()
            val offset = indexOf(bytes, "unique-stored-payload".toByteArray())
            assertTrue(offset >= 0)
            bytes[offset] = (bytes[offset].toInt() xor 0xFF).toByte()
            file.writeBytes(bytes)
            assertFalse(isZipIntact(file))
        } finally {
            file.delete()
        }
    }

    @Test fun rejectsCorruptedDeflatedEntry() {
        val file = File.createTempFile("corrupt-deflated", ".zip")
        try {
            val name = "deflated.bin"
            val deflated = ByteArray(4096) { ((it * 37 + 11) and 0xFF).toByte() }
            makeZip(file, "stored".toByteArray(), deflated)
            assertTrue(isZipIntact(file))
            // Corrupt a byte in the compressed payload right after the local file header.
            val bytes = file.readBytes()
            val nameOffset = indexOf(bytes, name.toByteArray())
            assertTrue(nameOffset >= 0)
            val dataOffset = nameOffset + name.toByteArray().size
            assertTrue(dataOffset < bytes.size)
            bytes[dataOffset] = (bytes[dataOffset].toInt() xor 0xFF).toByte()
            file.writeBytes(bytes)
            assertFalse(isZipIntact(file))
        } finally {
            file.delete()
        }
    }

    @Test fun rejectsMissingAndNonZipFiles() {
        val missing = File.createTempFile("missing", ".zip").apply { delete() }
        assertFalse(isZipIntact(missing))
        val text = File.createTempFile("not-a-zip", ".bin")
        try {
            text.writeText("not a zip file at all")
            assertFalse(isZipIntact(text))
        } finally {
            text.delete()
        }
    }
}
