import SwiftUI
import Shared

/// What the part form starts from (Android `PartFormMode`): a new part, the
/// stored-row editor, and the replacement form that follows «Снять».
enum PartFormMode {
    /// An empty form: install date today, install odometer the current reading.
    case new
    /// The stored row, every field open for editing.
    case edit(PartEntity)
    /// A same-type replacement for [source]: its name, tag and service life
    /// as the template, installed where the source came off (Android
    /// `PartFormMode.Replacement` — the removal stamp is the install point).
    case replacement(
        source: PartEntity,
        installedEpochDay: Int64,
        installedKm: Int32?,
    )
}

/// The editable state of the part form (Android `PartFormState` hoisted into
/// a plain value struct) plus the row identity that survives the save: an
/// edit keeps id/status/operationId (`initial.copy` there; `id == 0` inserts
/// per the `PartRepository` contract), and only a part that already came off
/// shows and saves its removal fields.
struct PartFormInput: Equatable {
    // Row identity (Android: untouched by the form).
    var id: Int64 = 0
    var status: PartStatus = PartStatus.active
    var operationId: KotlinLong?
    var archived = false

    var name = ""
    var tag = ""
    var intervalKmText = ""
    var intervalMonthsText = ""
    var installEpochDay: Int64 = 0
    var installOdometerText = ""
    var isRoutineService = false
    /// Only an already-archived row edits removal fields; one that never got
    /// a date starts at the install date so it can be corrected (Android).
    var removalEpochDay: Int64 = 0
    var removalOdometerText = ""
    var notes = ""
    var showErrors = false

    // MARK: - Validation (Android PartFormState.hasErrors)

    var nameBlank: Bool {
        name.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
    }

    var intervalKmInvalid: Bool { Self.isInvalidPositiveInterval(intervalKmText) }

    var intervalMonthsInvalid: Bool { Self.isInvalidPositiveInterval(intervalMonthsText) }

    var installOdometerInvalid: Bool {
        !installOdometerText.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
            && Self.int32OrNull(installOdometerText) == nil
    }

    var removalOdometerInvalid: Bool {
        !removalOdometerText.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
            && Self.int32OrNull(removalOdometerText) == nil
    }

    var hasErrors: Bool {
        nameBlank || intervalKmInvalid || intervalMonthsInvalid
            || installOdometerInvalid || removalOdometerInvalid
    }

    /// A non-blank interval must parse to a positive number; unparsable text
    /// is NOT flagged — it is silently dropped on save (Android parity:
    /// `isInvalidPositiveInterval` reads `toIntOrNull`, not "is a number").
    static func isInvalidPositiveInterval(_ text: String) -> Bool {
        guard let value = int32OrNull(text) else { return false }
        return value <= 0
    }

    /// Kotlin `String.toIntOrNull` semantics: optional sign + ASCII digits,
    /// value within Int32 — otherwise nil (overflow means "not a number",
    /// exactly like the Android form reading 64-bit text into an Int).
    static func int32OrNull(_ text: String) -> Int32? {
        guard let value = Int(text), (Int64(Int32.min)...Int64(Int32.max)).contains(Int64(value)) else {
            return nil
        }
        return Int32(value)
    }

    // MARK: - Assembly (Android PartFormState.toParams)

    /// The repository params: texts trimmed, blanks become nil, intervals only
    /// survive when positive, and the removal point is passed back only for a
    /// part that is already off the car (an ACTIVE part's removal stays nil).
    func toParams(vehicleId: Int64) -> PartParams {
        PartParams(
            id: id,
            vehicleId: vehicleId,
            name: trimmed(name),
            tag: nilIfBlank(tag),
            installedEpochDay: installEpochDay,
            installedKm: Self.int32OrNull(installOdometerText).map { KotlinInt(int: $0) },
            intervalKm: positiveOrNil(intervalKmText).map { KotlinInt(int: $0) },
            intervalMonths: positiveOrNil(intervalMonthsText).map { KotlinInt(int: $0) },
            status: status,
            operationId: operationId,
            notes: nilIfBlank(notes),
            removedEpochDay: archived ? KotlinLong(longLong: removalEpochDay) : nil,
            removedKm: archived ? Self.int32OrNull(removalOdometerText).map { KotlinInt(int: $0) } : nil,
            isRoutineService: isRoutineService,
        )
    }

    private func trimmed(_ text: String) -> String {
        text.trimmingCharacters(in: .whitespacesAndNewlines)
    }

    private func nilIfBlank(_ text: String) -> String? {
        trimmed(text).isEmpty ? nil : trimmed(text)
    }

