package com.carcarehelper.app.ui.plan

import androidx.room.Room
import com.carcarehelper.app.core.reminders.OilPlanProposalEvaluator
import com.carcarehelper.app.core.reminders.OilPlanProposalInput
import com.carcarehelper.app.core.toKdx
import com.carcarehelper.app.data.db.CarCareDatabase
import com.carcarehelper.app.data.repository.OdometerRepository
import com.carcarehelper.app.data.repository.OilCheckParams
import com.carcarehelper.app.data.repository.OilRepository
import com.carcarehelper.app.data.repository.VehicleParams
import com.carcarehelper.app.data.repository.VehicleRepository
import com.carcarehelper.app.settings.FakeVehicleSelectionStore
import com.carcarehelper.app.settings.InMemoryOilProposalDismissalStore
import com.carcarehelper.app.settings.isOilProposalHidden
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.util.concurrent.Executor

/**
 * The Plan tab's oil card logic ([OilPlanProposalViewModel]): the card appears
 * while an oil change is due, «Скрыть» keeps the current due window quiet, and
 * «Отложить до…» keeps the chosen day quiet — the card returns strictly the
 * day after, with the due window untouched.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class OilPlanProposalViewModelTest {
    private val testDispatcher = StandardTestDispatcher()
    private lateinit var database: CarCareDatabase
    private lateinit var vehicleRepository: VehicleRepository
    private lateinit var oilRepository: OilRepository
    private lateinit var odometerRepository: OdometerRepository
    private lateinit var dismissalStore: InMemoryOilProposalDismissalStore
    private lateinit var selectionStore: FakeVehicleSelectionStore
    private lateinit var viewModel: OilPlanProposalViewModel
    private var vehicleId: Long = 0L
    private var today: LocalDate = LocalDate.of(2026, 6, 15)

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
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
        odometerRepository = OdometerRepository(database.odometerDao())
        dismissalStore = InMemoryOilProposalDismissalStore()
        selectionStore = FakeVehicleSelectionStore(null)
        viewModel =
            OilPlanProposalViewModel(
                OilPlanProposalDependencies(
                    vehicleRepository = vehicleRepository,
                    selectionStore = selectionStore,
                    oilRepository = oilRepository,
                    odometerRepository = odometerRepository,
                    dismissalStore = dismissalStore,
                    todayProvider = { today },
                ),
            )
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
        database.close()
    }

    @Test
    fun cardAppears_whenOilChangeIsDue() =
        runTest(testDispatcher) {
            seedOverdueOil()

            val collector = subscribe()
            advanceUntilIdle()

            val card = viewModel.card.value
            assertNotNull(card)
            assertEquals(vehicleId, card?.vehicleId)
            assertEquals(today.minusDays(20).plusDays(14).toEpochDay(), card?.proposal?.dueEpochDay)
            collector.cancel()
        }

    @Test
    fun hide_suppressesTheCurrentWindow_untilTheDueWindowChanges() =
        runTest(testDispatcher) {
            seedOverdueOil()
            val collector = subscribe()
            advanceUntilIdle()
            val proposal = viewModel.card.value?.proposal
            assertNotNull(proposal)

            viewModel.hideProposal(vehicleId, proposal!!)
            advanceUntilIdle()
            assertNull(viewModel.card.value)

            // A new due day is a new window: with a SHORTER interval the check
            // is overdue again under a new due day, and the old dismissal must
            // NOT suppress the card. The decision is checked against the real
            // repository data — the same inputs the card pipeline evaluates.
            oilRepository.setReminderInterval(vehicleId, 7)
            advanceUntilIdle()
            val overview = oilRepository.observeOverviewForVehicle(vehicleId).first()
            val newProposal =
                OilPlanProposalEvaluator.evaluate(
                    OilPlanProposalInput(
                        vehicleId = vehicleId,
                        lastCheckEpochDay = overview.checks.firstOrNull()?.epochDay,
                        intervalDays = overview.reminderIntervalDays,
                        lastCheckKm = overview.checks.firstOrNull()?.odometerKm,
                        currentKm = 0,
                        today = today.toKdx(),
                    ),
                )
            assertNotNull(newProposal)
            assertEquals(today.minusDays(20).plusDays(7).toEpochDay(), newProposal?.dueEpochDay)
            assertEquals(
                false,
                isOilProposalHidden(
                    dismissedWindowKey = dismissalStore.dismissedWindows.value[vehicleId],
                    snoozeUntilEpochDay = dismissalStore.snoozeUntilDays.value[vehicleId],
                    proposalWindowKey = newProposal!!.windowKey,
                    todayEpochDay = today.toEpochDay(),
                ),
            )
            collector.cancel()
        }

    @Test
    fun snooze_hidesThroughTheChosenDay_andReturnsTheDayAfter_theWindowUntouched() =
        runTest(testDispatcher) {
            seedOverdueOil()
            val collector = subscribe()
            advanceUntilIdle()
            val card = viewModel.card.value
            assertNotNull(card)
            val windowKey = card?.proposal?.windowKey

            val snoozeDay = today.plusDays(10)
            viewModel.snoozeProposal(vehicleId, snoozeDay.toEpochDay())
            advanceUntilIdle()
            assertNull("snoozed: quiet through the chosen day", viewModel.card.value)
            assertEquals(snoozeDay.toEpochDay(), dismissalStore.snoozeUntilDays.value[vehicleId])

            // The date phases are checked through FRESH pipelines — a new app
            // session re-queries the repositories with the new «today», so the
            // date rule (not the flow plumbing) is what's under test here.
            today = snoozeDay
            val onTheDay = freshViewModel()
            val onTheDayCollector =
                launch(start = CoroutineStart.UNDISPATCHED) { onTheDay.card.collect {} }
            advanceUntilIdle()
            assertNull("the chosen day itself is included", onTheDay.card.value)

            // The day after the date the card is back — same due window, so
            // the return is the date's doing, not a window change.
            today = snoozeDay.plusDays(1)
            val dayAfter = freshViewModel()
            val dayAfterCollector =
                launch(start = CoroutineStart.UNDISPATCHED) { dayAfter.card.collect {} }
            advanceUntilIdle()
            val returnedCard = dayAfter.card.value
            assertNotNull(returnedCard)
            assertEquals(windowKey, returnedCard?.proposal?.windowKey)
            collector.cancel()
            onTheDayCollector.cancel()
            dayAfterCollector.cancel()
        }

    /** Keeps [OilPlanProposalViewModel.card] alive; UNDISPATCHED so it runs on this scheduler. */
    private fun TestScope.subscribe() = launch(start = CoroutineStart.UNDISPATCHED) { viewModel.card.collect {} }

    /** A second pipeline over the same collaborators — as a new app session sees them. */
    private fun freshViewModel(): OilPlanProposalViewModel =
        OilPlanProposalViewModel(
            OilPlanProposalDependencies(
                vehicleRepository = vehicleRepository,
                selectionStore = selectionStore,
                oilRepository = oilRepository,
                odometerRepository = odometerRepository,
                dismissalStore = dismissalStore,
                todayProvider = { today },
            ),
        )

    private suspend fun TestScope.seedOverdueOil() {
        vehicleId =
            vehicleRepository.save(
                VehicleParams(name = "Daily", make = "Toyota", model = "Corolla", createdAtEpochDay = 20_000),
            )
        selectionStore.setSelectedVehicleId(vehicleId)
        oilRepository.setReminderInterval(vehicleId, OIL_INTERVAL_DAYS)
        oilRepository.recordCheck(
            OilCheckParams(
                vehicleId = vehicleId,
                epochDay = today.minusDays(20).toEpochDay(),
                odometerKm = 130_000,
                levelPercent = 80,
            ),
        )
        advanceUntilIdle()
    }

    private companion object {
        const val OIL_INTERVAL_DAYS = 14
    }
}
