import SwiftUI
import Shared

/// A personal to-do as entered in [TodoFormView]; `id == 0` creates a new
/// row — the Swift mirror of the Android to-do form input (issue #39, the
/// Plan tab's simple task list). `createdAtEpochDay` is not part of the
/// form: save derives it (today for a new row, the loaded row's day for an
/// edit — PlanViewModel.saveTodo), the same rule the plan form applies to
/// its status.
struct TodoFormInput: Equatable {
    let id: Int64
    let title: String
    let note: String?
    let dueAtEpochDay: Int64?
    /// Advance reminder in minutes before the due moment; nil = off.
    let remindBeforeMinutes: Int32?
}

/// The fixed reminder-lead options of the to-do form (issue #39): no
/// reminder, or one of the five fixed leads before the due moment. A closed
/// enum — not a free minutes field — so the labels are catalog keys shared
/// verbatim with the Android picker (`todo_remind_*`) and the mapping is
/// table-testable (PlanBadge.labelKey precedent).
enum TodoReminderLead: CaseIterable, Equatable, Hashable {
    case off
    case h12
    case d1
    case d2
    case d3
    case d7

    /// The lead in minutes before the due moment; nil = no reminder
    /// (`TodoItemParams.remindBeforeMinutes`).
    var minutes: Int32? {
        switch self {
        case .off: return nil
        case .h12: return 720
        case .d1: return 1440
        case .d2: return 2880
        case .d3: return 4320
        case .d7: return 10080
        }
    }

    /// The catalog key carrying the localized label, shared with the Android
    /// picker options.
    var labelKey: String {
        switch self {
        case .off: return "todo_remind_off"
        case .h12: return "todo_remind_12h"
        case .d1: return "todo_remind_1d"
        case .d2: return "todo_remind_2d"
        case .d3: return "todo_remind_3d"
        case .d7: return "todo_remind_7d"
        }
    }

    /// The lead for a stored minutes value; anything outside the fixed set
    /// (and nil itself) reads as «No reminder» — the form only ever writes
    /// set members, so a stray value can only come from a foreign row.
    init(minutes: Int32?) {
        self = TodoReminderLead.allCases.first { $0.minutes == minutes } ?? .off
    }
}

/// Editable state of [TodoFormView], hoisted so the view stays dumb — the
/// same shape as `PlanFormState` (PlanFormView.swift): pure and `Equatable`
/// so the validation is testable without the view; the due date is optional
/// the platform way (a toggle arms the DatePicker, an unarmed date saves
/// nothing) and the reminder lead exists only while the date is armed —
/// clearing the date resets the lead to off.
struct TodoFormState: Equatable {
    /// The row being edited, or 0 while a new to-do is being created.
    let editingId: Int64

    var title = ""
    var note = ""
    var hasDueDate = false
    var dueDate: Date?
    var reminderLead = TodoReminderLead.off
    var titleError = false

    /// Seeds from the row being edited; nil opens the form for a new to-do.
    init(editing: TodoItemEntity?) {
        editingId = editing?.id ?? 0
        guard let editing else { return }
        title = editing.title
        note = editing.note ?? ""
        // Boxed KotlinLong?/KotlinInt? through locals — optional chaining
        // into a boxed number stalls the Swift 6.3 type-checker (the
        // established bridge pattern, PlanFormState.init).
        let boxedDay = editing.dueAtEpochDay
        if let day = boxedDay.map({ $0.int64Value }) {
            dueDate = PlanFormLogic.date(fromEpochDay: day)
            hasDueDate = dueDate != nil
        }
        let boxedMinutes = editing.remindBeforeMinutes
        reminderLead = TodoReminderLead(
            minutes: boxedMinutes.map { Int32($0.intValue) },
        )
    }

    /// The entered to-do, or nil — with the offending field flagged — while
    /// it has errors (the PlanFormState.input contract): title required and
    /// trimmed, note trimmed (blank → nil), the due day converted only while
    /// the date toggle is armed. The reminder lead passes through as picked;
    /// the picker is shown only while a date is set, so a dateless to-do
    /// always carries `.off` here.
    mutating func validatedInput() -> TodoFormInput? {
        titleError = title.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
        if titleError { return nil }
        var dueAtEpochDay: Int64?
        if hasDueDate, let dueDate {
            dueAtEpochDay = PlanFormLogic.epochDay(from: dueDate)
        }
        let lead = hasDueDate ? reminderLead : .off
        let trimmedNote = note.trimmingCharacters(in: .whitespacesAndNewlines)
        return TodoFormInput(
            id: editingId,
            title: title.trimmingCharacters(in: .whitespacesAndNewlines),
            note: trimmedNote.isEmpty ? nil : trimmedNote,
            dueAtEpochDay: dueAtEpochDay,
            remindBeforeMinutes: lead.minutes,
        )
    }
}