    /// Android `toIntOrNull()?.takeIf { it > 0 }`.
    private func positiveOrNil(_ text: String) -> Int32? {
        Self.int32OrNull(text).flatMap { $0 > 0 ? $0 : nil }
    }
}

extension PartFormMode {
    /// The starting field values (Android `PartFormMode.initialParams`).
    func makeInput(todayEpochDay: Int64, defaultOdometerKm: Int32?) -> PartFormInput {
        switch self {
        case .new:
            var input = PartFormInput()
            input.installEpochDay = todayEpochDay
            input.installOdometerText = defaultOdometerKm.map(String.init) ?? ""
            // Removal defaults to the install date; never shown while ACTIVE.
            input.removalEpochDay = todayEpochDay
            return input
        case .edit(let part):
            var input = PartFormInput()
            input.id = part.id
            input.status = part.status
            input.operationId = part.operationId
            input.archived = part.status != PartStatus.active
            input.name = part.name
            // Boxed Kotlin optionals are unwrapped through locals — chaining
            // off them stalls the Swift 6.3 type-checker (iteration-1 lesson).
            let boxedTag = part.tag
            let boxedIntervalKm = part.intervalKm
            let boxedIntervalMonths = part.intervalMonths
            let boxedInstalledKm = part.installedKm
            let boxedRemovedEpochDay = part.removedEpochDay
            let boxedRemovedKm = part.removedKm
            input.tag = boxedTag ?? ""
            input.intervalKmText = boxedIntervalKm.map { String($0.intValue) } ?? ""
            input.intervalMonthsText = boxedIntervalMonths.map { String($0.intValue) } ?? ""
            // 0 is the "date unknown" placeholder of imported rows (Android
            // coerceAtLeast(0)) — the form can correct it but not go negative.
            input.installEpochDay = max(part.installedEpochDay, 0)
            input.installOdometerText = boxedInstalledKm.map { String($0.intValue) } ?? ""
            input.isRoutineService = part.isRoutineService
            input.removalEpochDay = boxedRemovedEpochDay.map { $0.int64Value }
                ?? max(part.installedEpochDay, 0)
            input.removalOdometerText = boxedRemovedKm.map { String($0.intValue) } ?? ""
            let boxedNotes = part.notes
            input.notes = boxedNotes ?? ""
            return input
        case .replacement(let source, let installedEpochDay, let installedKm):
            // Android `asReplacementInstalledAt`: the template is the removed
            // row with the install point moved to the removal stamp — name,
            // tag, service life, notes and the routine flag carry over; the
            // row identity (id, operationId, status, removal history) starts
            // fresh from PartFormInput's defaults, so `toParams` inserts.
            var input = PartFormInput()
            input.name = source.name
            // Boxed Kotlin optionals are unwrapped through locals — chaining
            // off them stalls the Swift 6.3 type-checker (iteration-1 lesson).
            let boxedTag = source.tag
            let boxedIntervalKm = source.intervalKm
            let boxedIntervalMonths = source.intervalMonths
            let boxedNotes = source.notes
            input.tag = boxedTag ?? ""
            input.intervalKmText = boxedIntervalKm.map { String($0.intValue) } ?? ""
            input.intervalMonthsText = boxedIntervalMonths.map { String($0.intValue) } ?? ""
            input.installEpochDay = installedEpochDay
            input.installOdometerText = installedKm.map(String.init) ?? ""
            input.isRoutineService = source.isRoutineService
            input.notes = boxedNotes ?? ""
            // ACTIVE hides the removal section; the default only pre-ages the
            // removal date to the install day should the row be corrected
            // later (same convention as .new above).
            input.removalEpochDay = installedEpochDay
            return input
        }
    }
}

/// Pure state of the «Снять» dialog (Android `PartRemovalDialog`): the
/// removal day and odometer, cross-checked against the part's install point
/// — the removal cannot be dated before the install, and its odometer
/// cannot be below the install reading.
struct PartRemovalInput: Equatable {
    var epochDay: Int64
    var odometerText: String
    var showErrors = false

    init(todayEpochDay: Int64, defaultOdometerKm: Int32?) {
        epochDay = todayEpochDay
        odometerText = defaultOdometerKm.map(String.init) ?? ""
    }

    func isInvalid(for part: PartEntity) -> Bool {
        dateTooEarly(for: part) || odometerBelowInstall(for: part)
    }

    /// 0 is the "date unknown" placeholder of parts imported without a
    /// history — such a part has no install day to be dated after (Android).
    func dateTooEarly(for part: PartEntity) -> Bool {
        guard part.installedEpochDay > 0 else { return false }
        return epochDay < part.installedEpochDay
    }

