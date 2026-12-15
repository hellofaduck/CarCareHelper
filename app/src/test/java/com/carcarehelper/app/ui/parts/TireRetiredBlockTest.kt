package com.carcarehelper.app.ui.parts

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.room.Room
import com.carcarehelper.app.data.db.CarCareDatabase
import com.carcarehelper.app.data.db.entity.TireSeason
import com.carcarehelper.app.data.db.entity.TireSetStatus
import com.carcarehelper.app.data.repository.OdometerEntryParams
import com.carcarehelper.app.data.repository.OdometerRepository
import com.carcarehelper.app.data.repository.OperationRepository
import com.carcarehelper.app.data.repository.PartRepository
import com.carcarehelper.app.data.repository.TireSetEventParams
import com.carcarehelper.app.data.repository.TireSetParams
import com.carcarehelper.app.data.repository.TireSetRepository
import com.carcarehelper.app.data.repository.VehicleParams
import com.carcarehelper.app.data.repository.VehicleRepository
import com.carcarehelper.app.settings.FakeVehicleSelectionStore
import com.carcarehelper.app.testing.CloseRoomAfterComposeRule
import com.carcarehelper.app.ui.theme.CarCareHelperTheme
import kotlinx.coroutines.flow.first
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
 * The collapsed «Списанная резина» block of the Parts tab (same interaction as
 * the part archive) and the tire edit dialog: hidden until expanded, showing
 * the retire point and notes once open; the edit action prefills the form and
 * saving it changes identity/notes without touching the set's history.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class TireRetiredBlockTest {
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

    private var vehicleId: Long = 0L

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
    fun retiredBlock_hiddenUntilExpanded_thenShowsRetirePointAndNotes() {
        runTest {
            seedVehicle()
            val setId =
                tireSetRepository.save(
                    TireSetParams(
                        vehicleId = vehicleId,
                        brand = "Nokian",
                        model = "Hakkapeliitta R3",
                        season = TireSeason.WINTER,
                        status = TireSetStatus.INSTALLED,
                        installedEpochDay = LocalDate.now().minusDays(200).toEpochDay(),
                        installedKm = 100_000,
                        notes = "Cracked sidewall",
                    ),
                )
            tireSetRepository.recordRemoval(
                id = setId,
                status = TireSetStatus.RETIRED,
                removedEpochDay = LocalDate.now().minusDays(10).toEpochDay(),
                removedKm = 118_000,
            )
        }
        setPartsContent()

        // The retired block exists, collapsed: nothing of the set is composed.
        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("Retired tires (1)").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Retired tires (1)").performScrollTo().assertIsDisplayed()
        composeRule.onAllNodesWithText("Nokian", substring = true).assertCountEquals(0)

        composeRule.onNodeWithText("Retired tires (1)").performClick()
        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("Nokian", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        // Scroll by the card's last line: the title alone can sit at the very
        // edge of the small Robolectric viewport, notes still clipped below.
        composeRule.onNode(hasScrollAction()).performScrollToNode(hasText("Cracked sidewall"))
        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("Cracked sidewall").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Cracked sidewall").assertIsDisplayed()
        // The retire point: the removal event's odometer ("118,000 km").
        composeRule
            .onAllNodesWithText("118,000 km", substring = true)
            .fetchSemanticsNodes()
            .isNotEmpty()
        // A retired set offers no lifecycle actions.
        composeRule.onAllNodesWithText("Install").assertCountEquals(0)
        composeRule.onAllNodesWithText("Retire").assertCountEquals(0)
    }

    @Test
    fun editAction_prefillsTheDialog_andSavingKeepsHistoryAndStatus() {
        runTest {
            seedVehicle()
            tireSetRepository.save(
                TireSetParams(
                    vehicleId = vehicleId,
                    brand = "Nokian",
                    model = "Hakkapeliitta R3",
                    season = TireSeason.WINTER,
                    status = TireSetStatus.INSTALLED,
                    installedEpochDay = LocalDate.now().minusDays(200).toEpochDay(),
                    installedKm = 100_000,
                    history =
                        listOf(
                            TireSetEventParams(
                                epochDay = LocalDate.now().minusDays(200).toEpochDay(),
                                installed = true,
                                km = 100_000,
                            ),
                        ),
                ),
            )
        }
        setPartsContent()

        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("Nokian", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithContentDescription("Edit tire set").performClick()

        // The editor opens prefilled with the stored fields.
        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("Edit tire set").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onAllNodesWithText("Nokian").fetchSemanticsNodes().isNotEmpty()

        composeRule.onNodeWithText("Notes (optional)").performTextInput("Studs worn on the front axle")
        composeRule.onNodeWithText("Save").performClick()

        // The dialog closes once the edit is persisted.
        composeRule.waitUntil(TIMEOUT_MILLIS) {
            composeRule.onAllNodesWithText("Notes (optional)").fetchSemanticsNodes().isEmpty()
        }

        runTest {
            val sets = tireSetRepository.observeForVehicle(vehicleId).first()
            val edited = sets.single()
            assertEquals(TireSetStatus.INSTALLED, edited.status)
            assertEquals("Studs worn on the front axle", edited.notes)
            assertEquals(100_000, edited.installedKm)
            // A plain edit must not touch tire_set_events.
            assertEquals(
                listOf(true to 100_000),
                database.tireSetEventDao().getForTireSet(edited.id).map { it.installed to it.km },
            )
        }
    }

    private suspend fun seedVehicle() {
        vehicleId =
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
                km = 130_000,
            ),
        )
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

    private companion object {
        const val TIMEOUT_MILLIS = 10_000L
    }
}
