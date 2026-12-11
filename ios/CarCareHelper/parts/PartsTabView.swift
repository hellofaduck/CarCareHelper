import SwiftUI
import Shared

/// The Parts tab: wear cards for the parts on the car, the collapsed archive
/// of the ones that came off, then the tire sets with their install/store/
/// retire lifecycle — the iOS counterpart of Android's PartsScreen, on live
/// Room data. Mutations (add/edit/reset wear/remove/delete, tire form/
/// install/retire) go through the shared `PartRepository`/`TireSetRepository`;
/// the live streams refresh the cards.
struct PartsTabView: View {
    /// One-time seed: the manual-DI container is a process-wide singleton
    /// injected from RootView (carcare-conventions — no DI framework).
    @State private var model: PartsViewModel
    /// The archive opens on request only; a collapsed list of retired parts
    /// keeps the active ones in view (Android: rememberSaveable(false)).
    @State private var archiveExpanded = false
    /// The same toggle for the «Списанная резина» block (Android:
    /// retiredExpanded).
    @State private var retiredExpanded = false
    /// The one open sheet: the part form (new/edit/replacement) or the
    /// removal dialog (Android: PartsDialogState, collapsed into a single
    /// item-based sheet).
    @State private var partSheet: PartSheet?
    /// The open tire sheet: the set form (new/edit) or the install/retire
    /// confirmations (Android: TireDialogs, folded into item-based sheets).
    @State private var tireSheet: TireSheet?
    /// The archive row waiting for the delete confirmation (Android:
    /// deletingPartId + DeleteConfirmDialog).
    @State private var deletingPart: PartEntity?

    init(dependencies: AppDependencies, selection: VehicleSelectionStore) {
        _model = State(initialValue: PartsViewModel(dependencies: dependencies, selection: selection))
    }

