package com.carcarehelper.app.ui.parts

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import com.carcarehelper.app.core.wear.WearThreshold
import com.carcarehelper.app.data.db.entity.PartEntity
import com.carcarehelper.app.data.db.entity.PartStatus
import com.carcarehelper.app.ui.theme.CarCareHelperTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Compose tests for the remaining-time segment of [PartCard]: month-count
 * durations render through the shared years+months formatter (EN test locale).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PartCardMonthsRemainingTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun partCard_timeBelowAYear_showsPlainMonths() {
        setPartContent(remainingDays = 270)

        // 270 days -> 9 months -> "~9 mo. left".
        composeRule.onNodeWithText("~9 mo. left").assertIsDisplayed()
    }

    @Test
    fun partCard_timeAYearAndUp_showsYearsAndMonths() {
        setPartContent(remainingDays = 810)

        // 810 days -> 27 months -> "~2 yr 3 mo. left", not "~27 months left".
        composeRule.onNodeWithText("~2 yr 3 mo. left").assertIsDisplayed()
    }

    private fun setPartContent(remainingDays: Long) {
        composeRule.setContent {
            CarCareHelperTheme {
                PartCard(
                    part =
                        PartUiModel(
                            entity =
                                PartEntity(
                                    id = 1L,
                                    vehicleId = 1L,
                                    name = "Engine oil",
                                    installedEpochDay = 20_000,
                                    intervalMonths = 36,
                                    status = PartStatus.ACTIVE,
                                ),
                            wear =
                                PartWear(
                                    tracked = true,
                                    fraction = 0.25f,
                                    threshold = WearThreshold.OK,
                                    remainingKm = null,
                                    remainingDays = remainingDays,
                                    forecastEpochDay = null,
                                ),
                        ),
                    onEdit = {},
                )
            }
        }
    }
}
