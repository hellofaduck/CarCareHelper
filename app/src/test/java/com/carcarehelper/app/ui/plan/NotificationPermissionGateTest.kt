package com.carcarehelper.app.ui.plan

import android.Manifest
import android.app.Activity
import android.app.Application
import androidx.activity.compose.LocalActivity
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.carcarehelper.app.ui.theme.CarCareHelperTheme
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * The gate as wired to the system: it mirrors the real permission state, and
 * its button reaches the system's permission request.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class NotificationPermissionGateTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val app: Application get() = RuntimeEnvironment.getApplication()

    @Test
    fun allowedNotifications_produceNoCardState() {
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        var gate: NotificationPermissionGate? = null

        composeRule.setContent {
            CarCareHelperTheme { gate = rememberNotificationPermissionGate() }
        }

        composeRule.runOnIdle {
            assertNull(gate!!.state)
        }
    }

    @Test
    fun blockedNotifications_askTheSystemFromTheButton() {
        shadowOf(app).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        var gate: NotificationPermissionGate? = null
        var host: Activity? = null

        composeRule.setContent {
            host = LocalActivity.current
            val current = rememberNotificationPermissionGate()
            gate = current
            NotificationsOffCard(
                showSettingsLink = current.state?.showSettingsLink == true,
                onEnable = current.request,
                onOpenSettings = current.openAppSettings,
            )
        }

        composeRule.runOnIdle {
            assertNotNull(gate!!.state)
            assertNull(shadowOf(checkNotNull(host)).lastRequestedPermission)
        }

        composeRule.onNodeWithText("Turn on").performClick()

        composeRule.runOnIdle {
            val request = shadowOf(checkNotNull(host)).lastRequestedPermission
            assertNotNull(request)
            assertTrue(Manifest.permission.POST_NOTIFICATIONS in checkNotNull(request).requestedPermissions)
        }
    }
}