    var body: some View {
        NavigationStack {
            content
                .navigationTitle(Text("parts_title"))
                .toolbar {
                    if model.selectedVehicle != nil {
                        ToolbarItem(placement: .topBarTrailing) {
                            Button {
                                partSheet = .addPart
                            } label: {
                                Image(systemName: "plus")
                            }
                            .accessibilityLabel(Text("action_add_part"))
                        }
                    }
                }
        }
        .onAppear { model.start() }
        .onDisappear { model.stop() }
        .sheet(item: $partSheet) { sheet in
            switch sheet {
            case PartSheet.addPart:
                PartFormSheet(
                    mode: .new,
                    vehicleId: model.selectedVehicleId ?? 0,
                    defaultOdometerKm: model.latestOdometerKm,
                    onSave: { params in
                        partSheet = nil
                        model.savePart(params)
                    },
                    onCancel: { partSheet = nil },
                )
            case PartSheet.editPart(let part):
                PartFormSheet(
                    mode: .edit(part),
                    vehicleId: part.vehicleId,
                    defaultOdometerKm: model.latestOdometerKm,
                    onSave: { params in
                        partSheet = nil
                        model.savePart(params)
                    },
                    onCancel: { partSheet = nil },
                )
            case PartSheet.removePart(let part):
                PartRemovalSheet(
                    part: part,
                    defaultOdometerKm: model.latestOdometerKm,
                    onConfirm: { epochDay, odometerKm in
                        model.removePart(id: part.id, epochDay: epochDay, odometerKm: odometerKm)
                        // Android offerReplacementFor: the replacement form
                        // follows at the removal point. One direct A→B item
                        // swap — parking nil in between can drop the next
                        // sheet while the removal sheet is still animating out.
                        partSheet = .replacePart(
                            source: part,
                            installedEpochDay: epochDay,
                            installedKm: odometerKm,
                        )
                    },
                    onCancel: { partSheet = nil },
                )
            case PartSheet.replacePart(let source, let installedEpochDay, let installedKm):
                PartFormSheet(
                    mode: .replacement(
                        source: source,
                        installedEpochDay: installedEpochDay,
                        installedKm: installedKm,
                    ),
                    vehicleId: source.vehicleId,
                    defaultOdometerKm: model.latestOdometerKm,
                    onSave: { params in
                        partSheet = nil
                        model.savePart(params)
                    },
                    onCancel: { partSheet = nil },
                )
            }
        }
        .sheet(item: $tireSheet) { sheet in
            switch sheet {
            case TireSheet.add:
                TireSetFormSheet(
                    mode: .new,
                    vehicleId: model.selectedVehicleId ?? 0,
                    onSave: { params in
                        tireSheet = nil
                        model.saveTireSet(params)
                    },
                    onCancel: { tireSheet = nil },
                )
            case TireSheet.edit(let tireSet):
                TireSetFormSheet(
                    mode: .edit(tireSet),
                    vehicleId: tireSet.vehicleId,
                    onSave: { params in
                        tireSheet = nil
                        model.saveTireSet(params)
                    },
                    onCancel: { tireSheet = nil },
                )
            case TireSheet.install(let target):
                let setName = TireSetLogic.displayName(target.entity)
                TireInstallSheet(
                    tireSetName: setName,
                    defaultOdometerKm: model.latestOdometerKm,
                    currentInstalledSetName: model.tireSets
                        .first {
                            $0.entity.status == TireSetStatus.installed && $0.entity.id != target.entity.id
                        }
                        .map { TireSetLogic.displayName($0.entity) },
                    onConfirm: { epochDay, odometerKm, oldSetToStorage in
                        tireSheet = nil
                        model.installTireSet(
                            setId: target.entity.id,
                            epochDay: epochDay,
                            odometerKm: odometerKm,
                            operationTitle: PartsFormatters.format("tire_service_title", setName),
                            oldSetToStorage: oldSetToStorage,
                        )
                    },
                    onCancel: { tireSheet = nil },
                )
            case TireSheet.retire(let target):
                TireRetireSheet(
                    tireSetName: TireSetLogic.displayName(target.entity),
                    onConfirm: {
                        tireSheet = nil
                        model.retireTireSet(setId: target.entity.id)
                    },
                    onCancel: { tireSheet = nil },
                )
            }
        }
        .alert(
            "delete_confirm_title",
            isPresented: Binding(
                get: { deletingPart != nil },
                set: { if !$0 { deletingPart = nil } },
            ),
            presenting: deletingPart,
        ) { _ in
            Button("action_delete", role: .destructive) {
                if let part = deletingPart {
                    model.deletePart(id: part.id)
                }
                deletingPart = nil
            }
            Button("action_cancel", role: .cancel) {
                deletingPart = nil
            }
        } message: { _ in
            Text("delete_confirm_text_part")
        }
    }

    @ViewBuilder
    private var content: some View {
        if model.initialLoading {
            // First frame while the vehicles stream has not answered yet.
            ProgressView()
                .frame(maxWidth: .infinity, maxHeight: .infinity)
        } else if model.selectedVehicle == nil {
            // Android NoVehicleHint: a quiet centered line, no big artwork.
            Text("parts_no_vehicle_text")
                .font(.body)
                .foregroundStyle(.secondary)
                .multilineTextAlignment(.center)
                .padding(24)
                .frame(maxWidth: .infinity, maxHeight: .infinity)
        } else if model.activeParts.isEmpty, model.archivedParts.isEmpty,
                  model.tireSets.isEmpty, model.retiredTires.isEmpty {
            // The car exists but has neither parts nor tire sets at all.
            ContentUnavailableView(
                "parts_list_empty_title",
                systemImage: "wrench.and.screwdriver",
                description: Text("parts_list_empty_text"),
            )
        } else {
            partsList
        }
    }

