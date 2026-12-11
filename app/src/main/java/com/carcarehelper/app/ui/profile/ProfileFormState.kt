package com.carcarehelper.app.ui.profile

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.carcarehelper.app.data.db.entity.VehicleEntity

/**
 * Editable state of the vehicle profile form (pattern of OperationFormState):
 * pre-filled from [initial], validated by [validate]. Save/cancel live in the
 * profile dialog's top bar, not in the form itself.
 */
internal class ProfileFormState(
    initial: VehicleEntity,
) {
    var name by mutableStateOf(initial.name)
    var make by mutableStateOf(initial.make)
    var model by mutableStateOf(initial.model)
    var yearText by mutableStateOf(initial.year?.toString().orEmpty())
    var vin by mutableStateOf(initial.vin.orEmpty())
    var stsNumber by mutableStateOf(initial.stsNumber.orEmpty())
    var makeError by mutableStateOf(false)
    var modelError by mutableStateOf(false)
    var yearError by mutableStateOf(false)

    /**
     * The validated form input, or null while invalid — every error flag is
     * raised so all faulty fields show their supporting texts at once. Make
     * and model are required; the name, year, VIN and СТС number are optional
     * (a car without a name is shown as "make model").
     */
    fun validate(): VehicleFormInput? {
        val year = yearText.trim().takeIf { it.isNotEmpty() }?.toIntOrNull()
        makeError = make.isBlank()
        modelError = model.isBlank()
        yearError = yearText.isNotBlank() && year == null
        if (makeError || modelError || yearError) return null
        return VehicleFormInput(
            name = name.trim(),
            make = make.trim(),
            model = model.trim(),
            year = year,
            vin = vin.trim().ifBlank { null },
            stsNumber = stsNumber.trim().ifBlank { null },
        )
    }
}
