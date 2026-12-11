package com.carcarehelper.app.ui.parts

import android.content.res.Configuration
import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import com.carcarehelper.app.core.wear.WearThreshold
import com.carcarehelper.app.data.db.entity.PartEntity
import com.carcarehelper.app.data.db.entity.PartStatus
import com.carcarehelper.app.data.db.entity.TireSeason
import com.carcarehelper.app.data.db.entity.TireSetEntity
import com.carcarehelper.app.data.db.entity.TireSetStatus
import com.carcarehelper.app.data.db.entity.VehicleEntity
import com.carcarehelper.app.ui.theme.CarCareHelperTheme
import java.time.LocalDate

/** Previews for the Parts tab (light, dark, RU, large font, empty). */

private val PREVIEW_VEHICLE =
    VehicleEntity(
        id = 1L,
        name = "Daily",
        make = "Toyota",
        model = "Corolla",
        year = 2019,
        createdAtEpochDay = 20_000,
    )

private val PREVIEW_STATE =
    PartsUiState(
        initialLoading = false,
        vehicle = PREVIEW_VEHICLE,
        currentOdometerKm = 105_000,
        odometerPoints = emptyList(),
        parts =
            listOf(
                PartUiModel(
                    entity =
                        PartEntity(
                            id = 1L,
                            vehicleId = 1L,
                            name = "Engine oil",
                            tag = "engine",
                            installedEpochDay = 20_200,
                            installedKm = 100_000,
                            intervalKm = 10_000,
                            intervalMonths = 12,
                            status = PartStatus.ACTIVE,
                        ),
                    wear =
                        PartWear(
                            tracked = true,
                            fraction = 0.5f,
                            threshold = WearThreshold.OK,
                            remainingKm = 5_000,
                            remainingDays = 180,
                            forecastEpochDay = LocalDate.of(2027, 1, 19).toEpochDay(),
                        ),
                ),
                PartUiModel(
                    entity =
                        PartEntity(
                            id = 2L,
                            vehicleId = 1L,
                            name = "Brake pads",
                            tag = "brakes",
                            installedEpochDay = 20_150,
                            installedKm = 97_000,
                            intervalKm = 8_000,
                            status = PartStatus.ACTIVE,
                        ),
                    wear =
                        PartWear(
                            tracked = true,
                            fraction = 0.97f,
                            threshold = WearThreshold.CRITICAL,
                            remainingKm = 500,
                            remainingDays = null,
                            forecastEpochDay = LocalDate.of(2026, 11, 28).toEpochDay(),
                        ),
                ),
            ),
        archivedParts =
            listOf(
                PartUiModel(
                    entity =
                        PartEntity(
                            id = 3L,
                            vehicleId = 1L,
                            name = "Front brake pads",
                            tag = "brakes",
                            installedEpochDay = 19_500,
                            installedKm = 88_000,
                            intervalKm = 8_000,
                            status = PartStatus.REPLACED,
                            removedEpochDay = 20_150,
                            removedKm = 97_000,
                        ),
                    wear =
                        PartWear(
                            tracked = false,
                            fraction = null,
                            threshold = null,
                            remainingKm = null,
                            remainingDays = null,
                            forecastEpochDay = null,
                        ),
                ),
            ),
        tireSets =
            listOf(
                TireSetUiModel(
                    entity =
                        TireSetEntity(
                            id = 1L,
                            vehicleId = 1L,
                            brand = "Nokian",
                            model = "Hakkapeliitta R3",
                            size = "205/55 R16",
                            season = TireSeason.WINTER,
                            status = TireSetStatus.INSTALLED,
                            installedEpochDay = 20_000,
                            installedKm = 100_000,
                        ),
                    mileageKm = 5_000,
                ),
                TireSetUiModel(
                    entity =
                        TireSetEntity(
                            id = 2L,
                            vehicleId = 1L,
                            brand = "Michelin",
                            model = "Primacy 4",
                            size = "205/55 R16",
                            season = TireSeason.SUMMER,
                            status = TireSetStatus.AWAITING,
                        ),
                    mileageKm = 80_000,
                ),
            ),
        retiredTires =
            listOf(
                TireSetUiModel(
                    entity =
                        TireSetEntity(
                            id = 3L,
                            vehicleId = 1L,
                            brand = "Kama",
                            model = "Euro 236",
                            size = "185/65 R15",
                            season = TireSeason.SUMMER,
                            status = TireSetStatus.RETIRED,
                            installedEpochDay = 18_000,
                            installedKm = 40_000,
                            removedEpochDay = 19_200,
                            removedKm = 61_000,
                            notes = "Shoulder worn past the marker",
                        ),
                    mileageKm = 21_000,
                    retireEpochDay = 19_200,
                    retireKm = 61_000,
                ),
            ),
    )

@Preview(showBackground = true)
@Composable
private fun PartsContentPreview() {
    CarCareHelperTheme {
        PartsContent(
            state = PREVIEW_STATE,
            actions =
                PartsContentActions(
                    onAddPart = {},
                    onAddTireSet = {},
                    onInstallTireSet = {},
                    onRetireTireSet = {},
                ),
        )
    }
}

@Preview(showBackground = true, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun PartsContentDarkPreview() {
    CarCareHelperTheme {
        PartsContent(
            state = PREVIEW_STATE,
            actions =
                PartsContentActions(
                    onAddPart = {},
                    onAddTireSet = {},
                    onInstallTireSet = {},
                    onRetireTireSet = {},
                ),
        )
    }
}

@Preview(showBackground = true, locale = "ru")
@Composable
private fun PartsContentRuPreview() {
    CarCareHelperTheme {
        PartsContent(
            state = PREVIEW_STATE,
            actions =
                PartsContentActions(
                    onAddPart = {},
                    onAddTireSet = {},
                    onInstallTireSet = {},
                    onRetireTireSet = {},
                ),
        )
    }
}

@Preview(showBackground = true, fontScale = 1.3f)
@Composable
private fun PartsContentLargeFontPreview() {
    CarCareHelperTheme {
        PartsContent(
            state = PREVIEW_STATE,
            actions =
                PartsContentActions(
                    onAddPart = {},
                    onAddTireSet = {},
                    onInstallTireSet = {},
                    onRetireTireSet = {},
                ),
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun PartsContentEmptyPreview() {
    CarCareHelperTheme {
        PartsContent(
            state = PartsUiState(initialLoading = false, vehicle = PREVIEW_VEHICLE),
            actions =
                PartsContentActions(
                    onAddPart = {},
                    onAddTireSet = {},
                    onInstallTireSet = {},
                    onRetireTireSet = {},
                ),
        )
    }
}
