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
 * Compose tests for the tag chip of [PartCard]: under the default (EN) test
 * locale a known RU tag renders its English name, an unknown tag passes
 * through as-is.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PartCardTagLocalizationTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun partCard_knownRuTag_showsEnglishInEnLocale() {
        setPartContent(tag = "Тормозная система")

        composeRule.onNodeWithText("Brake system").assertIsDisplayed()
        // The raw RU tag must not survive onto the card.
        composeRule.onNodeWithText("Тормозная система").assertDoesNotExist()
    }

    @Test
    fun partCard_knownRuTagFromImporter_showsEnglish() {
        setPartContent(tag = "Запчасть")

        composeRule.onNodeWithText("Part").assertIsDisplayed()
    }

    @Test
    fun partCard_unknownTag_showsAsIs() {
        setPartContent(tag = "Кастомный тэг")

        composeRule.onNodeWithText("Кастомный тэг").assertIsDisplayed()
    }

    private fun setPartContent(tag: String) {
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
                                    tag = tag,
                                    installedEpochDay = 20_000,
                                    intervalMonths = 12,
                                    status = PartStatus.ACTIVE,
                                ),
                            wear =
                                PartWear(
                                    tracked = true,
                                    fraction = 0.5f,
                                    threshold = WearThreshold.OK,
                                    remainingKm = 5_000,
                                    remainingDays = 90,
                                    forecastEpochDay = 20_700,
                                ),
                        ),
                    onEdit = {},
                )
            }
        }
    }
}
