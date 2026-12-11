package com.carcarehelper.app.ui.timeline

import android.content.res.Configuration
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.carcarehelper.app.R
import com.carcarehelper.app.ui.theme.CarCareHelperTheme

/**
 * One service record as a row inside a day block: title and cost on the first
 * line, odometer and category on the second (the block header carries the
 * date). A «ТО» event shows its type badge between the title and the cost.
 * Card-free by design — the block itself is the surface. Tapping opens
 * the edit form.
 */
@Composable
internal fun OperationRow(
    texts: OperationRowTexts,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .clickable(
                    onClick = onClick,
                    role = Role.Button,
                    onClickLabel = stringResource(R.string.operation_edit_cd),
                ).padding(vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = texts.title,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
            )
            texts.maintenanceBadge?.let { badge -> MaintenanceBadge(text = badge) }
            if (texts.costText != null) {
                Text(
                    text = texts.costText,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
        }
        Text(
            text =
                listOfNotNull(texts.odometerText, texts.categoryLabel)
                    .joinToString(" · "),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** The «ТО» type badge of a maintenance event, in front of the row's cost. */
@Composable
private fun MaintenanceBadge(
    text: String,
    modifier: Modifier = Modifier,
) {
    Surface(
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        shape = MaterialTheme.shapes.small,
        modifier = modifier.padding(start = 8.dp),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
        )
    }
}

@Composable
private fun OperationRowsPreviewContent() {
    Surface(color = MaterialTheme.colorScheme.surface) {
        Surface(
            shape = MaterialTheme.shapes.large,
            color = MaterialTheme.colorScheme.surfaceContainer,
            modifier = Modifier.padding(16.dp),
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                OperationRow(
                    texts =
                        OperationRowTexts(
                            title = "Oil change",
                            odometerText = stringResource(R.string.unit_km, formatNumber(120_000)),
                            categoryLabel = stringResource(R.string.category_maintenance),
                            costText = stringResource(R.string.cost_rub, formatNumber(4_500)),
                            maintenanceBadge = stringResource(R.string.maintenance_routine_label),
                        ),
                    onClick = {},
                )
                HorizontalDivider()
                OperationRow(
                    texts =
                        OperationRowTexts(
                            title = "Wash",
                            odometerText = null,
                            categoryLabel = stringResource(R.string.category_other),
                            costText = stringResource(R.string.cost_rub, formatNumber(2_000)),
                            maintenanceBadge = null,
                        ),
                    onClick = {},
                )
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun OperationRowsInDayBlockPreview() {
    CarCareHelperTheme {
        OperationRowsPreviewContent()
    }
}

@Preview(showBackground = true, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun OperationRowsInDayBlockDarkPreview() {
    CarCareHelperTheme {
        OperationRowsPreviewContent()
    }
}