/// Creates or edits a personal to-do of the Plan tab (issue #39): title is
/// required, the note is the item's body (in edit mode the form doubles as
/// the note view — the list never shows it), an optional due date arms the
/// fixed reminder-lead picker. Presented as a sheet, mirroring
/// `PlanFormView` (Save/Cancel toolbar pair, sheet dismiss contract).
struct TodoFormView: View {
    @State private var state: TodoFormState
    private let onSave: (TodoFormInput) -> Void
    private let onCancel: () -> Void

    init(
        editing: TodoItemEntity?,
        onSave: @escaping (TodoFormInput) -> Void,
        onCancel: @escaping () -> Void,
    ) {
        _state = State(initialValue: TodoFormState(editing: editing))
        self.onSave = onSave
        self.onCancel = onCancel
    }

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    TextField("todo_field_title", text: $state.title)
                        .onChange(of: state.title) { _, _ in state.titleError = false }
                    if state.titleError {
                        errorCaption("todo_field_title")
                    }
                    TextField("todo_field_note", text: $state.note, axis: .vertical)
                    dueDateToggle
                    if state.hasDueDate {
                        DatePicker(
                            "todo_field_due_date",
                            selection: pickerDateBinding,
                            displayedComponents: .date,
                        )
                        .labelsHidden()
                        .accessibilityLabel(Text("todo_field_due_date"))
                        remindBeforePicker
                    }
                }
            }
            .navigationTitle(titleKey)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("action_cancel", action: onCancel)
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button("action_save") {
                        if let input = state.validatedInput() {
                            onSave(input)
                        }
                    }
                }
            }
        }
    }

    private var isEditing: Bool { state.editingId != 0 }

    /// The nav title per mode as a LocalizedStringKey — SwiftUI renders
    /// `Text(String)` VERBATIM, so a ternary of two literals must be typed
    /// as LocalizedStringKey (the verbatim-Text trap, PlanFormView.titleKey).
    var titleKey: LocalizedStringKey {
        isEditing ? "todo_form_title_edit" : "todo_form_title_new"
    }

    /// Arms/disarms the due date. Turning the toggle on without a stored
    /// date starts at today — a native DatePicker cannot hold "no value",
    /// which is exactly why the toggle exists (PlanFormView.dueDateToggle).
    /// Disarming clears the lead with the date: without a due moment there
    /// is nothing to remind before.
    private var dueDateToggle: some View {
        Toggle(
            "todo_field_due_date",
            isOn: Binding(
                get: { state.hasDueDate },
                set: { on in
                    state.hasDueDate = on
                    if on, state.dueDate == nil {
                        state.dueDate = Date()
                    }
                    if !on {
                        state.reminderLead = .off
                    }
                },
            ),
        )
    }

    /// The fixed lead options — visible only while a due date is set (the
    /// lead measures distance to that moment); labels resolve through
    /// LocalizedStringKey because the catalog keys are runtime strings
    /// (verbatim-Text trap).
    private var remindBeforePicker: some View {
        Picker("todo_field_remind_before", selection: $state.reminderLead) {
            ForEach(TodoReminderLead.allCases, id: \.self) { lead in
                Text(LocalizedStringKey(lead.labelKey)).tag(lead)
            }
        }
    }

    /// The armed date is never nil (see dueDateToggle), so this binding only
    /// paper-walls the optional for the non-optional DatePicker parameter
    /// (PlanFormView.pickerDateBinding).
    private var pickerDateBinding: Binding<Date> {
        Binding(
            get: { state.dueDate ?? Date() },
            set: { state.dueDate = $0 },
        )
    }

    /// The Android supportingText error line under the offending field; the
    /// title key doubles as the hint because the catalog carries no separate
    /// «title required» line for to-dos (PlanFormView.errorCaption shape).
    private func errorCaption(_ key: String) -> some View {
        Text(LocalizedStringKey(key))
            .font(.footnote)
            .foregroundStyle(.red)
    }
}
