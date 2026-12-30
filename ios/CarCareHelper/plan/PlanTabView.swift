import SwiftUI
import Shared

/// The Plan tab: the selected car's OPEN maintenance plans with their
/// due-status chips, the plan mutations (add/edit form, «Done» with the
/// replan ask, cancel, delete), the hidden section of the plans cancel
/// kept, the personal to-do list with its archive (issue #39), the
/// insurance policies, the «Time to change the oil» proposal
/// card and the «To calendar» hand-off (CalendarHandoff: the system event
/// editor prefilled with the plan's due day — Android's ACTION_INSERT
/// counterpart) — the iOS counterpart of Android's PlanScreen (ui/plan/
/// PlanScreen.kt). The reminders block stays out of scope for now.
struct PlanTabView: View {
    /// One-time seed: the manual-DI container is a process-wide singleton
    /// injected from RootView (carcare-conventions — no DI framework).
    @State private var model: PlanViewModel
    /// Which plan the form is open for: 0 = creating (Room ids start at 1,
    /// so 0 targets no row), >0 = editing that row — Android
    /// PlanDialogState.planFormTarget semantics, hoisted to view state.
    @State private var formTarget: PlanFormTarget?
    /// Which insurance policy the form is open for: 0 = creating, >0 =
    /// editing that row — Android PlanDialogState.editingInsuranceId
    /// semantics, hoisted to view state.
    @State private var insuranceFormTarget: InsuranceFormTarget?
    /// Which to-do the item form is open for: 0 = creating, >0 = editing
    /// that row (issue #39) — the plan form's target semantics mirrored.
    @State private var todoFormTarget: TodoFormTarget?
    /// The to-do awaiting the delete confirmation (the cancelled-plans
    /// deleteTarget idiom, for the task archive rows).
    @State private var todoDeleteTarget: Int64?
    /// The task archive opens on request only — the collapsed-section idiom
    /// of the cancelled plans (PartsTabView's archive is the precedent).
    @State private var archivedTodosExpanded = false
    /// The open plan awaiting the replan-or-remove ask («Done»).
    @State private var doneTarget: Int64?
    /// The plan awaiting the delete confirmation (Android deletingPlanId).
    @State private var deleteTarget: Int64?
    /// The hidden cancelled section opens on request only; a collapsed list
    /// keeps the open plans in view (Android HiddenReminders:
    /// rememberSaveable(false); PartsTabView's archive is the iOS precedent).
    @State private var cancelledExpanded = false
    /// The calendar hand-off could not proceed (access denied, no writable
    /// default calendar, no scene to present from) — the plan_no_calendar_app
    /// fallback alert, mirroring Android's toast (PlanDialogs.kt:323-326).
    @State private var calendarFallbackPresented = false

    init(dependencies: AppDependencies, selection: VehicleSelectionStore) {
        _model = State(initialValue: PlanViewModel(dependencies: dependencies, selection: selection))
    }

    var body: some View {
        NavigationStack {
            content
                // The Android PlanScreen's own TopAppBar key (PlanScreen.kt:68,
                // R.string.plan_title) — not the tab_ bar key.
                .navigationTitle(Text("plan_title"))
        }
        .onAppear { model.start() }
        .onDisappear { model.stop() }
    }

    @ViewBuilder
    private var content: some View {
        if model.initialLoading {
            // First frame while the vehicles stream has not answered yet.
            ProgressView()
                .frame(maxWidth: .infinity, maxHeight: .infinity)
        } else if model.selectedVehicle == nil {
            // Android PlanScreen.kt:80-93 — a quiet centered line, no artwork.
            Text("plan_need_vehicle")
                .font(.body)
                .foregroundStyle(.secondary)
                .multilineTextAlignment(.center)
                .padding(24)
                .frame(maxWidth: .infinity, maxHeight: .infinity)
        } else if model.cards.isEmpty, model.cancelledRows.isEmpty, model.insurances.isEmpty,
                  model.activeTodos.isEmpty, model.archivedTodos.isEmpty {
            // The car exists but has nothing at all — Android's plans-section
            // empty hint (plan_no_plans + plan_no_plans_hint). With at least
            // one policy present the sections render with their own hints,
            // like Android's always-sections layout (PlanScreen.kt:263-319).
            ContentUnavailableView(
                "plan_no_plans",
                systemImage: "calendar",
                description: Text("plan_no_plans_hint"),
            )
        } else {
            plansList
        }
    }