    private var partsList: some View {
        List {
            Section {
                vehiclePicker
                if let line = model.selectedVehicle?.makeModelLine() {
                    // Quiet "make · model" line, only under a CUSTOM name —
                    // same rule as the timeline header (Kotlin
                    // VehicleEntity.makeModelLine shares the logic).
                    Text(verbatim: line)
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                }
            }
            if model.activeParts.isEmpty {
                // Archive-only vehicle: the same hint Android shows inside
                // the empty consumables section (SectionEmptyHint).
                Section {
                    VStack(spacing: Theme.cardSpacing) {
                        Text("parts_list_empty_title")
                            .font(.headline)
                        Text("parts_list_empty_text")
                            .font(.subheadline)
                            .foregroundStyle(.secondary)
                            .multilineTextAlignment(.center)
                    }
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 24)
                    .listRowBackground(Color.clear)
                }
            } else {
                Section {
                    ForEach(model.activeParts) { part in
                        ActivePartCard(
                            part: part,
                            onEdit: { partSheet = .editPart(part.entity) },
                            onResetWear: { model.resetPartWear(id: part.entity.id) },
                            onRemove: { partSheet = .removePart(part.entity) },
                        )
                    }
                }
            }
            if !model.archivedParts.isEmpty {
                archiveSection
            }
            tireSection
        }
    }

    private var vehiclePicker: some View {
        HStack(spacing: Theme.cardSpacing) {
            Image(systemName: "wrench.and.screwdriver")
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

    private var archiveSection: some View {
        Section {
            DisclosureGroup(isExpanded: $archiveExpanded) {
                ForEach(model.archivedParts) { part in
                    ArchivedPartCard(
                        part: part,
                        onEdit: { partSheet = .editPart(part.entity) },
                        onDelete: { deletingPart = part.entity },
                    )
                }
            } label: {
                Text(verbatim: PartsFormatters.archiveTitle(count: model.archivedParts.count))
            }
        }
    }

    /// The tire sets at the Android position — below the parts archive:
    /// section header with its own add action (Android SectionHeader), the
    /// sets on the car or in storage, then the collapsed «Списанная резина»
    /// block (Android RetiredHeader + retiredItems).
    private var tireSection: some View {
        Section {
            if model.tireSets.isEmpty, model.retiredTires.isEmpty {
                VStack(spacing: Theme.cardSpacing) {
                    Text("tires_list_empty_title")
                        .font(.headline)
                    Text("tires_list_empty_text")
                        .font(.subheadline)
                        .foregroundStyle(.secondary)
                        .multilineTextAlignment(.center)
                }
                .frame(maxWidth: .infinity)
                .padding(.vertical, 24)
                .listRowBackground(Color.clear)
            } else {
                ForEach(model.tireSets) { set in
                    TireSetCardView(
                        model: set,
                        onInstall: { tireSheet = .install(set) },
                        onRetire: { tireSheet = .retire(set) },
                        onEdit: { tireSheet = .edit(set.entity) },
                    )
                }
                if !model.retiredTires.isEmpty {
                    DisclosureGroup(isExpanded: $retiredExpanded) {
                        ForEach(model.retiredTires) { set in
                            TireSetCardView(
                                model: set,
                                // A retired set is final: no lifecycle
                                // actions, only the edit (Android
                                // retiredItems passes no-ops).
                                onInstall: {},
                                onRetire: {},
                                onEdit: { tireSheet = .edit(set.entity) },
                            )
                        }
                    } label: {
                        Text(verbatim: PartsFormatters.format(
                            "tires_retired_title",
                            model.retiredTires.count,
                        ))
                        .accessibilityLabel(Text("tires_retired_toggle_cd"))
                    }
                }
            }
        } header: {
            HStack(spacing: Theme.cardSpacing) {
                Text("parts_section_tires")
                Spacer(minLength: 0)
                Button {
                    tireSheet = .add
                } label: {
                    Image(systemName: "plus")
                }
                .accessibilityLabel(Text("action_add_tire_set"))
            }
            .textCase(nil)
        }
    }
}

/// Which sheet of the Parts tab is open (Android PartsDialogState folded into
/// one item-based presentation; ids make re-presenting the same row distinct).
enum PartSheet: Identifiable {
    case addPart
    case editPart(PartEntity)
    case removePart(PartEntity)
    /// The replacement offer after a confirmed «Снять»: the removed row is
    /// the prefill template, installed at the removal point (Android
    /// `offerReplacementFor` → `PartFormMode.Replacement`). Skip keeps the
    /// removed part archived, install saves the fresh row.
    case replacePart(source: PartEntity, installedEpochDay: Int64, installedKm: Int32?)

    var id: String {
        switch self {
        case PartSheet.addPart:
            return "add-part"
        case PartSheet.editPart(let part):
            return "edit-part-\(part.id)"
        case PartSheet.removePart(let part):
            return "remove-part-\(part.id)"
        case PartSheet.replacePart(let source, let installedEpochDay, _):
            return "replace-part-\(source.id)-\(installedEpochDay)"
        }
    }
}

/// Which tire sheet of the Parts tab is open (Android TireDialogs folded
/// into one item-based presentation; entities make re-presenting the same
/// row distinct).
enum TireSheet: Identifiable {
    case add
    case edit(TireSetEntity)
    /// The install (a swap) confirmation for the card's «Install» action.
    case install(TireSetUiModel)
    /// The retire confirmation — final in the lifecycle state machine.
    case retire(TireSetUiModel)

    var id: String {
        switch self {
        case TireSheet.add:
            return "add-tire"
        case TireSheet.edit(let tireSet):
            return "edit-tire-\(tireSet.id)"
        case TireSheet.install(let set):
            return "install-tire-\(set.entity.id)"
        case TireSheet.retire(let set):
            return "retire-tire-\(set.entity.id)"
        }
    }
}

/// One consumable at a glance: name + tag chip, wear progress tinted by
/// threshold, the remaining km/time text (or an "overdue" marker), and the
/// «Сбросить износ» / «Снять» actions — Android PartCard. Tapping the card
/// edits the part, exactly like the clickable Material card there.
struct ActivePartCard: View {
    let part: PartUiModel
    let onEdit: () -> Void
    let onResetWear: () -> Void
    let onRemove: () -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: Theme.cardSpacing) {
            HStack(spacing: 8) {
                Text(verbatim: part.entity.name)
                if let tag = tagText {
                    Text(verbatim: tag)
                        .font(.caption.weight(.semibold))
                        .lineLimit(1)
                        .padding(.horizontal, 6)
                        .padding(.vertical, 2)
                        .background(Capsule().fill(Color.secondary.opacity(0.15)))
                        .foregroundStyle(.secondary)
                }
                Spacer(minLength: 0)
                Button(action: onEdit) {
                    Image(systemName: "pencil")
                }
                .accessibilityLabel(Text("part_edit_cd"))
            }
            wearContent
            HStack(spacing: Theme.cardSpacing) {
                Button(action: onResetWear) {
                    Text("parts_action_reset_wear")
                }
                Button(action: onRemove) {
                    Text("action_remove_part")
                }
            }
            .font(.subheadline)
        }
        // Borderless: multiple buttons in one List row must stay individually
        // tappable instead of triggering together with the whole row.
        .buttonStyle(.borderless)
        .contentShape(Rectangle())
        .onTapGesture(perform: onEdit)
    }

    private var wear: PartWear { part.wear }

    private var tagText: String? {
        part.entity.tag.map(PartsFormatters.tagText)
    }

    @ViewBuilder
    private var wearContent: some View {
        if wear.tracked, let fraction = wear.fraction, let threshold = wear.threshold {
            ProgressView(value: Double(fraction))
                .tint(PartsFormatters.barColor(threshold))
            remainingLines
        } else {
            Text("parts_untracked")
                .font(.footnote)
                .foregroundStyle(.secondary)
        }
    }

    /// The remaining summary plus the optional pace forecast — Android
    /// RemainingWearText: the forecast line only accompanies a non-emphasized
    /// remaining text (overdue/due-now cards carry no forecast).
    @ViewBuilder
    private var remainingLines: some View {
        switch PartsLogic.remainingSummary(wear) {
        case .overdue:
            Text("parts_overdue")
                .font(.footnote)
                .foregroundStyle(.red)
        case .dueNow:
            Text("parts_due_now")
                .font(.footnote)
                .foregroundStyle(.red)
        case .remaining(let km, let days):
            Text(verbatim: PartsFormatters.remainingText(km: km, days: days))
                .font(.footnote)
                .foregroundStyle(.secondary)
            if let forecast = wear.forecastEpochDay {
                Text(verbatim: PartsFormatters.forecastText(forecast))
                    .font(.footnote)
                    .foregroundStyle(.secondary)
            }
        case .untracked:
            Text("parts_untracked")
                .font(.footnote)
                .foregroundStyle(.secondary)
        }
    }
}

