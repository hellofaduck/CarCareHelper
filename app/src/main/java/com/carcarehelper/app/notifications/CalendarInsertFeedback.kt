package com.carcarehelper.app.notifications

import android.content.Context
import android.widget.Toast
import com.carcarehelper.app.R

/**
 * Surfaces a [CalendarInsertResult] as a toast. Shared by the receiver's
 * direct-insert path and the permission activity so the wording matches
 * everywhere. Failure toasts never accompany a markShown/cancel — the
 * notification stays retryable.
 */
internal object CalendarInsertFeedback {
    fun show(
        context: Context,
        result: CalendarInsertResult,
    ) {
        val text =
            when (result) {
                is CalendarInsertResult.Success -> R.string.calendar_insert_success
                CalendarInsertResult.NoWritableCalendar -> R.string.calendar_insert_error_no_calendar
                CalendarInsertResult.Error -> R.string.calendar_insert_error_generic
            }
        Toast.makeText(context, text, Toast.LENGTH_LONG).show()
    }
}
