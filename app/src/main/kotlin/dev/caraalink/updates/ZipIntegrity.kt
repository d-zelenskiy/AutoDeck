package dev.caraalink.updates

import java.io.File
import java.util.zip.CRC32
import java.util.zip.ZipFile

/**
 * Verifies that [file] is a readable zip and that every non-directory entry matches its
 * recorded CRC32 and uncompressed size. Kept free of Android APIs so it can run in unit tests.
 */
internal fun isZipIntact(file: File): Boolean {
    if (!file.isFile || file.length() <= 0L) return false
    return try {
        ZipFile(file).use { zip ->
            val entries = zip.entries()
            val buffer = ByteArray(64 * 1024)
            while (entries.hasMoreElements()) {
                val entry = entries.nextElement()
                if (entry.isDirectory) continue
                val crc = CRC32()
                var count = 0L
                zip.getInputStream(entry).use { input ->
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        crc.update(buffer, 0, read)
                        count += read
                    }
                }
                if (entry.crc != -1L && crc.value != entry.crc) return false
                if (entry.size >= 0L && count != entry.size) return false
            }
            true
        }
    } catch (e: Exception) {
        false
    }
}
