package com.carcarehelper.app.data.export

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import platform.posix.fclose
import platform.posix.feof
import platform.posix.fopen
import platform.posix.fread
import platform.posix.fwrite

/**
 * File byte-I/O for the iOS zip backup (both directions of the export/restore
 * flow): the [NamedContent] closures hand the staged database and attachment
 * files to the writer as Kotlin byte arrays, the restorer reads the picked
 * archive the same way, and [IosZipSink.writeTo] lands the finished archive
 * back on disk for the system file exporter. Keeping the bulk byte traffic
 * inside Kotlin avoids per-byte bridge conversions for multi-megabyte
 * databases. POSIX `FILE*` handles only — no platform framework dependency.
 */
@OptIn(ExperimentalForeignApi::class)
object IosZipFiles {
    private const val CHUNK_SIZE = 64 * 1024

    /** Whole-file read; null when the file cannot be opened or read fails. */
    fun readFileBytes(path: String): ByteArray? {
        val file = fopen(path, "rb") ?: return null
        val chunks = mutableListOf<ByteArray>()
        val buffer = ByteArray(CHUNK_SIZE)
        buffer.usePinned { pinned ->
            while (true) {
                val read = fread(pinned.addressOf(0), 1uL, buffer.size.toULong(), file).toInt()
                if (read <= 0) break
                chunks += buffer.copyOf(read)
            }
        }
        val reachedEnd = feof(file) != 0
        fclose(file)
        return if (reachedEnd) concat(chunks) else null
    }

    /** Whole-file write (overwrites); false when the file cannot be written. */
    fun writeFileBytes(
        path: String,
        data: ByteArray,
    ): Boolean {
        val file = fopen(path, "wb") ?: return false
        val written =
            if (data.isEmpty()) {
                0L
            } else {
                data.usePinned { pinned ->
                    fwrite(pinned.addressOf(0), 1uL, data.size.toULong(), file).toLong()
                }
            }
        fclose(file)
        return written == data.size.toLong()
    }

    private fun concat(chunks: List<ByteArray>): ByteArray {
        val total = chunks.sumOf { it.size }
        if (total == 0) return ByteArray(0)
        val result = ByteArray(total)
        var offset = 0
        for (chunk in chunks) {
            chunk.copyInto(result, offset)
            offset += chunk.size
        }
        return result
    }
}
