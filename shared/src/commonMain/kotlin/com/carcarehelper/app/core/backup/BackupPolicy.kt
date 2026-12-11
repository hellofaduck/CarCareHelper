package com.carcarehelper.app.core.backup

import kotlinx.datetime.LocalDate

/**
 * Naming, rotation and cadence policy for the automatic Drive backup.
 *
 * Pure JVM: the Drive/SAF wiring lives in the backup workstream; this object
 * decides WHAT to name, WHAT to clean up and WHETHER a backup is due, so it is
 * trivially testable.
 */
object BackupPolicy {
    const val FILE_PREFIX = "CarCareHelper-backup-"
    const val FILE_EXTENSION = ".zip"

    /** `CarCareHelper-backup-2026-11-20.zip` — one file per calendar day. */
    fun fileNameFor(date: LocalDate): String = "$FILE_PREFIX${date}$FILE_EXTENSION"

    /** True for backup files we own (used to find stale ones during rotation). */
    fun isBackupFile(name: String): Boolean = name.startsWith(FILE_PREFIX) && name.endsWith(FILE_EXTENSION)

    /**
     * Overwrite semantics: after writing [newName], every OTHER backup file in
     * the target folder is stale and should be deleted — the folder always ends
     * up with exactly one `CarCareHelper-backup-*.zip`.
     */
    fun staleFilesAfter(
        existingNames: Collection<String>,
        newName: String,
    ): List<String> = existingNames.filter { it != newName && isBackupFile(it) }

    /**
     * Auto-backup runs on app start but at most once per [intervalDays]. With no
     * previous backup ([lastBackupEpochMillis] null) it is always due.
     */
    fun isAutoBackupDue(
        lastBackupEpochMillis: Long?,
        nowEpochMillis: Long,
        intervalDays: Int = 1,
    ): Boolean {
        require(intervalDays > 0) { "intervalDays must be positive, was $intervalDays" }
        if (lastBackupEpochMillis == null) return true
        val intervalMillis = intervalDays * MILLIS_PER_DAY
        return nowEpochMillis - lastBackupEpochMillis >= intervalMillis
    }

    private const val MILLIS_PER_DAY = 24L * 60L * 60L * 1000L
}
