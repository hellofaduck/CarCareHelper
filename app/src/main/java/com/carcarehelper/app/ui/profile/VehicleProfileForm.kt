package com.carcarehelper.app.ui.profile

import android.content.res.Configuration
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.carcarehelper.app.R
import com.carcarehelper.app.data.db.entity.VehicleEntity
import com.carcarehelper.app.ui.theme.CarCareHelperTheme

/**
 * Full vehicle profile form fields: make and model are required; the name,
 * year, VIN and СТС number are optional. Editing a vehicle pre-fills every
 * field; the hosting dialog owns the title and the save/cancel actions.
 */
@Composable
internal fun VehicleProfileForm(
    state: ProfileFormState,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        OutlinedTextField(
            value = state.name,
            onValueChange = { state.name = it },
            label = { Text(stringResource(R.string.field_vehicle_name)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = state.make,
            onValueChange = {
                state.make = it
                state.makeError = false
            },
            label = { Text(stringResource(R.string.field_vehicle_make)) },
            isError = state.makeError,
            supportingText =
                if (state.makeError) {
                    { Text(stringResource(R.string.field_vehicle_make_empty)) }
                } else {
                    null
                },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = state.model,
            onValueChange = {
                state.model = it
                state.modelError = false
            },
            label = { Text(stringResource(R.string.field_vehicle_model)) },
            isError = state.modelError,
            supportingText =
                if (state.modelError) {
                    { Text(stringResource(R.string.field_vehicle_model_empty)) }
                } else {
                    null
                },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = state.yearText,
            onValueChange = {
                state.yearText = it
                state.yearError = false
            },
            label = { Text(stringResource(R.string.vehicle_field_year)) },
            isError = state.yearError,
            supportingText =
                if (state.yearError) {
                    { Text(stringResource(R.string.vehicle_field_year_invalid)) }
                } else {
                    null
                },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = state.vin,
            onValueChange = { state.vin = it },
            label = { Text(stringResource(R.string.vehicle_field_vin)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = state.stsNumber,
            onValueChange = { state.stsNumber = it },
            label = { Text(stringResource(R.string.vehicle_field_sts)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

private val PREVIEW_VEHICLE =
    VehicleEntity(
        id = 1L,
        name = "Daily",
        make = "Toyota",
        model = "Corolla",
        year = 2019,
        createdAtEpochDay = 20_000,
    )

@Preview(showBackground = true)
@Composable
private fun VehicleProfileFormPreview() {
    CarCareHelperTheme {
        VehicleProfileForm(
            state = ProfileFormState(PREVIEW_VEHICLE),
            modifier = Modifier.padding(16.dp),
        )
    }
}

/** Both required fields left blank and Save tapped: every error shows at once. */
private fun erroredFormState(): ProfileFormState =
    ProfileFormState(PREVIEW_VEHICLE.copy(name = "", make = "", model = "")).apply {
        makeError = true
        modelError = true
    }

@Preview(showBackground = true)
@Composable
private fun VehicleProfileFormErrorsPreview() {
    CarCareHelperTheme {
        VehicleProfileForm(
            state = erroredFormState(),
            modifier = Modifier.padding(16.dp),
        )
    }
}

@Preview(showBackground = true, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun VehicleProfileFormErrorsDarkPreview() {
    CarCareHelperTheme {
        VehicleProfileForm(
            state = erroredFormState(),
            modifier = Modifier.padding(16.dp),
        )
    }
}
