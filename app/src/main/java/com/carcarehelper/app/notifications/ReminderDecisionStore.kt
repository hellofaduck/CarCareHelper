package com.carcarehelper.app.notifications

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import java.time.LocalDate

/**
 * What the user decided about one reminder subject — a part or a policy —
 * as a whole, across every level the reminder may reach.
 */
data class ReminderDecision(
    val subjectKey: String,
    /** «Убрать»: silent until the subject's basis changes. */
    val dismissed: Boolean,
    /** «Отложить»: silent until this day (inclusive); null for a dismissal. */
    val untilEpochDay: Long?,
    /** The reminder's basis when the decision was made. */
    val basis: String,
) {
    /**
     * True while this decision still applies to a reminder resting on [basis]
     * today: the basis must be the very same one, and a snooze must not have
     * run out. A part installed anew or a policy with another end date has
     * another basis and is reminded about afresh.
     */
    fun silences(
        basis: String,
        today: LocalDate,
    ): Boolean = this.basis == basis && (dismissed || (untilEpochDay ?: Long.MIN_VALUE) >= today.toEpochDay())
}

/**
 * Persistence of the user's reminder decisions. An interface so tests and the
 * Plan tab can swap the backing store.
 */
interface ReminderDecisionStore {
    /** Every subject that still has a decision. */
    fun all(): Map<String, ReminderDecision>

    fun dismiss(
        subjectKey: String,
        basis: String,
    )

    fun snooze(
        subjectKey: String,
        basis: String,
        untilEpochDay: Long,
    )

    /** Forgets the decision: the subject's reminders are shown again. */
    fun restore(subjectKey: String)

    /** Forgets every decision about [subjectKeys] — the subjects are gone. */
    fun forget(subjectKeys: Collection<String>)
}

/**
 * SharedPreferences-backed [ReminderDecisionStore]: one entry per subject,
 * encoded in one string. The record separator (";") never occurs inside a
 * basis — bases join their own fields with "|".
 */
class SharedPrefsReminderDecisionStore(
    context: Context,
) : ReminderDecisionStore {
    private val prefs: SharedPreferences = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    override fun all(): Map<String, ReminderDecision> =
        prefs.all
            .mapNotNull { (key, value) ->
                (value as? String)?.let { encoded -> decode(key, encoded) }
            }.associateBy { decision -> decision.subjectKey }

    override fun dismiss(
        subjectKey: String,
        basis: String,
    ) {
        prefs.edit { putString(subjectKey, "$MODE_DISMISS$SEPARATOR$basis") }
    }

    override fun snooze(
        subjectKey: String,
        basis: String,
        untilEpochDay: Long,
    ) {
        prefs.edit { putString(subjectKey, "$MODE_SNOOZE$SEPARATOR$basis$SEPARATOR$untilEpochDay") }
    }

    override fun restore(subjectKey: String) {
        prefs.edit { remove(subjectKey) }
    }

    override fun forget(subjectKeys: Collection<String>) {
        prefs.edit { subjectKeys.forEach(::remove) }
    }

    private fun decode(
        subjectKey: String,
        encoded: String,
    ): ReminderDecision? {
        val parts = encoded.split(SEPARATOR)
        return when (parts.first()) {
            MODE_DISMISS -> ReminderDecision(subjectKey, dismissed = true, untilEpochDay = null, basis = parts[1])
            MODE_SNOOZE -> {
                val until = parts.getOrNull(2)?.toLongOrNull() ?: return null
                ReminderDecision(subjectKey, dismissed = false, untilEpochDay = until, basis = parts[1])
            }
            else -> null
        }
    }

    private companion object {
        const val PREFS_NAME = "notifications_reminder_decisions"
        const val MODE_DISMISS = "D"
        const val MODE_SNOOZE = "S"
        const val SEPARATOR = ";"
    }
}

/** Keeps no decisions at all — for previews and for code paths that never silence a reminder. */
object NoReminderDecisions : ReminderDecisionStore {
    override fun all(): Map<String, ReminderDecision> = emptyMap()

    override fun dismiss(
        subjectKey: String,
        basis: String,
    ) = Unit

    override fun snooze(
        subjectKey: String,
        basis: String,
        untilEpochDay: Long,
    ) = Unit

    override fun restore(subjectKey: String) = Unit

    override fun forget(subjectKeys: Collection<String>) = Unit
}
