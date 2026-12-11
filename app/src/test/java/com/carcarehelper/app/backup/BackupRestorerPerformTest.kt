package com.carcarehelper.app.backup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * Pure-JVM tests for [ZipBackupRestorer.performRestore] against injected temp
 * "live" locations (no Robolectric): the staged db replaces the live file
 * atomically after the close hook ran, stale -wal/-shm sidecars are removed,
 * attachments are copied over by name — and a failing checkpoint leaves the
 * live data completely untouched.
 */
class BackupRestorerPerformTest {
    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun performRestore_closesFirst_replacesDatabase_removesSidecars_copiesAttachments() {
        val live = temp.newFolder("live")
        val filesDir = temp.newFolder("files")
        val liveDb = File(live, "carcare.db")
        liveDb.writeText(OLD_DB)
        File(live, "carcare.db-wal").writeText("stale wal")
        File(live, "carcare.db-shm").writeText("stale shm")
        File(filesDir, "attachments").mkdirs()
        File(filesDir, "attachments/sts.jpg").writeText("old attachment")
        val staged = stagedRestore()

        val checkpointCalls = mutableListOf<String>()
        val restorer =
            restorer(liveDb, filesDir) {
                checkpointCalls += "closed"
                // The swap may only happen AFTER the live database was closed.
                assertEquals(OLD_DB, liveDb.readText())
            }

        restorer.performRestore(staged)

        assertEquals(listOf("closed"), checkpointCalls)
        assertEquals(NEW_DB, liveDb.readText())
        assertFalse("wal sidecar must be gone", File(live, "carcare.db-wal").exists())
        assertFalse("shm sidecar must be gone", File(live, "carcare.db-shm").exists())
        assertFalse("no temp leftovers", File(live, "carcare.db.restore-tmp").exists())
        assertEquals("new attachment", File(filesDir, "attachments/sts.jpg").readText())
        assertEquals("fresh policy", File(filesDir, "attachments/docs/policy.pdf").readText())
        // The staging directory is consumed by the restore.
        assertFalse(staged.root.exists())
    }

    @Test
    fun performRestore_failingCheckpoint_mutatesNothing() {
        val live = temp.newFolder("live")
        val filesDir = temp.newFolder("files")
        val liveDb = File(live, "carcare.db")
        liveDb.writeText(OLD_DB)
        File(live, "carcare.db-wal").writeText("stale wal")
        File(filesDir, "attachments").mkdirs()
        File(filesDir, "attachments/sts.jpg").writeText("old attachment")
        val staged = stagedRestore()
        val restorer =
            ZipBackupRestorer(
                stagingRoot = temp.newFolder(),
                openZip = { null },
                liveDatabaseFile = { liveDb },
                liveFilesDir = { filesDir },
                checkpointAndClose = { throw IllegalStateException("database locked") },
            )

        val failure = runCatching { restorer.performRestore(staged) }.exceptionOrNull()

        assertTrue("expected IllegalStateException, was $failure", failure is IllegalStateException)
        assertEquals(OLD_DB, liveDb.readText())
        assertTrue("wal sidecar must survive a failed restore", File(live, "carcare.db-wal").exists())
        assertEquals("old attachment", File(filesDir, "attachments/sts.jpg").readText())
        assertFalse(File(filesDir, "attachments/docs/policy.pdf").exists())
    }

    @Test
    fun performRestore_missingLiveParentDirectory_createsIt() {
        val filesDir = temp.newFolder("files")
        val liveDb = File(temp.root, "not-yet-existing/carcare.db")
        val staged = stagedRestore()

        restorer(liveDb, filesDir) {}.performRestore(staged)

        assertEquals(NEW_DB, liveDb.readText())
    }

    @Test
    fun performRestore_stagedDatabaseMissing_failsWithoutTouchingLive() {
        val live = temp.newFolder("live")
        val filesDir = temp.newFolder("files")
        val liveDb = File(live, "carcare.db")
        liveDb.writeText(OLD_DB)
        val root = temp.newFolder()
        val staged = StagedRestore(root, File(root, "carcare.db"), null, PLAN)

        val failure = runCatching { restorer(liveDb, filesDir) {}.performRestore(staged) }.exceptionOrNull()

        assertTrue(failure is RestoreException)
        assertEquals(OLD_DB, liveDb.readText())
    }

    private fun restorer(
        liveDb: File,
        filesDir: File,
        checkpointAndClose: () -> Unit,
    ): ZipBackupRestorer =
        ZipBackupRestorer(
            stagingRoot = temp.newFolder(),
            openZip = { null },
            liveDatabaseFile = { liveDb },
            liveFilesDir = { filesDir },
            checkpointAndClose = checkpointAndClose,
        )

    /** Staged db + two attachment files mirroring a completed stage() run. */
    private fun stagedRestore(): StagedRestore {
        val root = temp.newFolder("staged")
        val database = File(root, "carcare.db")
        database.writeText(NEW_DB)
        val attachments = File(root, "attachments")
        File(attachments, "docs").mkdirs()
        File(attachments, "sts.jpg").writeText("new attachment")
        File(attachments, "docs/policy.pdf").writeText("fresh policy")
        return StagedRestore(root, database, attachments, PLAN)
    }

    private companion object {
        const val OLD_DB = "OLD LIVE DATABASE"
        const val NEW_DB = "NEW RESTORED DATABASE"
        val PLAN = RestorePlan(createdAtEpochMillis = 1L, csvRowCounts = emptyMap(), attachmentCount = 2)
    }
}
