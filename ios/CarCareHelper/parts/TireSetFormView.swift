import SwiftUI
import Shared

/// What the tire-set form starts from (Android `TireSetFormMode`): a fresh
/// set that starts in AWAITING, or the stored row with its identity fields
/// and lifecycle open for correction.
enum TireSetFormMode {
    /// An empty form: the saved row lands in storage (status AWAITING) — the
    /// card's «Install» action mounts it and logs the swap.
    case new
    /// The stored row: id, status and lifecycle points survive the save.
    case edit(TireSetEntity)
}

/// The row each mode starts from (Android `TireSetFormMode.initialParams` +
/// `TireSetEntity.toParams`): the save rewrites only the fields the form
/// shows, and with no history the recorded tire_set_events stay as they are.
extension TireSetFormMode {
    func initialParams(vehicleId: Int64) -> TireSetParams {
        switch self {
        case TireSetFormMode.new:
            return TireSetParams(
                id: 0,
                vehicleId: vehicleId,
                brand: "",
                model: nil,
                size: nil,
                season: TireSeason.summer,
                status: TireSetStatus.awaiting,
                installedEpochDay: nil,
                installedKm: nil,
                removedEpochDay: nil,
                removedKm: nil,
                notes: nil,
                history: nil,
            )
        case TireSetFormMode.edit(let tireSet):
            return TireSetParams(
                id: tireSet.id,
                vehicleId: tireSet.vehicleId,
                brand: tireSet.brand,
                model: tireSet.model,
                size: tireSet.size,
                season: tireSet.season,
                status: tireSet.status,
                installedEpochDay: tireSet.installedEpochDay,
                installedKm: tireSet.installedKm,
                removedEpochDay: tireSet.removedEpochDay,
                removedKm: tireSet.removedKm,
                notes: tireSet.notes,
                history: nil,
            )
        }
    }
}

/// The editable state of the tire-set form (Android `TireSetFormState`
/// hoisted into a plain value struct): brand is required, model/size/notes
/// trim to nil, season is a fixed choice. Identity and lifecycle ride along
/// from the initial row on save.
struct TireSetFormInput: Equatable {
    var brand = ""
    var model = ""
    var size = ""
    var season: SeasonChoice = .summer
    var notes = ""
    var showErrors = false

    init(from initial: TireSetParams) {
        brand = initial.brand
        // Boxed Kotlin optionals are unwrapped through locals — chaining off
        // them stalls the Swift 6.3 type-checker (iteration-1 lesson).
        let boxedModel = initial.model
        let boxedSize = initial.size
        let boxedNotes = initial.notes
        model = boxedModel ?? ""
        size = boxedSize ?? ""
        season = SeasonChoice(initial.season)
        notes = boxedNotes ?? ""
    }

    var brandBlank: Bool {
        brand.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
    }

    /// Android `TireSetFormState.toParams`: the initial row's identity,
    /// status and lifecycle points pass through unchanged; texts are trimmed,
    /// blanks become nil.
    func toParams(from initial: TireSetParams) -> TireSetParams {
        let trimmedBrand = brand.trimmingCharacters(in: .whitespacesAndNewlines)
        let trimmedModel = model.trimmingCharacters(in: .whitespacesAndNewlines)
        let trimmedSize = size.trimmingCharacters(in: .whitespacesAndNewlines)
        let trimmedNotes = notes.trimmingCharacters(in: .whitespacesAndNewlines)
        return TireSetParams(
            id: initial.id,
            vehicleId: initial.vehicleId,
            brand: trimmedBrand,
            model: trimmedModel.isEmpty ? nil : trimmedModel,
            size: trimmedSize.isEmpty ? nil : trimmedSize,
            season: season.kotlin,
            status: initial.status,
            installedEpochDay: initial.installedEpochDay,
            installedKm: initial.installedKm,
            removedEpochDay: initial.removedEpochDay,
            removedKm: initial.removedKm,
            notes: trimmedNotes.isEmpty ? nil : trimmedNotes,
            history: nil,
        )
    }
}

