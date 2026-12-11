package com.carcarehelper.app.data.export

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.sizeOf
import kotlinx.cinterop.usePinned
import kotlinx.datetime.Instant
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import platform.zlib.Z_DEFAULT_COMPRESSION
import platform.zlib.Z_DEFAULT_STRATEGY
import platform.zlib.Z_DEFLATED
import platform.zlib.Z_FINISH
import platform.zlib.Z_OK
import platform.zlib.Z_STREAM_END
import platform.zlib.crc32
import platform.zlib.deflate
import platform.zlib.deflateBound
import platform.zlib.deflateEnd
import platform.zlib.deflateInit2_
import platform.zlib.z_stream
import platform.zlib.zlibVersion

/**
 * [ZipSink] over zlib raw DEFLATE streams for the iOS targets — the K/N
 * counterpart of [JvmZipSink] (`java.util.zip` does not exist on native).
 * The container plumbing (local headers, central directory, end-of-archive
 * record) is built by hand because zlib only provides the compression and
 * CRC-32 primitives; the layout mirrors what `ZipOutputStream` emits:
 * method 8 (deflate), general-purpose bit 11 set (UTF-8 entry names), no
 * data descriptors (sizes/CRC are known upfront — entries are byte arrays),
 * version-needed 20, no zip64 (entries are in-memory byte arrays, and the
 * whole archive accumulates in memory — fine for v1: the database backup is
 * megabytes, not gigabytes; a streaming sink is a later iteration).
 *
 * Constructed with the backup creation timestamp, which becomes every
 * entry's DOS date/time. Swift drives the whole export: it builds this sink,
 * hands it to the commonMain [ZipBackupWriter.write], then lands the result
 * on disk through [writeTo] (or reads it in memory via [bytes]).
 */
@OptIn(ExperimentalForeignApi::class)
class IosZipSink(
    createdAtEpochMillis: Long,
) : ZipSink {
    private val out = ArchiveBuilder()
    private val directory = mutableListOf<CentralRecord>()
    private var closed = false
    private val dosTime: Int
    private val dosDate: Int

    init {
        val local = Instant.fromEpochMilliseconds(createdAtEpochMillis).toLocalDateTime(TimeZone.currentSystemDefault())
        // DOS year 0 means 1980; entries never predate the format.
        val year = (local.year - DOS_YEAR).coerceAtLeast(0).coerceAtMost(DOS_YEAR_MAX - DOS_YEAR)
        dosDate = (year shl 9) or (local.monthNumber shl 5) or local.dayOfMonth
        dosTime = (local.hour shl 11) or (local.minute shl 5) or (local.second / 2)
    }

    override fun entry(
        name: String,
        bytes: ByteArray,
    ) {
        check(!closed) { "entry() after close()" }
        val nameBytes = name.encodeToByteArray()
        val crc = crc32Of(bytes)
        val compressed = deflateRaw(bytes)
        val localHeaderOffset = out.size
        out.u32(LOCAL_HEADER_SIGNATURE)
        out.u16(VERSION_NEEDED)
        out.u16(FLAG_UTF8)
        out.u16(METHOD_DEFLATE)
        out.u16(dosTime)
        out.u16(dosDate)
        out.u32(crc)
        out.u32(compressed.size.toLong())
        out.u32(bytes.size.toLong())
        out.u16(nameBytes.size)
        out.u16(EXTRA_LENGTH_NONE)
        out.bytes(nameBytes)
        out.bytes(compressed)
        directory += CentralRecord(nameBytes, crc, compressed.size.toLong(), bytes.size.toLong(), localHeaderOffset)
    }

    override fun close() {
        if (closed) return
        closed = true
        val directoryOffset = out.size
        for (record in directory) {
            out.u32(CENTRAL_HEADER_SIGNATURE)
            out.u16(VERSION_MADE_BY)
            out.u16(VERSION_NEEDED)
            out.u16(FLAG_UTF8)
            out.u16(METHOD_DEFLATE)
            out.u16(dosTime)
            out.u16(dosDate)
            out.u32(record.crc32)
            out.u32(record.compressedSize)
            out.u32(record.uncompressedSize)
            out.u16(record.nameBytes.size)
            out.u16(EXTRA_LENGTH_NONE)
            out.u16(COMMENT_LENGTH_NONE)
            out.u16(DISK_NUMBER_START)
            out.u16(INTERNAL_ATTRIBUTES_NONE)
            out.u32(EXTERNAL_ATTRIBUTES_NONE)
            out.u32(record.localHeaderOffset)
            out.bytes(record.nameBytes)
        }
        // Capture the size BEFORE the EOCD starts — every byte of the EOCD
        // itself must not count into the directory size.
        val directorySize = out.size - directoryOffset
        out.u32(END_SIGNATURE)
        out.u16(DISK_NUMBER_NONE)
        out.u16(DISK_NUMBER_NONE)
        out.u16(directory.size)
        out.u16(directory.size)
        out.u32(directorySize)
        out.u32(directoryOffset)
        out.u16(COMMENT_LENGTH_NONE)
    }

    /** The finished archive; valid only after [close]. */
    fun bytes(): ByteArray {
        check(closed) { "bytes() before close()" }
        return out.toByteArray()
    }

    /** Writes the finished archive to [path] (overwrites); false on I/O failure. */
    fun writeTo(path: String): Boolean {
        check(closed) { "writeTo() before close()" }
        return IosZipFiles.writeFileBytes(path, bytes())
    }

    /** One central-directory record: everything the local header said, plus its offset. */
    private class CentralRecord(
        val nameBytes: ByteArray,
        val crc32: Long,
        val compressedSize: Long,
        val uncompressedSize: Long,
        val localHeaderOffset: Long,
    )

    private companion object {
        const val LOCAL_HEADER_SIGNATURE = 0x04034B50L
        const val CENTRAL_HEADER_SIGNATURE = 0x02014B50L
        const val END_SIGNATURE = 0x06054B50L
        const val VERSION_NEEDED = 20
        const val VERSION_MADE_BY = 20
        const val FLAG_UTF8 = 0x0800
        const val METHOD_DEFLATE = 8
        const val EXTRA_LENGTH_NONE = 0
        const val COMMENT_LENGTH_NONE = 0
        const val DISK_NUMBER_NONE = 0
        const val DISK_NUMBER_START = 0
        const val INTERNAL_ATTRIBUTES_NONE = 0
        const val EXTERNAL_ATTRIBUTES_NONE = 0L
        const val DOS_YEAR = 1980
        const val DOS_YEAR_MAX = 2107
    }
}

