package com.carcarehelper.app.ui.plan

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.carcarehelper.app.CarCareApp
import com.carcarehelper.app.R
import com.carcarehelper.app.data.db.entity.PlannedMaintenanceEntity
import com.carcarehelper.app.notifications.ReminderNotifier
import com.carcarehelper.app.notifications.SharedPrefsReminderDecisionStore
import com.carcarehelper.app.notifications.rememberCalendarEventCleanup
import com.carcarehelper.app.ui.profile.AttachmentFileRemover
import com.carcarehelper.app.ui.profile.rememberFileAttachmentSaver
import java.io.File

/**
 * Plan tab: reminders (worn parts, expiring policies, due plans), maintenance
 * plans with a calendar hand-off, service presets and insurance policies.
 *
 * [dependencies] defaults to the app's [com.carcarehelper.app.AppContainer];
 * tests and previews inject their own bundle.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PlanScreen(
    modifier: Modifier = Modifier,
    dependencies: PlanDependencies = rememberDefaultPlanDependencies(),
) {
    val planViewModel = rememberPlanViewModel(dependencies)
    val state = planViewModel.uiState.collectAsStateWithLifecycle().value
    val insuranceAttachments = planViewModel.insuranceAttachments.collectAsStateWithLifecycle().value
    val context = LocalContext.current
    val notificationGate = rememberNotificationPermissionGate()

    LaunchedEffect(planViewModel) {
        planViewModel.attachmentFailures.collect {
            Toast.makeText(context, R.string.attachment_save_failed, Toast.LENGTH_SHORT).show()
        }
    }

    val dialogs = rememberSaveable(saver = PlanDialogState.Saver) { PlanDialogState() }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        topBar = {
            TopAppBar(title = { Text(stringResource(R.string.plan_title)) })
        },
    ) { innerPadding ->
        when {
            state.initialLoading -> {
                Box(
                    modifier = Modifier.fillMaxSize().padding(innerPadding),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator()
                }
            }
            state.vehicle == null -> {
                Box(
                    modifier = Modifier.fillMaxSize().padding(innerPadding),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = stringResource(R.string.plan_need_vehicle),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(24.dp),
                    )
                }
            }
            else -> {
                PlanContent(
                    state = state,
                    actions = planActions(state, planViewModel, notificationGate, context, dialogs),
                    notificationsOff = notificationGate.state,
                    oilProposalDeps = dependencies.oilProposal,
                    modifier = Modifier.fillMaxSize().padding(innerPadding),
                )
            }
        }
    }

    PlanTabDialogs(
        state = state,
        dialogs = dialogs,
        viewModel = planViewModel,
        insuranceAttachments = insuranceAttachments,
        notificationGate = notificationGate,
    )
}

/**
 * Actions the Plan tab content can trigger. TooManyFunctions is suppressed on
 * purpose: this is a flat routing table — one method per user affordance;
 * grouping them would only move the names around.
 */
@Suppress("TooManyFunctions")
internal interface PlanActions {
    fun onAddPlan()

    /** Opens the plan form on an existing row. */
    fun onEditPlan(id: Long) = Unit

    fun onMarkPlanDone(id: Long)

    fun onCancelPlan(id: Long)

    fun onDeletePlan(id: Long)

    /** Opens the to-do form for a new personal task. */
    fun onAddTodo()

    /** Opens the to-do form on an existing row (its note lives inside). */
    fun onEditTodo(id: Long) = Unit

    /** Archives a to-do (completed today); the row moves to the archive. */
    fun onCompleteTodo(id: Long) = Unit

    /** Puts an archived to-do back on the active list. */
    fun onUnarchiveTodo(id: Long) = Unit

    /** Removes an archived to-do outright. */
    fun onDeleteTodo(id: Long) = Unit

    fun onAddInsurance()

    fun onEditInsurance(id: Long)

    fun onToCalendar(item: PlannedMaintenanceEntity)

    /** Starts the in-context request for the notification permission. */
    fun onEnableNotifications()

    /** Opens this app's page in system settings (the route once asking is declined). */
    fun onOpenAppSettings()

    /** What the reminder cards can trigger; the default does nothing. */
    val reminder: ReminderActions
        get() = ReminderActions.NONE
}

@Composable
private fun rememberPlanViewModel(dependencies: PlanDependencies): PlanViewModel =
    viewModel(
        factory =
            remember(dependencies) {
                viewModelFactory {
                    initializer { PlanViewModel(dependencies) }
                }
            },
    )