    private var plansList: some View {
        List {
            Section {
                vehiclePicker
                if let line = model.selectedVehicle?.makeModelLine() {
                    // Quiet "make · model" line, only under a CUSTOM name —
                    // same rule as the timeline/parts headers (Kotlin
                    // VehicleEntity.makeModelLine shares the logic).
                    Text(verbatim: line)
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                }
            }
            todosSection
            plansSection
            cancelledSection
            insurancesSection
        }
        .sheet(item: $formTarget) { target in
            PlanFormView(
                editing: target.id == 0
                    ? nil
                    : model.cards.first(where: { $0.entity.id == target.id })?.entity,
                presets: model.presets,
                onSave: { input in
                    // Close first, then save — Android PlanFormCallbacks.onSave
                    // (PlanDialogs.kt:55-58).
                    formTarget = nil
                    model.savePlan(input)
                },
                onCancel: { formTarget = nil },
            )
        }
        .sheet(item: $insuranceFormTarget) { target in
            InsuranceFormView(
                editing: target.id == 0
                    ? nil
                    : model.insurances.first(where: { $0.id == target.id }),
                onSave: { input in
                    // Close first, then save — the plan form's Android
                    // callback contract (PlanDialogs.kt:55-58).
                    insuranceFormTarget = nil
                    model.saveInsurance(input)
                },
                onCancel: { insuranceFormTarget = nil },
                onDelete: target.id == 0 ? nil : {
                    // Delete inside the editor, confirmed in the form (the
                    // Android InsuranceFormActions.onDelete flow, PlanDialogs
                    // .kt:203-211): close, then remove.
                    insuranceFormTarget = nil
                    model.deleteInsurance(id: target.id)
                },
            )
        }
        .sheet(item: $todoFormTarget) { target in
            TodoFormView(
                editing: target.id == 0
                    ? nil
                    : model.activeTodos.first(where: { $0.id == target.id }),
                onSave: { input in
                    // Close first, then save — the plan form's Android
                    // callback contract (PlanDialogs.kt:55-58).
                    todoFormTarget = nil
                    model.saveTodo(input)
                },
                onCancel: { todoFormTarget = nil },
            )
        }
        .alert(
            Text("delete_confirm_title"),
            isPresented: Binding(
                get: { todoDeleteTarget != nil },
                set: { if !$0 { todoDeleteTarget = nil } },
            ),
            presenting: todoDeleteTarget,
        ) { id in
            // The archive-row delete asks like the cancelled-plans one; the
            // catalog has no to-do-specific warning line, so the title-only
            // alert carries the ask (Delete? — Delete/Cancel).
            Button("action_delete", role: .destructive) {
                todoDeleteTarget = nil
                model.deleteTodo(id: id)
            }
            Button("action_cancel", role: .cancel) { todoDeleteTarget = nil }
        }
        .alert(
            Text("delete_confirm_title"),
            isPresented: Binding(
                get: { deleteTarget != nil },
                set: { if !$0 { deleteTarget = nil } },
            ),
            presenting: deleteTarget,
        ) { id in
            Button("action_delete", role: .destructive) {
                deleteTarget = nil
                model.deletePlan(id: id)
            }
            Button("action_cancel", role: .cancel) { deleteTarget = nil }
        } message: { _ in
            // The same warning text for every plan delete (Android
            // PlanTabDialogs → DeleteConfirmDialog, PlanDialogs.kt:100-109).
            Text("delete_confirm_text_plan")
        }
        .confirmationDialog(
            Text("plan_done_title"),
            isPresented: Binding(
                get: { doneTarget != nil },
                set: { if !$0 { doneTarget = nil } },
            ),
            titleVisibility: .visible,
            presenting: doneTarget,
        ) { id in
            // Android PlanDoneDialog: replan the same works for the same
            // horizon, or just remove them from the plans — the row goes
            // DONE either way; cancel keeps the plan exactly as it was.
            Button("plan_done_replan") {
                doneTarget = nil
                model.finishPlan(id: id, replan: true)
            }
            Button("plan_done_delete", role: .destructive) {
                doneTarget = nil
                model.finishPlan(id: id, replan: false)
            }
            Button("action_cancel", role: .cancel) { doneTarget = nil }
        } message: { id in
            Text(verbatim: PartsFormatters.format("plan_done_text", planTitle(id)))
        }
        .alert(
            "plan_no_calendar_app",
            isPresented: $calendarFallbackPresented,
        ) {
            // No actions: the system supplies the default OK button,
            // localized by the OS — the same shape as the maps hand-off
            // fallback (ServicesTabView; Android shows a plain
            // plan_no_calendar_app Toast there, PlanDialogs.kt:323-326).
        }
    }

