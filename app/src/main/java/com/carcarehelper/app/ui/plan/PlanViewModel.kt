package com.carcarehelper.app.ui.plan

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.carcarehelper.app.core.reminders.PlanReminder
import com.carcarehelper.app.core.reminders.Reminder
import com.carcarehelper.app.data.db.entity.AttachmentEntity
import com.carcarehelper.app.data.db.entity.AttachmentOwnerType
import com.carcarehelper.app.data.db.entity.InsuranceEntity
import com.carcarehelper.app.data.db.entity.InsuranceTypeNames
import com.carcarehelper.app.data.db.entity.PartEntity
import com.carcarehelper.app.data.db.entity.PlannedMaintenanceEntity
import com.carcarehelper.app.data.db.entity.PlannedMaintenanceStatus
import com.carcarehelper.app.data.db.entity.ServicePresetEntity
import com.carcarehelper.app.data.db.entity.TodoItemEntity
import com.carcarehelper.app.data.db.entity.VehicleEntity
import com.carcarehelper.app.data.repository.AttachmentParams
import com.carcarehelper.app.data.repository.AttachmentRepository
import com.carcarehelper.app.data.repository.InsuranceParams
import com.carcarehelper.app.data.repository.InsuranceRepository
import com.carcarehelper.app.data.repository.OdometerRepository
import com.carcarehelper.app.data.repository.PartRepository
import com.carcarehelper.app.data.repository.PlannedMaintenanceParams
import com.carcarehelper.app.data.repository.PlannedMaintenanceRepository
import com.carcarehelper.app.data.repository.ServicePresetParams
import com.carcarehelper.app.data.repository.ServicePresetRepository
import com.carcarehelper.app.data.repository.TodoItemParams
import com.carcarehelper.app.data.repository.TodoItemRepository
import com.carcarehelper.app.data.repository.VehicleRepository
import com.carcarehelper.app.notifications.CalendarEventCleanup
import com.carcarehelper.app.notifications.NoReminderDecisions
import com.carcarehelper.app.notifications.ReminderDecisionStore
import com.carcarehelper.app.settings.VehicleSelectionStore
import com.carcarehelper.app.settings.resolveSelection
import com.carcarehelper.app.ui.profile.AttachmentFileRemover
import com.carcarehelper.app.ui.profile.AttachmentSaver
import com.carcarehelper.app.ui.profile.insuranceAttachmentPrefix
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.LocalDate

/** Collaborators of [PlanViewModel] bundled to keep the constructor small. */
data class PlanDependencies(
    val vehicleRepository: VehicleRepository,
    val selectionStore: VehicleSelectionStore,
    val partRepository: PartRepository,
    val odometerRepository: OdometerRepository,
    val insuranceRepository: InsuranceRepository,
    val plannedMaintenanceRepository: PlannedMaintenanceRepository,
    val todoItemRepository: TodoItemRepository,
    val servicePresetRepository: ServicePresetRepository,
    val attachmentRepository: AttachmentRepository,
    val attachmentSaver: AttachmentSaver,
    /** Deletes the file behind an attachment row; false when there is none. */
    val attachmentFileRemover: AttachmentFileRemover = AttachmentFileRemover { false },
    /** Deletes the calendar events tracked for permanently deleted rows. */
    val calendarEventCleanup: CalendarEventCleanup = CalendarEventCleanup { },
    /** The user's «убрать» / «отложить» decisions about reminders. */
    val decisionStore: ReminderDecisionStore = NoReminderDecisions,
    /** Clears a notification already in the shade for a reminder that was silenced. */
    val cancelReminderNotification: (Reminder) -> Unit = {},
    /**
     * Collaborators of the «Пора менять масло» card (see
     * [OilPlanProposalViewModel]); null = the card is off (tests, previews).
     */
    val oilProposal: OilPlanProposalDependencies? = null,
)

/** A maintenance plan item as entered in [PlanFormDialog]; [id] == 0 creates a new row. */
data class PlanFormInput(
    val id: Long = 0L,
    val title: String,
    val presetId: Long? = null,
    val dueEpochDay: Long? = null,
    val dueKm: Int? = null,
    val notes: String? = null,
)

/** A personal to-do as entered in [TodoFormDialog]; [id] == 0 creates a new row. */
data class TodoFormInput(
    val id: Long = 0L,
    val title: String,
    val note: String? = null,
    val dueAtEpochDay: Long? = null,
    /** The reminder lead in minutes; null = no advance reminder. */
    val remindBeforeMinutes: Int? = null,
)

