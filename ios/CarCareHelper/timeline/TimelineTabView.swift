import SwiftUI
import Shared

/// The Timeline tab: vehicle switcher + mileage hero, the optional filter
/// bar, then the merged feed grouped by day — the iOS counterpart of
/// Android's TimelineScreen, v1 on live Room data (read-only: no forms yet).
struct TimelineTabView: View {
    /// One-time seed: the manual-DI container is a process-wide singleton
    /// injected from RootView (carcare-conventions — no DI framework).
    @State private var model: TimelineViewModel

    /// The same container, handed to the vehicle screens opened from the
    /// header (stats cover, profile sheet).
    private let dependencies: AppDependencies

    /// The two feed settings, read live from the same @AppStorage keys the
    /// Settings tab writes (TimelineSettingsKeys — TimelineSettingsStore.kt):
    /// a flip in Settings re-renders this feed without a restart.
    @AppStorage(TimelineSettingsKeys.showOdometerChanges) private var showOdometerChanges =
        TimelineSettingsKeys.defaultShowOdometerChanges
    @AppStorage(TimelineSettingsKeys.showTimelineFilters) private var showFilters =
        TimelineSettingsKeys.defaultShowTimelineFilters

    /// The currency the day totals render with — the same live-@AppStorage
    /// pattern (CurrencyChoice.storageKey): a Settings pick re-renders the
    /// feed, and TimelineFormatters.cost re-reads the stored choice at body
    /// evaluation (display-only, amounts are never converted).
    @AppStorage(CurrencyChoice.storageKey) private var currencyCode: String = CurrencyChoice.defaultValue.rawValue

    /// The vehicle screens opened from the header's icon buttons (Android
    /// VehicleSwitcherBar's trailing affordances, shown over this tab).
    @State private var showingStats = false
    @State private var showingProfile = false
    /// The CREATE sheet of the header's plus button — the same form sheet the
    /// pencil opens, in its create mode (Android's AddVehicleDialog).
    @State private var showingCreate = false

    init(dependencies: AppDependencies, selection: VehicleSelectionStore) {
        _model = State(initialValue: TimelineViewModel(dependencies: dependencies, selection: selection))
        self.dependencies = dependencies
    }

    var body: some View {
        NavigationStack {
            content
                .navigationTitle(Text("tab_timeline"))
        }
        .onAppear {
            model.start()
            // Push the current settings before the streams answer (the
            // bridge callbacks land later on the main thread), so the very
            // first feed already respects them.
            model.setShowOdometerChanges(showOdometerChanges)
            model.setShowFilters(showFilters)
        }
        .onDisappear { model.stop() }
        .onChange(of: showOdometerChanges) { _, newValue in
            model.setShowOdometerChanges(newValue)
        }
        .onChange(of: showFilters) { _, newValue in
            model.setShowFilters(newValue)
        }
        // Both screens open for the CURRENTLY selected car — the entity comes
        // straight from this tab's (shared-store-backed) selection.
        .fullScreenCover(isPresented: $showingStats) {
            if let vehicle = model.selectedVehicle {
                VehicleStatsView(dependencies: dependencies, vehicleId: vehicle.id)
            }
        }
        .sheet(isPresented: $showingProfile) {
            if let vehicle = model.selectedVehicle {
                VehicleProfileFormView(dependencies: dependencies, vehicle: vehicle)
            }
        }
        // The add flow (Android AppShell.kt:90-104): the create-mode form
        // sheet; on a successful insert the new id lands in the shared
        // selection store, so this tab re-subscribes onto the new car and
        // every other tab converges on it too.
        .sheet(isPresented: $showingCreate) {
            VehicleProfileFormView(dependencies: dependencies) { newId in
                model.selectCreatedVehicle(newId)
            }
        }
    }

    @ViewBuilder
    private var content: some View {
        if model.initialLoading {
            // First frame while the vehicles stream has not answered yet.
            ProgressView()
                .frame(maxWidth: .infinity, maxHeight: .infinity)
        } else if model.vehicles.isEmpty {
            // The app starts empty (first vehicle) — keys shared with Android.
            // The empty state carries the same «Add vehicle» action Android's
            // TimelineScreen.kt:196-201 EmptyStatePlaceholder offers: the same
            // create sheet as the header's plus button.
            ContentUnavailableView {
                Label("timeline_empty_title", systemImage: "car")
            } description: {
                Text("timeline_empty_text")
            } actions: {
                Button {
                    showingCreate = true
                } label: {
                    Label("action_add_vehicle", systemImage: "plus")
                }
                .buttonStyle(.borderedProminent)
            }
        } else {
            feedList
        }
    }