/// Pure state of the install confirmation (Android `TireInstallDialog`
/// hoisted): the swap's day and odometer — the odometer baseline is REQUIRED
/// because set mileage is measured from it — plus the fate of the currently
/// installed set (back to storage for a future swap by default, or retired
/// for good; either way its mileage freezes at this swap's odometer).
struct TireInstallInput: Equatable {
    var epochDay: Int64
    var odometerText: String
    var oldSetToStorage = true
    var showErrors = false

    init(todayEpochDay: Int64, defaultOdometerKm: Int32?) {
        epochDay = todayEpochDay
        odometerText = defaultOdometerKm.map(String.init) ?? ""
    }

    /// The confirmed odometer; unparsable text blocks the confirm, exactly
    /// like the Android dialog (`km == null` → error) — the mileage baseline
    /// must be a number.
    var odometerKm: Int32? {
        PartFormInput.int32OrNull(odometerText)
    }
}

/// The tire-set form in both shapes — Android `TireSetFormDialog` as a
/// SwiftUI sheet: brand and season are required, model/size/notes trim to
/// nil, and a save keeps the edited set's status and lifecycle untouched.
struct TireSetFormSheet: View {
    let mode: TireSetFormMode
    let vehicleId: Int64
    let onSave: (TireSetParams) -> Void
    let onCancel: () -> Void

    private let initialParams: TireSetParams
    @State private var input: TireSetFormInput

    init(
        mode: TireSetFormMode,
        vehicleId: Int64,
        onSave: @escaping (TireSetParams) -> Void,
        onCancel: @escaping () -> Void,
    ) {
        self.mode = mode
        self.vehicleId = vehicleId
        self.onSave = onSave
        self.onCancel = onCancel
        let initial = mode.initialParams(vehicleId: vehicleId)
        initialParams = initial
        _input = State(initialValue: TireSetFormInput(from: initial))
    }

    /// The nav title per mode as a LocalizedStringKey — SwiftUI renders
    /// `Text(String)` VERBATIM, so a String-typed property would show the raw
    /// catalog key on screen (the verbatim-Text trap). Internal for the
    /// regression test pinning the key per mode.
    var titleKey: LocalizedStringKey {
        if case TireSetFormMode.edit = mode {
            return "tire_form_edit_title"
        }
        return "tire_form_title"
    }

    var body: some View {
        NavigationStack {
            Form {
                fieldsSection
            }
            .navigationTitle(titleKey)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(action: onCancel) {
                        Text("action_cancel")
                    }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button(action: save) {
                        Text("action_save")
                    }
                }
            }
        }
    }

    /// Android TireSetFormFields order: brand (required), model, size,
    /// season, notes.
    private var fieldsSection: some View {
        Section {
            TextField("field_tire_brand", text: brandBinding)
            if input.showErrors && input.brandBlank {
                Text("field_tire_brand_empty")
                    .font(.footnote)
                    .foregroundStyle(.red)
            }
            TextField("field_tire_model", text: $input.model)
            TextField("field_tire_size", text: $input.size)
            Picker("field_tire_season", selection: $input.season) {
                ForEach(SeasonChoice.allCases) { choice in
                    Text(LocalizedStringKey(choice.labelKey))
                        .tag(choice)
                }
            }
            TextField("field_notes", text: $input.notes, axis: .vertical)
        }
    }

    /// Typing clears the brand error first (Android resets showBrandError on
    /// every change).
    private var brandBinding: Binding<String> {
        Binding(
            get: { input.brand },
            set: {
                input.brand = $0
                input.showErrors = false
            },
        )
    }

    private func save() {
        if input.brandBlank {
            input.showErrors = true
        } else {
            onSave(input.toParams(from: initialParams))
        }
    }
}

/// The install confirmation sheet — Android `TireInstallDialog`: date
/// defaults to today and odometer to the current reading; the odometer
/// baseline is required. When another set is currently installed, the user
/// also chooses its fate — back to storage (default) or retired for good.
struct TireInstallSheet: View {
    let tireSetName: String
    let defaultOdometerKm: Int32?
    let currentInstalledSetName: String?
    let onConfirm: (_ epochDay: Int64, _ odometerKm: Int32, _ oldSetToStorage: Bool) -> Void
    let onCancel: () -> Void

    @State private var input: TireInstallInput