/** A service preset as entered in [PresetFormDialog]; [id] == 0 creates a new row. */
data class PresetFormInput(
    val id: Long = 0L,
    val name: String,
    val contact: String? = null,
    val address: String? = null,
    val typicalWork: String? = null,
    val mapsUrl: String? = null,
)

/** An insurance policy as entered in [InsuranceFormDialog]. */
data class InsuranceFormInput(
    /** Stock [InsuranceTypeNames] id or the user-named kind, trimmed non-blank. */
    val typeName: String,
    val insurer: String? = null,
    val policyNumber: String? = null,
    val startEpochDay: Long? = null,
    val endEpochDay: Long,
    val cost: Long? = null,
    val notes: String? = null,
)

/** UI state of the Plan tab; a null [vehicle] means the first-run empty state. */
data class PlanUiState(
    val initialLoading: Boolean = true,
    val vehicle: VehicleEntity? = null,
    /** Reminders that need attention now and are not silenced by the user. */
    val reminders: List<Reminder> = emptyList(),
    /** Reminders the user dismissed or snoozed; restorable from the hidden list. */
    val hiddenReminders: List<Reminder> = emptyList(),
    /**
     * The plans the reminder engine would notify about (overdue or due soon),
     * overdue first — the «Напоминания» block's plan cards. Read from the
     * same open-plans flow [com.carcarehelper.app.notifications.ReminderCoordinator] observes.
     */
    val planReminders: List<PlanReminder> = emptyList(),
    /** The car's active parts — the cards a part reminder opens for editing. */
    val parts: List<PartEntity> = emptyList(),
    val currentOdometerKm: Int? = null,
    val insurances: List<InsuranceEntity> = emptyList(),
    val plannedItems: List<PlannedMaintenanceEntity> = emptyList(),
    /**
     * The plans the user cancelled — the collapsed "Cancelled plans" section
     * under the list (cancel keeps the row with CANCELLED status; from there
     * it can still be deleted). Repository (id) order, like [plannedItems].
     */
    val cancelledItems: List<PlannedMaintenanceEntity> = emptyList(),
    /** The car's personal to-dos still on the checklist (issue #39). */
    val activeTodos: List<TodoItemEntity> = emptyList(),
    /** The completed to-dos — the collapsed archive section's rows. */
    val archivedTodos: List<TodoItemEntity> = emptyList(),
    val presets: List<ServicePresetEntity> = emptyList(),
)