    /// Unparsable text stands in as "no reading" (`Int32.max` → never below),
    /// mirroring the Android `toIntOrNull() ?: Int.MAX_VALUE` fallback.
    func odometerBelowInstall(for part: PartEntity) -> Bool {
        let boxedInstalledKm = part.installedKm
        guard let installKm = boxedInstalledKm.map({ Int32($0.intValue) }) else { return false }
        let parsed = PartFormInput.int32OrNull(odometerText) ?? Int32.max
        return parsed < installKm
    }

    /// The confirmed odometer; unparsable text removes the reading, exactly
    /// like the Android confirm passing `toIntOrNull()`.
    var odometerKm: Int32? {
        PartFormInput.int32OrNull(odometerText)
    }
}

/// The part sheet in its three shapes — Android `PartFormDialog` as a
/// SwiftUI sheet: a new part needs a name, intervals are optional but
/// positive, an already-archived row also edits its removal date and
/// odometer, and the replacement form (after «Снять») is prefilled from the
/// removed row and can be skipped — that part is already in the archive.
struct PartFormSheet: View {
    let mode: PartFormMode
    let vehicleId: Int64
    let onSave: (PartParams) -> Void
    let onCancel: () -> Void

    @State private var input: PartFormInput

    init(
        mode: PartFormMode,
        vehicleId: Int64,
        defaultOdometerKm: Int32?,
        onSave: @escaping (PartParams) -> Void,
        onCancel: @escaping () -> Void,
    ) {
        self.mode = mode
        self.vehicleId = vehicleId
        self.onSave = onSave
        self.onCancel = onCancel
        _input = State(initialValue: mode.makeInput(
            todayEpochDay: PartsLogic.todayEpochDay(),
            defaultOdometerKm: defaultOdometerKm,
        ))
    }

    /// The nav title per mode as a LocalizedStringKey — SwiftUI renders
    /// `Text(String)` VERBATIM, so the String-typed property this replaced
    /// showed the raw catalog key on screen (the verbatim-Text trap).
    /// Internal for the regression test pinning the key per mode.
    var titleKey: LocalizedStringKey {
        if case PartFormMode.replacement = mode {
            return "part_form_replacement_title"
        }
        if case PartFormMode.edit = mode {
            return "part_form_edit_title"
        }
        return "part_form_title"
    }

    /// The confirm label per mode: a replacement offers «Install» where the
    /// editor says «Save» (Android swaps `action_install` in the same spot).
    var confirmKey: LocalizedStringKey {
        if case PartFormMode.replacement = mode {
            return "action_install"
        }
        return "action_save"
    }

    /// The cancel label per mode: a replacement is skipped, not cancelled
    /// (Android `action_skip`; skipping keeps the removed part archived).
    var cancelKey: LocalizedStringKey {
        if case PartFormMode.replacement = mode {
            return "action_skip"
        }
        return "action_cancel"
    }

    /// Android shows the quiet `part_form_replacement_text` hint above the
    /// fields only in the replacement form.
    private var showsReplacementHint: Bool {
        if case PartFormMode.replacement = mode {
            return true
        }
        return false
    }

