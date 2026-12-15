package com.carcarehelper.app.ui.profile

import android.content.res.Configuration
import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import com.carcarehelper.app.data.db.entity.AttachmentEntity
import com.carcarehelper.app.data.db.entity.AttachmentOwnerType
import com.carcarehelper.app.data.db.entity.VehicleEntity
import com.carcarehelper.app.ui.theme.CarCareHelperTheme

/**
 * Previews of the profile dialog content (kept in a sibling file so the screen
 * file stays lean): loading, populated light and dark, RU and 1.3x font scale.
 */
private val PREVIEW_VEHICLE =
    VehicleEntity(
        id = 1L,
        name = "Daily",
        make = "Toyota",
        model = "Corolla",
        year = 2019,
        vin = "XTA21099",
        stsNumber = "12 34 567890",
        createdAtEpochDay = 20_000,
    )

private val PREVIEW_STS_FRONT =
    AttachmentEntity(
        id = 1L,
        ownerType = AttachmentOwnerType.STS_FRONT,
        ownerId = 1L,
        fileName = "attachments/doc-sts-front-1.jpg",
        mimeType = "image/jpeg",
        createdAtEpochDay = 20_100,
    )

private val PREVIEW_STS_BACK =
    AttachmentEntity(
        id = 2L,
        ownerType = AttachmentOwnerType.STS_BACK,
        ownerId = 1L,
        fileName = "attachments/doc-sts-back-1.jpg",
        mimeType = "image/jpeg",
        createdAtEpochDay = 20_100,
    )

@Preview(showBackground = true)
@Composable
private fun ProfileContentEmptyPreview() {
    CarCareHelperTheme {
        ProfileContent(
            state = ProfileUiState(initialLoading = false),
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun ProfileContentWithDataPreview() {
    CarCareHelperTheme {
        ProfileContent(
            state =
                ProfileUiState(
                    initialLoading = false,
                    vehicle = PREVIEW_VEHICLE,
                    stsFront = PREVIEW_STS_FRONT,
                    stsBack = PREVIEW_STS_BACK,
                    stats =
                        VehicleStatsUiState(
                            hasExpenses = true,
                            totalCost = 186_500,
                            byYear = listOf(2026 to 46_500),
                            topCategories = listOf("MAINTENANCE" to 120_000),
                            topPlaces = listOf("Гараж на Садовой" to 120_000),
                            mileageLoggedKm = 20_000,
                        ),
                ),
        )
    }
}

@Preview(showBackground = true, locale = "ru")
@Composable
private fun ProfileContentWithDataRuPreview() {
    CarCareHelperTheme {
        ProfileContent(
            state =
                ProfileUiState(
                    initialLoading = false,
                    vehicle = PREVIEW_VEHICLE,
                    stsFront = PREVIEW_STS_FRONT,
                    stsBack = PREVIEW_STS_BACK,
                ),
        )
    }
}

@Preview(showBackground = true, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun ProfileContentWithDataDarkPreview() {
    CarCareHelperTheme {
        ProfileContent(
            state =
                ProfileUiState(
                    initialLoading = false,
                    vehicle = PREVIEW_VEHICLE,
                    stsFront = PREVIEW_STS_FRONT,
                    stsBack = PREVIEW_STS_BACK,
                ),
        )
    }
}

@Preview(showBackground = true, fontScale = 1.3f)
@Composable
private fun ProfileContentWithDataLargeFontPreview() {
    CarCareHelperTheme {
        ProfileContent(
            state =
                ProfileUiState(
                    initialLoading = false,
                    vehicle = PREVIEW_VEHICLE,
                    stsFront = PREVIEW_STS_FRONT,
                    stsBack = PREVIEW_STS_BACK,
                ),
        )
    }
}