    /// The personal to-do list of the selected car (issue #39): placed after
    /// the reminders block and before the plans block on Android — the
    /// reminders block is not on iOS yet, so the section lands directly
    /// above the plans one. Rows show only the title and a checkbox (the
    /// note and the dates live in the item form), the header carries the
    /// Add affordance, the completed rows collapse into the task archive.
    @ViewBuilder
    private var todosSection: some View {
        Section {
            ForEach(model.activeTodos, id: \.id) { todo in
                todoRow(todo)
            }
        } header: {
            // The plans header's SectionHeader idiom — title plus the add
            // affordance.
            HStack {
                Text("plan_section_todos")
                Spacer()
                Button("plan_add_todo") { openTodoForm(0) }
            }
            .font(.footnote)
            .foregroundStyle(.secondary)
            .textCase(nil) // keep the locale's own casing, no ALL CAPS
        }
        // The task archive below the active rows, only when non-empty — the
        // cancelled-plans collapsed-section idiom (DisclosureGroup on view
        // state; PartsTabView's archive is the precedent).
        if !model.archivedTodos.isEmpty {
            Section {
                DisclosureGroup(isExpanded: $archivedTodosExpanded) {
                    ForEach(model.archivedTodos, id: \.id) { todo in
                        archivedTodoRow(todo)
                    }
                } label: {
                    Text("todo_archive_title")
                }
            }
        }
    }

    /// One active to-do row: the leading checkbox completes (archive) the
    /// item, tapping the row opens the item form — the list never previews
    /// the note or the date (issue #39's deliberately plain rows).
    private func todoRow(_ todo: TodoItemEntity) -> some View {
        HStack(spacing: Theme.cardSpacing) {
            Button {
                model.setTodoCompleted(id: todo.id, completed: true)
            } label: {
                Image(systemName: "circle")
                    .foregroundStyle(.secondary)
            }
            .buttonStyle(.borderless)
            Text(verbatim: todo.title)
                .multilineTextAlignment(.leading)
            Spacer(minLength: 0)
        }
        .contentShape(Rectangle())
        .onTapGesture { openTodoForm(todo.id) }
    }

    /// One archived to-do: checked toggle (tap restores the item back to the
    /// active rows), muted title, delete via the swipe — the cancelled-plans
    /// row shape.
    private func archivedTodoRow(_ todo: TodoItemEntity) -> some View {
        HStack(spacing: Theme.cardSpacing) {
            Button {
                model.setTodoCompleted(id: todo.id, completed: false)
            } label: {
                Image(systemName: "checkmark.circle.fill")
            }
            .buttonStyle(.borderless)
            Text(verbatim: todo.title)
                .foregroundStyle(.secondary)
                .multilineTextAlignment(.leading)
            Spacer(minLength: 0)
        }
        .swipeActions(edge: .trailing, allowsFullSwipe: false) {
            Button(role: .destructive) {
                todoDeleteTarget = todo.id
            } label: {
                Label("action_delete", systemImage: "trash")
            }
        }
    }

