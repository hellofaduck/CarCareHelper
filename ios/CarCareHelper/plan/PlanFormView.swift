import SwiftUI
import Shared

/// A maintenance plan as entered in [PlanFormView]; `id == 0` creates a new
/// row — the Swift mirror of Android's `PlanFormInput`
/// (ui/plan/PlanViewModel.kt:69-76). `status` is not part of the form: save
/// keeps an edited row's status untouched, new rows are born PLANNED.
struct PlanFormInput: Equatable {
    let id: Int64
    let title: String
    let presetId: Int64?
    let dueEpochDay: Int64?
    let dueKm: Int32?
    let notes: String?
}

/// Pure plan-form logic: the DatePicker ⇄ epoch-day conversion and the due-km
/// parse — file-level so tests exercise it without the view.
enum PlanFormLogic {
    /// DatePicker Date → epoch day: days since 1970-01-01 of the Gregorian
    /// day the date falls on — the exact inverse of
    /// `TimelineFormatters.date` (timeline/TimelineTabView.swift:289-301).
    /// The picker value carries a time of day, so the calendar day is
    /// decomposed in the target zone's Gregorian calendar first (a
    /// non-Gregorian user calendar must not reinterpret the Gregorian year),
    /// then rebuilt in Gregorian UTC — kotlinx-datetime defines epoch days
    /// against the UTC day.
    static func epochDay(
        from date: Date,
        calendar: Calendar = .current,
    ) -> Int64? {
        var gregorian = Calendar(identifier: .gregorian)
        gregorian.timeZone = calendar.timeZone
        let components = gregorian.dateComponents([.year, .month, .day], from: date)
        var utc = Calendar(identifier: .gregorian)
        utc.timeZone = TimeZone(secondsFromGMT: 0)!
        return utc.date(from: components).map { Int64($0.timeIntervalSince1970 / 86_400) }
    }

    /// Epoch day → DatePicker Date — the timeline's zone-safe recovery,
    /// shared not duplicated (TimelineFormatters.date).
    static func date(
        fromEpochDay epochDay: Int64,
        calendar: Calendar = .current,
    ) -> Date? {
        TimelineFormatters.date(epochDay, calendar: calendar)
    }

    /// The entered due km: blank means "not set" (nil without being an
    /// error), anything else must parse as Int32 — Android
    /// `PlanFormState.input` (PlanFormDialog.kt:60) with toIntOrNull.
    static func parseDueKm(_ text: String) -> Int32? {
        let trimmed = text.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return nil }
        return Int32(trimmed)
    }
}

/// Editable state of [PlanFormView], hoisted so the view stays dumb — the
/// Swift mirror of Android's `PlanFormState` (PlanFormDialog.kt:36-74).
/// Pure and `Equatable` so the validation is testable without the view; the
/// due date is optional the platform way: a toggle arms the DatePicker, an
/// unarmed date saves nothing (Android: the blank date text field).
struct PlanFormState: Equatable {
    /// The row being edited, or 0 while a new plan is being created.
    let editingId: Int64

    var title = ""
    var selectedPresetId: Int64?
    var hasDueDate = false
    var dueDate: Date?
    var dueKmText = ""
    var notes = ""
    var titleError = false
    var dueKmError = false

    /// Seeds from the row being edited; nil opens the form for a new plan
    /// (Android: `PlanFormState(editing)`).
    init(editing: PlannedMaintenanceEntity?) {
        editingId = editing?.id ?? 0
        guard let editing else { return }
        title = editing.title
        // Boxed KotlinLong? through a local — optional chaining into a boxed
        // number stalls the Swift 6.3 type-checker (iteration-1 lesson).
        let boxedPreset = editing.presetId
        selectedPresetId = boxedPreset.map { $0.int64Value }
        let boxedDay = editing.dueEpochDay
        if let day = boxedDay.map({ $0.int64Value }) {
            dueDate = PlanFormLogic.date(fromEpochDay: day)
            hasDueDate = dueDate != nil
        }
        let boxedKm = editing.dueKm
        if let km = boxedKm.map({ $0.intValue }) {
            dueKmText = String(km)
        }
        notes = editing.notes ?? ""
    }