    private var feedList: some View {
        List {
            headerSection
            if model.showsFilterBar {
                filterBarSection
            }
            if model.showsErrorBanner {
                errorBannerSection
            }
            // The planned block sits above the history feed — the split was
            // already applied in the model, AFTER the merge and the filters.
            // Hidden entirely when nothing is planned (no header, no divider).
            if !model.plannedDayGroups.isEmpty {
                plannedSection
            }
            if model.dayGroups.isEmpty {
                // While the current vehicle's streams are still delivering
                // their first emissions the empty hint stays suppressed — it
                // would flash on every vehicle switch (the feed is cleared
                // before the new one answers). With planned records on screen
                // the settled history-empty case stays quiet too: «no records»
                // would contradict the visible planned block (Android keeps
                // the same rule for its whole-feed hint).
                if model.isLoadingFeed {
                    feedLoadingSection
                } else if model.plannedDayGroups.isEmpty {
                    noRecordsSection
                }
            } else {
                // A year divider goes above every day section that opens a
                // new year — the first one included, so the current year
                // heads the feed (TimelineFiltering.yearOpeners).
                let openers = TimelineFiltering.yearOpeners(in: model.dayGroups)
                ForEach(model.dayGroups) { group in
                    if openers.contains(group.epochDay) {
                        yearDivider(TimelineFiltering.rowYear(of: group.epochDay))
                    }
                    daySection(group)
                }
            }
        }
    }

    // MARK: - Header (switcher + mileage hero)

    private var headerSection: some View {
        Section {
            vehiclePicker
            if let line = model.selectedVehicle?.makeModelLine() {
                // Quiet "make · model" line, only under a CUSTOM name — the
                // display name already is "make model" otherwise (Kotlin
                // VehicleEntity.makeModelLine shares the Android logic).
                Text(verbatim: line)
                    .font(.footnote)
                    .foregroundStyle(.secondary)
            }
            mileageCard
        }
    }

    private var vehiclePicker: some View {
        HStack(spacing: Theme.cardSpacing) {
            Image(systemName: "car")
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
            // Stretch the switcher field across the row: the whole leading
            // zone up to the stats button becomes the menu's tap target
            // (Android VehicleSwitcherBar fills the width the same way).
            .frame(maxWidth: .infinity, alignment: .leading)
            // Android VehicleSwitcherBar's trailing affordances: the bar-chart
            // button opens the statistics screen first, the pencil the vehicle
            // profile form second (VehicleSwitcherBar.kt:150-167). Both act on
            // the selected car; the switcher chip itself stays untouched. The
            // trailing plus is the switcher menu's «Add vehicle» entry
            // (VehicleSwitcherBar.kt:135-147, available on an empty garage
            // too — hence never disabled like the two car-scoped buttons).
            // Borderless gives every icon its own hit target: with the
            // DEFAULT button style a List row funnels one tap into ALL its
            // buttons at once — the three presentations then queue and play
            // back-to-back (stats → profile → create). The planRow /
            // OilProposalCard precedent, applied per button.
            Button {
                showingStats = true
            } label: {
                Image(systemName: "chart.bar.fill")
            }
            .buttonStyle(.borderless)
            .disabled(model.selectedVehicleId == nil)
            .accessibilityLabel(Text("switcher_open_stats_cd"))
            Button {
                showingProfile = true
            } label: {
                Image(systemName: "pencil")
            }
            .buttonStyle(.borderless)
            .disabled(model.selectedVehicleId == nil)
            .accessibilityLabel(Text("switcher_edit_profile_cd"))
            Button {
                showingCreate = true
            } label: {
                Image(systemName: "plus.circle")
            }
            .buttonStyle(.borderless)
            .accessibilityLabel(Text("action_add_vehicle"))
        }
        .accessibilityElement(children: .contain)
    }

