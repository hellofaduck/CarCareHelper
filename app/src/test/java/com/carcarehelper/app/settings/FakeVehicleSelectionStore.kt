package com.carcarehelper.app.settings

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** In-memory [VehicleSelectionStore] for tests and previews. */
class FakeVehicleSelectionStore(
    initial: Long? = null,
) : VehicleSelectionStore {
    private val flow = MutableStateFlow(initial)

    override val selection: StateFlow<Long?> = flow.asStateFlow()

    override fun setSelectedVehicleId(vehicleId: Long?) {
        flow.value = vehicleId
    }
}
