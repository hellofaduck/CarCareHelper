package com.carcarehelper.app.settings

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Persists the timeline feed preferences and exposes them as [StateFlow]s so
 * both the Settings toggles and the Timeline react instantly. An interface so
 * tests and previews can swap the store (same pattern as [ThemeSettingsStore]).
 */
interface TimelineSettingsStore {
    /** The current setting; emits again immediately after [setShowOdometerChanges]. */
    val showOdometerChanges: StateFlow<Boolean>

    /** Persists [show] and updates the flow. */
    fun setShowOdometerChanges(show: Boolean)

    /**
     * Whether the Timeline shows the year / work-type filter dropdowns under
     * the hero; emits again immediately after [setShowTimelineFilters].
     */
    val showTimelineFilters: StateFlow<Boolean>

    /** Persists [show] and updates the flow. */
    fun setShowTimelineFilters(show: Boolean)
}

/** SharedPreferences-backed [TimelineSettingsStore]; survives process death. */
class SharedPrefsTimelineSettingsStore(
    context: Context,
) : TimelineSettingsStore {
    private val prefs: SharedPreferences = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    // An absent key means TRUE — the option ships enabled by default.
    private val showOdometerFlow =
        MutableStateFlow(prefs.getBoolean(KEY_SHOW_ODOMETER_CHANGES, DEFAULT_SHOW_ODOMETER))

    override val showOdometerChanges: StateFlow<Boolean> = showOdometerFlow.asStateFlow()

    override fun setShowOdometerChanges(show: Boolean) {
        prefs.edit { putBoolean(KEY_SHOW_ODOMETER_CHANGES, show) }
        showOdometerFlow.value = show
    }

    // An absent key means FALSE — the filters ship hidden by default.
    private val showFiltersFlow =
        MutableStateFlow(prefs.getBoolean(KEY_SHOW_TIMELINE_FILTERS, DEFAULT_SHOW_FILTERS))

    override val showTimelineFilters: StateFlow<Boolean> = showFiltersFlow.asStateFlow()

    override fun setShowTimelineFilters(show: Boolean) {
        prefs.edit { putBoolean(KEY_SHOW_TIMELINE_FILTERS, show) }
        showFiltersFlow.value = show
    }

    private companion object {
        const val PREFS_NAME = "timeline_settings"
        const val KEY_SHOW_ODOMETER_CHANGES = "show_odometer_changes"
        const val DEFAULT_SHOW_ODOMETER = true
        const val KEY_SHOW_TIMELINE_FILTERS = "show_timeline_filters"
        const val DEFAULT_SHOW_FILTERS = false
    }
}
