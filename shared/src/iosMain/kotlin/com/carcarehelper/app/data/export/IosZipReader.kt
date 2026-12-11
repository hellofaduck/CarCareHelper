package com.carcarehelper.app.data.export

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.sizeOf
import kotlinx.cinterop.usePinned
import platform.zlib.Z_FINISH
import platform.zlib.Z_OK
import platform.zlib.Z_STREAM_END
import platform.zlib.inflate
import platform.zlib.inflateEnd
import platform.zlib.inflateInit2_
import platform.zlib.z_stream
import platform.zlib.zlibVersion

/**
 * Why an archive could not be parsed as a zip at all (bad/absent end record,
 * zip64 markers, truncated directory, corrupt entry bodies). The Swift
 * restorer maps every [ZipFormatException] to the NOT_A_ZIP invalid reason —
 * the same user-facing outcome Android's ZipInputStream gives for unreadable
 * archives.
 */
class ZipFormatException(
    message: String,
) : Exception(message)

/**
 * One entry of an [IosZipReader] archive: the name plus the central-directory
 * metadata needed to read (or classify) it. [dataOffset] points at the
 * compressed body — past the local header's own name/extra fields, which may
 * be longer than the central directory's copies.
 */
data class Entry(
    val name: String,
    val isDirectory: Boolean,
    val method: Int,
    val crc32: Long,
    val compressedSize: Long,
    val uncompressedSize: Long,
    val dataOffset: Long,
)

/**
 * Zip reader over an in-memory archive for the iOS restore flow — the read
 * counterpart of [IosZipSink]. Parses the end-of-archive record (backward
 * scan, so archives with a trailing comment work), walks the central
 * directory and decompresses entry bodies with raw zlib inflate (method 8)
 * or verbatim copies (method 0/stored), verifying each CRC-32. Zip64 archives
 * are rejected: a CarCareHelper backup never crosses the 4 GiB/65 535-entry
 * limits (the whole database is megabytes).
 *
 * Unlike Android's one-shot `ZipInputStream` the reader is random access —
 * validate and stage read the same bytes repeatedly without re-decoding —
 * but the Swift restorer still spills the picked file once and constructs
 * the reader over that local copy (see [fromFile]), mirroring the Android
 * provider-stream discipline. The whole archive lives in memory: fine for
 * v1, the database backup is megabytes.
 */