    @ViewBuilder
    private var plansSection: some View {
        Section {
            // The «Time to change the oil» proposal leads the plans section
            // while it is due and not put off (Android OilPlanProposalSlot,
            // PlanScreen.kt:258-262 — the dismissal itself lives in the
            // card's @AppStorage; the model only supplies the evaluation).
            if let proposal = model.oilProposal {
                OilProposalCard(proposal: proposal) {
                    model.createOilPlan(from: proposal)
                }
                // The Android card sits on secondaryContainer — the quiet
                // accent tint is the established iOS translation (the other
                // rows keep the plain background).
                .listRowBackground(Color.accentColor.opacity(0.08))
            }
            if model.cards.isEmpty {
                // Cancelled rows still hang around below: the plans section
                // shows the Android EmptyHintCard (PlanScreen.kt:263-269)
                // instead of the cards.
                emptyPlansHint
            } else {
                ForEach(model.cards) { card in
                    planRow(card)
                }
            }
        } header: {
            // Android SectionHeader(title, actionText, onAction) — the plans
            // header carries the tab's add affordance (PlanScreen.kt:251-256).
            HStack {
                Text("plan_section_plans")
                Spacer()
                Button("plan_add_plan") { openForm(0) }
            }
            .font(.footnote)
            .foregroundStyle(.secondary)
            .textCase(nil) // keep the locale's own casing, no ALL CAPS
        }
    }

    /// The insurance policies of the selected car (Android PlanScreen.kt:
    /// 297-319): the section after the cancelled plans, its rows open the
    /// editor, the header carries the tab's add affordance.
    @ViewBuilder
    private var insurancesSection: some View {
        Section {
            if model.insurances.isEmpty {
                emptyInsurancesHint
            } else {
                ForEach(model.insurances, id: \.id) { insurance in
                    InsuranceRowView(entity: insurance, todayEpochDay: PartsLogic.todayEpochDay())
                        .contentShape(Rectangle())
                        .onTapGesture { openInsuranceForm(insurance.id) }
                }
            }
        } header: {
            // Android SectionHeader over the insurance section
            // (PlanScreen.kt:298-304).
            HStack {
                Text("plan_section_insurances")
                Spacer()
                Button("plan_add_insurance") { openInsuranceForm(0) }
            }
            .font(.footnote)
            .foregroundStyle(.secondary)
            .textCase(nil)
        }
    }

    private var emptyInsurancesHint: some View {
        VStack(spacing: Theme.cardSpacing) {
            Text("plan_no_insurances")
                .font(.headline)
            Text("plan_no_insurances_hint")
                .font(.subheadline)
                .foregroundStyle(.secondary)
                .multilineTextAlignment(.center)
        }
        .frame(maxWidth: .infinity)
        .padding(.vertical, 24)
        .listRowBackground(Color.clear)
    }

    @ViewBuilder
    private var cancelledSection: some View {
        if !model.cancelledRows.isEmpty {
            Section {
                DisclosureGroup(isExpanded: $cancelledExpanded) {
                    ForEach(model.cancelledRows) { row in
                        CancelledPlanRowView(row: row)
                            .swipeActions(edge: .trailing, allowsFullSwipe: false) {
                                Button(role: .destructive) {
                                    deleteTarget = row.entity.id
                                } label: {
                                    Label("plan_delete_cd", systemImage: "trash")
                                }
                            }
                    }
                } label: {
                    Text(verbatim: PartsFormatters.format(
                        "plan_cancelled_title",
                        model.cancelledRows.count,
                    ))
                }
            }
        }
    }

