package com.carcarehelper.app.update

import android.content.Context
import androidx.core.content.edit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Save/load roundtrip of the SharedPreferences-backed update settings. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class UpdateSettingsStoreTest {
    private val context: Context = RuntimeEnvironment.getApplication()

    private val release =
        PendingRelease(
            tag = "v0.2.0",
            versionCode = 2,
            versionName = "0.2.0",
            apkAssetUrl =
                "https://github.com/hellofaduck/CarCareHelper/releases/download/v0.2.0/CarCareHelper-0.2.0-2.apk",
            sha256 = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef",
        )

    @Before
    fun cleanPrefs() {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit { clear() }
    }

    @Test
    fun freshStore_hasNullDefaults() {
        val store = SharedPrefsUpdateSettingsStore(context)

        assertNull(store.lastCheckEpochMillis())
        assertNull(store.pendingRelease())
    }

    @Test
    fun freshStore_autoUpdateDisabledByDefault() {
        val store = SharedPrefsUpdateSettingsStore(context)

        assertEquals(false, store.autoUpdateEnabled())
    }

    @Test
    fun autoUpdateToggle_roundTripsAcrossStoreInstances() {
        SharedPrefsUpdateSettingsStore(context).setAutoUpdateEnabled(true)

        assertEquals(true, SharedPrefsUpdateSettingsStore(context).autoUpdateEnabled())

        SharedPrefsUpdateSettingsStore(context).setAutoUpdateEnabled(false)

        assertEquals(false, SharedPrefsUpdateSettingsStore(context).autoUpdateEnabled())
    }

    @Test
    fun savedValues_surviveAcrossStoreInstances() {
        SharedPrefsUpdateSettingsStore(context).apply {
            setLastCheckEpochMillis(1_763_000_000_000L)
            setPendingRelease(release)
        }

        val reloaded = SharedPrefsUpdateSettingsStore(context)
        assertEquals(1_763_000_000_000L, reloaded.lastCheckEpochMillis())
        assertEquals(release, reloaded.pendingRelease())
    }

    @Test
    fun pendingReleaseWithoutChecksum_roundTrips() {
        val store = SharedPrefsUpdateSettingsStore(context)
        store.setPendingRelease(release.copy(sha256 = null))

        assertEquals(release.copy(sha256 = null), store.pendingRelease())
    }

    @Test
    fun clearingPendingRelease_removesIt() {
        val store = SharedPrefsUpdateSettingsStore(context)
        store.setPendingRelease(release)

        store.setPendingRelease(null)

        assertNull(store.pendingRelease())
        val reloaded = SharedPrefsUpdateSettingsStore(context)
        assertNull(reloaded.pendingRelease())
    }

    private companion object {
        const val PREFS_NAME = "update_settings"
    }
}