@OptIn(ExperimentalCoroutinesApi::class)
// TooManyFunctions is suppressed: one public method per form/flow of the tab
// (plans, presets, insurances, to-dos) — merging them would blur the shapes.
@Suppress("TooManyFunctions")
class PlanViewModel(
    private val dependencies: PlanDependencies,
) : ViewModel() {
    /** One-shot signal that an attachment copy failed; the screen shows a toast. */
    val attachmentFailures = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    /** Dismiss, snooze, restore and the part editor behind the reminder cards. */
    internal val reminderControls =
        ReminderControls(
            store = dependencies.decisionStore,
            cancelNotification = dependencies.cancelReminderNotification,
            scope = viewModelScope,
            persistPart = { params -> dependencies.partRepository.save(params) },
        )

    private val editingInsuranceId = MutableStateFlow<Long?>(null)

    /** Attachments of the policy currently open in the editor dialog. */
    val insuranceAttachments: StateFlow<List<AttachmentEntity>> =
        editingInsuranceId
            .flatMapLatest { id ->
                if (id == null) {
                    flowOf(emptyList())
                } else {
                    dependencies.attachmentRepository.observeFor(AttachmentOwnerType.INSURANCE, id)
                }
            }.stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
                initialValue = emptyList(),
            )

    val uiState: StateFlow<PlanUiState> =
        combine(
            combine(
                dependencies.vehicleRepository.observeAll(),
                dependencies.selectionStore.selection,
            ) { vehicles, selectedId -> resolveSelection(selectedId, vehicles) },
            dependencies.servicePresetRepository.observeAll(),
        ) { vehicle, presets -> vehicle to presets }
            .flatMapLatest { (vehicle, presets) ->
                if (vehicle == null) {
                    flowOf(PlanUiState(initialLoading = false, presets = presets))
                } else {
                    // The cancelled plans and the personal to-dos join the
                    // per-car streams through nested combines (same pairing
                    // style as the outer vehicle+presets one): the two
                    // five-flow combines below are already at the overload's
                    // limit, so each hands its values over as a pair.
                    combine(
                        dependencies.plannedMaintenanceRepository.observeCancelledForVehicle(vehicle.id),
                        combine(
                            combine(
                                dependencies.todoItemRepository.observeActiveForVehicle(vehicle.id),
                                dependencies.todoItemRepository.observeArchivedForVehicle(vehicle.id),
                            ) { activeTodos, archivedTodos -> activeTodos to archivedTodos },
                            combine(
                                dependencies.partRepository.observeActiveForVehicle(vehicle.id),
                                dependencies.insuranceRepository.observeForVehicle(vehicle.id),
                                dependencies.plannedMaintenanceRepository.observeOpenForVehicle(vehicle.id),
                                dependencies.odometerRepository.observeAllForVehicle(vehicle.id),
                                reminderControls.decisions,
                            ) { parts, insurances, plannedItems, odometerEntries, decisions ->
                                PlanSnapshot(
                                    vehicle = vehicle,
                                    parts = parts,
                                    insurances = insurances,
                                    plannedItems = plannedItems,
                                    presets = presets,
                                    odometerEntries = odometerEntries,
                                ) to decisions
                            },
                        ) { (activeTodos, archivedTodos), (snapshot, decisions) ->
                            snapshot.copy(activeTodos = activeTodos, archivedTodos = archivedTodos) to decisions
                        },
                    ) { cancelledItems, (snapshot, decisions) ->
                        buildPlanUiState(
                            snapshot = snapshot.copy(cancelledItems = cancelledItems),
                            decisions = decisions,
                            today = LocalDate.now(),
                        )
                    }
                }
            }.stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
                initialValue = PlanUiState(),
            )

    /** Tracks which policy the editor dialog is open for (null = closed). */
    fun openInsuranceEditor(insuranceId: Long?) {
        editingInsuranceId.value = insuranceId
    }

    /** Creates a plan, or updates the row [PlanFormInput.id] names — status untouched. */
    fun savePlan(input: PlanFormInput) {
        val state = uiState.value
        val vehicleId = state.vehicle?.id ?: return
        val existingStatus = state.plannedItems.firstOrNull { item -> item.id == input.id }?.status
        viewModelScope.launch {
            val repository = dependencies.plannedMaintenanceRepository
            repository.save(
                PlannedMaintenanceParams(
                    id = input.id,
                    vehicleId = vehicleId,
                    presetId = input.presetId,
                    title = input.title,
                    dueEpochDay = input.dueEpochDay,
                    dueKm = input.dueKm,
                    status = existingStatus ?: PlannedMaintenanceStatus.PLANNED,
                    notes = input.notes,
                ),
            )
        }
    }

    /**
     * «Готово»: the finished plan goes DONE and leaves the tab (done plans
     * are not listed). With [replan] the same works return as a new PLANNED
     * row, due one horizon later — the shift is derived from the fields the
     * entity has (see [replannedDueEpochDay]).
     */
    fun finishPlan(
        id: Long,
        replan: Boolean,
    ) {
        val state = uiState.value
        val vehicleId = state.vehicle?.id
        val source = state.plannedItems.firstOrNull { item -> item.id == id }
        viewModelScope.launch {
            val repository = dependencies.plannedMaintenanceRepository
            repository.setStatus(id, PlannedMaintenanceStatus.DONE)
            if (replan && vehicleId != null && source != null) {
                repository.save(
                    PlannedMaintenanceParams(
                        vehicleId = vehicleId,
                        presetId = source.presetId,
                        title = source.title,
                        dueEpochDay = replannedDueEpochDay(source.dueEpochDay, LocalDate.now().toEpochDay()),
                        dueKm = replannedDueKm(source.dueKm, state.currentOdometerKm),
                        status = PlannedMaintenanceStatus.PLANNED,
                        notes = source.notes,
                    ),
                )
            }
        }
    }

    fun cancelPlan(id: Long) {
        viewModelScope.launch {
            dependencies.plannedMaintenanceRepository.setStatus(id, PlannedMaintenanceStatus.CANCELLED)
        }
    }

    /**
     * Removes a plan row outright ("cancel" keeps the row with CANCELLED
     * status). The calendar event the plan's reminder produced dies with it.
     */
    fun deletePlan(id: Long) {
        viewModelScope.launch {
            dependencies.calendarEventCleanup.deleteEvents("plan:$id:")
            dependencies.plannedMaintenanceRepository.deleteById(id)
        }
    }

    /**
     * Creates a personal to-do, or updates the row [TodoFormInput.id] names —
     * archive state untouched. A new row is stamped with today as its
     * creation day; an edit preserves the original stamp (the row is looked
     * up in the active and archived lists the state already holds).
     */
    fun saveTodo(input: TodoFormInput) {
        val state = uiState.value
        val vehicleId = state.vehicle?.id ?: return
        val createdAtEpochDay =
            if (input.id == 0L) {
                LocalDate.now().toEpochDay()
            } else {
                (state.activeTodos + state.archivedTodos)
                    .firstOrNull { todo -> todo.id == input.id }
                    ?.createdAtEpochDay
                    ?: LocalDate.now().toEpochDay()
            }
        viewModelScope.launch {
            dependencies.todoItemRepository.save(
                TodoItemParams(
                    id = input.id,
                    vehicleId = vehicleId,
                    title = input.title,
                    note = input.note,
                    dueAtEpochDay = input.dueAtEpochDay,
                    remindBeforeMinutes = input.remindBeforeMinutes,
                    createdAtEpochDay = createdAtEpochDay,
                ),
            )
        }
    }

    /**
     * Ticking the checkbox archives the to-do with today as its completion
     * day; unticking (the archive row's checkbox) puts it back on the active
     * list.
     */
    fun setTodoCompleted(
        id: Long,
        done: Boolean,
    ) {
        viewModelScope.launch {
            dependencies.todoItemRepository.setCompletedAt(
                id,
                if (done) LocalDate.now().toEpochDay() else null,
            )
        }
    }

    /** Removes a to-do row outright; its reminder follows — the row leaves the active flow. */
    fun deleteTodo(id: Long) {
        viewModelScope.launch { dependencies.todoItemRepository.deleteById(id) }
    }

    fun savePreset(input: PresetFormInput) {
        viewModelScope.launch {
            dependencies.servicePresetRepository.save(
                ServicePresetParams(
                    id = input.id,
                    name = input.name,
                    contact = input.contact,
                    address = input.address,
                    typicalWork = input.typicalWork,
                    mapsUrl = input.mapsUrl,
                ),
            )
        }
    }

    /**
     * Deletes a preset. Plans referencing it keep their rows and their own
     * title text (presetId is a nullable soft link, not a foreign key).
     */
    fun deletePreset(id: Long) {
        viewModelScope.launch { dependencies.servicePresetRepository.deleteById(id) }
    }

    fun saveInsurance(
        editingId: Long?,
        input: InsuranceFormInput,
    ) {
        val vehicleId = uiState.value.vehicle?.id ?: return
        viewModelScope.launch {
            val repository = dependencies.insuranceRepository
            repository.save(
                InsuranceParams(
                    id = editingId ?: 0L,
                    vehicleId = vehicleId,
                    typeName = input.typeName,
                    insurer = input.insurer,
                    policyNumber = input.policyNumber,
                    startEpochDay = input.startEpochDay,
                    endEpochDay = input.endEpochDay,
                    cost = input.cost,
                    notes = input.notes,
                ),
            )
        }
    }

    fun attachInsuranceFile(
        insuranceId: Long,
        uri: Uri,
    ) {
        viewModelScope.launch {
            val saved =
                dependencies.attachmentSaver.save(
                    uri,
                    insuranceAttachmentPrefix(insuranceId),
                    mimeType = null,
                )
            if (saved == null) {
                attachmentFailures.tryEmit(Unit)
            } else {
                dependencies.attachmentRepository.add(
                    AttachmentParams(
                        ownerType = AttachmentOwnerType.INSURANCE,
                        ownerId = insuranceId,
                        fileName = saved.fileName,
                        mimeType = saved.mimeType,
                        createdAtEpochDay = LocalDate.now().toEpochDay(),
                    ),
                )
            }
        }
    }

    /**
     * Deletes a policy, its attachment rows and their files — nothing is left
     * orphaned in app-private storage — plus the calendar event its expiry
     * reminder produced. The remover defaults to a no-op (tests, previews);
     * the screen wires the real one.
     */
    fun deleteInsurance(id: Long) {
        viewModelScope.launch {
            dependencies.calendarEventCleanup.deleteEvents("insurance:$id:")
            dependencies.attachmentRepository
                .getFor(AttachmentOwnerType.INSURANCE, id)
                .forEach { row -> dependencies.attachmentFileRemover.delete(row.fileName) }
            dependencies.attachmentRepository.deleteForOwner(AttachmentOwnerType.INSURANCE, id)
            dependencies.insuranceRepository.deleteById(id)
        }
    }

    private companion object {
        const val STOP_TIMEOUT_MILLIS = 5_000L
    }
}
