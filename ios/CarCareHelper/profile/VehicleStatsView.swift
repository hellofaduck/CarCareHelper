import SwiftUI
import Shared

/// Full-screen statistics of the car selected in the Timeline header, opened
/// by the bar-chart button beside the vehicle chip — the iOS counterpart of
/// Android's `VehicleStatsScreen` (ui/profile/VehicleStatsScreen.kt), which
/// presents a full-screen Dialog; the cover mirrors that shape, and the
/// leading Close button mirrors its navigation icon. Everything shown is
/// measured ABOUT the car — the editable fields live in the profile sheet
/// behind the pencil (Android's own split). The oil checks card sits above
/// the statistics card, exactly where Android's `VehicleStatsContent` stacks
/// them; the record dialog mirrors Android's composition-scoped
/// `showingOilCheckDialog` flag at the screen level.
struct VehicleStatsView: View {
    @State private var model: ProfileViewModel
    @State private var showingOilCheckDialog = false
    @Environment(\.dismiss) private var dismiss

    /// The currency the stat values render with — the live-@AppStorage read
    /// (CurrencyChoice.storageKey) that makes a Settings pick re-render this
    /// screen; TimelineFormatters.cost re-reads the stored choice at body
    /// evaluation. Display-only: amounts are never converted.
    @AppStorage(CurrencyChoice.storageKey) private var currencyCode: String = CurrencyChoice.defaultValue.rawValue

    init(dependencies: AppDependencies, vehicleId: Int64) {
        _model = State(initialValue: ProfileViewModel(dependencies: dependencies, vehicleId: vehicleId))
    }