@OptIn(ExperimentalForeignApi::class)
class IosZipReader private constructor(
    private val archive: ByteArray,
    entries: List<Entry>,
) {
    private val entries: List<Entry> = entries

    /**
     * Parses [archive]; throws [ZipFormatException] when it is not a readable
     * plain zip — Swift catches it as an error (the @Throws annotation) and
     * reports the NOT_A_ZIP reason instead of crashing.
     */
    @Throws(ZipFormatException::class)
    constructor(archive: ByteArray) : this(archive, parseCentralDirectory(archive))

    /** The archive's entries, in central-directory (written) order. */
    fun entries(): List<Entry> = entries

    /**
     * Decompresses and CRC-checks the entry called [name]; throws
     * [ZipFormatException] when the name is absent, unsafe (traversal — the
     * same guard [isSafeEntryName] exposes to the validator) or the body is
     * corrupt.
     */
    @Throws(ZipFormatException::class)
    fun readEntry(name: String): ByteArray {
        if (!isSafeEntryName(name)) throw ZipFormatException("Unsafe entry name: $name")
        val entry = entries.firstOrNull { it.name == name } ?: throw ZipFormatException("No such entry: $name")
        return readBytes(entry)
    }

    companion object {
        const val END_SIGNATURE = 0x06054B50L
        const val CENTRAL_HEADER_SIGNATURE = 0x02014B50L
        const val LOCAL_HEADER_SIGNATURE = 0x04034B50L

        const val METHOD_STORED = 0
        const val METHOD_DEFLATE = 8

        /** EOCD minimum size; plus the longest possible archive comment. */
        const val EOCD_MIN_SIZE = 22
        const val MAX_COMMENT_LENGTH = 65_535

        const val CENTRAL_HEADER_SIZE = 46
        const val LOCAL_HEADER_SIZE = 30

        /**
         * Reads [path] whole and parses it; the spill-file construction site
         * of the restore flow (the picked provider file is copied once, then
         * every zip pass reads the local copy).
         */
        @Throws(ZipFormatException::class)
        fun fromFile(path: String): IosZipReader {
            val bytes = IosZipFiles.readFileBytes(path) ?: throw ZipFormatException("Cannot read the archive: $path")
            return IosZipReader(bytes)
        }

        /**
         * Rejects entry names that would escape the extraction directory:
         * absolute paths (POSIX or Windows) and any `..` path segment — the
         * exact guard of app's `BackupRestorer.kt`, mirrored so both
         * restorers accept and reject the same archives.
         */
        fun isSafeEntryName(name: String): Boolean =
            name.isNotBlank() &&
                !name.startsWith("/") &&
                !name.contains('\\') &&
                name.split('/').none { it == ".." }

        /**
         * Locates the EOCD by backward scan (comment tolerant), validates it
         * is a plain (non-zip64) single-disk archive and parses every central
         * directory record, resolving each entry's data offset from its local
         * header.
         */
        @Throws(ZipFormatException::class)
        private fun parseCentralDirectory(archive: ByteArray): List<Entry> {
            val end = findEndRecord(archive)
            checkDirectoryLocation(archive, end)
            val totalEntries = archive.u16At(end + 10)
            val entries = ArrayList<Entry>(totalEntries)
            var position = archive.u32At(end + 16).toInt()
            repeat(totalEntries) {
                entries += parseEntry(archive, position)
                position += recordSize(archive, position)
            }
            return entries
        }

        /** Multi-disk, zip64 markers and a truncated directory all invalidate. */
        private fun checkDirectoryLocation(
            archive: ByteArray,
            end: Int,
        ) {
            val diskNumber = archive.u16At(end + 4)
            val diskWithDirectory = archive.u16At(end + 6)
            val totalEntries = archive.u16At(end + 10)
            val directorySize = archive.u32At(end + 12)
            val directoryOffset = archive.u32At(end + 16)
            val problem =
                when {
                    diskNumber != 0 || diskWithDirectory != 0 -> "Multi-disk archives are not supported"
                    isZip64(totalEntries) || isZip64(directorySize) || isZip64(directoryOffset) ->
                        "Zip64 archives are not supported"
                    directoryOffset + directorySize > archive.size -> "Directory out of bounds"
                    else -> null
                }
            if (problem != null) throw ZipFormatException(problem)
        }

        /** The next record's full size: header plus its variable-length tails. */
        private fun recordSize(
            archive: ByteArray,
            position: Int,
        ): Int {
            val nameLength = archive.u16At(position + 28)
            val extraLength = archive.u16At(position + 30)
            val commentLength = archive.u16At(position + 32)
            return CENTRAL_HEADER_SIZE + nameLength + extraLength + commentLength
        }

        /** The EOCD offset: first backward match within comment range. */
        @Throws(ZipFormatException::class)
        private fun findEndRecord(archive: ByteArray): Int {
            val earliest = maxOf(0, archive.size - EOCD_MIN_SIZE - MAX_COMMENT_LENGTH)
            for (position in archive.size - EOCD_MIN_SIZE downTo earliest) {
                if (archive.u32At(position) == END_SIGNATURE) return position
            }
            throw ZipFormatException("Not a zip archive: no end record")
        }

        /** One central directory record; resolves the data offset via the local header. */
        @Throws(ZipFormatException::class)
        private fun parseEntry(
            archive: ByteArray,
            position: Int,
        ): Entry {
            if (archive.u32At(position) != CENTRAL_HEADER_SIGNATURE) throw ZipFormatException("Bad directory entry")
            val method = archive.u16At(position + 10)
            val crc = archive.u32At(position + 16)
            val compressedSize = archive.u32At(position + 20)
            val uncompressedSize = archive.u32At(position + 24)
            val nameLength = archive.u16At(position + 28)
            val localHeaderOffset = archive.u32At(position + 42)
            checkEntryBounds(nameLength, compressedSize, uncompressedSize, localHeaderOffset)
            val nameStart = position + CENTRAL_HEADER_SIZE
            val name = archive.decodeToString(nameStart, nameStart + nameLength)
            val localHeader = localHeaderOffset.toInt()
            if (archive.u32At(localHeader) != LOCAL_HEADER_SIGNATURE) {
                throw ZipFormatException("Bad local header for $name")
            }
            val localNameLength = archive.u16At(localHeader + 26)
            val localExtraLength = archive.u16At(localHeader + 28)
            return Entry(
                name = name,
                isDirectory = name.endsWith("/"),
                method = method,
                crc32 = crc,
                compressedSize = compressedSize,
                uncompressedSize = uncompressedSize,
                dataOffset = localHeader.toLong() + LOCAL_HEADER_SIZE + localNameLength + localExtraLength,
            )
        }

        /** Zip64 records are unsupported — a CarCareHelper backup stays classic. */
        private fun checkEntryBounds(
            nameLength: Int,
            compressedSize: Long,
            uncompressedSize: Long,
            localHeaderOffset: Long,
        ) {
            val sizeOverflow = isZip64(compressedSize) || isZip64(uncompressedSize)
            val zip64 = sizeOverflow || isZip64(nameLength) || isZip64(localHeaderOffset)
            if (zip64) throw ZipFormatException("Zip64 archives are not supported")
        }

    }

    /** Decompresses (or copies) the entry body and verifies its CRC-32. */
    @Throws(ZipFormatException::class)
    private fun readBytes(entry: Entry): ByteArray {
        val body = entryBody(entry)
        return verifyCrc(entry, decompress(entry, body))
    }

    /** The compressed body slice, bounds-guarded against a lying directory. */
    private fun entryBody(entry: Entry): ByteArray {
        val end = entry.dataOffset + entry.compressedSize
        val outOfBounds = entry.dataOffset < 0 || end > archive.size
        if (outOfBounds) throw ZipFormatException("Entry body out of bounds: ${entry.name}")
        return archive.copyOfRange(entry.dataOffset.toInt(), end.toInt())
    }

    /** Stored bodies pass through; deflate bodies run through raw inflate. */
    private fun decompress(
        entry: Entry,
        body: ByteArray,
    ): ByteArray =
        when (entry.method) {
            METHOD_STORED -> body
            METHOD_DEFLATE -> inflateRaw(body, entry.uncompressedSize)
            else -> throw ZipFormatException("Unsupported compression method ${entry.method}: ${entry.name}")
        }

    private fun verifyCrc(
        entry: Entry,
        result: ByteArray,
    ): ByteArray {
        if (crc32Of(result) != entry.crc32) throw ZipFormatException("CRC mismatch: ${entry.name}")
        return result
    }

    /** Raw DEFLATE (windowBits = -15) of [body] into exactly [expectedSize] bytes. */
    @Throws(ZipFormatException::class)
    private fun inflateRaw(
        body: ByteArray,
        expectedSize: Long,
    ): ByteArray {
        if (expectedSize > Int.MAX_VALUE) throw ZipFormatException("Uncompressed size overflow")
        return inflateRawBody(body, expectedSize.toInt())
    }

    private fun inflateRawBody(
        body: ByteArray,
        expectedSize: Int,
    ): ByteArray =
        memScoped {
            val stream = alloc<z_stream>()
            val initResult =
                inflateInit2_(
                    stream.ptr,
                    RAW_DEFLATE_WINDOW_BITS,
                    zlibVersion(),
                    sizeOf<z_stream>().toInt(),
                )
            check(initResult == Z_OK) { "inflateInit2_ failed: $initResult" }
            try {
                val output = ByteArray(expectedSize)
                // zlib's bytef buffers are unsigned (UByteVar) — the pinned
                // unsigned views share the same memory, no copy.
                body.asUByteArray().usePinned { input ->
                    output.asUByteArray().usePinned { outputPinned ->
                        stream.next_in = input.addressOf(0)
                        stream.avail_in = body.size.toUInt()
                        stream.next_out = outputPinned.addressOf(0)
                        stream.avail_out = output.size.toUInt()
                        val result = inflate(stream.ptr, Z_FINISH)
                        if (result != Z_STREAM_END) throw ZipFormatException("Corrupt deflate stream ($result)")
                    }
                }
                output
            } finally {
                inflateEnd(stream.ptr)
            }
        }
}

/** Zip64 records are unsupported — a CarCareHelper backup stays classic. */
private fun isZip64(value: Int) = value == ZIP64_MARKER16

private fun isZip64(value: Long) = value == ZIP64_MARKER32

private fun ByteArray.u16At(offset: Int): Int {
    requireInBounds(offset, 2)
    return (this[offset].toInt() and 0xFF) or ((this[offset + 1].toInt() and 0xFF) shl 8)
}

private fun ByteArray.u32At(offset: Int): Long {
    requireInBounds(offset, 4)
    var value = 0L
    repeat(4) { shift -> value = value or ((this[offset + shift].toLong() and 0xFF) shl (shift * 8)) }
    return value
}

@Throws(ZipFormatException::class)
private fun ByteArray.requireInBounds(
    offset: Int,
    width: Int,
) {
    if (offset < 0 || offset + width > size) throw ZipFormatException("Archive truncated")
}

private const val ZIP64_MARKER16 = 0xFFFF

private const val ZIP64_MARKER32 = 0xFFFFFFFFL
