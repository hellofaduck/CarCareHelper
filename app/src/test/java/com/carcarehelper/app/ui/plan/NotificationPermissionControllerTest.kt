package com.carcarehelper.app.ui.plan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The notification permission flow, driven through lambdas instead of the real
 * system dialog: when to ask the system, when to explain first, and what a
 * declined request leaves on screen.
 */
class NotificationPermissionControllerTest {
    private var permissionGranted = false
    private var rationale = false
    private var grantedCalls = 0
    private var settingsCalls = 0

    private val controller =
        NotificationPermissionController(
            hasPermission = { permissionGranted },
            shouldShowRationale = { rationale },
            onGranted = { grantedCalls++ },
            openSettings = { settingsCalls++ },
        )

    @Test
    fun firstTime_asksTheSystemDirectly() {
        assertEquals(NotificationRequest.ASK_SYSTEM, controller.request())
        assertFalse(controller.showRationale)
    }

    @Test
    fun alreadyGranted_needsNothing() {
        permissionGranted = true

        assertEquals(NotificationRequest.NONE, controller.request())
    }

    @Test
    fun afterOneDecline_explainsBeforeAskingAgain() {
        rationale = true

        assertEquals(NotificationRequest.SHOW_RATIONALE, controller.request())
        assertTrue(controller.showRationale)
    }

    @Test
    fun rationaleConfirmed_closesTheDialogAndAsksTheSystem() {
        rationale = true
        controller.request()

        assertTrue(controller.confirmRationale())
        assertFalse(controller.showRationale)
    }

    @Test
    fun rationaleConfirmed_afterThePermissionAppearedMeanwhile_doesNotAsk() {
        rationale = true
        controller.request()
        permissionGranted = true

        assertFalse(controller.confirmRationale())
    }

    @Test
    fun rationaleCancelled_leavesEverythingAsItWas() {
        rationale = true
        controller.request()

        controller.dismissRationale()

        assertFalse(controller.showRationale)
        assertFalse(controller.showSettingsLink)
    }

    @Test
    fun granted_deliversPendingRemindersAndClearsTheSettingsLink() {
        controller.onResult(false)
        assertTrue(controller.showSettingsLink)

        controller.onResult(true)

        assertEquals(1, grantedCalls)
        assertFalse(controller.showSettingsLink)
    }

    @Test
    fun declined_offersTheSettingsLink_andDeliversNothing() {
        controller.onResult(false)

        assertTrue(controller.showSettingsLink)
        assertEquals(0, grantedCalls)
    }

    @Test
    fun openAppSettings_onlyOpensSettings() {
        controller.openAppSettings()

        assertEquals(1, settingsCalls)
        assertEquals(0, grantedCalls)
    }
}