    var body: some View {
        NavigationStack {
            Group {
                if model.vehicle == nil {
                    // Android VehicleStatsContent's spinner while the
                    // vehicle row has not arrived yet.
                    ProgressView()
                        .frame(maxWidth: .infinity, maxHeight: .infinity)
                } else {
                    statsList
                }
            }
            .navigationTitle(Text("vehicle_stats_screen_title"))
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    // Android TopAppBar's leading «Close».
                    Button("action_close") { dismiss() }
                }
            }
        }
        .sheet(isPresented: $showingOilCheckDialog) {
            OilCheckDialogView { input in
                // Android VehicleStatsScreen.kt:102-113 — the dialog closes
                // and the check writes through the shared view model.
                model.recordOilCheck(input)
            }
        }
        .onAppear { model.start() }
        .onDisappear { model.stop() }
    }

    // MARK: - Oil card (Android OilCheckSection) + statistics card

    private var statsList: some View {
        List {
            OilCheckSectionView(
                state: model.oil,
                onIntervalChange: { model.setOilReminderInterval($0) },
                onIntervalKmChange: { model.setOilReminderIntervalKm($0) },
                onRecordCheck: { showingOilCheckDialog = true },
                onDeleteCheck: { model.deleteOilCheck(id: $0) },
            )
            if !model.stats.hasExpenses {
                // The quiet empty line Android's VehicleStatsSection shows
                // in place of the whole card.
                Text("vehicle_stats_empty")
                    .font(.subheadline)
                    .foregroundStyle(.secondary)
            } else {
                headlineSection
                if !model.stats.byYear.isEmpty || !model.stats.kmByYear.isEmpty {
                    yearSection
                }
                if !model.stats.topCategories.isEmpty {
                    categoriesSection
                }
                if !model.stats.topPlaces.isEmpty {
                    placesSection
                }
            }
        }
        .listStyle(.insetGrouped)
    }

    /// The headline total, then the tracked mileage when it exists
    /// (VehicleStatsSection.kt:44-54).
    private var headlineSection: some View {
        Section {
            StatRow(
                label: TimelineFormatters.localizedLabel("vehicle_stats_total"),
                value: TimelineFormatters.cost(model.stats.totalCost),
                isHeadline: true,
            )
            if let mileage = model.stats.mileageLoggedKm {
                StatRow(
                    label: TimelineFormatters.localizedLabel("vehicle_stats_mileage_logged"),
                    value: TimelineFormatters.kilometers(mileage),
                )
            }
        }
    }

    private var yearSection: some View {
        Section {
            ForEach(yearRows, id: \.year) { row in
                StatRow(label: String(row.year), value: yearValue(row))
            }
        } header: {
            sectionHeader("vehicle_stats_by_year")
        }
    }

    private var categoriesSection: some View {
        Section {
            ForEach(model.stats.topCategories, id: \.name) { row in
                StatRow(
                    label: categoryLabel(row.name),
                    value: TimelineFormatters.cost(row.total),
                )
            }
        } header: {
            sectionHeader("vehicle_stats_top_categories")
        }
    }

    private var placesSection: some View {
        Section {
            ForEach(model.stats.topPlaces, id: \.name) { row in
                StatRow(
                    label: row.name,
                    value: TimelineFormatters.cost(row.total),
                )
            }
        } header: {
            sectionHeader("vehicle_stats_top_places")
        }
    }

    /// The union of the cost years and the odometer years, newest first —
    /// Android merges the two maps' keys (`costs.keys + kilometres.keys`)
    /// and renders one row per year (VehicleStatsSection.kt:55-63). A struct,
    /// not a tuple: ForEach's id needs a real key path.
    private var yearRows: [YearStatRow] {
        let costs = Dictionary(
            uniqueKeysWithValues: model.stats.byYear.map { ($0.year, $0.total) },
        )
        let kilometres = Dictionary(
            uniqueKeysWithValues: model.stats.kmByYear.map { ($0.year, $0.km) },
        )
        return Set(costs.keys).union(kilometres.keys).sorted(by: >).map { year in
            YearStatRow(year: year, cost: costs[year], km: kilometres[year])
        }
    }

    /// The year row's value: "cost · km", segments dropped when absent — the
    /// Android `listOfNotNull(...).joinToString(" · ")` shape.
    private func yearValue(_ row: YearStatRow) -> String {
        var parts: [String] = []
        if let cost = row.cost {
            parts.append(TimelineFormatters.cost(cost))
        }
        if let km = row.km {
            parts.append(TimelineFormatters.kilometers(km))
        }
        return parts.joined(separator: " · ")
    }

    /// Maps a stored operation category name to its localized label — the
    /// exact Android `categoryLabel` mapping; an unknown name renders as-is.
    private func categoryLabel(_ name: String) -> String {
        switch name {
        case "MAINTENANCE": return TimelineFormatters.localizedLabel("category_maintenance")
        case "REPAIR": return TimelineFormatters.localizedLabel("category_repair")
        case "TUNING": return TimelineFormatters.localizedLabel("category_tuning")
        case "TIRE_SERVICE": return TimelineFormatters.localizedLabel("category_tire_service")
        case "PART": return TimelineFormatters.localizedLabel("category_part")
        case "OTHER": return TimelineFormatters.localizedLabel("category_other")
        default: return name
        }
    }

    /// Android's StatsSubHeader: a quiet primary-colored label. .textCase(nil)
    /// keeps the locale's own casing (the timeline's day headers do the same),
    /// and the runtime `key` resolves only through LocalizedStringKey —
    /// Text(String) renders verbatim (the verbatim-Text trap).
    private func sectionHeader(_ key: String) -> some View {
        Text(LocalizedStringKey(key))
            .font(.subheadline.weight(.semibold))
            .foregroundStyle(Color.accentColor)
            .textCase(nil)
    }
}

/// One merged by-year line: the year's cost and/or driven kilometres, either
/// optional when that year has only the other dimension.
private struct YearStatRow: Identifiable {
    let year: Int
    let cost: Int64?
    let km: Int32?

    var id: Int { year }
}

/// Label-left value-right stat line (Android `StatRow`): the headline variant
/// renders bigger — the total. Labels arrive as RESOLVED strings (catalog keys
/// resolve through `TimelineFormatters.localizedLabel` at the call sites), so
/// verbatim rendering is correct here by construction.
private struct StatRow: View {
    let label: String
    let value: String
    var isHeadline = false

    var body: some View {
        HStack(spacing: 8) {
            Text(verbatim: label)
                .font(isHeadline ? .subheadline.weight(.semibold) : .subheadline)
                .foregroundStyle(isHeadline ? Color.primary : Color.secondary)
            Spacer(minLength: 8)
            Text(verbatim: value)
                .font(isHeadline ? .title3.weight(.semibold) : .subheadline)
                .monospacedDigit()
        }
        .accessibilityElement(children: .combine)
    }
}
