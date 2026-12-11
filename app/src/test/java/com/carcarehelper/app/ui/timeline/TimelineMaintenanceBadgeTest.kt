package com.carcarehelper.app.ui.timeline

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.carcarehelper.app.data.db.entity.OperationCategory
import com.carcarehelper.app.data.db.entity.OperationEntity
import com.carcarehelper.app.data.db.entity.VehicleEntity
import com.carcarehelper.app.ui.theme.CarCareHelperTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The «ТО» type badge on timeline rows (Robolectric default locale is English,
 * so the badge text is "Routine service"): a maintenance event carries it
 * right of its title, plain records do not.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class TimelineMaintenanceBadgeTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun maintenanceRow_carriesTheBadge_plainRowsDoNot() {
        composeRule.setContent {
            CarCareHelperTheme {
                TimelineContent(
                    state =
                        timelineUiStateFor(
                            vehicle = vehicle(),
                            operations = listOf(toEvent(), wash()),
                        ),
                    actions =
                        TimelineContentActions(),
                )
            }
        }

        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("ТО-4").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("ТО-4").assertExists()
        // Exactly one badge in the whole feed: the «ТО» event's, not the wash's.
        composeRule.onAllNodesWithText(badgeText).assertCountEquals(1)
    }

    @Test
    fun badge_tappingTheRowOpensTheEditForm_withTheFlagKept() {
        var edited: OperationEntity? = null
        composeRule.setContent {
            CarCareHelperTheme {
                TimelineContent(
                    state =
                        timelineUiStateFor(
                            vehicle = vehicle(),
                            operations = listOf(toEvent()),
                        ),
                    actions =
                        TimelineContentActions(
                            onEditOperation = { operation -> edited = operation },
                        ),
                )
            }
        }
        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("ТО-4").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("ТО-4").performClick()

        assertEquals(true, edited?.isMaintenance)
    }

    /** Feed state with rows prebuilt from the operations (the list renders rows). */
    private fun timelineUiStateFor(
        vehicle: VehicleEntity,
        operations: List<OperationEntity>,
    ): TimelineUiState =
        TimelineUiState(
            initialLoading = false,
            vehicle = vehicle,
            operations = operations,
            rows = timelineRows(operations, odometerChanges = emptyList(), oilChecks = emptyList()),
        )

    /** The badge text the English default locale renders for «ТО». */
    private val badgeText = "Routine service"

    private fun vehicle() =
        VehicleEntity(
            id = 1L,
            name = "Daily",
            make = "Toyota",
            model = "Corolla",
            year = 2019,
            createdAtEpochDay = 20_000,
        )

    private fun toEvent() =
        OperationEntity(
            id = 10L,
            vehicleId = 1L,
            epochDay = 20_100,
            odometerKm = 120_000,
            category = OperationCategory.MAINTENANCE,
            title = "ТО-4",
            isMaintenance = true,
        )

    private fun wash() =
        OperationEntity(
            id = 11L,
            vehicleId = 1L,
            epochDay = 20_100,
            category = OperationCategory.OTHER,
            title = "Wash",
        )

    private companion object {
        const val TIMEOUT_MILLIS = 10_000L
    }
}
