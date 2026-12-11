package com.carcarehelper.app.ui.timeline

import android.content.res.Configuration
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import com.carcarehelper.app.data.db.entity.OdometerEntryEntity
import com.carcarehelper.app.data.db.entity.OperationCategory
import com.carcarehelper.app.data.db.entity.OperationEntity
import com.carcarehelper.app.data.db.entity.VehicleEntity
import com.carcarehelper.app.ui.theme.CarCareHelperTheme

/** Previews for the Timeline tab (light, dark, RU, large font, empty). */

private val PREVIEW_VEHICLE =
    VehicleEntity(
        id = 1L,
        name = "Daily",
        make = "Toyota",
        model = "Corolla",
        year = 2019,
        createdAtEpochDay = 20_000,
    )

private val PREVIEW_OPERATIONS =
    listOf(
        // A «ТО» event: the row carries the type badge.
        OperationEntity(
            id = 1L,
            vehicleId = 1L,
            epochDay = 20_100,
            odometerKm = 120_000,
            category = OperationCategory.MAINTENANCE,
            title = "Oil change",
            totalCost = 4_500,
            isMaintenance = true,
        ),
        // Same day as the oil change — rendered as a second row in one block.
        OperationEntity(
            id = 3L,
            vehicleId = 1L,
            epochDay = 20_100,
            odometerKm = null,
            category = OperationCategory.OTHER,
            title = "Wash",
            totalCost = 2_000,
        ),
        OperationEntity(
            id = 2L,
            vehicleId = 1L,
            epochDay = 19_900,
            odometerKm = 118_400,
            category = OperationCategory.TIRE_SERVICE,
            title = "Seasonal tire swap",
            totalCost = 2_000,
        ),
    )

// A standalone reading between the two services: its own quiet row in its
// own day block (the operation readings never duplicate into rows).
private val PREVIEW_ODOMETER_CHANGES =
    listOf(
        OdometerEntryEntity(vehicleId = 1L, epochDay = 20_050, km = 119_200),
    )

private val PREVIEW_STATE =
    TimelineUiState(
        initialLoading = false,
        vehicle = PREVIEW_VEHICLE,
        latestOdometerKm = 120_000,
        operations = PREVIEW_OPERATIONS,
        odometerChanges = PREVIEW_ODOMETER_CHANGES,
        rows = timelineRows(operations = PREVIEW_OPERATIONS, odometerChanges = PREVIEW_ODOMETER_CHANGES),
    )

private val PREVIEW_FILTER_STATE =
    TimelineUiState(
        initialLoading = false,
        vehicle = PREVIEW_VEHICLE,
        latestOdometerKm = 120_000,
        operations = PREVIEW_OPERATIONS,
        odometerChanges = PREVIEW_ODOMETER_CHANGES,
        showFilters = true,
        filterSelection = TimelineFilterSelection(year = 2024),
        filterYears =
            timelineFilterYears(
                timelineRows(operations = PREVIEW_OPERATIONS, odometerChanges = PREVIEW_ODOMETER_CHANGES),
            ),
        filterKinds = listOf(TimelineRowKind.OPERATION, TimelineRowKind.ODOMETER_CHANGE),
        rows = timelineRows(operations = PREVIEW_OPERATIONS, odometerChanges = PREVIEW_ODOMETER_CHANGES),
    )

@Preview(showBackground = true)
@Composable
private fun TimelineContentEmptyPreview() {
    CarCareHelperTheme {
        Surface {
            TimelineContent(
                state = TimelineUiState(initialLoading = false),
                actions = TimelineContentActions(),
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun TimelineContentWithDataPreview() {
    CarCareHelperTheme {
        Surface {
            TimelineContent(
                state = PREVIEW_STATE,
                actions = TimelineContentActions(),
            )
        }
    }
}

@Preview(showBackground = true, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun TimelineContentWithDataDarkPreview() {
    CarCareHelperTheme {
        Surface {
            TimelineContent(
                state = PREVIEW_STATE,
                actions = TimelineContentActions(),
            )
        }
    }
}

@Preview(showBackground = true, locale = "ru")
@Composable
private fun TimelineContentWithDataRuPreview() {
    CarCareHelperTheme {
        Surface {
            TimelineContent(
                state = PREVIEW_STATE,
                actions = TimelineContentActions(),
            )
        }
    }
}

@Preview(showBackground = true, fontScale = 1.3f)
@Composable
private fun TimelineContentWithDataLargeFontPreview() {
    CarCareHelperTheme {
        Surface {
            TimelineContent(
                state = PREVIEW_STATE,
                actions = TimelineContentActions(),
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun TimelineContentFilteredPreview() {
    CarCareHelperTheme {
        Surface {
            TimelineContent(
                state = PREVIEW_FILTER_STATE,
                actions = TimelineContentActions(),
            )
        }
    }
}
