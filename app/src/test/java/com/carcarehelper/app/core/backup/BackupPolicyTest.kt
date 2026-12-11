package com.carcarehelper.app.core.backup

import com.carcarehelper.app.core.toKdx
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class BackupPolicyTest {
    @Test
    fun fileNameCarriesIsoDate() {
        assertEquals(
            "CarCareHelper-backup-2026-11-20.zip",
            BackupPolicy.fileNameFor(LocalDate.of(2026, 11, 20).toKdx()),
        )
    }

    @Test
    fun isBackupFile_matchesOnlyOurPattern() {
        assertTrue(BackupPolicy.isBackupFile("CarCareHelper-backup-2026-01-01.zip"))
        assertFalse(BackupPolicy.isBackupFile("notes.txt"))
        assertFalse(BackupPolicy.isBackupFile("CarCareHelper-backup.zip"))
        assertFalse(BackupPolicy.isBackupFile("xCarCareHelper-backup-2026-01-01.zip"))
    }

    @Test
    fun rotation_deletesOlderDatedFiles_keepsNewOne_ignoresForeignFiles() {
        val existing =
            listOf(
                "CarCareHelper-backup-2026-11-19.zip",
                "CarCareHelper-backup-2026-11-18.zip",
                "CarCareHelper-backup-2026-11-20.zip", // same name as the new one
                "holidays.jpg",
            )
        val stale =
            BackupPolicy.staleFilesAfter(existing, BackupPolicy.fileNameFor(LocalDate.of(2026, 11, 20).toKdx()))

        assertEquals(listOf("CarCareHelper-backup-2026-11-19.zip", "CarCareHelper-backup-2026-11-18.zip"), stale)
    }

    @Test
    fun autoBackup_firstEver_isDue() {
        assertTrue(BackupPolicy.isAutoBackupDue(lastBackupEpochMillis = null, nowEpochMillis = 1_000L))
    }

    @Test
    fun autoBackup_withinInterval_notDue_exactlyAtInterval_isDue() {
        val now = 10L * 24L * 60L * 60L * 1000L
        assertFalse(
            BackupPolicy.isAutoBackupDue(lastBackupEpochMillis = now - 23L * 60L * 60L * 1000L, nowEpochMillis = now),
        )
        assertTrue(
            BackupPolicy.isAutoBackupDue(lastBackupEpochMillis = now - 24L * 60L * 60L * 1000L, nowEpochMillis = now),
        )
    }

    @Test
    fun autoBackup_nonPositiveInterval_rejected() {
        assertThrows(IllegalArgumentException::class.java) {
            BackupPolicy.isAutoBackupDue(lastBackupEpochMillis = 0L, nowEpochMillis = 1L, intervalDays = 0)
        }
    }
}
