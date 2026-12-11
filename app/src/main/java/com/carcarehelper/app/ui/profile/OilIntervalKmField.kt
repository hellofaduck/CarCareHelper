package com.carcarehelper.app.ui.profile

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.carcarehelper.app.R
import com.carcarehelper.app.ui.parts.NumberField

/**
 * The optional mileage interval of the oil reminder: empty means "not tracked
 * by km", otherwise a whole number greater than 0. Persisted on every valid
 * value (the segmented days row works the same way); invalid input only flags
 * the field and never writes. A supporting hint makes both properties visible:
 * the field is optional and typing is enough — saving is automatic. The shown
 * text is local state re-synced from the persisted value — emissions only ever
 * carry values this field itself produced, so re-syncing cannot clobber
 * mid-typing input. The label stays short ("Interval, km") so it cannot
 * overflow the floating-label outline at any font scale; the optional part
 * lives in the hint below.
 *
 * Own file: [OilCheckSection] sits exactly at detekt's per-file function
 * budget, so this composable lives apart from it.
 */
@Composable
internal fun OilIntervalKmField(
    intervalKm: Int?,
    onIntervalKmChange: (Int?) -> Unit,
    modifier: Modifier = Modifier,
) {
    var kmText by remember(intervalKm) { mutableStateOf(intervalKm?.toString().orEmpty()) }
    val invalid = kmText.isNotBlank() && (kmText.toIntOrNull() ?: 0) <= 0
    NumberField(
        value = kmText,
        onValueChange = { text ->
            kmText = text
            val parsed = text.toIntOrNull()
            when {
                text.isBlank() -> onIntervalKmChange(null)
                parsed != null && parsed > 0 -> onIntervalKmChange(parsed)
                else -> Unit
            }
        },
        label = stringResource(R.string.oilkm_interval_label),
        errorText = if (invalid) stringResource(R.string.oilkm_invalid) else null,
        supportingText = stringResource(R.string.oilkm_interval_hint),
        modifier = modifier,
    )
}
