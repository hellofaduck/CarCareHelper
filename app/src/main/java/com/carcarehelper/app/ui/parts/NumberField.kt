package com.carcarehelper.app.ui.parts

import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.tooling.preview.Preview
import com.carcarehelper.app.R
import com.carcarehelper.app.ui.theme.CarCareHelperTheme

/**
 * Numeric text field: only digits can be entered, so the value always either
 * parses via `toIntOrNull`/`toLongOrNull` or is blank (null). Overflowing input
 * stays unparseable and surfaces as an error: [errorText] both flags the field
 * and shows the message below it. [supportingText] shows a calm hint below the
 * field whenever there is no [errorText] to show instead.
 */
@Composable
internal fun NumberField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    errorText: String? = null,
    supportingText: String? = null,
) {
    OutlinedTextField(
        value = value,
        onValueChange = { text -> onValueChange(text.filter { it.isDigit() }) },
        label = { Text(label) },
        isError = errorText != null,
        supportingText =
            if (errorText != null) {
                { Text(errorText) }
            } else if (supportingText != null) {
                { Text(supportingText) }
            } else {
                null
            },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        modifier = modifier,
    )
}

@Preview(showBackground = true)
@Composable
private fun NumberFieldPreview() {
    CarCareHelperTheme {
        NumberField(
            value = "10000",
            onValueChange = {},
            label = stringResource(R.string.field_interval_km),
        )
    }
}