    /// The entered plan, or nil — with the offending fields flagged — while
    /// it has errors (Android PlanFormState.input): title required, the due
    /// km optional but numeric when present, notes trimmed, blank → nil.
    mutating func validatedInput() -> PlanFormInput? {
        let parsedDueKm = PlanFormLogic.parseDueKm(dueKmText)
        titleError = title.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
        dueKmError = parsedDueKm == nil
            && !dueKmText.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
        if titleError || dueKmError { return nil }
        var dueEpochDay: Int64?
        if hasDueDate, let dueDate {
            dueEpochDay = PlanFormLogic.epochDay(from: dueDate)
        }
        let trimmedNotes = notes.trimmingCharacters(in: .whitespacesAndNewlines)
        return PlanFormInput(
            id: editingId,
            title: title.trimmingCharacters(in: .whitespacesAndNewlines),
            presetId: selectedPresetId,
            dueEpochDay: dueEpochDay,
            dueKm: parsedDueKm,
            notes: trimmedNotes.isEmpty ? nil : trimmedNotes,
        )
    }
}

/// Creates or edits a maintenance plan: title is required, the target is a
/// due date and/or a due odometer value, optionally linked to a service
/// preset — the iOS counterpart of Android's `PlanFormDialog`
/// (ui/plan/PlanFormDialog.kt). Presented as a sheet; Save/Cancel mirror the
/// Android dialog's confirm/dismiss pair.
struct PlanFormView: View {
    @State private var state: PlanFormState
    private let presets: [ServicePresetEntity]
    private let onSave: (PlanFormInput) -> Void
    private let onCancel: () -> Void

    init(
        editing: PlannedMaintenanceEntity?,
        presets: [ServicePresetEntity],
        onSave: @escaping (PlanFormInput) -> Void,
        onCancel: @escaping () -> Void,
    ) {
        _state = State(initialValue: PlanFormState(editing: editing))
        self.presets = presets
        self.onSave = onSave
        self.onCancel = onCancel
    }

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    TextField("plan_field_title", text: $state.title)
                        .onChange(of: state.title) { _, _ in state.titleError = false }
                    if state.titleError {
                        errorCaption("plan_field_title_empty")
                    }
                    presetPicker
                    dueDateToggle
                    if state.hasDueDate {
                        DatePicker(
                            "plan_field_due_date",
                            selection: pickerDateBinding,
                            displayedComponents: .date,
                        )
                        .labelsHidden()
                        .accessibilityLabel(Text("plan_field_due_date"))
                    }
                    TextField("plan_field_due_km", text: $state.dueKmText)
                        // Android KeyboardOptions(Number).
                        .keyboardType(.numberPad)
                        .onChange(of: state.dueKmText) { _, _ in state.dueKmError = false }
                    if state.dueKmError {
                        errorCaption("plan_field_number_invalid")
                    }
                    TextField("plan_field_notes", text: $state.notes)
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
    /// `Text(String)` VERBATIM, so the previous ternary of two literals
    /// (which inferred String) showed the raw catalog key on screen (the
    /// verbatim-Text trap). Internal for the regression test.
    var titleKey: LocalizedStringKey {
        isEditing ? "plan_form_edit_title" : "plan_form_title"
    }

    /// Known presets plus "no preset" (Android PresetPickerField's dropdown
    /// content); the "new preset…" / "edit preset" entries of the Android
    /// picker are the preset editor's flow, which this tab does not have yet.
    private var presetPicker: some View {
        Picker("plan_field_preset", selection: $state.selectedPresetId) {
            Text("plan_preset_none").tag(Int64?.none)
            ForEach(presets, id: \.id) { preset in
                Text(verbatim: preset.name).tag(Int64?.some(preset.id))
            }
        }
    }

    /// Arms/disarms the due date. Turning the toggle on without a stored
    /// date starts at today — a native DatePicker cannot hold "no value",
    /// which is exactly why the toggle exists (Android: the blank field).
    private var dueDateToggle: some View {
        Toggle(
            "plan_field_due_date",
            isOn: Binding(
                get: { state.hasDueDate },
                set: { on in
                    state.hasDueDate = on
                    if on, state.dueDate == nil {
                        state.dueDate = Date()
                    }
                },
            ),
        )
    }

    /// The armed date is never nil (see dueDateToggle), so this binding only
    /// paper-walls the optional for the non-optional DatePicker parameter.
    private var pickerDateBinding: Binding<Date> {
        Binding(
            get: { state.dueDate ?? Date() },
            set: { state.dueDate = $0 },
        )
    }

    /// The Android supportingText error line under the offending field; the
    /// catalog key localizes only through LocalizedStringKey — Text(String)
    /// renders verbatim (the verbatim-Text trap).
    private func errorCaption(_ key: String) -> some View {
        Text(LocalizedStringKey(key))
            .font(.footnote)
            .foregroundStyle(.red)
    }
}
