package com.carcarehelper.app.ui.plan

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.carcarehelper.app.core.reminders.OilPlanProposal
import com.carcarehelper.app.core.reminders.OilPlanProposalEvaluator
import com.carcarehelper.app.core.reminders.OilPlanProposalInput
import com.carcarehelper.app.core.toKdx
import com.carcarehelper.app.data.db.entity.OdometerEntryEntity
import com.carcarehelper.app.data.repository.OdometerRepository
import com.carcarehelper.app.data.repository.OilOverview
import com.carcarehelper.app.data.repository.OilRepository
import com.carcarehelper.app.data.repository.VehicleRepository
import com.carcarehelper.app.settings.OilProposalDismissalStore
import com.carcarehelper.app.settings.VehicleSelectionStore
import com.carcarehelper.app.settings.isOilProposalHidden
import com.carcarehelper.app.settings.resolveSelection
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import java.time.LocalDate

/** Collaborators of [OilPlanProposalViewModel], bundled to keep its constructor small. */
data class OilPlanProposalDependencies(
    val vehicleRepository: VehicleRepository,
    val selectionStore: VehicleSelectionStore,
    val oilRepository: OilRepository,
    val odometerRepository: OdometerRepository,
    val dismissalStore: OilProposalDismissalStore,
    val todayProvider: () -> LocalDate = { LocalDate.now() },
)

/** What the Plan tab renders for the oil card; a null state means «no card now». */
data class OilPlanProposalCardState(
    val vehicleId: Long,
    val proposal: OilPlanProposal,
)

/**
 * Drives the «Пора менять масло» card on the Plan tab: evaluates the due
 * proposal for the selected car ([OilPlanProposalEvaluator]) and hides it per
 * the user's decisions — «Скрыть» keeps the current due window quiet,
 * «Отложить до…» keeps the chosen day quiet; see [isOilProposalHidden].
 */
@OptIn(ExperimentalCoroutinesApi::class)
class OilPlanProposalViewModel(
    dependencies: OilPlanProposalDependencies,
) : ViewModel() {
    private val dismissalStore = dependencies.dismissalStore
    private val todayProvider = dependencies.todayProvider

    /** Non-null while the card must be on the Plan tab. */
    val card: StateFlow<OilPlanProposalCardState?> =
        combine(
            dependencies.vehicleRepository.observeAll(),
            dependencies.selectionStore.selection,
        ) { vehicles, selectedId -> resolveSelection(selectedId, vehicles) }
            .flatMapLatest { vehicle ->
                if (vehicle == null) {
                    flowOf(null)
                } else {
                    combine(
                        dependencies.oilRepository.observeOverviewForVehicle(vehicle.id),
                        dependencies.odometerRepository.observeAllForVehicle(vehicle.id),
                        dismissalStore.dismissedWindows,
                        dismissalStore.snoozeUntilDays,
                    ) { overview, odometerEntries, dismissed, snoozed ->
                        cardFor(vehicle.id, overview, odometerEntries, dismissed, snoozed)
                    }
                }
            }.stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
                initialValue = null,
            )

    /** «Скрыть»: quiet until the due window (day/km) materially changes. */
    fun hideProposal(
        vehicleId: Long,
        proposal: OilPlanProposal,
    ) {
        dismissalStore.dismiss(vehicleId, proposal.windowKey)
    }

    /** «Отложить до…»: quiet through [untilEpochDay] inclusive, back the day after. */
    fun snoozeProposal(
        vehicleId: Long,
        untilEpochDay: Long,
    ) {
        dismissalStore.snoozeUntil(vehicleId, untilEpochDay)
    }

    private fun cardFor(
        vehicleId: Long,
        overview: OilOverview,
        odometerEntries: List<OdometerEntryEntity>,
        dismissed: Map<Long, String>,
        snoozed: Map<Long, Long>,
    ): OilPlanProposalCardState? {
        val proposal =
            OilPlanProposalEvaluator.evaluate(
                OilPlanProposalInput(
                    vehicleId = vehicleId,
                    lastCheckEpochDay = overview.checks.firstOrNull()?.epochDay,
                    intervalDays = overview.reminderIntervalDays,
                    lastCheckKm = overview.checks.firstOrNull()?.odometerKm,
                    currentKm = odometerEntries.maxOfOrNull { it.km } ?: 0,
                    today = todayProvider().toKdx(),
                ),
            ) ?: return null
        val hidden =
            isOilProposalHidden(
                dismissedWindowKey = dismissed[vehicleId],
                snoozeUntilEpochDay = snoozed[vehicleId],
                proposalWindowKey = proposal.windowKey,
                todayEpochDay = todayProvider().toEpochDay(),
            )
        return if (hidden) null else OilPlanProposalCardState(vehicleId, proposal)
    }

    private companion object {
        const val STOP_TIMEOUT_MILLIS = 5_000L
    }
}
