package com.carcarehelper.app.ui.timeline

import android.content.res.Configuration
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.carcarehelper.app.data.db.entity.OperationCategory
import com.carcarehelper.app.data.db.entity.OperationEntity
import com.carcarehelper.app.data.db.entity.OperationItemEntity
import com.carcarehelper.app.data.db.entity.OperationItemKind
import com.carcarehelper.app.data.db.entity.ServicePresetEntity
import com.carcarehelper.app.ui.theme.CarCareHelperTheme
import java.time.LocalDate

@Preview(showBackground = true)
@Composable
private fun OperationFormDialogPreview() {
    CarCareHelperTheme {
        OperationFormDialog(
            context =
                OperationFormContext(
                    vehicleId = 1L,
                    editing = null,
                    presets =
                        listOf(
                            ServicePresetEntity(id = 1L, name = "Автосервис на Садовой"),
                            ServicePresetEntity(id = 2L, name = "Гараж на Садовой"),
                        ),
                ),
            defaults =
                OperationFormDefaults(
                    today = LocalDate.of(2026, 11, 20),
                    currentOdometerKm = 120_000,
                    odometerPoints = emptyList(),
                ),
            onDismiss = {},
            actions = OperationFormActions(onSave = {}),
        )
    }
}

@Preview(showBackground = true, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun OperationFormDialogDarkPreview() {
    CarCareHelperTheme {
        OperationFormDialog(
            context =
                OperationFormContext(
                    vehicleId = 1L,
                    editing = null,
                    presets = emptyList(),
                ),
            defaults =
                OperationFormDefaults(
                    today = LocalDate.of(2026, 11, 20),
                    currentOdometerKm = 120_000,
                    odometerPoints = emptyList(),
                ),
            onDismiss = {},
            actions = OperationFormActions(onSave = {}),
        )
    }
}

/** An edited record that HAS item rows: the form opens in table mode. */
private fun tablePreviewEditing(): OperationEntity =
    OperationEntity(
        id = 5L,
        vehicleId = 1L,
        epochDay = LocalDate.of(2026, 11, 18).toEpochDay(),
        odometerKm = 119_800,
        category = OperationCategory.MAINTENANCE,
        title = "ТО-6",
        details = "Работы:\nЗамена масла (4000)\n\nДетали:\nМасло 5W-30 (5 л)",
        partsCost = 6_500,
        laborCost = 4_000,
        totalCost = 10_500,
    )

private fun tablePreviewItems(): List<OperationItemEntity> =
    listOf(
        OperationItemEntity(
            id = 1,
            operationId = 5,
            kind = OperationItemKind.WORK,
            name = "Замена масла",
            cost = 4_000,
            sortOrder = 0,
        ),
        OperationItemEntity(
            id = 2,
            operationId = 5,
            kind = OperationItemKind.PART,
            name = "Масло 5W-30 (5 л)",
            cost = 6_000,
            sortOrder = 1,
        ),
        OperationItemEntity(
            id = 3,
            operationId = 5,
            kind = OperationItemKind.PART,
            name = "Фильтр масляный (1 шт.)",
            cost = null,
            sortOrder = 2,
        ),
    )

/** The revealed table of a saved record: works and parts as two sections. */
@Preview(showBackground = true)
@Composable
private fun OperationFormTablePreview() {
    CarCareHelperTheme {
        val state =
            remember {
                OperationFormState(
                    tablePreviewEditing(),
                    OperationFormDefaults(
                        today = LocalDate.of(2026, 11, 20),
                        currentOdometerKm = 120_000,
                        odometerPoints = emptyList(),
                    ),
                    tablePreviewItems(),
                ).apply { enableTable() }
            }
        OperationCostSection(state = state, modifier = Modifier.padding(16.dp))
    }
}

@Preview(showBackground = true, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun OperationFormTableDarkPreview() {
    CarCareHelperTheme {
        val state =
            remember {
                OperationFormState(
                    tablePreviewEditing(),
                    OperationFormDefaults(
                        today = LocalDate.of(2026, 11, 20),
                        currentOdometerKm = 120_000,
                        odometerPoints = emptyList(),
                    ),
                    tablePreviewItems(),
                ).apply { enableTable() }
            }
        OperationCostSection(state = state, modifier = Modifier.padding(16.dp))
    }
}