    /// One open plan row: the card display plus the status buttons of the
    /// Android PlannedItemCard — Done, «To calendar» (date-gated) and Cancel
    /// in the row, delete via the swipe (Android keeps delete apart from the
    /// status buttons on purpose, PlanListItems.kt:199-201: cancel keeps the
    /// row, delete discards it), tapping the card edits it.
    private func planRow(_ card: PlanCard) -> some View {
        // Boxed Kotlin optionals through locals — chaining `x?.int64Value`
        // off a KotlinLong? stalls the Swift type-checker (the established
        // bridge pattern, PlanLogic.cards).
        let boxedDay = card.entity.dueEpochDay
        let dueEpochDay = boxedDay.map { $0.int64Value }
        let boxedKm = card.entity.dueKm
        let dueKm = boxedKm.map { Int32($0.intValue) }
        let boxedPresetId = card.entity.presetId
        let presetId = boxedPresetId.map { $0.int64Value }
        return VStack(alignment: .leading, spacing: Theme.cardSpacing) {
            PlanCardRow(card: card)
                .contentShape(Rectangle())
                .onTapGesture { openForm(card.entity.id) }
            HStack(spacing: Theme.cardSpacing) {
                Button("plan_action_done") { doneTarget = card.entity.id }
                    .font(.subheadline)
                // «To calendar» only with a due date — Android's gating
                // (PlanListItems.kt:296-300). The hand-off opens the SYSTEM
                // event editor prefilled with the due day (CalendarHandoff);
                // when it cannot proceed the fallback alert shows.
                if let dueEpochDay {
                    Button("plan_action_to_calendar") {
                        CalendarHandoff.runHandoff(
                            draft: CalendarHandoff.eventDraft(
                                title: card.entity.title,
                                dueEpochDay: dueEpochDay,
                                preset: presetFor(presetId),
                                dueKm: dueKm,
                                notes: card.entity.notes,
                            ),
                            onUnavailable: { calendarFallbackPresented = true },
                        )
                    }
                    .font(.subheadline)
                }
                Button("action_cancel") { model.cancelPlan(id: card.entity.id) }
                    .font(.subheadline)
            }
            .buttonStyle(.borderless)
        }
        .swipeActions(edge: .trailing, allowsFullSwipe: false) {
            Button(role: .destructive) {
                deleteTarget = card.entity.id
            } label: {
                Label("plan_delete_cd", systemImage: "trash")
            }
        }
    }

    /// The plan's linked service preset, for the hand-off's notes assembly —
    /// Android launchCalendarForItem resolves the id against the same
    /// observed presets list (PlanDialogs.kt:300).
    private func presetFor(_ id: Int64?) -> ServicePresetEntity? {
        guard let id else { return nil }
        return model.presets.first { $0.id == id }
    }

    private var emptyPlansHint: some View {
        VStack(spacing: Theme.cardSpacing) {
            Text("plan_no_plans")
                .font(.headline)
            Text("plan_no_plans_hint")
                .font(.subheadline)
                .foregroundStyle(.secondary)
                .multilineTextAlignment(.center)
        }
        .frame(maxWidth: .infinity)
        .padding(.vertical, 24)
        .listRowBackground(Color.clear)
    }

    private var vehiclePicker: some View {
        HStack(spacing: Theme.cardSpacing) {
            Image(systemName: "calendar")
                .foregroundStyle(.secondary)
            Picker(
                "",
                selection: Binding(
                    get: { model.selectedVehicleId },
                    set: { newValue in
                        if let id = newValue { model.selectVehicle(id) }
                    },
                ),
            ) {
                ForEach(model.vehicles, id: \.id) { vehicle in
                    Text(verbatim: vehicle.displayName)
                        .tag(vehicle.id as Int64?)
                }
            }
            .pickerStyle(.menu)
            .labelsHidden()
            .accessibilityLabel(Text(verbatim: model.selectedVehicle?.displayName ?? ""))
        }
        .accessibilityElement(children: .contain)
    }

    /// Opens the plan form: 0 creates a new plan, otherwise the row must
    /// still be there — a row that vanished meanwhile opens nothing (Android
    /// PlanEditorDialog, PlanDialogs.kt:146-147).
    private func openForm(_ id: Int64) {
        guard id == 0 || model.cards.contains(where: { $0.entity.id == id }) else { return }
        formTarget = PlanFormTarget(id: id)
    }

