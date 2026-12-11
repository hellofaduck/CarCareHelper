package com.carcarehelper.app.ui.plan

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.app.ActivityCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.carcarehelper.app.notifications.NotificationPermissions
import com.carcarehelper.app.notifications.ReminderScheduler

/** What the Plan tab needs to know to offer turning reminders on. */
internal data class NotificationsOffState(
    /** A request was declined or dismissed: offer the settings route next to the button. */
    val showSettingsLink: Boolean,
)

/** What the caller must do after [NotificationPermissionController.request]. */
internal enum class NotificationRequest { NONE, ASK_SYSTEM, SHOW_RATIONALE }

/**
 * Logic of the in-context POST_NOTIFICATIONS request, kept free of Compose UI
 * and of the system dialog so the flow is unit-testable.
 *
 * Follows the three-state runtime-permission flow: ask the system first, and
 * once the user has declined, explain why before asking again. A declined or
 * dismissed request never claims the block is permanent — the card simply
 * gains a link to the app settings, which is the right escape hatch either way.
 */
internal class NotificationPermissionController(
    private val hasPermission: () -> Boolean,
    private val shouldShowRationale: () -> Boolean,
    private val onGranted: () -> Unit,
    private val openSettings: () -> Unit,
) {
    var showSettingsLink by mutableStateOf(false)
        private set

    var showRationale by mutableStateOf(false)
        private set

    fun request(): NotificationRequest =
        when {
            hasPermission() -> NotificationRequest.NONE
            shouldShowRationale() -> {
                showRationale = true
                NotificationRequest.SHOW_RATIONALE
            }
            else -> NotificationRequest.ASK_SYSTEM
        }

    /** Hides the rationale dialog; true when the system dialog should be shown now. */
    fun confirmRationale(): Boolean {
        showRationale = false
        return !hasPermission()
    }

    fun dismissRationale() {
        showRationale = false
    }

    fun onResult(granted: Boolean) {
        if (granted) {
            showSettingsLink = false
            onGranted()
        } else {
            showSettingsLink = true
        }
    }

    fun openAppSettings() = openSettings()
}

/**
 * What the Plan tab needs for the notification permission request. A null
 * [state] means notifications are allowed and nothing has to be shown.
 */
internal class NotificationPermissionGate(
    /** Re-read on every resume and after each request. */
    val state: NotificationsOffState?,
    val showRationale: Boolean,
    val request: () -> Unit,
    /** Continues from the rationale dialog and asks the system. */
    val confirmRationale: () -> Unit,
    val dismissRationale: () -> Unit,
    val openAppSettings: () -> Unit,
)

/**
 * Wires [NotificationPermissionController] to the system: the permission
 * status, the rationale flag and the permission dialog. The status is never
 * cached beyond what the screen is currently showing — it is re-read on every
 * resume (the user may change it in system settings) and after every dialog.
 */
@Composable
internal fun rememberNotificationPermissionGate(): NotificationPermissionGate {
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    var permissionTick by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) {
        permissionTick++
        onPauseOrDispose { }
    }

    val controller =
        remember(context) {
            NotificationPermissionController(
                hasPermission = { NotificationPermissions.hasNotificationPermission(context) },
                shouldShowRationale = {
                    activity != null &&
                        ActivityCompat.shouldShowRequestPermissionRationale(
                            activity,
                            Manifest.permission.POST_NOTIFICATIONS,
                        )
                },
                // The periodic check may be hours away: deliver what is already due now.
                onGranted = { ReminderScheduler.scheduleCheckNow(context) },
                openSettings = {
                    context.startActivity(
                        Intent(
                            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            Uri.fromParts("package", context.packageName, null),
                        ),
                    )
                },
            )
        }
    val launcher =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            permissionTick++
            controller.onResult(granted)
        }

    fun askSystem() = launcher.launch(Manifest.permission.POST_NOTIFICATIONS)

    val blocked =
        remember(context, permissionTick) { !NotificationPermissions.hasNotificationPermission(context) }

    return NotificationPermissionGate(
        state =
            if (blocked) {
                NotificationsOffState(showSettingsLink = controller.showSettingsLink)
            } else {
                null
            },
        showRationale = controller.showRationale,
        request = {
            when (controller.request()) {
                NotificationRequest.ASK_SYSTEM -> askSystem()
                NotificationRequest.SHOW_RATIONALE -> Unit
                // Granted elsewhere in the meantime: the next read will hide the card.
                NotificationRequest.NONE -> permissionTick++
            }
        },
        confirmRationale = {
            if (controller.confirmRationale()) askSystem()
        },
        dismissRationale = controller::dismissRationale,
        openAppSettings = controller::openAppSettings,
    )
}

/** The hosting [Activity] behind a (possibly wrapped) Compose context. */
private fun Context.findActivity(): Activity? {
    var current: Context = this
    while (current is ContextWrapper) {
        if (current is Activity) return current
        current = current.baseContext
    }
    return null
}
