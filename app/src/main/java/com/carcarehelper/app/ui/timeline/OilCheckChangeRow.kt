package com.carcarehelper.app.ui.timeline

import android.content.res.Configuration
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.carcarehelper.app.R
import com.carcarehelper.app.ui.theme.CarCareHelperTheme
import kotlin.math.abs

/**
 * An oil check that also moved the odometer, as one quiet row: the check's
 * title on the left, and on the right the level with its delta vs the
 * previous check plus the new reading (the block header carries the date).
 * Informational only — no tap target. [italic] slants the value — the
 * planned block's mark for not-yet-happened records.
 */
@Composable
internal fun OilCheckChangeRow(
    km: Int,
    levelPercent: Int,
    levelDeltaPercent: Int?,
    modifier: Modifier = Modifier,
    italic: Boolean = false,
) {
    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(R.string.oil_section_title),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = oilCheckChangeValue(km, levelPercent, levelDeltaPercent),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
            fontStyle = if (italic) FontStyle.Italic else null,
        )
    }
}

/** «40% · −20% · 43,980 km»; the delta part only from the second check on. */
@Composable
private fun oilCheckChangeValue(
    km: Int,
    levelPercent: Int,
    levelDeltaPercent: Int?,
): String {
    val parts =
        mutableListOf(
            stringResource(R.string.oil_level_percent, levelPercent),
        )
    levelDeltaPercent?.let { delta ->
        val pattern = if (delta < 0) R.string.oil_delta_down else R.string.oil_delta_up
        parts += stringResource(pattern, abs(delta))
    }
    parts += stringResource(R.string.unit_km, formatNumber(km))
    return parts.joinToString(" · ")
}

@Composable
private fun OilCheckChangeRowPreviewContent() {
    Surface(color = MaterialTheme.colorScheme.surface) {
        Surface(
            shape = MaterialTheme.shapes.large,
            color = MaterialTheme.colorScheme.surfaceContainer,
            modifier = Modifier.padding(16.dp),
        ) {
            OilCheckChangeRow(
                km = 120_000,
                levelPercent = 40,
                levelDeltaPercent = -20,
                modifier = Modifier.padding(horizontal = 16.dp),
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun OilCheckChangeRowPreview() {
    CarCareHelperTheme {
        OilCheckChangeRowPreviewContent()
    }
}

@Preview(showBackground = true, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun OilCheckChangeRowDarkPreview() {
    CarCareHelperTheme {
        OilCheckChangeRowPreviewContent()
    }
}
