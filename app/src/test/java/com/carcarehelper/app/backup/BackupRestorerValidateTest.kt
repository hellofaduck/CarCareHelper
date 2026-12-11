package com.carcarehelper.app.backup

import com.carcarehelper.app.data.export.BackupZipFormat
import com.carcarehelper.app.data.export.JvmZipSink
import com.carcarehelper.app.data.export.NamedContent
import com.carcarehelper.app.data.export.ZipBackupWriter
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Pure-JVM validation tests for [ZipBackupRestorer.validate]: a zip built by
 * the real [ZipBackupWriter] validates with its creation date and CSV counts,
 * while archives without the database, from another app or with
 * path-traversal entries are rejected with the matching reason.
 */
class BackupRestorerValidateTest {
    @Test
    fun validate_writerProducedZip_isValidWithDateAndCounts() {
        val zip = backupZip(createdAt = CREATED_AT)

        val validation = restorer().validate(ByteArrayInputStream(zip))

        assertEquals(
            RestoreValidation.Valid(RestorePlan(CREATED_AT, CSV_COUNTS, ATTACHMENT_COUNT)),
            validation,
        )
    }

    @Test
    fun validate_zipWithoutDatabase_isRejected() {
        val zip =
            rawZip(
                MANIFEST_ENTRY to MANIFEST_TEXT,
                "vehicles.csv" to "id,name\n1,Daily",
            )

        val validation = restorer().validate(ByteArrayInputStream(zip))

        assertEquals(RestoreValidation.Invalid(RestoreInvalidReason.NO_DATABASE), validation)
    }

    @Test
    fun validate_manifestOfAnotherApp_isRejected() {
        val zip =
            rawZip(
                MANIFEST_ENTRY to MANIFEST_TEXT.replace("\"CarCareHelper\"", "\"SomeOtherApp\""),
                BackupZipFormat.DATABASE_ENTRY to DB_BYTES.decodeToString(),
            )

        val validation = restorer().validate(ByteArrayInputStream(zip))

        assertEquals(RestoreValidation.Invalid(RestoreInvalidReason.WRONG_APP), validation)
    }

    @Test
    fun validate_missingManifest_isRejected() {
        val zip =
            rawZip(
                "vehicles.csv" to "id,name\n1,Daily",
                BackupZipFormat.DATABASE_ENTRY to DB_BYTES.decodeToString(),
            )

        val validation = restorer().validate(ByteArrayInputStream(zip))

        assertEquals(RestoreValidation.Invalid(RestoreInvalidReason.NO_MANIFEST), validation)
    }

    @Test
    fun validate_unparseableManifest_isRejected() {
        val zip =
            rawZip(
                MANIFEST_ENTRY to "{\"app\":\"CarCareHelper\",\"schemaVersion\":1}",
                BackupZipFormat.DATABASE_ENTRY to DB_BYTES.decodeToString(),
            )

        val validation = restorer().validate(ByteArrayInputStream(zip))

        assertEquals(RestoreValidation.Invalid(RestoreInvalidReason.BAD_MANIFEST), validation)
    }

    @Test
    fun validate_traversalEntry_isRejected() {
        val zip =
            rawZip(
                MANIFEST_ENTRY to MANIFEST_TEXT,
                BackupZipFormat.DATABASE_ENTRY to DB_BYTES.decodeToString(),
                "../evil.txt" to "boom",
            )

        val validation = restorer().validate(ByteArrayInputStream(zip))

        assertEquals(RestoreValidation.Invalid(RestoreInvalidReason.UNSAFE_ENTRY), validation)
    }

    @Test
    fun validate_absoluteEntryName_isRejected() {
        val zip =
            rawZip(
                MANIFEST_ENTRY to MANIFEST_TEXT,
                "/etc/passwd" to "boom",
            )

        val validation = restorer().validate(ByteArrayInputStream(zip))

        assertEquals(RestoreValidation.Invalid(RestoreInvalidReason.UNSAFE_ENTRY), validation)
    }

    @Test
    fun validate_notAZip_isRejected() {
        val validation = restorer().validate(ByteArrayInputStream("certainly not a zip".toByteArray()))

        assertEquals(RestoreValidation.Invalid(RestoreInvalidReason.NOT_A_ZIP), validation)
    }

    /** The restorer under test; validation never touches the injected paths. */
    private fun restorer(): ZipBackupRestorer =
        ZipBackupRestorer(
            stagingRoot = File("validate-unused"),
            openZip = { null },
            liveDatabaseFile = { File("validate-unused") },
            liveFilesDir = { File("validate-unused") },
            checkpointAndClose = {},
        )

    /** A backup zip exactly the way the production writer produces one. */
    private fun backupZip(createdAt: Long): ByteArray =
        ByteArrayOutputStream().use { out ->
            ZipBackupWriter.write(
                JvmZipSink(out),
                contents =
                    listOf(
                        csv("vehicles.csv", "id,name\n1,Daily\n2,Weekend\n"),
                        csv("operations.csv", "id,title\n1,Oil change\n"),
                        NamedContent(BackupZipFormat.DATABASE_ENTRY) { DB_BYTES },
                        NamedContent("attachments/sts.jpg") { JPG_BYTES },
                        NamedContent("attachments/docs/policy.pdf") { PDF_BYTES },
                    ),
                createdAtEpochMillis = createdAt,
            )
            out.toByteArray()
        }

    private fun csv(
        name: String,
        text: String,
    ): NamedContent = NamedContent(name) { text.toByteArray() }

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
        const val MANIFEST_ENTRY = "manifest.json"
        val MANIFEST_TEXT =
            "{\"app\":\"CarCareHelper\",\"schemaVersion\":1," +
                "\"createdAtEpochMillis\":$CREATED_AT,\"files\":[\"vehicles.csv\"]}"
        val CSV_COUNTS = mapOf("vehicles.csv" to 2, "operations.csv" to 1)
        const val ATTACHMENT_COUNT = 2
        val DB_BYTES = "SQLite format 3--staged-restore-fixture".toByteArray()
        val JPG_BYTES = byteArrayOf(1, 2, 3)
        val PDF_BYTES = byteArrayOf(9)
    }
}