    init(
        tireSetName: String,
        defaultOdometerKm: Int32?,
        currentInstalledSetName: String?,
        onConfirm: @escaping (_ epochDay: Int64, _ odometerKm: Int32, _ oldSetToStorage: Bool) -> Void,
        onCancel: @escaping () -> Void,
    ) {
        self.tireSetName = tireSetName
        self.defaultOdometerKm = defaultOdometerKm
        self.currentInstalledSetName = currentInstalledSetName
        self.onConfirm = onConfirm
        self.onCancel = onCancel
        _input = State(initialValue: TireInstallInput(
            todayEpochDay: PartsLogic.todayEpochDay(),
            defaultOdometerKm: defaultOdometerKm,
        ))
    }

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    Text(verbatim: PartsFormatters.format("tire_install_text", tireSetName))
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                    DatePicker(
                        "field_install_date",
                        selection: Binding(
                            get: { PartsLogic.date(input.epochDay) },
                            set: {
                                input.epochDay = PartsLogic.epochDay(from: $0)
                                input.showErrors = false
                            },
                        ),
                        displayedComponents: [.date],
                    )
                    TextField("field_odometer_km", text: odometerBinding)
                        .keyboardType(.numberPad)
                    if input.showErrors && input.odometerKm == nil {
                        Text("field_number_invalid")
                            .font(.footnote)
                            .foregroundStyle(.red)
                    }
                }
                if currentInstalledSetName != nil {
                    oldSetSection
                }
            }
            .navigationTitle(Text("tire_install_title"))
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(action: onCancel) {
                        Text("action_cancel")
                    }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button(action: confirm) {
                        Text("action_confirm")
                    }
                }
            }
        }
    }

    /// The «Old set … — what to do?» choice (Android radio buttons): back to
    /// storage for a future swap, or retired for good. Inline picker renders
    /// as the familiar radio-style rows.
    private var oldSetSection: some View {
        Section {
            Text(verbatim: PartsFormatters.format("tire_install_old_set_label", currentInstalledSetName ?? ""))
                .font(.footnote)
                .foregroundStyle(.secondary)
            Picker(selection: $input.oldSetToStorage) {
                Text("tire_install_old_store").tag(true)
                Text("tire_install_old_retire").tag(false)
            } label: {
                EmptyView()
            }
            .pickerStyle(.inline)
            .labelsHidden()
        }
    }

    /// Editing either field clears the error banner first (Android resets
    /// odometerError on every change).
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
        guard let km = input.odometerKm else {
            input.showErrors = true
            return
        }
        onConfirm(input.epochDay, km, input.oldSetToStorage)
    }
}

/// The retire confirmation sheet — Android `TireRetireDialog`: retiring is
/// final in the lifecycle state machine.
struct TireRetireSheet: View {
    let tireSetName: String
    let onConfirm: () -> Void
    let onCancel: () -> Void

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    Text(verbatim: PartsFormatters.format("tire_retire_text", tireSetName))
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                }
            }
            .navigationTitle(Text("tire_retire_title"))
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(action: onCancel) {
                        Text("action_cancel")
                    }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button(action: onConfirm) {
                        Text("action_retire")
                    }
                }
            }
        }
    }
}

/// Display formatting for the tire section: catalog-driven text on top of
/// `PartsFormatters`/`TimelineFormatters` — nothing duplicated.
enum TireSetFormatters {
    /// INSTALLED/AWAITING/RETIRED — the lifecycle chip label of a tire card.
    static func statusText(_ status: TireSetStatus) -> String {
        if status == TireSetStatus.installed {
            return TimelineFormatters.localizedLabel("tire_status_installed")
        }
        if status == TireSetStatus.awaiting {
            return TimelineFormatters.localizedLabel("tire_status_awaiting")
        }
        return TimelineFormatters.localizedLabel("tire_status_retired")
    }

    /// The chip tint by lifecycle: on the car → accent, in storage → orange,
    /// written off → gray (Android's container-color intent, one hue each).
    static func statusColor(_ status: TireSetStatus) -> Color {
        if status == TireSetStatus.installed {
            return .accentColor
        }
        if status == TireSetStatus.awaiting {
            return .orange
        }
        return .gray
    }
}
