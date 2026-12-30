package com.carcarehelper.app.notifications

import android.content.Context
import com.carcarehelper.app.R
import com.carcarehelper.app.core.reminders.Reminder
import com.carcarehelper.app.core.wear.WearThreshold
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/**
 * Localizes a [Reminder] into notification title/text and calendar event
 * title. Kept separate from the presenter so the calendar writer reuses the
 * exact same wording. Titles lead with the car's name: the same part ("engine
 * oil") exists on every car in the garage.
 */
object ReminderTexts {
    fun title(
        context: Context,
        reminder: Reminder,
    ): String = displayName(context, reminder)

    fun text(
        context: Context,
        reminder: Reminder,
    ): String =
        when {
            // A personal to-do: the body carries its due day — a to-do
            // reminder always fires against one (before the threshold branch,
            // since todos carry no wear threshold at all; the nullable read
            // goes through a local — smart casts do not cross :shared).
            reminder.subjectKey.startsWith(TODO_SUBJECT_PREFIX) -> {
                val dueDay = reminder.dueAtEpochDay
                if (dueDay == null) {
                    reminder.level.orEmpty()
                } else {
                    context.getString(R.string.notifications_todo_due, formatDate(context, dueDay))
                }
            }

            reminder.subjectKey.startsWith(OIL_SUBJECT_PREFIX) -> oilText(context, reminder)

            // Parts and plans share the wear wording: a plan reads like the
            // badge the user already saw on the Plan tab ("Replacement due
            // soon" / "Replacement overdue" plus the due point).
            reminder.threshold != null -> partText(context, reminder)

            else -> insuranceText(context, reminder)
        }

    fun calendarEventTitle(
        context: Context,
        reminder: Reminder,
    ): String {
        val name = displayName(context, reminder)
        return when {
            reminder.subjectKey.startsWith(OIL_SUBJECT_PREFIX) ->
                context.getString(R.string.calendar_event_oil_title, name)

            reminder.subjectKey.startsWith(PLAN_SUBJECT_PREFIX) ->
                // A plan's title is already the task ("Замена масла"), no suffix needed.
                name

            reminder.threshold != null -> context.getString(R.string.calendar_event_part_title, name)

            else -> context.getString(R.string.calendar_event_insurance_title, name)
        }
    }

    /**
     * Oil check reminders share the part-style shape (threshold + due date)
     * but read as "time to look at the dipstick", not "time to replace".
     */
    private fun oilText(
        context: Context,
        reminder: Reminder,
    ): String {
        val label =
            if (reminder.threshold == WearThreshold.OVERDUE) {
                context.getString(R.string.oil_check_overdue)
            } else {
                context.getString(R.string.oil_check_due_soon)
            }
        val detail =
            reminder.dueAtEpochDay?.let { dueDay ->
                context.getString(R.string.reminder_due_on_date, formatDate(context, dueDay))
            }
        return if (detail == null) {
            label
        } else {
            context.getString(R.string.notifications_body_fmt, label, detail)
        }
    }

    /**
     * The wear wording for parts AND plan items (plans carry a threshold with
     * only APPROACHING/OVERDUE levels, which map to the same labels).
     */
    private fun partText(
        context: Context,
        reminder: Reminder,
    ): String {
        val label =
            when (reminder.threshold) {
                WearThreshold.APPROACHING -> context.getString(R.string.reminder_threshold_approaching)
                WearThreshold.CRITICAL -> context.getString(R.string.reminder_threshold_critical)
                WearThreshold.OVERDUE -> context.getString(R.string.reminder_threshold_overdue)
                WearThreshold.OK -> context.getString(R.string.reminder_threshold_approaching)
                null -> ""
            }
        val detail = partDetail(context, reminder)
        return if (detail == null) {
            label
        } else {
            context.getString(R.string.notifications_body_fmt, label, detail)
        }
    }

    private fun partDetail(
        context: Context,
        reminder: Reminder,
    ): String? {
        // Null-check smart casts do not cross the :shared module boundary
        // (Reminder now lives there), so capture the nullable due-points
        // into locals before branching on them.
        val dueAtKm = reminder.dueAtKm
        val dueAtEpochDay = reminder.dueAtEpochDay
        return when {
            dueAtKm != null ->
                context.getString(
                    R.string.reminder_due_at_km,
                    String.format(locale(context), "%,d", dueAtKm),
                )

            dueAtEpochDay != null ->
                context.getString(R.string.reminder_due_on_date, formatDate(context, dueAtEpochDay))

            else -> null
        }
    }

    private fun insuranceText(
        context: Context,
        reminder: Reminder,
    ): String {
        val dueDay = reminder.dueAtEpochDay ?: return reminder.level.orEmpty()
        val daysLeft = dueDay - LocalDate.now().toEpochDay()
        return if (daysLeft < 0) {
            context.getString(R.string.insurance_expired_on, formatDate(context, dueDay))
        } else {
            context.resources.getQuantityString(
                R.plurals.insurance_days_left,
                daysLeft.toInt(),
                daysLeft.toInt(),
            )
        }
    }

    private fun formatDate(
        context: Context,
        epochDay: Long,
    ): String =
        LocalDate
            .ofEpochDay(epochDay)
            .format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale(context)))

    private fun locale(context: Context) = context.resources.configuration.locales[0]

    private const val OIL_SUBJECT_PREFIX = "oil:"

    private const val PLAN_SUBJECT_PREFIX = "plan:"

    private const val TODO_SUBJECT_PREFIX = "todo:"

    /** "<car> · <part or policy>"; just the name when the car is unknown. */
    private fun displayName(
        context: Context,
        reminder: Reminder,
    ): String {
        val vehicleName = reminder.vehicleName
        return if (vehicleName.isNullOrBlank()) {
            reminder.name
        } else {
            context.getString(R.string.notification_title_with_vehicle, vehicleName, reminder.name)
        }
    }
}
