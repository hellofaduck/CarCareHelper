package com.carcarehelper.app.data.export

/**
 * Platform zip-archive writer behind [ZipBackupWriter] — commonMain never
 * touches `java.util.zip`. Android and the JVM desktop target implement it
 * with [JvmZipSink]; iOS waits for a zlib-based implementation (phase 2 of
 * docs/ios-port.md).
 *
 * Implementations must create entries in call order (the manifest is written
 * first, so readers see it as the first entry) and finish the archive —
 * including closing the underlying output — on [close].
 */
interface ZipSink {
    /** Adds one entry with the given [name] and [bytes] payload. */
    fun entry(
        name: String,
        bytes: ByteArray,
    )

    /** Finishes the archive; [ZipBackupWriter.write] always calls it exactly once. */
    fun close()
}
