package com.carcarehelper.app.ui.timeline

import android.os.Looper
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.room.Room
import com.carcarehelper.app.data.db.CarCareDatabase
import com.carcarehelper.app.data.db.entity.OperationCategory
import com.carcarehelper.app.data.repository.OdometerEntryParams
import com.carcarehelper.app.data.repository.OdometerRepository
import com.carcarehelper.app.data.repository.OilRepository
import com.carcarehelper.app.data.repository.OperationParams
import com.carcarehelper.app.data.repository.OperationRepository
import com.carcarehelper.app.data.repository.ServicePresetRepository
import com.carcarehelper.app.data.repository.VehicleParams
import com.carcarehelper.app.data.repository.VehicleRepository
import com.carcarehelper.app.settings.FakeTimelineSettingsStore
import com.carcarehelper.app.settings.FakeVehicleSelectionStore
import com.carcarehelper.app.testing.CloseRoomAfterComposeRule
import com.carcarehelper.app.ui.theme.CarCareHelperTheme
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.LocalDate

/**
 * The optional timeline filter dropdowns (year / work type) under the Mileage
 * hero: hidden while the "show timeline filters" option is off, shown when it
 * flips on live, and the selections actually filter the feed («все» restores
 * everything). In-memory Room repositories, same pattern as TimelineScreenTest.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class TimelineScreenFiltersTest {
    private val composeRule = createComposeRule()

    /**
     * The database closes only AFTER the compose rule fully finished, so no
     * ViewModel-scope coroutine or uiState collector can start a DB call on a
     * closed database during teardown — same issue-#25 teardown race as
     * TimelineScreenTest. See [CloseRoomAfterComposeRule].
     */
    @get:Rule
    val rules: RuleChain =
        RuleChain
            .outerRule(CloseRoomAfterComposeRule { if (::database.isInitialized) database else null })
            .around(composeRule)

    private lateinit var database: CarCareDatabase
    private lateinit var vehicleRepository: VehicleRepository
    private lateinit var odometerRepository: OdometerRepository
    private lateinit var operationRepository: OperationRepository
    private val settingsStore = FakeTimelineSettingsStore(initial = true, initialFilters = false)

    @Before
    fun setUp() {
        database =
            Room
                .inMemoryDatabaseBuilder(
                    RuntimeEnvironment.getApplication(),
                    CarCareDatabase::class.java,
                ).allowMainThreadQueries()
                .build()
        vehicleRepository = VehicleRepository(database.vehicleDao())
        odometerRepository = OdometerRepository(database.odometerDao())
        operationRepository = OperationRepository(database.operationDao())
    }

    @Test
    fun filters_hiddenByDefault_andShownWhenTheOptionFlipsOn() {
        runTest { seedFeed() }
        setTimelineContent()

        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("Alternator swap").fetchSemanticsNodes().isNotEmpty()
        }
        // OFF by default: no filter bar, and the feed renders unfiltered.
        composeRule.onNodeWithText(YEAR_LABEL).assertDoesNotExist()
        composeRule.onNodeWithText(WORK_TYPE_LABEL).assertDoesNotExist()
        composeRule.onNodeWithText("Alternator swap").assertIsDisplayed()

        settingsStore.setShowTimelineFilters(true)
        // The feed is still scrolled to the top here, so the newly shown bar
        // (right under the hero) is composed as soon as the flip lands.
        composeRule.waitUntil(WRITE_TIMEOUT_MILLIS) {
            shadowOf(Looper.getMainLooper()).idle()
            composeRule.onAllNodesWithText(YEAR_LABEL).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText(WORK_TYPE_LABEL).assertIsDisplayed()

        // The flip filtered nothing: BOTH years' records still show (the 2024
        // block sits below the fold — scroll the feed to compose it).
        composeRule.onNode(hasScrollAction()).performScrollToNode(hasText("Oil change"))
        composeRule.onNodeWithText("Oil change").assertIsDisplayed()
    }

    @Test
    fun yearAndTypeSelections_filterTheFeed_allResets() {
        runTest { seedFeed() }
        setTimelineContent()
        settingsStore.setShowTimelineFilters(true)
        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText(YEAR_LABEL).fetchSemanticsNodes().isNotEmpty()
        }

        // Year: open the field by its label and pick 2024. The click target is
        // scoped to the CLICKABLE "2024" node — the feed's own year separator
        // (a bare "2024" label) matches the text too, but carries no action.
        composeRule.onNodeWithText(YEAR_LABEL).performClick()
        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("2024").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNode(hasText("2024") and hasClickAction()).performClick()

        // Only the 2024 record remains; the 2025 record and reading drop.
        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("Oil change").fetchSemanticsNodes().isNotEmpty() &&
                composeRule.onAllNodesWithText("Alternator swap").fetchSemanticsNodes().isEmpty() &&
                composeRule.onAllNodesWithText("Odometer update").fetchSemanticsNodes().isEmpty()
        }

        // Work type on top: 2024 + odometer changes matches nothing.
        composeRule.onNodeWithText(WORK_TYPE_LABEL).performClick()
        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("Odometer updates").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Odometer updates").performClick()

        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("Oil change").fetchSemanticsNodes().isEmpty()
        }
        composeRule.onNodeWithText("No records yet").assertIsDisplayed()

        // «все» on the year dimension: the standalone reading returns (the
        // only odometer-change row), the 2024 record stays hidden. Both fields
        // now show their picks, so the menu's «все» entry is unambiguous.
        composeRule.onNodeWithText(YEAR_LABEL).performClick()
        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText(ALL_LABEL).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText(ALL_LABEL).performClick()

        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("Odometer update").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onAllNodesWithText("Oil change").fetchSemanticsNodes().isEmpty()

        // Option off again: dropdowns vanish and the feed returns unfiltered
        // (the restored 2024 record sits below the fold — scroll to compose it).
        settingsStore.setShowTimelineFilters(false)
        composeRule.waitUntil(WRITE_TIMEOUT_MILLIS) {
            shadowOf(Looper.getMainLooper()).idle()
            composeRule.onAllNodesWithText(YEAR_LABEL).fetchSemanticsNodes().isEmpty()
        }
        composeRule.onNode(hasScrollAction()).performScrollToNode(hasText("Oil change"))
        composeRule.onNodeWithText("Oil change").assertIsDisplayed()
    }

    @Test
    fun selectionSurvivesRecomposition_listStaysFiltered() {
        runTest { seedFeed() }
        setTimelineContent()
        settingsStore.setShowTimelineFilters(true)
        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText(YEAR_LABEL).fetchSemanticsNodes().isNotEmpty()
        }

        composeRule.onNodeWithText(YEAR_LABEL).performClick()
        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("2024").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNode(hasText("2024") and hasClickAction()).performClick()
        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("Alternator swap").fetchSemanticsNodes().isEmpty()
        }

        // The selection lives in the ViewModel (survives configuration
        // changes), so an idle recomposition keeps both field and list state.
        // The field is scoped by its input action (the bare "2024" text also
        // matches the feed's year separator, which is no input field); its
        // EXISTENCE is the assertion — the shown value comes straight from
        // the surviving selection. The filtered list itself is checked too.
        composeRule.runOnIdle { }
        composeRule.onNodeWithText("Oil change").assertIsDisplayed()
        composeRule
            .onAllNodes(hasText("2024") and hasSetTextAction())
            .fetchSemanticsNodes()
            .isNotEmpty()
        composeRule.onAllNodesWithText("Alternator swap").fetchSemanticsNodes().isEmpty()
    }

    /**
     * One car with records in two years and one standalone reading: oil change
     * 2024, alternator swap 2025, odometer update 2025 (a distinct row kind).
     */
    private suspend fun seedFeed() {
        val vehicleId =
            vehicleRepository.save(
                VehicleParams(name = "Daily", make = "Toyota", model = "Corolla", createdAtEpochDay = 20_000),
            )
        operationRepository.save(
            OperationParams(
                vehicleId = vehicleId,
                epochDay = LocalDate.of(2024, 6, 15).toEpochDay(),
                odometerKm = 118_000,
                category = OperationCategory.MAINTENANCE,
                title = "Oil change",
            ),
        )
        operationRepository.save(
            OperationParams(
                vehicleId = vehicleId,
                epochDay = LocalDate.of(2025, 3, 1).toEpochDay(),
                odometerKm = null,
                category = OperationCategory.REPAIR,
                title = "Alternator swap",
            ),
        )
        odometerRepository.add(
            OdometerEntryParams(
                vehicleId = vehicleId,
                epochDay = LocalDate.of(2025, 4, 10).toEpochDay(),
                km = 120_000,
            ),
        )
    }

    private fun setTimelineContent() {
        composeRule.setContent {
            CarCareHelperTheme {
                TimelineScreen(
                    dependencies =
                        TimelineDependencies(
                            vehicleRepository = vehicleRepository,
                            odometerRepository = odometerRepository,
                            operationRepository = operationRepository,
                            oilRepository = OilRepository(database.oilCheckDao, database.oilReminderDao),
                            servicePresetRepository = ServicePresetRepository(database.servicePresetDao()),
                            selectionStore = FakeVehicleSelectionStore(),
                        ),
                    timelineSettingsStore = settingsStore,
                )
            }
        }
    }

    private companion object {
        /**
         * Generous budget everywhere: this is typically the FIRST Robolectric +
         * Compose class of a full-suite run, and under load 10s proved too
         * tight even for the first feed emission (same lesson as
         * TimelineScreenTest's WRITE_TIMEOUT_MILLIS).
         */
        const val TIMEOUT_MILLIS = 30_000L

        /** Budget for waiting until a store WRITE is observable in the UI. */
        const val WRITE_TIMEOUT_MILLIS = 30_000L

        const val YEAR_LABEL = "Year"

        const val WORK_TYPE_LABEL = "Work type"

        const val ALL_LABEL = "All"
    }
}