/// How a part that came off is listed: its fate, then the span it ran
/// through, with edit and the error-tinted delete — deleting an ACTIVE part
/// would corrupt wear history, so the affordance exists only here (Android
/// PartCard archive branch).
struct ArchivedPartCard: View {
    let part: PartUiModel
    let onEdit: () -> Void
    let onDelete: () -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            HStack(spacing: 8) {
                Text(verbatim: part.entity.name)
                Text(verbatim: PartsFormatters.statusText(part.entity.status))
                    .font(.caption2.weight(.semibold))
                    .lineLimit(1)
                    .padding(.horizontal, 6)
                    .padding(.vertical, 2)
                    .background(Capsule().fill(Color.secondary.opacity(0.15)))
                    .foregroundStyle(.secondary)
                Spacer(minLength: 0)
                Button(action: onDelete) {
                    Image(systemName: "trash")
                }
                .foregroundStyle(.red)
                .accessibilityLabel(Text("part_delete_cd"))
                Button(action: onEdit) {
                    Image(systemName: "pencil")
                }
                .accessibilityLabel(Text("part_edit_cd"))
            }
            Text(verbatim: PartsFormatters.pointText(
                "part_history_installed",
                epochDay: part.entity.installedEpochDay,
                km: unbox(part.entity.installedKm),
            ))
            .font(.footnote)
            .foregroundStyle(.secondary)
            Text(verbatim: PartsFormatters.pointText(
                "part_history_removed",
                epochDay: boxedRemovedEpochDay,
                km: unbox(part.entity.removedKm),
            ))
            .font(.footnote)
            .foregroundStyle(.secondary)
            if let ran = ranKm {
                Text(verbatim: PartsFormatters.format(
                    "part_history_ran",
                    PartsFormatters.kilometersText(ran),
                ))
                .font(.footnote)
                .foregroundStyle(.secondary)
            }
        }
        // Borderless so the two icon buttons stay individually tappable in
        // the List row (see ActivePartCard).
        .buttonStyle(.borderless)
        .contentShape(Rectangle())
        .onTapGesture(perform: onEdit)
    }

    private var boxedRemovedEpochDay: Int64? {
        // Boxed KotlinLong? unwrapped through a local — optional chaining
        // straight into a boxed number stalls the Swift 6.3 type-checker.
        part.entity.removedEpochDay.map { $0.int64Value }
    }

    /// Kilometers the part ran while it was on the car, when both readings
    /// are known (ArchivedPartContent.kt ranKm).
    private var ranKm: Int32? {
        let boxedFrom = part.entity.installedKm
        let boxedTo = part.entity.removedKm
        guard let from = boxedFrom.map({ Int32($0.intValue) }),
              let to = boxedTo.map({ Int32($0.intValue) }) else { return nil }
        return max(to - from, 0)
    }

    private func unbox(_ boxed: KotlinInt?) -> Int32? {
        boxed.map { Int32($0.intValue) }
    }
}