    /// Opens the insurance form: 0 creates a new policy, otherwise the row
    /// must still be there — the plan form's vanished-row rule mirrored
    /// (Android InsuranceEditorSection, PlanDialogs.kt:180-193).
    private func openInsuranceForm(_ id: Int64) {
        guard id == 0 || model.insurances.contains(where: { $0.id == id }) else { return }
        insuranceFormTarget = InsuranceFormTarget(id: id)
    }

    /// Opens the to-do item form: 0 creates a new to-do, otherwise the row
    /// must still be there — the plan form's vanished-row rule mirrored.
    private func openTodoForm(_ id: Int64) {
        guard id == 0 || model.activeTodos.contains(where: { $0.id == id }) else { return }
        todoFormTarget = TodoFormTarget(id: id)
    }

    /// The plan's title for the done dialog's message; the dialog dies with
    /// its target, so a vanished row simply never shows a name.
    private func planTitle(_ id: Int64) -> String {
        model.cards.first(where: { $0.entity.id == id })?.entity.title ?? ""
    }
}

/// Which plan the form sheet is open for — the Identifiable wrapper around
/// the Android planFormTarget id (0 = creating).
private struct PlanFormTarget: Identifiable {
    let id: Int64
}

/// Which insurance policy the form sheet is open for — the Identifiable
/// wrapper around the Android editingInsuranceId (0 = creating).
private struct InsuranceFormTarget: Identifiable {
    let id: Int64
}

/// Which to-do the item form sheet is open for (issue #39) — the Identifiable
/// wrapper around the to-do id (0 = creating).
private struct TodoFormTarget: Identifiable {
    let id: Int64
}

/// One policy row in the insurance section: the display name (kind or custom
/// label), the "insurer · number · until <date>" line and the days-until-
/// expiry badge — Android `InsuranceListItem` (PlanListItems.kt:312-343).
/// Tapping edits (the tab wires the gesture), exactly like the plan rows.
struct InsuranceRowView: View {
    let entity: InsuranceEntity
    /// Read per render: the badge tightens as days pass even while the
    /// policy row itself is unchanged (Android InsuranceDaysBadge doc).
    let todayEpochDay: Int64

    var body: some View {
        HStack(spacing: Theme.cardSpacing) {
            VStack(alignment: .leading, spacing: 2) {
                Text(verbatim: InsuranceDisplay.displayName(entity))
                Text(verbatim: InsuranceDisplay.detailsLine(entity))
                    .font(.footnote)
                    .foregroundStyle(.secondary)
                    .lineLimit(2)
            }
            Spacer(minLength: Theme.cardSpacing)
            badge
        }
        .accessibilityElement(children: .combine)
    }

    /// The tinted days chip of Android InsuranceDaysBadge — expired reads
    /// «Overdue» like a worn-out part, the live count keeps the days format.
    private var badge: some View {
        let urgency = InsuranceDisplay.urgency(
            endEpochDay: entity.endEpochDay,
            todayEpochDay: todayEpochDay,
        )
        return Group {
            if InsuranceDisplay.isOverdueBadge(
                endEpochDay: entity.endEpochDay,
                todayEpochDay: todayEpochDay,
            ) {
                chipLabel(TimelineFormatters.localizedLabel("plan_wear_overdue"), urgency)
            } else {
                chipLabel(PlanFormatters.daysLeftText(
                    InsuranceDisplay.daysLeft(
                        endEpochDay: entity.endEpochDay,
                        todayEpochDay: todayEpochDay,
                    )
                ), urgency)
            }
        }
    }

    private func chipLabel(_ text: String, _ urgency: InsuranceUrgency) -> some View {
        Text(verbatim: text)
            .font(.caption2.weight(.semibold))
            .lineLimit(1)
            .padding(.horizontal, 6)
            .padding(.vertical, 2)
            .background(Capsule().fill(urgency.tint.opacity(urgency == .calm ? 0.12 : 0.15)))
            .foregroundStyle(urgency.tint)
    }
}

