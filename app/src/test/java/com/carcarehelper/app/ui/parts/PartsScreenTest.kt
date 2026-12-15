package com.carcarehelper.app.ui.parts

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.room.Room
import com.carcarehelper.app.data.db.CarCareDatabase
import com.carcarehelper.app.data.db.entity.PartStatus
import com.carcarehelper.app.data.repository.OdometerEntryParams
import com.carcarehelper.app.data.repository.OdometerRepository
import com.carcarehelper.app.data.repository.OperationRepository
import com.carcarehelper.app.data.repository.PartParams
import com.carcarehelper.app.data.repository.PartRepository
import com.carcarehelper.app.data.repository.TireSetRepository
import com.carcarehelper.app.data.repository.VehicleParams
import com.carcarehelper.app.data.repository.VehicleRepository
import com.carcarehelper.app.settings.FakeVehicleSelectionStore
import com.carcarehelper.app.testing.CloseRoomAfterComposeRule
import com.carcarehelper.app.ui.theme.CarCareHelperTheme
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.LocalDate

/**
 * Compose UI tests for the Parts tab on the JVM via Robolectric, backed by an
 * in-memory Room database (same pattern as AppShellTest).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PartsScreenTest {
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
    private lateinit var partRepository: PartRepository
    private lateinit var tireSetRepository: TireSetRepository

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
        partRepository = PartRepository(database.partDao())
        tireSetRepository = TireSetRepository(database.tireSetDao(), database.tireSetEventDao())
    }

    @Test
    fun partsScreen_showsNoVehicleHint_whenNoVehicle() {
        setPartsContent()

        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule
                .onAllNodesWithText("Add a car in the Timeline tab", substring = true)
                .fetchSemanticsNodes()
                .isNotEmpty()
        }
        composeRule.onNodeWithText("Add a car in the Timeline tab", substring = true).assertIsDisplayed()
    }

    @Test
    fun partsScreen_showsSectionEmptyHints_whenVehicleExists() {
        runTest { seedVehicleAndOdometer() }
        setPartsContent()

        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("No parts yet").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("No parts yet").assertIsDisplayed()
        composeRule.onNodeWithText("No tire sets yet").assertIsDisplayed()
    }

    @Test
    fun partsScreen_showsPartCardWithRemainingWearText() {
        runTest {
            val vehicleId = seedVehicleAndOdometer()
            partRepository.save(
                PartParams(
                    vehicleId = vehicleId,
                    name = "Engine oil",
                    tag = "engine",
                    installedEpochDay = LocalDate.now().minusDays(30).toEpochDay(),
                    installedKm = 100_000,
                    intervalKm = 10_000,
                ),
            )
        }
        setPartsContent()

        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("Engine oil").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Engine oil").assertIsDisplayed()
        // 5,000 of 10,000 km consumed -> "5,000 km left" (EN test locale).
        composeRule.onNodeWithText("5,000 km left").assertIsDisplayed()
        // The colored LinearProgressIndicator exposes progress-bar semantics.
        composeRule.onNode(hasProgressBar()).assertExists()
        // The primary card action: the in-place wear reset.
        composeRule.onNodeWithText("Reset wear").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun partCard_deleteOnlyForNonActiveParts_confirmDeletes() {
        runTest {
            val vehicleId = seedVehicleAndOdometer()
            partRepository.save(
                PartParams(
                    vehicleId = vehicleId,
                    name = "Engine oil",
                    installedEpochDay = LocalDate.now().minusDays(30).toEpochDay(),
                    installedKm = 100_000,
                    intervalKm = 10_000,
                ),
            )
            partRepository.save(
                PartParams(
                    vehicleId = vehicleId,
                    name = "Old brake pads",
                    installedEpochDay = LocalDate.now().minusDays(300).toEpochDay(),
                    installedKm = 90_000,
                    status = PartStatus.REPLACED,
                ),
            )
        }
        setPartsContent()

        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("Engine oil").fetchSemanticsNodes().isNotEmpty()
        }
        // The replaced part is parked in the collapsed archive: nothing of it
        // is composed, and no delete action exists for the ACTIVE one.
        composeRule.onNodeWithText("Archive (1)").assertIsDisplayed()
        composeRule.onAllNodesWithText("Old brake pads").assertCountEquals(0)
        composeRule.onAllNodesWithContentDescription("Delete part").assertCountEquals(0)

        composeRule.onNodeWithText("Archive (1)").performClick()
        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("Old brake pads").fetchSemanticsNodes().isNotEmpty()
        }
        // Exactly one delete action: on the REPLACED card, not on the ACTIVE one.
        assertEquals(1, composeRule.onAllNodesWithContentDescription("Delete part").fetchSemanticsNodes().size)
        composeRule.onNodeWithText("Replaced").assertIsDisplayed()

        composeRule.onNodeWithContentDescription("Delete part").performClick()
        composeRule.onNodeWithText("Delete?").assertIsDisplayed()
        composeRule.onNodeWithText("Delete").performClick()

        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("Old brake pads").fetchSemanticsNodes().isEmpty()
        }
        runTest {
            val remaining = partRepository.getAll()
            assertEquals(listOf("Engine oil"), remaining.map { it.name })
            assertEquals(PartStatus.ACTIVE, remaining.single().status)
        }
    }

    @Test
    fun partForm_savesNewPart() {
        runTest { seedVehicleAndOdometer() }
        setPartsContent()

        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("No parts yet").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithContentDescription("Add part").performClick()
        composeRule.onNodeWithText("New part").assertIsDisplayed()
        composeRule.onNodeWithText("Name").performTextInput("Coolant")
        composeRule.onNodeWithText("Save").performClick()

        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("Coolant").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Coolant").assertIsDisplayed()
    }

    private fun setPartsContent() {
        composeRule.setContent {
            CarCareHelperTheme {
                PartsScreen(
                    dependencies =
                        PartsDependencies(
                            vehicleRepository = vehicleRepository,
                            selectionStore = FakeVehicleSelectionStore(),
                            partRepository = partRepository,
                            tireSetRepository = tireSetRepository,
                            odometerRepository = odometerRepository,
                            operationRepository = operationRepository,
                        ),
                )
            }
        }
    }

    private suspend fun seedVehicleAndOdometer(): Long {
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
                epochDay = LocalDate.now().toEpochDay(),
                km = 105_000,
            ),
        )
        return vehicleId
    }

    private companion object {
        const val TIMEOUT_MILLIS = 10_000L
    }
}

/** Matches any node exposing LinearProgressIndicator's range-info semantics. */
private fun hasProgressBar() =
    SemanticsMatcher("has progress bar range info") { node ->
        node.config.contains(SemanticsProperties.ProgressBarRangeInfo)
    }