/// One tire set at a glance: brand/model, size + season, lifetime mileage
/// and the status chip; install/retire actions follow the lifecycle state
/// machine. Every status offers the edit action; a retired set shows when
/// and at what odometer it was written off plus its notes, and carries no
/// lifecycle actions — Android TireSetCard.
struct TireSetCardView: View {
    let model: TireSetUiModel
    let onInstall: () -> Void
    let onRetire: () -> Void
    let onEdit: () -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: Theme.cardSpacing) {
            HStack(spacing: 8) {
                VStack(alignment: .leading, spacing: 2) {
                    Text(verbatim: TireSetLogic.displayName(model.entity))
                    Text(verbatim: subtitle)
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                }
                Spacer(minLength: 0)
                statusChip
                Button(action: onEdit) {
                    Image(systemName: "pencil")
                }
                .accessibilityLabel(Text("tire_edit_cd"))
            }
            mileageLine
            if model.entity.status == TireSetStatus.retired {
                retiredContent
            } else {
                HStack(spacing: Theme.cardSpacing) {
                    // Only a stored (AWAITING) set offers the mount — an
                    // INSTALLED one is already on the car (Android).
                    if model.entity.status == TireSetStatus.awaiting {
                        Button(action: onInstall) {
                            Text("action_install")
                        }
                    }
                    Button(action: onRetire) {
                        Text("action_retire")
                    }
                }
                .font(.subheadline)
            }
        }
        // Borderless: multiple buttons in one List row must stay individually
        // tappable instead of triggering together with the whole row.
        .buttonStyle(.borderless)
        .contentShape(Rectangle())
        .onTapGesture(perform: onEdit)
    }

    /// "205/55 R16 · Winter" — size then season, " · "-joined (Android
    /// subtitle; either side may be the only one, size nil for legacy rows).
    private var subtitle: String {
        var parts: [String] = []
        let boxedSize = model.entity.size
        if let size = boxedSize {
            parts.append(size)
        }
        parts.append(TimelineFormatters.localizedLabel(SeasonChoice(model.entity.season).labelKey))
        return parts.joined(separator: " · ")
    }

    /// The lifecycle chip: the same capsule treatment as the part cards'
    /// tag chip, tinted per status (Android StatusChip container colors).
    private var statusChip: some View {
        let color = TireSetFormatters.statusColor(model.entity.status)
        return Text(verbatim: TireSetFormatters.statusText(model.entity.status))
            .font(.caption2.weight(.semibold))
            .lineLimit(1)
            .padding(.horizontal, 6)
            .padding(.vertical, 2)
            .background(Capsule().fill(color.opacity(0.15)))
            .foregroundStyle(color)
    }

    /// Total kilometers the set ran — summed across every season it was
    /// mounted; "not installed yet" until the first swap (Android
    /// mileageText).
    @ViewBuilder
    private var mileageLine: some View {
        if let km = model.mileageKm {
            Text(verbatim: PartsFormatters.format("tire_mileage", PartsFormatters.kilometersText(km)))
                .font(.footnote)
                .foregroundStyle(.secondary)
        } else {
            Text("tire_never_installed")
                .font(.footnote)
                .foregroundStyle(.secondary)
        }
    }

    /// The retire point of a written-off set — the day and odometer of its
    /// last recorded removal (the history's «came off» entry), then its
    /// notes. Both stamp sides are optional: a set retired without a
    /// recorded removal shows a dash (Android RetiredTireContent).
    private var retiredContent: some View {
        VStack(alignment: .leading, spacing: 2) {
            Text(verbatim: PartsFormatters.format("tire_retired_at", retiredPointText))
                .font(.footnote)
                .foregroundStyle(.secondary)
            if let notes = boxedNotes {
                Text(verbatim: notes)
                    .font(.footnote)
                    .foregroundStyle(.secondary)
            }
        }
    }

    /// "05.04.2026 · 36 900 km" with the em dash standing in for a stamp the
    /// history never recorded (Android retiredPointText: a day-0 date counts
    /// as never-written, same as the part history points).
    private var retiredPointText: String {
        let unknown = TimelineFormatters.localizedLabel("part_history_unknown")
        let date = model.retireEpochDay.flatMap { $0 > 0 ? TimelineFormatters.dayText($0) : nil } ?? unknown
        let distance = model.retireKm.map { PartsFormatters.kilometersText($0) } ?? unknown
        return "\(date) · \(distance)"
    }

    private var boxedNotes: String? {
        model.entity.notes
    }
}

