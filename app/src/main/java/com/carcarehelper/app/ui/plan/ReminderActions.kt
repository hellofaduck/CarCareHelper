package com.carcarehelper.app.ui.plan

import com.carcarehelper.app.core.reminders.Reminder

/** Everything a reminder card can trigger; [NONE] does nothing. */
internal interface ReminderActions {
    fun onOpen(reminder: Reminder)

    fun onSnooze(reminder: Reminder)

    fun onDismiss(reminder: Reminder)

    fun onRestore(reminder: Reminder)

    companion object {
        val NONE: ReminderActions =
            object : ReminderActions {
                override fun onOpen(reminder: Reminder) = Unit

                override fun onSnooze(reminder: Reminder) = Unit

                override fun onDismiss(reminder: Reminder) = Unit

                override fun onRestore(reminder: Reminder) = Unit
            }
    }
}
