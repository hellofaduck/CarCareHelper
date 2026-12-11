package com.carcarehelper.app.data.export

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipInputStream

class ZipBackupWriterTest {
    @Test
    fun zipContainsManifestAndContent() {
        val out = ByteArrayOutputStream()
        val contents =
            listOf(
                NamedContent("operations.csv") { "id;name\n1;a\n".toByteArray() },
                NamedContent("notes.txt") { "привет".toByteArray(Charsets.UTF_8) },
            )
        ZipBackupWriter.write(JvmZipSink(out), contents, createdAtEpochMillis = 1_700_000_000_000)

        val entries = LinkedHashMap<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(out.toByteArray())).use { zip ->
            var entry = zip.nextEntry
            while (entry != null) {
                entries[entry.name] = zip.readBytes()
                entry = zip.nextEntry
            }
        }
        assertEquals(listOf("manifest.json", "operations.csv", "notes.txt"), entries.keys.toList())

        val manifest = entries.getValue("manifest.json").toString(Charsets.UTF_8)
        assertTrue(manifest.contains("\"app\":\"CarCareHelper\""))
        assertTrue(manifest.contains("\"schemaVersion\":1"))
        assertTrue(manifest.contains("\"createdAtEpochMillis\":1700000000000"))
        assertTrue(manifest.contains("\"files\":[\"operations.csv\",\"notes.txt\"]"))
        assertEquals("id;name\n1;a\n", entries.getValue("operations.csv").toString(Charsets.UTF_8))
        assertEquals("привет", entries.getValue("notes.txt").toString(Charsets.UTF_8))
    }

    @Test
    fun manifestEscapesQuotesAndBackslashesInFileNames() {
        val out = ByteArrayOutputStream()
        val contents = listOf(NamedContent("we\"ird\\name.csv") { byteArrayOf() })
        ZipBackupWriter.write(JvmZipSink(out), contents, createdAtEpochMillis = 5)
        val manifest = readManifest(out)
        assertTrue(manifest.contains("\"files\":[\"we\\\"ird\\\\name.csv\"]"))
    }

    @Test
    fun sinkIsClosedAndPayloadsAreWrittenExactlyOnceAfterWrite() {
        val sink = RecordingZipSink()
        var opens = 0
        val content =
            NamedContent("x.bin") {
                opens += 1
                byteArrayOf(7)
            }
        ZipBackupWriter.write(sink, listOf(content), createdAtEpochMillis = 1)
        assertTrue("writer must close the archive", sink.closed)
        assertEquals(listOf("manifest.json", "x.bin"), sink.entries.keys.toList())
        assertArrayEquals(byteArrayOf(7), sink.entries.getValue("x.bin"))
        assertEquals(1, opens)
    }

    private class RecordingZipSink : ZipSink {
        val entries = LinkedHashMap<String, ByteArray>()
        var closed = false

        override fun entry(
            name: String,
            bytes: ByteArray,
        ) {
            entries[name] = bytes
        }

        override fun close() {
            closed = true
        }
    }

    private fun readManifest(out: ByteArrayOutputStream): String =
        readEntries(out).getValue("manifest.json").toString(Charsets.UTF_8)

    private fun readEntries(out: ByteArrayOutputStream): Map<String, ByteArray> {
        val entries = LinkedHashMap<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(out.toByteArray())).use { zip ->
            var entry = zip.nextEntry
            while (entry != null) {
                entries[entry.name] = zip.readBytes()
                entry = zip.nextEntry
            }
        }
        return entries
    }
}
