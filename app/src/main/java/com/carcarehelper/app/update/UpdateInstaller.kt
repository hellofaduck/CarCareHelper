package com.carcarehelper.app.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import java.io.File

/** What [UpdateInstaller.install] did; the UI does not need to distinguish much. */
enum class InstallOutcome {
    /** The system package installer was launched for the verified APK. */
    Launched,

    /** The user must first allow installs from this app; settings screen opened. */
    NeedsUnknownSourcesPermission,
}

/**
 * Hands a downloaded, checksum-verified APK to the SYSTEM package installer —
 * never installs silently, never bypasses Android's own install confirmation.
 *
 * The "install unknown apps" grant is re-checked FRESH on every call (never
 * cached — the user can revoke it between calls); when missing, the app's
 * ACTION_MANAGE_UNKNOWN_APP_SOURCES settings screen opens instead and the
 * caller retries after the user grants it. [startActivity] is a seam so tests
 * can record intents without an Activity; the production wiring starts from
 * the application context (hence FLAG_ACTIVITY_NEW_TASK added there).
 */
class UpdateInstaller(
    private val context: Context,
    private val startActivity: (Intent) -> Unit,
) {
    fun install(file: File): InstallOutcome =
        if (context.packageManager.canRequestPackageInstalls()) {
            startActivity(installIntent(file))
            InstallOutcome.Launched
        } else {
            startActivity(unknownSourcesSettingsIntent())
            InstallOutcome.NeedsUnknownSourcesPermission
        }

    /**
     * ACTION_VIEW on the APK through the FileProvider (authority
     * `<applicationId>.update_files`, declared in the main manifest) with a
     * read grant for the installer — the standard "open APK" hand-off.
     */
    internal fun installIntent(file: File): Intent =
        Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(fileUri(file), APK_MIME_TYPE)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }

    /** The per-app "install unknown apps" screen, pre-targeted at this app. */
    internal fun unknownSourcesSettingsIntent(): Intent =
        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES).apply {
            data = Uri.parse("package:${context.packageName}")
        }

    private fun fileUri(file: File): Uri =
        FileProvider.getUriForFile(context, "${context.packageName}.update_files", file)

    private companion object {
        const val APK_MIME_TYPE = "application/vnd.android.package-archive"
    }
}
