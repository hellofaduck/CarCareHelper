package com.carcarehelper.app.ui.shell

import androidx.compose.ui.test.assertAny
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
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
import com.carcarehelper.app.settings.FakeVehicleSelectionStore
import com.carcarehelper.app.testing.CloseRoomAfterComposeRule
import com.carcarehelper.app.ui.theme.CarCareHelperTheme
import com.carcarehelper.app.ui.timeline.TimelineDependencies
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Compose UI tests for the app shell on the JVM via Robolectric. The shell gets
 * repositories backed by an in-memory Room database, so real data flows through
 * the ViewModels without touching the on-disk database. Multi-vehicle switcher
 * behavior lives in [VehicleSwitcherTest] (full-container wiring).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AppShellTest {
    private val composeRule = createComposeRule()

    /**
     * The database closes only AFTER the compose rule fully finished, so no
     * ViewModel-scope coroutine (e.g. the add-vehicle save) or uiState
     * collector can start a DB call on a closed database during teardown —
     * same issue-#25 teardown race as TimelineScreenTest. See
     * [CloseRoomAfterComposeRule].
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
    fun shell_showsFiveBottomTabs() {
        setShellContent()

        listOf("Timeline", "Parts", "Plan", "Services", "Settings").forEach { label ->
            // The current tab also shows its title in the top bar, so require a
            // clickable node (the NavigationBarItem) rather than any text node.
            composeRule.onAllNodesWithText(label).assertAny(hasClickAction())
        }
    }

    @Test
    fun switcher_showsNoCarFallback_whenGarageEmpty() {
        setShellContent()

        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("No car").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("No car").assertIsDisplayed()
    }

    @Test
    fun timeline_showsEmptyState_whenNoVehicle() {
        setShellContent()

        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("No car yet").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("No car yet").assertIsDisplayed()
        composeRule.onNodeWithText("Add vehicle").assertIsDisplayed()
    }

    @Test
    fun timeline_showsOperationRow_afterVehicleAndOperationInserted() {
        runTest {
            seedVehicleWithOperation()
        }
        setShellContent()

        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("Oil change").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Oil change").assertIsDisplayed()
        composeRule.onNodeWithText("120,000 km").assertIsDisplayed()
        // The day-grouped timeline shows the cost twice: once in the block
        // header as the day total, once on the row itself.
        composeRule.onAllNodesWithText("4,500 ₽").assertCountEquals(2)
    }

    @Test
    fun addVehicleDialog_insertsVehicle() {
        setShellContent()

        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("No car yet").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Add vehicle").performClick()
        composeRule.onNodeWithText("New car").assertIsDisplayed()
        composeRule.onNodeWithText("Name (optional)").performTextInput("Daily")
        composeRule.onNodeWithText("Make").performTextInput("Toyota")
        composeRule.onNodeWithText("Model").performTextInput("Corolla")
        composeRule.onNodeWithText("Save").performClick()

        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("No readings yet").fetchSemanticsNodes().isNotEmpty()
        }
        // The new vehicle's name shows in the top switcher; the hero below is
        // titled «Пробег»/«Mileage» — it names the section, not the car.
        composeRule.onAllNodesWithText("Daily").assertCountEquals(1)
        composeRule.onNodeWithText("Mileage").assertExists()
        composeRule.onNodeWithText("No car yet").assertDoesNotExist()
    }

    private fun setShellContent() {
        composeRule.setContent {
            CarCareHelperTheme {
                AppShell(
                    dependencies =
                        TimelineDependencies(
                            vehicleRepository = vehicleRepository,
                            odometerRepository = odometerRepository,
                            operationRepository = operationRepository,
                            oilRepository = OilRepository(database.oilCheckDao, database.oilReminderDao),
                            servicePresetRepository = ServicePresetRepository(database.servicePresetDao()),
                            selectionStore = FakeVehicleSelectionStore(),
                        ),
                )
            }
        }
    }

    private suspend fun seedVehicleWithOperation() {
        val vehicleId =
            vehicleRepository.save(
                VehicleParams(
                    name = "Daily",
                    make = "Toyota",
                    model = "Corolla",
                    createdAtEpochDay = 20_000,
                ),
            )
        odometerRepository.add(
            OdometerEntryParams(
                vehicleId = vehicleId,
                epochDay = 20_100,
                km = 120_000,
            ),
        )
        operationRepository.save(
            OperationParams(
                vehicleId = vehicleId,
                epochDay = 20_100,
                odometerKm = 120_000,
                category = OperationCategory.MAINTENANCE,
                title = "Oil change",
                totalCost = 4_500,
            ),
        )
    }

    private companion object {
        const val TIMEOUT_MILLIS = 10_000L
    }
}