@Composable
private fun rememberDefaultPlanDependencies(): PlanDependencies {
    val context = LocalContext.current.applicationContext
    val container = appContainer()
    val attachmentSaver = rememberFileAttachmentSaver()
    val calendarEventCleanup = rememberCalendarEventCleanup()
    return remember(container, attachmentSaver, calendarEventCleanup) {
        PlanDependencies(
            vehicleRepository = container.vehicleRepository,
            selectionStore = container.vehicleSelectionStore,
            partRepository = container.partRepository,
            odometerRepository = container.odometerRepository,
            insuranceRepository = container.insuranceRepository,
            plannedMaintenanceRepository = container.plannedMaintenanceRepository,
            todoItemRepository = container.todoItemRepository,
            servicePresetRepository = container.servicePresetRepository,
            attachmentRepository = container.attachmentRepository,
            attachmentSaver = attachmentSaver,
            attachmentFileRemover =
                AttachmentFileRemover { fileName -> File(context.filesDir, fileName).delete() },
            calendarEventCleanup = calendarEventCleanup,
            decisionStore = SharedPrefsReminderDecisionStore(context),
            cancelReminderNotification = { reminder ->
                ReminderNotifier.cancel(context, ReminderNotifier.reminderNotificationId(reminder))
            },
            oilProposal =
                OilPlanProposalDependencies(
                    vehicleRepository = container.vehicleRepository,
                    selectionStore = container.vehicleSelectionStore,
                    oilRepository = container.oilRepository,
                    odometerRepository = container.odometerRepository,
                    dismissalStore = container.oilProposalDismissalStore,
                ),
        )
    }
}

@Composable
internal fun PlanContent(
    state: PlanUiState,
    actions: PlanActions,
    notificationsOff: NotificationsOffState? = null,
    oilProposalDeps: OilPlanProposalDependencies? = null,
    modifier: Modifier = Modifier,
) {
    val insuranceById = remember(state.insurances) { state.insurances.associateBy { it.id } }
    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // Until notifications are allowed nothing below ever reaches the user,
        // so the offer to turn them on leads the section.
        notificationsOff?.let { notificationsOff ->
            item(key = NOTIFICATIONS_OFF_KEY) {
                NotificationsOffCard(
                    showSettingsLink = notificationsOff.showSettingsLink,
                    onEnable = actions::onEnableNotifications,
                    onOpenSettings = actions::onOpenAppSettings,
                )
            }
        }
        // Reminders: worn parts and expiring policies from the reminder engine.
        item(key = REMINDERS_HEADER_KEY) {
            SectionHeader(title = stringResource(R.string.plan_section_reminders))
        }
        if (state.reminders.isEmpty() && state.planReminders.isEmpty()) {
            item(key = ALL_OK_KEY) { AllUnderControlCard() }
        } else {
            items(items = state.reminders, key = { reminder -> reminder.key }) { reminder ->
                val insurance = insuranceIdOf(reminder)?.let { insuranceById[it] }
                ReminderCard(
                    reminder = reminder,
                    insuranceDisplayName = insurance?.let { insuranceDisplayName(it) },
                    actions =
                        ReminderCardActions(
                            onOpen = { actions.reminder.onOpen(reminder) },
                            onSnooze = { actions.reminder.onSnooze(reminder) },
                            onDismiss = { actions.reminder.onDismiss(reminder) },
                        ),
                )
            }
            // Plan reminder cards: the plans the engine would notify about —
            // overdue first, then by how close the due point is; tapping edits.
            items(items = state.planReminders, key = { card -> "plan-reminder-${card.planId}" }) { card ->
                PlanReminderCard(card = card, onOpen = { actions.onEditPlan(card.planId) })
            }
        }
        if (state.hiddenReminders.isNotEmpty()) {
            item(key = HIDDEN_KEY) {
                HiddenReminders(
                    reminders = state.hiddenReminders,
                    insuranceDisplayName = { reminder ->
                        insuranceIdOf(reminder)?.let { insuranceById[it] }?.let { insuranceDisplayName(it) }
                    },
                    onRestore = actions.reminder::onRestore,
                )
            }
        }
        // Personal to-dos (issue #39) — see [todoSection].
        todoSection(state = state, actions = actions)
        // Maintenance plans.
        item(key = PLANS_HEADER_KEY) {
            SectionHeader(
                title = stringResource(R.string.plan_section_plans),
                actionText = stringResource(R.string.plan_add_plan),
                onAction = actions::onAddPlan,
            )
        }
        // The «Пора менять масло» proposal leads the plans section while it is
        // due and not put off (see OilPlanProposalCard).
        oilProposalDeps?.let { deps ->
            item(key = OIL_PROPOSAL_KEY) { OilPlanProposalSlot(deps) }
        }
        if (state.plannedItems.isEmpty()) {
            item(key = NO_PLANS_KEY) {
                EmptyHintCard(
                    title = stringResource(R.string.plan_no_plans),
                    hint = stringResource(R.string.plan_no_plans_hint),
                )
            }
        } else {
            items(items = state.plannedItems, key = { item -> "plan-${item.id}" }) { item ->
                PlannedItemCard(
                    item = item,
                    actions =
                        PlannedItemActions(
                            onMarkDone = { actions.onMarkPlanDone(item.id) },
                            onCancel = { actions.onCancelPlan(item.id) },
                            onToCalendar = { actions.onToCalendar(item) },
                            onDelete = { actions.onDeletePlan(item.id) },
                            onEdit = { actions.onEditPlan(item.id) },
                        ),
                    currentOdometerKm = state.currentOdometerKm,
                )
            }
        }
        // The plans the user cancelled: a collapsed section between the plans
        // and the insurances — cancel keeps the row reachable (and deletable)
        // instead of discarding it silently.
        if (state.cancelledItems.isNotEmpty()) {
            item(key = CANCELLED_PLANS_KEY) {
                CancelledPlansSection(
                    items = state.cancelledItems,
                    onDelete = actions::onDeletePlan,
                )
            }
        }
        // Insurance policies.
        item(key = INSURANCES_HEADER_KEY) {
            SectionHeader(
                title = stringResource(R.string.plan_section_insurances),
                actionText = stringResource(R.string.plan_add_insurance),
                onAction = actions::onAddInsurance,
            )
        }
        if (state.insurances.isEmpty()) {
            item(key = NO_INSURANCES_KEY) {
                EmptyHintCard(
                    title = stringResource(R.string.plan_no_insurances),
                    hint = stringResource(R.string.plan_no_insurances_hint),
                )
            }
        } else {
            items(items = state.insurances, key = { insurance -> "insurance-${insurance.id}" }) { insurance ->
                InsuranceListItem(
                    insurance = insurance,
                    onClick = { actions.onEditInsurance(insurance.id) },
                )
            }
        }
    }
}

