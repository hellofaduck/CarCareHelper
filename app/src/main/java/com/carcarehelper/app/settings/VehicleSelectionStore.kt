package com.carcarehelper.app.settings

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import com.carcarehelper.app.data.db.entity.VehicleEntity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Persists the id of the vehicle currently selected in the top switcher and
 * exposes it as a [StateFlow]. An interface so tests and previews can swap
 * the store (same pattern as [ThemeSettingsStore]).
 */
interface VehicleSelectionStore {
    /** The stored id, or null when no explicit selection exists yet. */
    val selection: StateFlow<Long?>

    /** Persists [vehicleId] and updates the flow; null clears the selection. */
    fun setSelectedVehicleId(vehicleId: Long?)
}

/** SharedPreferences-backed [VehicleSelectionStore]; survives process death. */
class SharedPrefsVehicleSelectionStore(
    context: Context,
) : VehicleSelectionStore {
    private val prefs: SharedPreferences = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val selectionFlow = MutableStateFlow<Long?>(storedVehicleId())

    override val selection: StateFlow<Long?> = selectionFlow.asStateFlow()

    override fun setSelectedVehicleId(vehicleId: Long?) {
        if (vehicleId == null) {
            prefs.edit { remove(KEY_SELECTED_VEHICLE) }
        } else {
            prefs.edit { putLong(KEY_SELECTED_VEHICLE, vehicleId) }
        }
        selectionFlow.value = vehicleId
    }

    /** Persisted id, or null when nothing has been stored yet. */
    private fun storedVehicleId(): Long? = prefs.getLong(KEY_SELECTED_VEHICLE, NULL_ID).takeIf { it != NULL_ID }

    private companion object {
        const val PREFS_NAME = "vehicle_selection"
        const val KEY_SELECTED_VEHICLE = "selected_vehicle_id"
        const val NULL_ID = -1L
    }
}

/**
 * Resolution rule used by EVERY consumer of the selection: the stored id wins
 * when its vehicle still exists; an unset or stale id (deleted vehicle, fresh
 * install) falls back to the first vehicle in the garage; an empty garage
 * resolves to null (first-run empty state).
 */
fun resolveSelection(
    selectedId: Long?,
    vehicles: List<VehicleEntity>,
): VehicleEntity? = vehicles.firstOrNull { it.id == selectedId } ?: vehicles.firstOrNull()