/// Known RU tags render their localized name, everything else passes through
/// as-is — the Swift map of Android `PartTagLocalizer` (known duplication,
/// display-side BY DESIGN: tags are free-form text in `PartEntity.tag` and
/// must stay unmigrated; the lookup is trimmed+lowercased there and here).
enum PartTagLocalizer {
    /// The map as ordered pairs so the form's fill-in menu (the 25 known
    /// tags) has a deterministic order — a Dictionary literal would iterate
    /// unordered. Two spellings share the spark-plug key, like upstream.
    private static let ruTagPairs: [(tag: String, key: String)] = [
        (tag: "фильтр", key: "part_tag_filter"),
        (tag: "воздушный фильтр", key: "part_tag_air_filter"),
        (tag: "масляный фильтр", key: "part_tag_oil_filter"),
        (tag: "топливный фильтр", key: "part_tag_fuel_filter"),
        (tag: "салонный фильтр", key: "part_tag_cabin_filter"),
        (tag: "тормозная система", key: "part_tag_brake_system"),
        (tag: "тормозные диски", key: "part_tag_brake_discs"),
        (tag: "тормозные колодки", key: "part_tag_brake_pads"),
        (tag: "свечи", key: "part_tag_spark_plugs"),
        (tag: "свечи зажигания", key: "part_tag_spark_plugs"),
        (tag: "масло", key: "part_tag_oil"),
        (tag: "антифриз", key: "part_tag_antifreeze"),
        (tag: "тормозная жидкость", key: "part_tag_brake_fluid"),
        (tag: "жидкость омывателя", key: "part_tag_washer_fluid"),
        (tag: "аккумулятор", key: "part_tag_battery"),
        (tag: "ремень", key: "part_tag_belt"),
        (tag: "ремень грм", key: "part_tag_timing_belt"),
        (tag: "шины", key: "part_tag_tires"),
        (tag: "дворники", key: "part_tag_wipers"),
        (tag: "амортизаторы", key: "part_tag_shock_absorbers"),
        (tag: "сцепление", key: "part_tag_clutch"),
        (tag: "лампы", key: "part_tag_bulbs"),
        // Values actually written by the importers: MyCar `type` and the
        // legacy CSV `Категория` column.
        (tag: "запчасть", key: "part_tag_spare_part"),
        (tag: "двигатель", key: "part_tag_engine"),
        (tag: "трансмиссия", key: "part_tag_transmission"),
    ]

