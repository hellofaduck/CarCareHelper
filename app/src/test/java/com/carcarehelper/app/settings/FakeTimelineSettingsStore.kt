package com.carcarehelper.app.settings

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** In-memory [TimelineSettingsStore] for tests and previews. */
class FakeTimelineSettingsStore(
    initial: Boolean = true,
    initialFilters: Boolean = false,
) : TimelineSettingsStore {
    private val odometerFlow = MutableStateFlow(initial)

    override val showOdometerChanges: StateFlow<Boolean> = odometerFlow.asStateFlow()

    override fun setShowOdometerChanges(show: Boolean) {
        odometerFlow.value = show
    }

    private val filtersFlow = MutableStateFlow(initialFilters)

    override val showTimelineFilters: StateFlow<Boolean> = filtersFlow.asStateFlow()

    override fun setShowTimelineFilters(show: Boolean) {
        filtersFlow.value = show
    }
}
