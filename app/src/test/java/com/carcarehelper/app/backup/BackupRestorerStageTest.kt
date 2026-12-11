package com.carcarehelper.app.backup

import com.carcarehelper.app.data.export.BackupZipFormat
import com.carcarehelper.app.data.export.JvmZipSink
import com.carcarehelper.app.data.export.NamedContent
import com.carcarehelper.app.data.export.ZipBackupWriter
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Pure-JVM staging tests for [ZipBackupRestorer.stage] (temp dirs only, no
 * Robolectric): the database and attachments land in the staging directory,
 * CSVs do not, and path-traversal entries are rejected without writing
 * anything outside the staging root.
 */
class BackupRestorerStageTest {
    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun stage_extractsDatabaseAndAttachments_skipsCsvsAndManifest() {
        val staging = temp.newFolder()
        val restorer = restorer(staging, zip = backupZip())

        val staged = restorer.stage(BACKUP_URI)

        assertEquals(File(staging, "carcare.db"), staged.database)
        assertArrayEquals(DB_BYTES, staged.database.readBytes())
        assertArrayEquals(JPG_BYTES, File(staging, "attachments/sts.jpg").readBytes())
        assertArrayEquals(PDF_BYTES, File(staging, "attachments/docs/policy.pdf").readBytes())
        assertEquals(File(staging, "attachments"), staged.attachments)
        // CSVs and the manifest live inside the database — not restored as files.
        assertFalse(File(staging, "vehicles.csv").exists())
        assertFalse(File(staging, "manifest.json").exists())
        assertEquals(CREATED_AT, staged.plan.createdAtEpochMillis)
        assertEquals(2, staged.plan.vehicleCount)
        assertEquals(2, staged.plan.attachmentCount)
    }

    @Test
    fun stage_zipWithoutAttachments_stagesDatabaseOnly() {
        val staging = temp.newFolder()
        val zip =
            ByteArrayOutputStream().use { out ->
                ZipBackupWriter.write(
                    JvmZipSink(out),
                    contents =
                        listOf(
                            NamedContent(BackupZipFormat.DATABASE_ENTRY) { DB_BYTES },
                        ),
                    createdAtEpochMillis = CREATED_AT,
                )
                out.toByteArray()
            }
        val restorer = restorer(staging, zip = zip)

        val staged = restorer.stage(BACKUP_URI)

        assertArrayEquals(DB_BYTES, staged.database.readBytes())
        assertEquals(null, staged.attachments)
    }

    @Test
    fun stage_traversalAttachmentEntry_rejectedAndNothingEscapes() {
        val staging = temp.newFolder()
        val zip =
            rawZip(
                MANIFEST_ENTRY to MANIFEST_TEXT,
                "attachments/../../evil.txt" to "boom",
            )
        val restorer = restorer(staging, zip = zip)

        val exception = runCatching { restorer.stage(BACKUP_URI) }.exceptionOrNull()

        assertTrue("expected RestoreException, was $exception", exception is RestoreException)
        assertFalse(File(temp.root, "evil.txt").exists())
        assertFalse(File(staging.parentFile, "evil.txt").exists())
        // The failed attempt leaves no staging directory behind.
        assertFalse(staging.exists())
    }

    @Test
    fun stage_zipWithoutDatabase_rejected() {
        val staging = temp.newFolder()
        val restorer = restorer(staging, zip = rawZip(MANIFEST_ENTRY to MANIFEST_TEXT))

        val exception = runCatching { restorer.stage(BACKUP_URI) }.exceptionOrNull()

        assertTrue(exception is RestoreException)
        assertFalse(File(staging, "carcare.db").exists())
    }

    @Test
    fun stage_unopenableUri_rejected() {
        val staging = temp.newFolder()
        val restorer =
            ZipBackupRestorer(
                stagingRoot = staging,
                openZip = { null },
                liveDatabaseFile = { File("unused") },
                liveFilesDir = { File("unused") },
                checkpointAndClose = {},
            )

        val exception = runCatching { restorer.stage(BACKUP_URI) }.exceptionOrNull()

        assertTrue(exception is RestoreException)
        assertFalse(staging.exists())
    }

    @Test
    fun stage_reusedStagingDirectory_wipesPreviousLeftovers() {
        val staging = temp.newFolder()
        File(staging, "leftover-from-earlier-attempt.txt").writeText("junk")
        val restorer = restorer(staging, zip = backupZip())

        restorer.stage(BACKUP_URI)

        assertFalse(File(staging, "leftover-from-earlier-attempt.txt").exists())
    }

    private fun restorer(
        stagingRoot: File,
        zip: ByteArray,
    ): ZipBackupRestorer =
        ZipBackupRestorer(
            stagingRoot = stagingRoot,
            openZip = { ByteArrayInputStream(zip) },
            liveDatabaseFile = { File("unused") },
            liveFilesDir = { File("unused") },
            checkpointAndClose = {},
        )

    /** A backup zip exactly the way the production writer produces one. */
    private fun backupZip(): ByteArray =
        ByteArrayOutputStream().use { out ->
            ZipBackupWriter.write(
                JvmZipSink(out),
                contents =
                    listOf(
                        NamedContent("vehicles.csv") { VEHICLES_CSV_BYTES },
                        NamedContent(BackupZipFormat.DATABASE_ENTRY) { DB_BYTES },
                        NamedContent("attachments/sts.jpg") { JPG_BYTES },
                        NamedContent("attachments/docs/policy.pdf") { PDF_BYTES },
                    ),
                createdAtEpochMillis = CREATED_AT,
            )
            out.toByteArray()
        }

    /** Hand-assembled zip for cases the production writer cannot produce. */
    private fun rawZip(vararg entries: Pair<String, String>): ByteArray =
        ByteArrayOutputStream().use { out ->
            ZipOutputStream(out).use { zip ->
                entries.forEach { (name, text) ->
                    zip.putNextEntry(ZipEntry(name))
                    zip.write(text.toByteArray())
                    zip.closeEntry()
                }
            }
            out.toByteArray()
        }

    private companion object {
        const val CREATED_AT = 1_763_000_000_000L
        const val BACKUP_URI = "content://test/backup.zip"
        const val MANIFEST_ENTRY = "manifest.json"
        val MANIFEST_TEXT =
            "{\"app\":\"CarCareHelper\",\"schemaVersion\":1," +
                "\"createdAtEpochMillis\":$CREATED_AT,\"files\":[]}"
        val VEHICLES_CSV_BYTES = "id,name\n1,Daily\n2,Weekend\n".toByteArray()
        val DB_BYTES = "SQLite format 3--staged-restore-fixture".toByteArray()
        val JPG_BYTES = byteArrayOf(1, 2, 3)
        val PDF_BYTES = byteArrayOf(9)
    }
}