    private static let ruTagToKey: [String: String] = Dictionary(
        ruTagPairs.map { ($0.tag, $0.key) },
        uniquingKeysWith: { first, _ in first },
    )

    /// One fill-in option of the part form's tag menu: the canonical RU text
    /// the database stores plus its catalog key (display stays localized).
    struct KnownTagOption: Identifiable {
        let tag: String
        let key: String

        var id: String { key }
        /// The localized menu title, matching how cards render the tag.
        var display: String { PartsFormatters.tagText(tag) }
    }

    /// The known tags, deduplicated by catalog key (first spelling wins) and
    /// sorted by their localized display names — the form's tag menu content.
    static let knownTagOptions: [KnownTagOption] = {
        var seen = Set<String>()
        var options: [KnownTagOption] = []
        for pair in ruTagPairs where seen.insert(pair.key).inserted {
            options.append(KnownTagOption(tag: pair.tag, key: pair.key))
        }
        return options.sorted {
            PartsFormatters.tagText($0.tag).localizedLowercase
                < PartsFormatters.tagText($1.tag).localizedLowercase
        }
    }()

    /// The catalog key of the canonical localized name for a known tag, or
    /// nil when the tag is nil, blank or unknown — callers display the
    /// original text in that case.
    static func localizedKey(_ rawTag: String?) -> String? {
        guard let raw = rawTag else { return nil }
        return ruTagToKey[raw.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()]
    }
}

/// Display formatting for the parts screen: catalog-driven text assembly on
/// top of `TimelineFormatters` (dates reuse the timeline's zone-safe day
/// formatting — nothing duplicated).
enum PartsFormatters {
    /// "42 000" / "42,000" — grouping follows the passed locale, by default
    /// the app UI language (AppNumberLocale), same style as the timeline.
    static func groupedNumber(_ value: Int64, locale: Locale = AppNumberLocale.current) -> String {
        value.formatted(.number.grouping(.automatic).locale(locale))
    }

    /// "42 000 км" via `unit_km` — the catalog now carries iOS-format
    /// specifiers, so `String(format:)` is safe (gen-xcstrings conversion).
    /// The NUMBER's grouping follows the passed locale (default: app UI
    /// language); the unit text comes from the catalog as before.
    static func kilometersText(_ km: Int32, locale: Locale = AppNumberLocale.current) -> String {
        format("unit_km", groupedNumber(Int64(km), locale: locale))
    }