/** CRC-32 of [data] through zlib — the same checksum java.util.zip writes. */
@OptIn(ExperimentalForeignApi::class)
internal fun crc32Of(data: ByteArray): Long {
    if (data.isEmpty()) return crc32(0uL, null, 0u).toLong()
    // zlib's bytef buffers are unsigned (UByteVar) — the pinned unsigned view
    // shares the same memory, no copy.
    return data.asUByteArray().usePinned { pinned ->
        crc32(0uL, pinned.addressOf(0), data.size.toUInt()).toLong()
    }
}

/**
 * Raw DEFLATE (windowBits = -15, no zlib/gzip wrapper) of [data] — the
 * compression format the zip method-8 entries carry.
 */
@OptIn(ExperimentalForeignApi::class)
internal fun deflateRaw(data: ByteArray): ByteArray =
    memScoped {
        val stream = alloc<z_stream>()
        val initResult =
            deflateInit2_(
                stream.ptr,
                Z_DEFAULT_COMPRESSION,
                Z_DEFLATED,
                RAW_DEFLATE_WINDOW_BITS,
                DEFLATE_MEM_LEVEL,
                Z_DEFAULT_STRATEGY,
                zlibVersion(),
                sizeOf<z_stream>().toInt(),
            )
        check(initResult == Z_OK) { "deflateInit2_ failed: $initResult" }
        try {
            val bound = deflateBound(stream.ptr, data.size.toULong()).toInt().coerceAtLeast(1)
            val output = ByteArray(bound)
            var compressedSize = 0
            data.asUByteArray().usePinned { input ->
                output.asUByteArray().usePinned { outputPinned ->
                    stream.next_in = input.addressOf(0)
                    stream.avail_in = data.size.toUInt()
                    stream.next_out = outputPinned.addressOf(0)
                    stream.avail_out = output.size.toUInt()
                    val result = deflate(stream.ptr, Z_FINISH)
                    check(result == Z_STREAM_END) { "deflate failed: $result" }
                    compressedSize = output.size - stream.avail_out.toInt()
                }
            }
            output.copyOf(compressedSize)
        } finally {
            deflateEnd(stream.ptr)
        }
    }

/** Growable little-endian byte sink the archive accumulates in. */
private class ArchiveBuilder {
    private var buffer = ByteArray(INITIAL_CAPACITY)
    var size: Long = 0
        private set

    fun u16(value: Int) {
        ensure(2)
        buffer[size.toInt()] = value.toByte()
        buffer[size.toInt() + 1] = (value shr 8).toByte()
        size += 2
    }

    fun u32(value: Long) {
        ensure(4)
        repeat(4) { shift ->
            buffer[size.toInt() + shift] = (value shr (shift * 8)).toByte()
        }
        size += 4
    }

    fun bytes(value: ByteArray) {
        ensure(value.size)
        value.copyInto(buffer, size.toInt())
        size += value.size
    }

    fun toByteArray(): ByteArray = buffer.copyOf(size.toInt())

    private fun ensure(extra: Int) {
        val required = size + extra
        if (required > buffer.size) {
            var capacity = buffer.size * 2
            while (capacity < required) capacity *= 2
            buffer = buffer.copyOf(capacity)
        }
    }

    private companion object {
        const val INITIAL_CAPACITY = 64 * 1024
    }
}

internal const val RAW_DEFLATE_WINDOW_BITS = -15

internal const val DEFLATE_MEM_LEVEL = 8
