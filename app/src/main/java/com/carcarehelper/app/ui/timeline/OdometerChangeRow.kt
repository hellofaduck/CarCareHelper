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

/**
 * A standalone odometer reading as a quiet row inside a day block: label on
 * the left, the reading on the right (the block header carries the date).
 * Informational only — unlike [OperationRow] it has no tap target. [italic]
 * slants the reading — the planned block's mark for not-yet-happened records.
 */
@Composable
internal fun OdometerChangeRow(
    km: Int,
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
            text = stringResource(R.string.timeline_odometer_change),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = stringResource(R.string.unit_km, formatNumber(km)),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
            fontStyle = if (italic) FontStyle.Italic else null,
        )
    }
}

@Composable
private fun OdometerChangeRowPreviewContent() {
    Surface(color = MaterialTheme.colorScheme.surface) {
        Surface(
            shape = MaterialTheme.shapes.large,
            color = MaterialTheme.colorScheme.surfaceContainer,
            modifier = Modifier.padding(16.dp),
        ) {
            OdometerChangeRow(
                km = 120_000,
                modifier = Modifier.padding(horizontal = 16.dp),
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun OdometerChangeRowPreview() {
    CarCareHelperTheme {
        OdometerChangeRowPreviewContent()
    }
}

@Preview(showBackground = true, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun OdometerChangeRowDarkPreview() {
    CarCareHelperTheme {
        OdometerChangeRowPreviewContent()
    }
}
