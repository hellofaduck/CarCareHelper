package com.carcarehelper.app.notifications

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat

/** Runtime permission helpers for the notifications workstream. */
object NotificationPermissions {
    /**
     * POST_NOTIFICATIONS is a runtime permission from API 33; below that
     * notifications are always allowed to be posted. Never cached — checked
     * dynamically before every post.
     */
    fun hasNotificationPermission(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
}

object CalendarPermissions {
    /**
     * Both calendar permissions are required: WRITE_CALENDAR to insert the
     * event, and READ_CALENDAR because the query that finds a writable
     * calendar (CalendarEventWriter.pickCalendar against the Calendars
     * provider) throws SecurityException with write alone — so the runtime
     * request must cover read too.
     */
    fun hasWriteCalendarPermission(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CALENDAR) ==
            PackageManager.PERMISSION_GRANTED &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_CALENDAR) ==
            PackageManager.PERMISSION_GRANTED
}