    /// Android `PartWear.remainingText` + `timeSegment` string assembly: the
    /// km and time segments joined by " · ", time switching to the "~N mo."
    /// approximation from 100 days up.
    static func remainingText(km: Int32?, days: Int64?) -> String {
        var segments: [String] = []
        if let km {
            segments.append(kilometersText(km))
        }
        if let days {
            switch PartsLogic.timeSegment(days: days) {
            case .months(let months):
                segments.append(format("parts_months_approx", monthsDuration(months)))
            case .days(let count):
                segments.append(plural("parts_days_left", count))
            }
        }
        return format("parts_remaining", segments.joined(separator: " · "))
    }

    /// "Forecast: Oct 4, 2024" — the pace-projected due date.
    static func forecastText(_ epochDay: Int64) -> String {
        format("parts_forecast", TimelineFormatters.dayText(epochDay))
    }

    /// "Archive (13)" — the collapsed archive section header.
    static func archiveTitle(count: Int) -> String {
        format("parts_archive_title", count)
    }

    /// Mirror of Android `formatMonths` (ui/timeline/TimelineFormatters.kt):
    /// below a year as months only, from a year up as years with the month
    /// remainder, through the duration_*_short plural keys.
    static func monthsDuration(_ months: Int) -> String {
        let years = months / 12
        let remainder = months % 12
        if years == 0 {
            return plural("duration_months_short", months)
        }
        if remainder == 0 {
            return plural("duration_years_short", years)
        }
        return plural2("duration_years_months_short", years, remainder)
    }

    /// The wear bar tint: OK → accent blue, APPROACHING → orange,
    /// CRITICAL/OVERDUE → red (Android PartCard.progressColor intent).
    static func barColor(_ threshold: PartsThreshold) -> Color {
        switch threshold {
        case .ok: return .accentColor
        case .approaching: return .orange
        case .critical, .overdue: return .red
        }
    }

    /// REPLACED or REMOVED — the fate line of an archive card.
    static func statusText(_ status: PartStatus) -> String {
        if status == PartStatus.replaced {
            return TimelineFormatters.localizedLabel("part_status_replaced")
        }
        return TimelineFormatters.localizedLabel("part_status_removed")
    }

    /// "Installed 05.04.2026 · 36,900 km" — an em dash stands in for a date
    /// or odometer the source never had (Android ArchivedPartContent
    /// pointText; a missing or day-0 date counts as never-written, same as
    /// there).
    static func pointText(
        _ key: String,
        epochDay: Int64?,
        km: Int32?,
    ) -> String {
        let unknown = TimelineFormatters.localizedLabel("part_history_unknown")
        let date = epochDay.flatMap { $0 > 0 ? TimelineFormatters.dayText($0) : nil } ?? unknown
        let distance = km.map { kilometersText($0) } ?? unknown
        return format(key, "\(date) · \(distance)")
    }

    /// A known tag renders its localized name, the rest as-is.
    static func tagText(_ rawTag: String) -> String {
        PartTagLocalizer.localizedKey(rawTag)
            .map { TimelineFormatters.localizedLabel($0) } ?? rawTag
    }

    /// A formatted catalog string (plain `%N$@`/`%N$ld` values).
    static func format(
        _ key: String,
        _ arguments: CVarArg...,
    ) -> String {
        String(format: NSLocalizedString(key, comment: ""), arguments: arguments)
    }

    /// A plural catalog key with one numeric argument — resolved through
    /// localizedStringWithFormat so the stringsdict-style plural rules from
    /// the catalog pick one/few/many/other per locale.
    static func plural(
        _ key: String,
        _ argument: CVarArg,
    ) -> String {
        String.localizedStringWithFormat(NSLocalizedString(key, comment: ""), argument)
    }

    static func plural2(
        _ key: String,
        _ first: CVarArg,
        _ second: CVarArg,
    ) -> String {
        String.localizedStringWithFormat(NSLocalizedString(key, comment: ""), first, second)
    }
}