/// One planned maintenance item: title + status chip, the due line, the
/// days-left countdown and the notes — Android PlannedItemCard's display
/// half (PlanListItems.kt:207-278). The action buttons live in the tab's
/// row wrapper, so this view stays a dumb display of one card.
struct PlanCardRow: View {
    let card: PlanCard

    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            HStack(spacing: 8) {
                Text(verbatim: card.entity.title)
                if let badge = card.badge {
                    // StatusBadge/WearBadge look: the tinted chip on the
                    // trailing edge of the title line.
                    Text(verbatim: TimelineFormatters.localizedLabel(badge.labelKey))
                        .font(.caption2.weight(.semibold))
                        .lineLimit(1)
                        .padding(.horizontal, 6)
                        .padding(.vertical, 2)
                        .background(
                            Capsule().fill(
                                badge.isError
                                    ? Color.red.opacity(0.15)
                                    : Color.accentColor.opacity(0.15),
                            ),
                        )
                        .foregroundStyle(badge.isError ? Color.red : Color.accentColor)
                }
            }
            if let due = PlanFormatters.dueLineText(card.dueLine) {
                Text(verbatim: due)
                    .font(.footnote)
                    .foregroundStyle(.secondary)
            }
            if let daysLeft = card.daysLeft {
                Text(verbatim: PlanFormatters.daysLeftText(daysLeft))
                    .font(.footnote)
                    .foregroundStyle(.secondary)
            }
            if let notes = PlanLogic.displayNotes(card.entity.notes) {
                Text(verbatim: notes)
                    .font(.footnote)
                    .foregroundStyle(.secondary)
            }
        }
        .accessibilityElement(children: .combine)
    }
}

/// One cancelled plan in the hidden section: only the identifying lines, in
/// muted colors — Android never lists cancelled rows (cancel just removes
/// the card from the open list), so iOS shows what the plan was, without
/// live status: no badge, no countdown (PlanLogic.cancelledRows).
struct CancelledPlanRowView: View {
    let row: CancelledPlanRow

    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            Text(verbatim: row.entity.title)
                .foregroundStyle(.secondary)
            if let due = PlanFormatters.dueLineText(row.dueLine) {
                Text(verbatim: due)
                    .font(.footnote)
                    .foregroundStyle(.secondary)
            }
            if let notes = PlanLogic.displayNotes(row.entity.notes) {
                Text(verbatim: notes)
                    .font(.footnote)
                    .foregroundStyle(.secondary)
            }
        }
        .accessibilityElement(children: .combine)
    }
}

/// Display formatting for the plan screen: catalog-driven text assembly on
/// top of the established timeline/parts helpers (dates reuse the timeline's
/// zone-safe day formatting, numbers the parts' grouping — nothing new).
enum PlanFormatters {
    /// "Days left: 12" — the same key the Android days badge reads
    /// (PlanBadges.kt:111); a plain %ld format, no plural variants.
    static func daysLeftText(_ days: Int64) -> String {
        PartsFormatters.format("plan_days_left", days)
    }

    /// "due 05.04.2026" — plan_due_on_date takes the formatted date string.
    static func dueOnDate(_ epochDay: Int64) -> String {
        PartsFormatters.format("plan_due_on_date", TimelineFormatters.dayText(epochDay))
    }

    /// "due at 150 000 km" — the key carries the "km" unit itself, so only
    /// the grouped NUMBER is passed (Android passes formatNumber(km) too,
    /// PlanListItems.kt:182).
    static func dueAtKm(_ km: Int32) -> String {
        PartsFormatters.format("plan_due_at_km", PartsFormatters.groupedNumber(Int64(km)))
    }

    /// The due line text any plan row shows: "due <date>", "due at <km>" or
    /// both joined by " · " (Android reminderSubtitle, PlanListItems.kt:
    /// 175-186); nil when the plan has neither a date nor a due km.
    static func dueLineText(_ dueLine: PlanDueLine) -> String? {
        switch dueLine {
        case .date(let day):
            return dueOnDate(day)
        case .kilometers(let km):
            return dueAtKm(km)
        case let .dateAndKilometers(day, km):
            return "\(dueOnDate(day)) · \(dueAtKm(km))"
        case .none:
            return nil
        }
    }
}
