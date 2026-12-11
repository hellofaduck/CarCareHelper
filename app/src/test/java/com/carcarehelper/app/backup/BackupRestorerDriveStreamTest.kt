package com.carcarehelper.app.backup

import androidx.room.Room
import com.carcarehelper.app.data.db.CarCareDatabase
import com.carcarehelper.app.data.db.entity.VehicleEntity
import com.carcarehelper.app.data.export.BackupZipFormat
import com.carcarehelper.app.data.export.JvmZipSink
import com.carcarehelper.app.data.export.NamedContent
import com.carcarehelper.app.data.export.ZipBackupWriter
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream

/**
 * A stream that behaves like a Google Drive documents-provider download:
 * non-seekable, non-resettable, reports nothing via available() and only ever
 * yields small chunks. It can be read exactly once — the point of the test is
 * that the restore never asks the provider for a second copy.
 */
private class OneShotDownloadStream(
    private val bytes: ByteArray,
) : InputStream() {
    private var position = 0

    override fun markSupported(): Boolean = false

    override fun available(): Int = 0

    override fun reset(): Nothing = throw IOException("non-seekable download stream cannot reset")

    override fun read(): Int =
        if (position < bytes.size) {
            bytes[position++].toInt() and 0xFF
        } else {
            -1
        }

    override fun read(
        buffer: ByteArray,
        offset: Int,
        length: Int,
    ): Int {
        if (position >= bytes.size) return -1
        val chunk = minOf(length, CHUNK_BYTES, bytes.size - position)
        System.arraycopy(bytes, position, buffer, offset, chunk)
        position += chunk
        return chunk
    }

    private companion object {
        const val CHUNK_BYTES = 64
    }
}

/**
 * The Google Drive regression test for the restore flow: a backup served the
 * way Drive serves it (one one-shot, non-seekable download stream; a second
 * open of the same document fails) must validate, stage and restore — reading
 * the provider exactly once — and the vehicle rows of the zipped Room
 * database must land in the restored live file.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class BackupRestorerDriveStreamTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val appContext = RuntimeEnvironment.getApplication()

    @Test
    fun driveServedBackup_restoredWithASingleProviderOpen_andRowsLand() {
        val sourceDb = File(temp.newFolder("source"), "carcare.db")
        val database = buildDatabase(sourceDb)
        runBlocking {
            database.vehicleDao().upsert(vehicle("Daily", "Toyota", "Corolla"))
            database.vehicleDao().upsert(vehicle("Weekend", "Lada", "Granta"))
        }
        database.close()
        val zip = backupZip(sourceDb)
        val stagingParent = temp.newFolder("cache")
        val staging = File(stagingParent, "restore-staging")
        val filesDir = temp.newFolder("files")
        val liveDb = File(temp.newFolder("live"), "carcare.db")
        var providerOpens = 0
        val restorer =
            ZipBackupRestorer(
                stagingRoot = staging,
                openZip = {
                    providerOpens++
                    if (providerOpens == 1) OneShotDownloadStream(zip) else null
                },
                liveDatabaseFile = { liveDb },
                liveFilesDir = { filesDir },
                checkpointAndClose = {},
            )

        val validation =
            restorer.openBackup(BACKUP_URI)?.use { input ->
                restorer.validate(input)
            }
        assertNotNull("first provider open must succeed", validation)
        assertTrue("expected a valid backup, was $validation", validation is RestoreValidation.Valid)

        val staged = restorer.stage(BACKUP_URI)

        // THE regression: stage() must reuse the spill openBackup captured,
        // never re-open the (one-shot, already exhausted) provider document.
        assertEquals(1, providerOpens)
        restorer.performRestore(staged)

        val restored = buildDatabase(liveDb)
        val names =
            runBlocking {
                restored.vehicleDao().getAll()
            }.map { it.name }
        assertEquals(listOf("Daily", "Weekend"), names)
        restored.close()
        // The spill archive left the cache together with the staging itself.
        assertTrue(stagingParent.listFiles()!!.isEmpty())
    }

    private fun buildDatabase(file: File): CarCareDatabase =
        Room
            .databaseBuilder(appContext, CarCareDatabase::class.java, file.absolutePath)
            .allowMainThreadQueries()
            .build()

    private fun vehicle(
        name: String,
        make: String,
        model: String,
    ): VehicleEntity = VehicleEntity(name = name, make = make, model = model, createdAtEpochDay = 20_000L)

    private fun backupZip(databaseFile: File): ByteArray =
        ByteArrayOutputStream().use { out ->
            ZipBackupWriter.write(
                JvmZipSink(out),
                contents =
                    listOf(
                        NamedContent(BackupZipFormat.DATABASE_ENTRY) { databaseFile.readBytes() },
                    ),
                createdAtEpochMillis = CREATED_AT,
            )
            out.toByteArray()
        }

    private companion object {
        const val BACKUP_URI = "content://com.google.android.apps.docs/storage/backup.zip"
        const val CREATED_AT = 1_763_000_000_000L
    }
}