    private var mileageCard: some View {
        VStack(alignment: .leading, spacing: Theme.cardSpacing) {
            Text("timeline_hero_title")
                .font(.subheadline)
                .foregroundStyle(.secondary)
            if let km = model.latestOdometerKm {
                // The shared km formatter: grouping follows the app UI
                // language, not the device region (AppNumberLocale) — the
                // same call the feed rows make, so the hero cannot diverge
                // from them. Text(Measurement, format:) is NOT usable here:
                // its style's .locale(...) is ignored and SwiftUI resolves
                // the format against the ENVIRONMENT locale (on-screen
                // verified — an EN UI on a Russia-region device still
                // rendered «43 730 km»).
                Text(verbatim: TimelineFormatters.kilometers(km))
                    .font(.title2.weight(.semibold))
                    .monospacedDigit()
            } else {
                Text("timeline_no_odometer")
                    .font(.title3)
                    .foregroundStyle(.secondary)
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .listRowBackground(
            RoundedRectangle(cornerRadius: 12, style: .continuous)
                .fill(Color.accentColor.opacity(0.12))
        )
    }

    // MARK: - Feed

    /// The optional filter bar under the Mileage hero (Android
    /// TimelineScreen.kt:228, TimelineFilterBar): a year and a work-type
    /// picker, each led by a «все» item that reports nil — Android's
    /// dropdowns with ExposedDropdownMenuBox, reshaped into the List's
    /// menu-style picker rows. The options and the shown selection come from
    /// the model (already coerced to what the rows offer); a change goes
    /// back through `setFilter`, one dimension at a time, exactly like
    /// Android's `selection.copy(year = ..., kind = ...)`.
    private var filterBarSection: some View {
        Section {
            Picker(
                "timeline_filter_year",
                selection: Binding(
                    get: { model.filterSelection.year },
                    set: { model.setFilter(TimelineFilterSelection(year: $0, kind: model.filterSelection.kind)) },
                ),
            ) {
                Text("timeline_filter_all").tag(Int?.none)
                ForEach(model.filterYears, id: \.self) { year in
                    Text(verbatim: String(year)).tag(year as Int?)
                }
            }
            .pickerStyle(.menu)

            Picker(
                "timeline_filter_work_type",
                selection: Binding(
                    get: { model.filterSelection.kind },
                    set: { model.setFilter(TimelineFilterSelection(year: model.filterSelection.year, kind: $0)) },
                ),
            ) {
                Text("timeline_filter_all").tag(TimelineRowKind?.none)
                ForEach(model.filterKinds, id: \.self) { kind in
                    Text(verbatim: TimelineFormatters.localizedLabel(kind.labelKey))
                        .tag(kind as TimelineRowKind?)
                }
            }
            .pickerStyle(.menu)
        }
    }

    private var errorBannerSection: some View {
        Section {
            TimelineErrorBanner { model.dismissErrorBanner() }
        }
    }

    /// Quiet placeholder for the (re)subscription window; a kept feed from a
    /// previous generation is never covered by it (only the empty case is).
    private var feedLoadingSection: some View {
        Section {
            ProgressView()
                .frame(maxWidth: .infinity)
                .padding(.vertical, 24)
                .listRowBackground(Color.clear)
        }
    }

    private var noRecordsSection: some View {
        Section {
            VStack(spacing: Theme.cardSpacing) {
                Text("timeline_no_operations")
                    .font(.headline)
                Text("timeline_no_operations_hint")
                    .font(.subheadline)
                    .foregroundStyle(.secondary)
                    .multilineTextAlignment(.center)
            }
            .frame(maxWidth: .infinity)
            .padding(.vertical, 24)
            .listRowBackground(Color.clear)
        }
    }

    /// The planned block between the (optional) filter bar and the history
    /// feed (Android TimelineScreen): the localized «Запланировано»/Planned
    /// header, then a quiet date label per future day with its rows in ITALIC
    /// — the not-yet-happened mark — and a divider closing the block,
    /// separating it from the history below.
    private var plannedSection: some View {
        Section {
            ForEach(model.plannedDayGroups) { group in
                Text(TimelineFormatters.dayText(group.epochDay))
                    .font(.footnote)
                    .foregroundStyle(.secondary)
                ForEach(group.rows) { row in
                    TimelineFeedRow(row: row, italic: true)
                }
            }
            Divider()
                .listRowBackground(Color.clear)
        } header: {
            Text("timeline_planned_title")
                .font(.subheadline)
                .foregroundStyle(.secondary)
                .textCase(nil) // keep the header's own casing, no ALL CAPS
        }
    }

    private func daySection(_ group: TimelineDayGroup) -> some View {
        Section {
            ForEach(group.rows) { row in
                TimelineFeedRow(row: row)
            }
        } header: {
            HStack {
                Text(TimelineFormatters.dayText(group.epochDay))
                Spacer()
                if let total = group.totalCost {
                    Text(verbatim: TimelineFormatters.cost(total))
                }
            }
            .font(.footnote)
            .foregroundStyle(.secondary)
            .textCase(nil) // keep the locale's own date casing, no ALL CAPS
            .accessibilityElement(children: .combine)
        }
    }

    /// The scrolling year boundary between day sections (TimelineFiltering
    /// .yearOpeners decides where; Android pins the same bare year as a sticky
    /// header): the year as a bold accent-colored number, no wording to
    /// translate. Its own clear-background section keeps the grouped-card
    /// silhouette away from the label.
    private func yearDivider(_ year: Int) -> some View {
        Section {
            Text(verbatim: String(year))
                .font(.title3.weight(.semibold))
                .foregroundStyle(Color.accentColor)
                .listRowBackground(Color.clear)
                .listRowInsets(EdgeInsets(top: 12, leading: 4, bottom: 0, trailing: 4))
        }
    }
}

/// One feed row: a service record (title, category/km/cost line) or a
/// standalone odometer reading. Unary by design — one view per List row.
struct TimelineFeedRow: View {
    let row: TimelineRow
    /// Italic primary text — the planned block's mark for not-yet-happened
    /// records (Android slants the same texts in its planned block).
    var italic = false

    /// Owns the currency @AppStorage read so a Settings pick re-renders the
    /// row's cost segment live (the formatter itself reads storage at body
    /// evaluation — see TimelineFormatters.cost).
    @AppStorage(CurrencyChoice.storageKey) private var currencyCode: String = CurrencyChoice.defaultValue.rawValue

    var body: some View {
        switch row {
        case .operation(let operation):
            VStack(alignment: .leading, spacing: 4) {
                Text(verbatim: operation.title)
                    .italic(italic)
                Text(verbatim: subtitle(operation))
                    .font(.footnote)
                    .foregroundStyle(.secondary)
            }
            .accessibilityElement(children: .combine)
        case .odometer(let odometer):
            VStack(alignment: .leading, spacing: 4) {
                Text("timeline_odometer_change")
                    .italic(italic)
                Text(verbatim: TimelineFormatters.kilometers(odometer.km))
                    .font(.footnote)
                    .foregroundStyle(.secondary)
            }
            .accessibilityElement(children: .combine)
        }
    }

    /// "category · km · cost", segments dropped when absent — the same fields
    /// Android's OperationRowTexts renders.
    private func subtitle(_ operation: TimelineRow.OperationRow) -> String {
        var segments: [String] = [
            TimelineFormatters.localizedLabel(operation.category.labelKey),
        ]
        if let km = operation.odometerKm {
            segments.append(TimelineFormatters.kilometers(km))
        }
        if let cost = operation.totalCost {
            segments.append(TimelineFormatters.cost(cost))
        }
        return segments.joined(separator: " · ")
    }
}

/// Inline stream-error banner: the selected vehicle's feed subscription
/// reported a failure (TimelineViewModel.feedStreamFailed). Tapping anywhere
/// on it dismisses; the xmark control carries the accessibility label. Kept
/// Timeline-local for now, but shaped as a plain message + dismiss card so a
/// later screen can reuse it; the tinted rounded card matches the repo's
/// card language (the mileage hero uses the same silhouette in accent color).
struct TimelineErrorBanner: View {
    let onDismiss: () -> Void

    var body: some View {
        HStack(spacing: Theme.cardSpacing) {
            Image(systemName: "exclamationmark.triangle.fill")
                .foregroundStyle(.red)
            Text("timeline_error_text")
                .font(.footnote)
                .foregroundStyle(.primary)
                .multilineTextAlignment(.leading)
            Spacer()
            Button(action: onDismiss) {
                Image(systemName: "xmark")
                    .font(.footnote.weight(.semibold))
                    .foregroundStyle(.secondary)
            }
            .accessibilityLabel(Text("timeline_error_dismiss"))
        }
        .contentShape(Rectangle())
        .onTapGesture(perform: onDismiss)
        .listRowBackground(
            RoundedRectangle(cornerRadius: 12, style: .continuous)
                .fill(Color.red.opacity(0.12))
        )
    }
}

/// Display formatting for the timeline (date headers, odometer, cost).
enum TimelineFormatters {
    /// Epoch day → Date in the target zone. The day number is defined in UTC
    /// (kotlinx-datetime `toEpochDays`), so the Gregorian date is recovered in
    /// UTC first, then built in the target zone using a Gregorian calendar
    /// (so non-Gregorian user calendars don't reinterpret the Gregorian year).
    /// Kept as the shared correctness step under [dayText].
    static func date(_ epochDay: Int64, calendar: Calendar = .current) -> Date? {
        var utc = Calendar(identifier: .gregorian)
        utc.timeZone = TimeZone(secondsFromGMT: 0)!
        let components = utc.dateComponents(
            [.year, .month, .day],
            from: Date(timeIntervalSince1970: TimeInterval(epochDay) * 86_400),
        )
        var localGregorian = Calendar(identifier: .gregorian)
        localGregorian.timeZone = calendar.timeZone
        return localGregorian.date(from: components)
    }

    /// The fixed display format: dd.MM.yyyy with Latin digits in every
    /// locale — POSIX locale + Gregorian + GMT keep the shared formatter
    /// deterministic (never mutated, so formatting from any thread is safe).
    /// Dates stay ISO in the database and CSVs — only the rendering is pinned.
    private static let fixedDayFormatter: DateFormatter = {
        let formatter = DateFormatter()
        formatter.dateFormat = "dd.MM.yyyy"
        formatter.locale = Locale(identifier: "en_US_POSIX")
        formatter.calendar = Calendar(identifier: .gregorian)
        formatter.timeZone = TimeZone(secondsFromGMT: 0)
        return formatter
    }()

    /// Formats an epoch day as the fixed display date (04.10.2024) in the
    /// given calendar/zone. The epoch-day → calendar conversion above folds
    /// the target zone into the Date; its Y/M/D is then re-fed to the shared
    /// POSIX formatter as a GMT instant, so the output reads exactly the
    /// target calendar date without mutating the cached formatter.
    static func dayText(_ epochDay: Int64, calendar: Calendar = .current) -> String {
        guard let date = date(epochDay, calendar: calendar) else { return String(epochDay) }
        let components = calendar.dateComponents([.year, .month, .day], from: date)
        var gmt = Calendar(identifier: .gregorian)
        gmt.timeZone = TimeZone(secondsFromGMT: 0)!
        guard let gmtInstant = gmt.date(from: components) else { return String(epochDay) }
        return fixedDayFormatter.string(from: gmtInstant)
    }

    /// Cost as a literal "\(n) <symbol>" — on purpose, NOT the
    /// `cost_amount_fmt` key: the catalog still carries the raw Android
    /// `%1$s`/`%2$s` placeholders, which are not valid NSString formats until
    /// gen-xcstrings converts them (and the symbol rides `CurrencyChoice`
    /// storage, not the catalog). The symbol is the currency selected in
    /// Settings (`CurrencyChoice.stored`, default ₽) — display-only, the
    /// amount is never converted. Grouping follows the app UI language, not
    /// the device region (AppNumberLocale); pass an explicit `symbol` to pin
    /// one (tests).
    static func cost(
        _ cost: Int64,
        symbol: String? = nil,
        locale: Locale = AppNumberLocale.current,
    ) -> String {
        "\(cost.formatted(.number.grouping(.automatic).locale(locale))) \(symbol ?? CurrencyChoice.stored.symbol)"
    }

    /// "42 000 км" / "42,000 km" (the `unit_km` key has the same
    /// unconverted-placeholder problem as `cost_amount_fmt`). Grouping follows
    /// the passed locale — by default the app UI language (AppNumberLocale) —
    /// while the unit itself is requested `.asProvided`.
    static func kilometers(_ km: Int32, locale: Locale = AppNumberLocale.current) -> String {
        Measurement<UnitLength>(value: Double(km), unit: .kilometers)
            .formatted(.measurement(width: .abbreviated, usage: .asProvided).locale(locale))
    }

    /// Resolves a catalog key from the closed category set to a String for
    /// the composed subtitle line (runtime key — cannot be a Text literal).
    static func localizedLabel(_ key: String) -> String {
        String(localized: String.LocalizationValue(key))
    }
}
