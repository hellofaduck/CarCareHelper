package com.carcarehelper.app.backup

import android.annotation.SuppressLint
import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit

/**
 * Settings of the automatic Drive backup: the SAF tree the user picked, when
 * the last successful backup ran and what it was called, plus the message of
 * the last failed run. An interface so tests and previews can swap the store.
 */
interface BackupSettingsStore {
    /** Serialized tree Uri of the backup folder; null when backup is disabled. */
    fun treeUri(): String?

    /** Stores (or clears with null) the backup folder. */
    fun setTreeUri(uri: String?)

    /** When the last successful backup finished; null = never ran. */
    fun lastBackupEpochMillis(): Long?

    fun lastBackupFileName(): String?

    fun setLastBackup(
        epochMillis: Long,
        fileName: String,
    )

    /** Last failed run's message; null when the last run succeeded (or never ran). */
    fun lastError(): String?

    fun setLastError(message: String?)

    /**
     * Persists synchronously that a backup restore replaced the database and
     * the restarted process must trigger an immediate reminder check.
     */
    fun markReminderCheckPending()

    /**
     * Returns true once if [markReminderCheckPending] was recorded before a
     * restart, clearing the flag so subsequent starts do not repeat it.
     */
    fun consumeReminderCheckPending(): Boolean
}

/** SharedPreferences-backed [BackupSettingsStore]; survives process death. */
class SharedPrefsBackupSettingsStore(
    context: Context,
) : BackupSettingsStore {
    private val prefs: SharedPreferences = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    override fun treeUri(): String? = prefs.getString(KEY_TREE_URI, null)

    override fun setTreeUri(uri: String?) {
        prefs.edit {
            if (uri == null) remove(KEY_TREE_URI) else putString(KEY_TREE_URI, uri)
        }
    }

    override fun lastBackupEpochMillis(): Long? =
        if (prefs.contains(KEY_LAST_BACKUP_AT)) prefs.getLong(KEY_LAST_BACKUP_AT, 0L) else null

    override fun lastBackupFileName(): String? = prefs.getString(KEY_LAST_BACKUP_NAME, null)

    override fun setLastBackup(
        epochMillis: Long,
        fileName: String,
    ) {
        prefs.edit {
            putLong(KEY_LAST_BACKUP_AT, epochMillis)
            putString(KEY_LAST_BACKUP_NAME, fileName)
        }
    }

    override fun lastError(): String? = prefs.getString(KEY_LAST_ERROR, null)

    override fun setLastError(message: String?) {
        prefs.edit {
            if (message == null) remove(KEY_LAST_ERROR) else putString(KEY_LAST_ERROR, message)
        }
    }

    // Synchronous commit is required because the restore flow calls
    // Runtime.getRuntime().exit(0) right after, which could drop an async apply().
    @SuppressLint("ApplySharedPref")
    override fun markReminderCheckPending() {
        prefs.edit(commit = true) { putBoolean(KEY_REMINDER_CHECK_PENDING, true) }
    }

    override fun consumeReminderCheckPending(): Boolean {
        if (!prefs.getBoolean(KEY_REMINDER_CHECK_PENDING, false)) return false
        prefs.edit { remove(KEY_REMINDER_CHECK_PENDING) }
        return true
    }

    private companion object {
        const val PREFS_NAME = "backup_settings"
        const val KEY_TREE_URI = "tree_uri"
        const val KEY_LAST_BACKUP_AT = "last_backup_epoch_millis"
        const val KEY_LAST_BACKUP_NAME = "last_backup_file_name"
        const val KEY_LAST_ERROR = "last_error"
        const val KEY_REMINDER_CHECK_PENDING = "reminder_check_pending"
    }
}