    var body: some View {
        NavigationStack {
            Form {
                if showsReplacementHint {
                    replacementHintSection
                }
                nameAndTagSection
                intervalsSection
                installSection
                if input.archived {
                    removalSection
                }
                Section {
                    TextField("field_notes", text: $input.notes, axis: .vertical)
                }
            }
            .navigationTitle(titleKey)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(action: onCancel) {
                        Text(cancelKey)
                    }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button(action: save) {
                        Text(confirmKey)
                    }
                }
            }
        }
    }

    /// The «Optional: the removed part is already in the archive…» note (a
    /// literal is a LocalizedStringKey — the verbatim-Text trap).
    private var replacementHintSection: some View {
        Section {
            Text("part_form_replacement_text")
                .font(.footnote)
                .foregroundStyle(.secondary)
        }
    }

    private func save() {
        if input.hasErrors {
            input.showErrors = true
        } else {
            onSave(input.toParams(vehicleId: vehicleId))
        }
    }

    // MARK: - Fields (Android PartFormFields order)

    private var nameAndTagSection: some View {
        Section {
            TextField("field_part_name", text: $input.name)
            if input.showErrors && input.nameBlank {
                errorLabel("field_part_name_empty")
            }
            HStack(spacing: Theme.cardSpacing) {
                TextField("field_part_tag", text: $input.tag)
                knownTagMenu
            }
        }
    }

    /// The known RU tags (the Swift `PartTagLocalizer` map) as a fill-in menu:
    /// selecting a tag writes its canonical text — the same value the Android
    /// database stores — while the field itself stays free-form like Android.
    private var knownTagMenu: some View {
        Menu {
            ForEach(PartTagLocalizer.knownTagOptions) { option in
                Button(option.display) { input.tag = option.tag }
            }
        } label: {
            Image(systemName: "chevron.down.circle")
                .foregroundStyle(.secondary)
        }
        .accessibilityLabel(Text("field_part_tag"))
    }

    private var intervalsSection: some View {
        Section {
            TextField("field_interval_km", text: $input.intervalKmText)
                .keyboardType(.numberPad)
            if input.showErrors && input.intervalKmInvalid {
                errorLabel("field_interval_positive")
            }
            TextField("field_interval_months", text: $input.intervalMonthsText)
                .keyboardType(.numberPad)
            if input.showErrors && input.intervalMonthsInvalid {
                errorLabel("field_interval_positive")
            }
            Toggle(isOn: $input.isRoutineService) {
                Text("field_part_routine_service")
            }
        }
    }

    private var installSection: some View {
        Section {
            DatePicker(
                "field_install_date",
                selection: Binding(
                    get: { PartsLogic.date(input.installEpochDay) },
                    set: { input.installEpochDay = PartsLogic.epochDay(from: $0) },
                ),
                displayedComponents: [.date],
            )
            TextField("field_install_odometer", text: $input.installOdometerText)
                .keyboardType(.numberPad)
            if input.showErrors && input.installOdometerInvalid {
                errorLabel("field_number_invalid")
            }
        }
    }

    /// When and at what odometer a part that already came off was taken down.
    private var removalSection: some View {
        Section {
            DatePicker(
                "field_removal_date",
                selection: Binding(
                    get: { PartsLogic.date(input.removalEpochDay) },
                    set: { input.removalEpochDay = PartsLogic.epochDay(from: $0) },
                ),
                displayedComponents: [.date],
            )
            TextField("field_removal_odometer", text: $input.removalOdometerText)
                .keyboardType(.numberPad)
            if input.showErrors && input.removalOdometerInvalid {
                errorLabel("field_number_invalid")
            }
        }
    }

    /// A catalog key localizes only through LocalizedStringKey — Text(String)
    /// renders verbatim (the verbatim-Text trap).
    private func errorLabel(_ key: String) -> some View {
        Text(LocalizedStringKey(key))
            .font(.footnote)
            .foregroundStyle(.red)
    }
}

/// The «Снять» confirmation sheet — Android `PartRemovalDialog`: when and at
/// what odometer the part came off, today and the current reading by default.
struct PartRemovalSheet: View {
    let part: PartEntity
    let onConfirm: (_ epochDay: Int64, _ odometerKm: Int32?) -> Void
    let onCancel: () -> Void

    @State private var input: PartRemovalInput

    init(
        part: PartEntity,
        defaultOdometerKm: Int32?,
        onConfirm: @escaping (_ epochDay: Int64, _ odometerKm: Int32?) -> Void,
        onCancel: @escaping () -> Void,
    ) {
        self.part = part
        self.onConfirm = onConfirm
        self.onCancel = onCancel
        _input = State(initialValue: PartRemovalInput(
            todayEpochDay: PartsLogic.todayEpochDay(),
            defaultOdometerKm: defaultOdometerKm,
        ))
    }

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    Text(verbatim: PartsFormatters.format("part_remove_text", part.name))
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                }
                Section {
                    DatePicker(
                        "field_removal_date",
                        selection: Binding(
                            get: { PartsLogic.date(input.epochDay) },
                            set: {
                                input.epochDay = PartsLogic.epochDay(from: $0)
                                input.showErrors = false
                            },
                        ),
                        displayedComponents: [.date],
                    )
                    if input.showErrors && input.dateTooEarly(for: part) {
                        Text("field_removal_before_install")
                            .font(.footnote)
                            .foregroundStyle(.red)
                    }
                    TextField("field_removal_odometer", text: odometerBinding)
                        .keyboardType(.numberPad)
                    if input.showErrors && input.odometerBelowInstall(for: part) {
                        Text("field_removal_below_install")
                            .font(.footnote)
                            .foregroundStyle(.red)
                    }
                }
            }
            .navigationTitle(Text("part_remove_title"))
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(action: onCancel) {
                        Text("action_cancel")
                    }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button(action: confirm) {
                        Text("action_remove_part")
                    }
                }
            }
        }
    }

    /// Editing either field clears the error banner first (Android resets
    /// `showErrors` on every change).
    private var odometerBinding: Binding<String> {
        Binding(
            get: { input.odometerText },
            set: {
                input.odometerText = $0
                input.showErrors = false
            },
        )
    }

    private func confirm() {
        if input.isInvalid(for: part) {
            input.showErrors = true
        } else {
            onConfirm(input.epochDay, input.odometerKm)
        }
    }
}
