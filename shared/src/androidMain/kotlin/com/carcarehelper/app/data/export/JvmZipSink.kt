package com.carcarehelper.app.data.export

import java.io.BufferedOutputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * [ZipSink] over the platform `java.util.zip` (Android target; the JVM desktop
 * target carries an identical copy since only java.util.zip is available
 * there too). [close] finishes the archive and closes the underlying
 * [OutputStream].
 */
class JvmZipSink(
    output: OutputStream,
) : ZipSink {
    private val zip = ZipOutputStream(BufferedOutputStream(output))

    override fun entry(
        name: String,
        bytes: ByteArray,
    ) {
        zip.putNextEntry(ZipEntry(name))
        zip.write(bytes)
        zip.closeEntry()
    }

    override fun close() {
        zip.close()
    }
}
