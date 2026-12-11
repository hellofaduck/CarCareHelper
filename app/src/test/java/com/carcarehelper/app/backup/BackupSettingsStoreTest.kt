package com.carcarehelper.app.backup

import android.content.Context
import androidx.core.content.edit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Save/load roundtrip of the SharedPreferences-backed backup settings. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class BackupSettingsStoreTest {
    private val context: Context = RuntimeEnvironment.getApplication()

    @Before
    fun cleanPrefs() {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit { clear() }
    }

    @Test
    fun freshStore_hasNullDefaults() {
        val store = SharedPrefsBackupSettingsStore(context)

        assertNull(store.treeUri())
        assertNull(store.lastBackupEpochMillis())
        assertNull(store.lastBackupFileName())
        assertNull(store.lastError())
    }

    @Test
    fun savedValues_surviveAcrossStoreInstances() {
        SharedPrefsBackupSettingsStore(context).apply {
            setTreeUri("content://drive/tree")
            setLastBackup(epochMillis = 1_763_000_000_000L, fileName = "CarCareHelper-backup-2026-11-21.zip")
            setLastError("disk full")
        }

        val reloaded = SharedPrefsBackupSettingsStore(context)
        assertEquals("content://drive/tree", reloaded.treeUri())
        assertEquals(1_763_000_000_000L, reloaded.lastBackupEpochMillis())
        assertEquals("CarCareHelper-backup-2026-11-21.zip", reloaded.lastBackupFileName())
        assertEquals("disk full", reloaded.lastError())
    }

    @Test
    fun clearingTreeUri_keepsLastBackup_andNullErrorClears() {
        val store = SharedPrefsBackupSettingsStore(context)
        store.setTreeUri("content://drive/tree")
        store.setLastBackup(1_763_000_000_000L, "backup.zip")
        store.setLastError("boom")

        store.setTreeUri(null)
        store.setLastError(null)

        assertNull(store.treeUri())
        assertEquals(1_763_000_000_000L, store.lastBackupEpochMillis())
        assertEquals("backup.zip", store.lastBackupFileName())
        assertNull(store.lastError())
    }

    @Test
    fun reminderCheckPending_survivesReload_andConsumesOnce() {
        val store = SharedPrefsBackupSettingsStore(context)
        assertFalse(store.consumeReminderCheckPending())

        store.markReminderCheckPending()

        val reloaded = SharedPrefsBackupSettingsStore(context)
        assertTrue(reloaded.consumeReminderCheckPending())
        assertFalse(reloaded.consumeReminderCheckPending())
    }

    private companion object {
        const val PREFS_NAME = "backup_settings"
    }
}
