package com.carcarehelper.app.data.db

import androidx.room.RoomDatabase
import androidx.sqlite.db.SupportSQLiteDatabase
import java.io.File

/**
 * Produces a stable copy of the Room database file for backups. Room keeps
 * recent writes in a `-wal` sidecar, so the WAL is first checkpointed into the
 * main .db file (`PRAGMA wal_checkpoint(FULL)`) and only then is the file
 * copied — the copy is a consistent snapshot even if the app keeps writing
 * afterwards. Lives in data/ so the db file-path knowledge stays with the
 * database instead of leaking into the backup workstream. Lives in androidMain
 * (not commonMain) deliberately: it is bound to the framework-SQLite stack
 * (SupportSQLiteDatabase path access, java.io.File); the iOS port grows its
 * own checkpoint/copy beside the BundledSQLiteDriver.
 */
class RoomDatabaseBackup(
    private val database: () -> RoomDatabase,
) {
    /**
     * Checkpoints and copies the .db file into [targetDir] (created when
     * missing). Returns null when the database has no backing file (in-memory
     * builds, e.g. unit tests) — callers just skip that zip entry.
     */
    fun copyDatabaseFile(targetDir: File): File? {
        val db = database()
        val readable = db.openHelper.readableDatabase
        // moveToFirst actually executes the PRAGMA; the cursor holds the
        // (busy, log, checkpointed) result row we do not need.
        readable.query(CHECKPOINT_SQL).use { it.moveToFirst() }
        val source = sourceFileOf(readable) ?: return null
        targetDir.mkdirs()
        val copy = File(targetDir, source.name)
        source.inputStream().use { input -> copy.outputStream().use(input::copyTo) }
        return copy
    }

    /**
     * Checkpoints the WAL into the main .db file WITHOUT copying anything.
     * Used by the restore flow before the live db file is replaced, so the
     * close that follows happens on a quiescent database. Callers must cope
     * with a failure here (the restore aborts, nothing was mutated yet).
     */
    fun checkpoint() {
        // moveToFirst actually executes the PRAGMA (see copyDatabaseFile).
        database()
            .openHelper
            .writableDatabase
            .query(CHECKPOINT_SQL)
            .use { it.moveToFirst() }
    }

    /** The main .db file, or null for in-memory databases. */
    private fun sourceFileOf(db: SupportSQLiteDatabase): File? {
        val file = db.path?.let { File(it) }
        return file?.takeIf { it.path != IN_MEMORY_PATH && it.isFile }
    }

    private companion object {
        const val CHECKPOINT_SQL = "PRAGMA wal_checkpoint(FULL)"
        const val IN_MEMORY_PATH = ":memory:"
    }
}
