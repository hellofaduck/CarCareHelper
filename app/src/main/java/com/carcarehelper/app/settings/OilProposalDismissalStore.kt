package com.carcarehelper.app.settings

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Persists per vehicle how the «Пора менять масло» proposal was put off, and
 * exposes both maps as [StateFlow]s:
 * - the dismissed due-window key («Скрыть») — quiet until the due window
 *   changes (different due day or due km),
 * - the snooze-until epoch day («Отложить до…») — quiet through the chosen
 *   day, inclusive, whatever happens to the window meanwhile.
 */
interface OilProposalDismissalStore {
    /** Map of vehicleId -> dismissed due-window key. */
    val dismissedWindows: StateFlow<Map<Long, String>>

    /** Marks [windowKey] as dismissed for [vehicleId]. */
    fun dismiss(
        vehicleId: Long,
        windowKey: String,
    )

    /** Map of vehicleId -> last epoch day (inclusive) the proposal stays hidden through. */
    val snoozeUntilDays: StateFlow<Map<Long, Long>>

    /** Keeps the proposal hidden for [vehicleId] through [untilEpochDay] (inclusive). */
    fun snoozeUntil(
        vehicleId: Long,
        untilEpochDay: Long,
    )
}

/** SharedPreferences-backed [OilProposalDismissalStore]; survives process death. */
class SharedPrefsOilProposalDismissalStore(
    context: Context,
) : OilProposalDismissalStore {
    private val prefs: SharedPreferences = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val dismissedFlow = MutableStateFlow(loadAll())
    private val snoozedFlow = MutableStateFlow(loadSnoozed())

    override val dismissedWindows: StateFlow<Map<Long, String>> = dismissedFlow.asStateFlow()

    override val snoozeUntilDays: StateFlow<Map<Long, Long>> = snoozedFlow.asStateFlow()

    override fun dismiss(
        vehicleId: Long,
        windowKey: String,
    ) {
        prefs.edit { putString(vehicleId.toString(), windowKey) }
        dismissedFlow.value = dismissedFlow.value + (vehicleId to windowKey)
    }

    override fun snoozeUntil(
        vehicleId: Long,
        untilEpochDay: Long,
    ) {
        prefs.edit { putLong(snoozeKey(vehicleId), untilEpochDay) }
        snoozedFlow.value = snoozedFlow.value + (vehicleId to untilEpochDay)
    }

    private fun loadAll(): Map<Long, String> =
        prefs.all
            .mapNotNull { (key, value) ->
                val id = key.toLongOrNull() ?: return@mapNotNull null
                val window = value as? String ?: return@mapNotNull null
                id to window
            }.toMap()

    private fun loadSnoozed(): Map<Long, Long> =
        prefs.all
            .mapNotNull { (key, value) ->
                if (!key.startsWith(SNOOZE_PREFIX)) return@mapNotNull null
                val id = key.removePrefix(SNOOZE_PREFIX).toLongOrNull() ?: return@mapNotNull null
                val day = value as? Long ?: return@mapNotNull null
                id to day
            }.toMap()

    private companion object {
        const val PREFS_NAME = "oil_proposal_dismissals"

        /** Snooze entries share the prefs file, prefixed so both loaders stay orthogonal. */
        const val SNOOZE_PREFIX = "snooze:"

        fun snoozeKey(vehicleId: Long) = SNOOZE_PREFIX + vehicleId
    }
}

/**
 * The proposal card's visibility rule, shared by the UI and the tests.
 * «Скрыть» keeps the card quiet while [proposalWindowKey] is the dismissed
 * one; «Отложить до…» keeps it quiet through [snoozeUntilEpochDay] (the chosen
 * day included) and outranks window changes — a new due day or due km does not
 * bring the card back before the chosen date. The day AFTER the date the
 * snooze expires and the card returns, unless the current window is dismissed.
 */
fun isOilProposalHidden(
    dismissedWindowKey: String?,
    snoozeUntilEpochDay: Long?,
    proposalWindowKey: String,
    todayEpochDay: Long,
): Boolean =
    dismissedWindowKey == proposalWindowKey ||
        (snoozeUntilEpochDay != null && todayEpochDay <= snoozeUntilEpochDay)

/** In-memory [OilProposalDismissalStore] for unit tests and previews. */
class InMemoryOilProposalDismissalStore(
    initial: Map<Long, String> = emptyMap(),
) : OilProposalDismissalStore {
    private val dismissedFlow = MutableStateFlow(initial)
    private val snoozedFlow = MutableStateFlow(emptyMap<Long, Long>())

    override val dismissedWindows: StateFlow<Map<Long, String>> = dismissedFlow.asStateFlow()

    override val snoozeUntilDays: StateFlow<Map<Long, Long>> = snoozedFlow.asStateFlow()

    override fun dismiss(
        vehicleId: Long,
        windowKey: String,
    ) {
        dismissedFlow.value = dismissedFlow.value + (vehicleId to windowKey)
    }

    override fun snoozeUntil(
        vehicleId: Long,
        untilEpochDay: Long,
    ) {
        snoozedFlow.value = snoozedFlow.value + (vehicleId to untilEpochDay)
    }
}
