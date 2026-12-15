package com.carcarehelper.app.ui.plan

import android.os.Looper
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.room.Room
import com.carcarehelper.app.data.db.CarCareDatabase
import com.carcarehelper.app.data.repository.OdometerRepository
import com.carcarehelper.app.data.repository.OilCheckParams
import com.carcarehelper.app.data.repository.OilRepository
import com.carcarehelper.app.data.repository.VehicleParams
import com.carcarehelper.app.data.repository.VehicleRepository
import com.carcarehelper.app.settings.FakeVehicleSelectionStore
import com.carcarehelper.app.settings.InMemoryOilProposalDismissalStore
import com.carcarehelper.app.testing.CloseRoomAfterComposeRule
import com.carcarehelper.app.ui.theme.CarCareHelperTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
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
import java.util.concurrent.Executor

/**
 * The Plan tab's slot ([OilPlanProposalSlot]) end to end with the real
 * repositories: the card leads the plans section while an oil change is due,
 * and «Скрыть» removes it until the due window changes.
 *
 * No Dispatchers.setMain here on purpose: the slot's ViewModel must run on the
 * real Android Main (Robolectric's looper, pumped by the compose rule), the
 * same wiring the Plan tab has in the app.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class OilPlanProposalSlotTest {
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
    private lateinit var oilRepository: OilRepository
    private lateinit var dismissalStore: InMemoryOilProposalDismissalStore
    private lateinit var selectionStore: FakeVehicleSelectionStore

    @Before
    fun setUp() {
        val directExecutor = Executor { command -> command.run() }
        database =
            Room
                .inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), CarCareDatabase::class.java)
                .setQueryExecutor(directExecutor)
                .setTransactionExecutor(directExecutor)
                .allowMainThreadQueries()
                .build()
        vehicleRepository = VehicleRepository(database.vehicleDao())
        oilRepository = OilRepository(database.oilCheckDao, database.oilReminderDao)
        dismissalStore = InMemoryOilProposalDismissalStore()
        selectionStore = FakeVehicleSelectionStore(null)
    }

    @Test
    fun slot_showsTheCardWhileDue_andHideRemovesIt() {
        val today = LocalDate.of(2026, 6, 15)
        runBlocking {
            val vehicleId =
                vehicleRepository.save(
                    VehicleParams(name = "Daily", make = "Toyota", model = "Corolla", createdAtEpochDay = 20_000),
                )
            selectionStore.setSelectedVehicleId(vehicleId)
            oilRepository.setReminderInterval(vehicleId, 14)
            oilRepository.recordCheck(
                OilCheckParams(
                    vehicleId = vehicleId,
                    epochDay = today.minusDays(20).toEpochDay(),
                    odometerKm = 130_000,
                    levelPercent = 80,
                ),
            )
        }

        composeRule.setContent {
            CarCareHelperTheme {
                OilPlanProposalSlot(
                    dependencies =
                        OilPlanProposalDependencies(
                            vehicleRepository = vehicleRepository,
                            selectionStore = selectionStore,
                            oilRepository = oilRepository,
                            odometerRepository = OdometerRepository(database.odometerDao()),
                            dismissalStore = dismissalStore,
                            todayProvider = { today },
                        ),
                )
            }
        }

        composeRule.waitUntil(TIMEOUT_MILLIS) {
            shadowOf(Looper.getMainLooper()).idle()
            composeRule.onAllNodesWithText("Time to change the oil").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Hide").performClick()

        composeRule.waitUntil(TIMEOUT_MILLIS) {
            shadowOf(Looper.getMainLooper()).idle()
            composeRule.onAllNodesWithText("Time to change the oil").fetchSemanticsNodes().isEmpty()
        }
        assertEquals(1, dismissalStore.dismissedWindows.value.size)
    }

    private companion object {
        const val TIMEOUT_MILLIS = 30_000L
    }
}