/**
 * The personal to-dos block (issue #39): header with its add action, the
 * active rows and the collapsed archive. No empty hint by design — the
 * header is always visible; with no active tasks there are simply no rows.
 */
private fun LazyListScope.todoSection(
    state: PlanUiState,
    actions: PlanActions,
) {
    item(key = TODO_HEADER_KEY) {
        SectionHeader(
            title = stringResource(R.string.plan_section_todos),
            actionText = stringResource(R.string.plan_add_todo),
            onAction = actions::onAddTodo,
        )
    }
    items(items = state.activeTodos, key = { todo -> "todo-${todo.id}" }) { todo ->
        TodoRow(
            item = todo,
            onToggle = { actions.onCompleteTodo(todo.id) },
            onOpen = { actions.onEditTodo(todo.id) },
        )
    }
    // The completed to-dos, behind a collapsed header — completing keeps the
    // row reachable (and unarchivable/deletable) instead of discarding it
    // silently.
    if (state.archivedTodos.isNotEmpty()) {
        item(key = TODO_ARCHIVE_KEY) {
            TodoArchiveSection(
                items = state.archivedTodos,
                onUnarchive = actions::onUnarchiveTodo,
                onDelete = actions::onDeleteTodo,
            )
        }
    }
}

@Composable
private fun appContainer() = (LocalContext.current.applicationContext as CarCareApp).container

private const val NOTIFICATIONS_OFF_KEY = "notifications-off"

private const val REMINDERS_HEADER_KEY = "reminders-header"

private const val ALL_OK_KEY = "all-ok"

private const val HIDDEN_KEY = "hidden-reminders"

private const val TODO_HEADER_KEY = "todos-header"

private const val TODO_ARCHIVE_KEY = "todo-archive"

private const val PLANS_HEADER_KEY = "plans-header"

private const val OIL_PROPOSAL_KEY = "oil-proposal"

private const val NO_PLANS_KEY = "no-plans"

private const val CANCELLED_PLANS_KEY = "cancelled-plans"

private const val INSURANCES_HEADER_KEY = "insurances-header"

private const val NO_INSURANCES_KEY = "no-insurances"
