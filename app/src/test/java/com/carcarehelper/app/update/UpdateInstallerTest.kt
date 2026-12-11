package com.carcarehelper.app.update

import android.content.Intent
import android.net.Uri
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

/**
 * Intent-shape tests of [UpdateInstaller] — the FileProvider authority is
 * declared in the main manifest, so the single-build unit tests resolve it.
 * Covers the ACTION_VIEW hand-off to the system installer and the
 * unknown-sources settings fallback.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class UpdateInstallerTest {
    private val appContext = RuntimeEnvironment.getApplication()

    // FileProvider resolves the CANONICAL path against the configured roots,
    // so the fixture must sit inside the app's cache/updates/ directory.
    private val apk = File(File(appContext.cacheDir, "updates"), "CarCareHelper-0.2.0-2.apk")

    @Test
    fun installIntent_isActionViewWithApkType_andReadGrant() {
        val installer = UpdateInstaller(appContext) { }

        val intent = installer.installIntent(apk)

        assertEquals(Intent.ACTION_VIEW, intent.action)
        assertEquals("application/vnd.android.package-archive", intent.type)
        assertEquals(
            "content://com.carcarehelper.app.update_files/updates/CarCareHelper-0.2.0-2.apk",
            intent.data.toString(),
        )
        val flags = intent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION
        assertEquals(Intent.FLAG_GRANT_READ_URI_PERMISSION, flags)
    }

    @Test
    fun unknownSourcesIntent_targetsThisAppsSettingsScreen() {
        val installer = UpdateInstaller(appContext) { }

        val intent = installer.unknownSourcesSettingsIntent()

        assertEquals(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, intent.action)
        assertEquals(Uri.parse("package:com.carcarehelper.app"), intent.data)
    }

    @Test
    fun install_withoutUnknownSourcesGrant_opensSettings_insteadOfTheInstaller() {
        // Robolectric default: REQUEST_INSTALL_PACKAGES is not granted, so the
        // installer must route through the settings screen and NOT fire the
        // APK intent (never a silent install path).
        val started = mutableListOf<Intent>()
        val installer = UpdateInstaller(appContext) { intent -> started += intent }

        val outcome = installer.install(apk)

        assertEquals(InstallOutcome.NeedsUnknownSourcesPermission, outcome)
        assertEquals(1, started.size)
        assertEquals(
            android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            started.single().action,
        )
        assertTrue(
            started
                .single()
                .data
                .toString()
                .endsWith("com.carcarehelper.app"),
        )
    }
}
