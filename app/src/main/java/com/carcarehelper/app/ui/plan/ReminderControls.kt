package com.carcarehelper.app.ui.plan

import com.carcarehelper.app.core.reminders.Reminder
import com.carcarehelper.app.data.repository.PartParams
import com.carcarehelper.app.notifications.ReminderDecision
import com.carcarehelper.app.notifications.ReminderDecisionStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Everything the Plan tab does with a reminder beyond showing it. The user's
 * decisions — «Убрать», «Отложить…», «Вернуть» — are kept in memory for the
 * screen and persisted in the [ReminderDecisionStore] the notification
 * worker reads, so a silenced reminder is silent everywhere; a notification
 * already in the shade is cleared. The editor a part reminder opens for
 * saves through here as well.
 */
internal class ReminderControls(
    private val store: ReminderDecisionStore,
    private val cancelNotification: (Reminder) -> Unit,
    private val scope: CoroutineScope,
    private val persistPart: suspend (PartParams) -> Unit,
) {
    private val mutableDecisions = MutableStateFlow(store.all())

    /** Keyed by reminder subject ("part:<id>", "insurance:<id>"). */
    val decisions: StateFlow<Map<String, ReminderDecision>> = mutableDecisions.asStateFlow()

    /** «Убрать»: silent until the part is installed anew or the policy gets another end date. */
    fun dismiss(reminder: Reminder) {
        store.dismiss(reminder.subjectKey, reminder.basis)
        refresh()
        cancelNotification(reminder)
    }

    /** «Отложить…»: silent through [untilEpochDay], whatever level the reminder reaches meanwhile. */
    fun snooze(
        reminder: Reminder,
        untilEpochDay: Long,
    ) {
        store.snooze(reminder.subjectKey, reminder.basis, untilEpochDay)
        refresh()
        cancelNotification(reminder)
    }

    /** «Вернуть» from the hidden list. */
    fun restore(reminder: Reminder) {
        store.restore(reminder.subjectKey)
        refresh()
    }

    /**
     * The result of the part editor a reminder opened. Deliberately the only
     * `savePart` here: a same-named property would shadow itself into
     * infinite recursion inside the launch.
     */
    fun savePart(params: PartParams) {
        scope.launch { persistPart(params) }
    }

    private fun refresh() {
        mutableDecisions.value = store.all()
    }
}
