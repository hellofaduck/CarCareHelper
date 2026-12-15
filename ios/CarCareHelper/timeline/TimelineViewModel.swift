import Observation
import os
import Shared

/// Swift mirror of the Kotlin `OperationCategory` enum class. The Kotlin
/// entries arrive as class statics (`OperationCategory.maintenance`, …)
/// without exhaustive Swift switching, so the mapping compares them one by
/// one (`==` — KotlinBase routes it to the data-class `equals`); an entry the
/// app does not know yet (a new Kotlin constant) degrades to `.other` instead
/// of crashing a screen.
enum TimelineCategory: String, Equatable {
    case maintenance, repair, tuning, tireService, part, other

    /// The catalog key carrying the localized label (category_* keys, shared
    /// with the Android timeline).
    var labelKey: String {
        switch self {
        case .maintenance: return "category_maintenance"
        case .repair: return "category_repair"
        case .tuning: return "category_tuning"
        case .tireService: return "category_tire_service"
        case .part: return "category_part"
        case .other: return "category_other"
        }
    }

    init(_ kotlin: OperationCategory) {
        if kotlin == OperationCategory.maintenance {
            self = .maintenance
        } else if kotlin == OperationCategory.repair {
            self = .repair
        } else if kotlin == OperationCategory.tuning {
            self = .tuning
        } else if kotlin == OperationCategory.tireService {
            self = .tireService
        } else if kotlin == OperationCategory.part {
            self = .part
        } else {
            self = .other
        }
    }
}

/// One row of the merged timeline feed — the Swift value-type mirror of
/// Android's `TimelineRow` (ui/timeline/TimelineRow.kt), carrying only the
/// fields timeline v1 renders. Value semantics keep the merge trivially
/// testable and give SwiftUI stable, comparable row content.
enum TimelineRow: Equatable, Identifiable {
    /// A service/repair record (operations table).
    case operation(OperationRow)
    /// A standalone odometer reading that no same-day operation carries as
    /// its own (the exact Android rule: the (day, km) pair decides).
    case odometer(OdometerRow)

    struct OperationRow: Equatable, Identifiable {
        let id: Int64
        let epochDay: Int64
        let title: String
        let category: TimelineCategory
        let odometerKm: Int32?
        let totalCost: Int64?

        /// Boxed Kotlin numbers arrive as `KotlinInt?`/`KotlinLong?`; Swift
        /// imports their NSNumber accessors as Int/Int64, so the values are
        /// narrowed back to the Kotlin-side widths (they CAME from Int32/
        /// Int64 columns — the conversion cannot lose data). The optional
        /// chain is unwrapped through a local first: chaining directly off
        /// the boxed Kotlin optional makes the Swift 6.3 type-checker bail
        /// out ("failed to produce diagnostic").
        init(entity: OperationEntity) {
            id = entity.id
            epochDay = entity.epochDay
            title = entity.title
            category = TimelineCategory(entity.category)
            let boxedKm = entity.odometerKm
            odometerKm = boxedKm.map { Int32($0.intValue) }
            let boxedCost = entity.totalCost
            totalCost = boxedCost.map { Int64($0.int64Value) }
        }
    }

    struct OdometerRow: Equatable, Identifiable {
        let id: Int64
        let epochDay: Int64
        let km: Int32
    }

    /// Stable identity across emissions. The `op-`/`odo-` namespaces keep ids
    /// unique even though the two tables number rows independently.
    var id: String {
        switch self {
        case .operation(let row): return "op-\(row.id)"
        case .odometer(let row): return "odo-\(row.id)"
        }
    }

    var epochDay: Int64 {
        switch self {
        case .operation(let row): return row.epochDay
        case .odometer(let row): return row.epochDay
        }
    }
}

/// One day block of the feed: the day's rows in feed order plus the header
/// total — the sum of the day's operation costs (Android `DayBlockHeader`).
/// Standalone odometer rows carry no cost and contribute nothing to it.
struct TimelineDayGroup: Equatable, Identifiable {
    let epochDay: Int64
    var rows: [TimelineRow]

    var id: Int64 { epochDay }

    /// Nil when no operation of the day has a positive cost (never shows "0 ₽").
    var totalCost: Int64? {
        let sum = rows.reduce(Int64(0)) { partial, row in
            guard case .operation(let operation) = row, let cost = operation.totalCost else {
                return partial
            }
            return partial + cost
        }
        return sum > 0 ? sum : nil
    }
}

/// Pure feed assembly: operations + standalone odometer readings → day-grouped
/// rows. File-level (like the Android `timelineRows`) so tests exercise it
/// without the view model.
enum TimelineMerge {
    /// The Android dedup key — the pair (epochDay, km). Swift tuples are not
    /// Hashable, hence the tiny value type.
    private struct DayKm: Hashable {
        let epochDay: Int64
        let km: Int32
    }

    /// Merges the two feed sources, newest day first.
    ///
    /// Dedup rule — the EXACT Android rule (`standaloneOdometerChanges`,
    /// ui/timeline/TimelineViewModel.kt): a reading is dropped only when an
    /// operation of the same day carries the SAME km — the (epochDay, km)
    /// pair is the key, so a differing reading on an operation day keeps its
    /// own row, and each entry is matched independently. (Timeline v1
    /// simplified this to "any reading on an operation day"; mirroring
    /// Android precisely now.) Within one day the repository order is kept:
    /// operations first, then standalone readings (Swift's `sorted` is not
    /// stable, so the source index is the explicit tie-breaker).
    static func rows(
        operations: [OperationEntity],
        odometerEntries: [OdometerEntryEntity],
    ) -> [TimelineRow] {
        let carriedByOperations = Set(
            operations.compactMap { operation -> DayKm? in
                // Boxed KotlinInt?, unwrapped like OperationRow.init does.
                guard let km = operation.odometerKm else { return nil }
                return DayKm(epochDay: operation.epochDay, km: Int32(km.intValue))
            }
        )
        let operationRows = operations.map { TimelineRow.operation(TimelineRow.OperationRow(entity: $0)) }
        let odometerRows = odometerEntries
            .filter { entry in !carriedByOperations.contains(DayKm(epochDay: entry.epochDay, km: entry.km)) }
            .map { TimelineRow.odometer(TimelineRow.OdometerRow(id: $0.id, epochDay: $0.epochDay, km: $0.km)) }
        return (operationRows + odometerRows)
            .enumerated()
            .sorted { lhs, rhs in
                if lhs.element.epochDay != rhs.element.epochDay {
                    return lhs.element.epochDay > rhs.element.epochDay
                }
                return lhs.offset < rhs.offset
            }
            .map { $0.element }
    }

    /// Groups already-sorted rows into consecutive day blocks.
    static func dayGroups(from rows: [TimelineRow]) -> [TimelineDayGroup] {
        var groups: [TimelineDayGroup] = []
        for row in rows {
            if let last = groups.last, last.epochDay == row.epochDay {
                groups[groups.count - 1].rows.append(row)
            } else {
                groups.append(TimelineDayGroup(epochDay: row.epochDay, rows: [row]))
            }
        }
        return groups
    }

    /// Splits the day groups into the planned block — days strictly AFTER
    /// `todayEpochDay` — and the history feed. A presentation split mirroring
    /// Android's TimelineScreen: it happens AFTER the merge and the filters
    /// (so the user's picks shrink the planned block with the history), the
    /// rows themselves and the odometer stats are untouched, and the newest-
    /// first order of both halves is preserved. Today itself is history.
    /// `todayEpochDay` comes from `PartsLogic.todayEpochDay` — the app's one
    /// `LocalDate.now().toEpochDay()` counterpart, zone semantics already
    /// covered by its own tests.
    static func splitPlanned(
        from groups: [TimelineDayGroup],
        todayEpochDay: Int64,
    ) -> (planned: [TimelineDayGroup], history: [TimelineDayGroup]) {
        (
            groups.filter { $0.epochDay > todayEpochDay },
            groups.filter { $0.epochDay <= todayEpochDay }
        )
    }
}

/// State holder of the Timeline tab (the counterpart of Android's
/// `TimelineViewModel`, trimmed to v1: no forms or oil checks yet — the two
/// feed settings and the filter bar ARE wired). Data arrives through the
/// Kotlin Flow bridge — every callback runs on the main thread (documented
/// on `FlowBridgeKt.subscribe`), so @Observable state is mutated in place.
@Observable
@MainActor
final class TimelineViewModel {
    private let dependencies: AppDependencies
    /// The shared vehicle-selection store (VehicleSelectionStore) — the
    /// single source of truth every tab reads and writes, so a switch on one
    /// tab is the switch everywhere (Android threads one app-scoped store
    /// through its per-vehicle ViewModels). The model holds no id of its own.
    private let selection: VehicleSelectionStore

    private(set) var vehicles: [VehicleEntity] = []
    /// The selected car's id — read straight from the shared store: nil until
    /// the first resolution; defaults to the first vehicle.
    var selectedVehicleId: Int64? { selection.selectedVehicleId }
    /// Highest recorded reading of the selected car (Android: max by km).
    /// Independent of the "show odometer changes" setting — the hero keeps
    /// the latest km even when the standalone rows are hidden (Android
    /// timelineUiState computes it from the raw entries).
    private(set) var latestOdometerKm: Int32?
    /// The merged, filtered (when the filter bar shows) and day-grouped feed
    /// of the selected car — its HISTORY half (today and earlier). The
    /// future-dated days ride separately in `plannedDayGroups`.
    private(set) var dayGroups: [TimelineDayGroup] = []
    /// The feed's future-dated days — the planned block rendered above the
    /// history (Android TimelineScreen's planned block). Filled by the SAME
    /// merge + filter pipeline (so the picks shrink it with the history);
    /// purely a presentation split — nothing else reads it.
    private(set) var plannedDayGroups: [TimelineDayGroup] = []
    /// True until the first vehicles emission lands; gates the empty state so
    /// first launch never flashes «no car yet» over the loading frame.
    private(set) var initialLoading = true
    /// True while the CURRENT vehicle's per-vehicle subscription pair has not
    /// delivered its first emissions yet. A switch clears the feed before the
    /// new streams answer, so this gates the feed's empty state: «no records»
    /// must not flash over data that is about to arrive. Both streams report
    /// (an emission — or a failure, which shows the error banner) to clear it.
    private(set) var isLoadingFeed = false
    /// True when a per-vehicle feed stream of the selected car reported an
    /// error: the inline banner below the vehicle card shows. Auto-clears on
    /// the next successful emission or a vehicle switch; the user's tap
    /// dismisses it (`dismissErrorBanner`).
    private(set) var showsErrorBanner = false

    // MARK: - Feed settings and filters (Android: TimelineSettingsStore +
    // filterYearFlow/filterKindFlow feeding timelineUiState)

    /// The "show odometer changes" setting (TimelineSettingsKeys). False
    /// collapses the standalone odometer readings to an empty list BEFORE the
    /// merge — operations and the hero's latest km stay (Android
    /// timelineUiState: `changes = emptyList()`). Pushed by the tab, which
    /// reads the @AppStorage key.
    private var showOdometerChanges = TimelineSettingsKeys.defaultShowOdometerChanges
    /// Whether the filter pickers render under the hero. Pushed by the tab.
    private(set) var showsFilterBar = TimelineSettingsKeys.defaultShowTimelineFilters
    /// The user's raw year/work-type pick (Android's filterYearFlow +
    /// filterKindFlow). Kept across stream emissions and vehicle switches;
    /// `filterSelection` below is its coerced DISPLAY form.
    private var pickedFilter = TimelineFilterSelection.all
    /// The pick coerced to the options the current rows actually offer
    /// (`filterYears`/`filterKinds`) — a stale pick silently means «все».
    private(set) var filterSelection = TimelineFilterSelection.all
    /// Distinct years present in the feed, newest first.
    private(set) var filterYears: [Int] = []
    /// Distinct row kinds present in the feed, stable declaration order.
    private(set) var filterKinds: [TimelineRowKind] = []

    /// The selected car, for the header's quiet "make · model" line.
    var selectedVehicle: VehicleEntity? {
        vehicles.first { $0.id == selectedVehicleId }
    }

    private var isRunning = false
    private var vehiclesSubscription: FlowSubscription?
    private var operationsSubscription: FlowSubscription?
    private var odometerSubscription: FlowSubscription?

    /// Raw emissions kept aside the derived state so the two per-vehicle
    /// streams can rebuild the feed together on either one's update.
    private var operations: [OperationEntity] = []
    private var odometerEntries: [OdometerEntryEntity] = []
    /// Which streams of the CURRENT subscription pair already reported their
    /// first emission; `isLoadingFeed` clears when both have.
    private var operationsArrived = false
    private var odometerArrived = false

    private let logger = Logger(
        subsystem: "com.carcarehelper.app",
        category: "timeline",
    )

    init(dependencies: AppDependencies, selection: VehicleSelectionStore) {
        self.dependencies = dependencies
        self.selection = selection
    }

    /// Isolated deinit (SE-0371): runs on the main actor, so the Kotlin
    /// subscriptions (whose `cancel` is safe from any thread) are stopped
    /// exactly once, on the actor where they were created.
    isolated deinit {
        vehiclesSubscription?.cancel()
        operationsSubscription?.cancel()
        odometerSubscription?.cancel()
    }

    /// Starts observing; call from onAppear. The vehicles stream runs for the
    /// whole lifetime of the screen, the per-vehicle streams follow the
    /// selection (re-subscribed on every change).
    func start() {
        guard !isRunning else { return }
        isRunning = true
        subscribeVehicles()
        // Returning to the tab keeps the selected car's feed on screen while
        // the re-opened streams deliver fresh snapshots; also avoid a second
        // subscribe if vehicles emitted synchronously during subscribeVehicles.
        if selectedVehicleId != nil, operationsSubscription == nil, odometerSubscription == nil {
            subscribeSelectedVehicleData(clearExisting: false)
        }
    }

    /// Stops every stream; call from onDisappear. Kept state (selection, feed)
    /// survives so returning to the tab re-subscribes onto a populated screen.
    func stop() {
        isRunning = false
        vehiclesSubscription?.cancel()
        operationsSubscription?.cancel()
        odometerSubscription?.cancel()
        vehiclesSubscription = nil
        operationsSubscription = nil
        odometerSubscription = nil
    }

    /// Switches the feed to another car from the header picker — the pick
    /// lands in the shared store, so every other tab converges on it.
    func selectVehicle(_ id: Int64) {
        guard id != selectedVehicleId, vehicles.contains(where: { $0.id == id }) else { return }
        selection.select(id)
        if isRunning {
            subscribeSelectedVehicleData(clearExisting: true)
        } else {
            clearSelectedVehicleData()
        }
    }

    /// Hides the error banner on the user's tap; a later stream failure shows
    /// it again.
    func dismissErrorBanner() {
        showsErrorBanner = false
    }

    /// Selects the car JUST created from the header's add sheet — the sheet's
    /// completion callback (Android AppShell.kt:99-103 writes the new id
    /// straight into the selection store after the insert). Two timings are
    /// possible and both must work: when the vehicles stream has already
    /// re-emitted with the new row this is a plain `selectVehicle`; when it
    /// has not (the usual case — the Room emission is still in flight), the
    /// store write and the per-vehicle re-subscription happen right away and
    /// the next vehicles emission validates the id through
    /// `ensureVehicleSelection`. That out-of-band write is the one reason
    /// this method exists beside `selectVehicle`, whose guard would reject
    /// an id the local `vehicles` copy does not list yet.
    func selectCreatedVehicle(_ id: Int64) {
        if vehicles.contains(where: { $0.id == id }) {
            selectVehicle(id)
            return
        }
        guard id != selectedVehicleId else { return }
        selection.select(id)
        if isRunning {
            subscribeSelectedVehicleData(clearExisting: true)
        } else {
            clearSelectedVehicleData()
        }
    }

    // MARK: - Feed settings and filter picks (pushed by TimelineTabView)

    /// Applies the "show odometer changes" setting from the Settings tab;
    /// the feed rebuilds immediately (Android: the store's StateFlow feeds
    /// the combine, so a flip re-emits the feed).
    func setShowOdometerChanges(_ show: Bool) {
        guard show != showOdometerChanges else { return }
        showOdometerChanges = show
        rebuildDerivedState()
    }

    /// Applies the "show timeline filters" setting. Hiding the bar also
    /// resets the pick to «все», so re-enabling starts clean; the feed
    /// rebuilds immediately either way.
    func setShowFilters(_ show: Bool) {
        guard show != showsFilterBar else { return }
        showsFilterBar = show
        if !show {
            pickedFilter = TimelineFilterSelection.all
        }
        rebuildDerivedState()
    }

    /// Applies a new year / work-type pick from the pickers (nil = «все»);
    /// the pick persists across stream emissions and vehicle switches and is
    /// coerced to the offered options on every rebuild (Android `setFilter`).
    func setFilter(_ selection: TimelineFilterSelection) {
        guard selection != pickedFilter else { return }
        pickedFilter = selection
        rebuildDerivedState()
    }

    // MARK: - Subscriptions

    private func subscribeVehicles() {
        vehiclesSubscription = FlowBridgeKt.subscribe(
            dependencies.vehicleRepository.observeAll(),
            onEach: { [weak self] element in
                guard let self, self.isRunning else { return }
                // Flow<List<VehicleEntity>> erases its element type at the
                // bridge; the emission lands as NSArray of entities.
                self.vehicles = (element as? [VehicleEntity]) ?? []
                self.initialLoading = false
                self.ensureVehicleSelection()
            },
            onError: { [weak self] error in self?.logStreamFailure(error) },
            onDone: {},
        )
    }

    /// Picks the default vehicle and re-subscribes the per-vehicle streams —
    /// also heals a selection whose vehicle was deleted upstream. The
    /// resolution is WRITTEN back into the shared store (Android's staleness
    /// rule: the stored id wins while its vehicle exists, stale/unset falls
    /// back to the first vehicle), so all tabs converge on the same car.
    private func ensureVehicleSelection() {
        if let selected = selectedVehicleId, vehicles.contains(where: { $0.id == selected }) {
            return
        }
        let nextId = vehicles.first?.id
        guard nextId != selectedVehicleId else { return }
        selection.select(nextId)
        subscribeSelectedVehicleData(clearExisting: true)
    }

    private func clearSelectedVehicleData() {
        operations = []
        odometerEntries = []
        rebuildDerivedState()
    }

    /// (Re)subscribes operations + odometer of the selected car, cancelling
    /// the previous pair first — the bridge keeps collecting until cancelled.
    private func subscribeSelectedVehicleData(clearExisting: Bool) {
        operationsSubscription?.cancel()
        odometerSubscription?.cancel()
        operationsSubscription = nil
        odometerSubscription = nil
        if clearExisting {
            clearSelectedVehicleData()
        }
        guard isRunning, let vehicleId = selectedVehicleId else { return }
        // A fresh subscription generation: both streams must report again
        // before the feed's empty state may render; a previous vehicle's
        // failure banner does not carry over.
        operationsArrived = false
        odometerArrived = false
        isLoadingFeed = true
        showsErrorBanner = false
        operationsSubscription = FlowBridgeKt.subscribe(
            dependencies.operationRepository.observeAllForVehicle(vehicleId: vehicleId),
            onEach: { [weak self] element in
                guard let self, self.isRunning, self.selectedVehicleId == vehicleId else { return }
                self.operations = (element as? [OperationEntity]) ?? []
                self.showsErrorBanner = false // auto-clears on the next success
                self.markStreamArrived(operations: true)
                self.rebuildDerivedState()
            },
            onError: { [weak self] error in
                self?.feedStreamFailed(operations: true, error)
            },
            onDone: {},
        )
        odometerSubscription = FlowBridgeKt.subscribe(
            dependencies.odometerRepository.observeAllForVehicle(vehicleId: vehicleId),
            onEach: { [weak self] element in
                guard let self, self.isRunning, self.selectedVehicleId == vehicleId else { return }
                self.odometerEntries = (element as? [OdometerEntryEntity]) ?? []
                self.showsErrorBanner = false // auto-clears on the next success
                self.markStreamArrived(operations: false)
                self.rebuildDerivedState()
            },
            onError: { [weak self] error in
                self?.feedStreamFailed(operations: false, error)
            },
            onDone: {},
        )
    }

    /// A per-vehicle feed stream failed: surface the error banner, log, and
    /// resolve the loading gate — the failed stream is dead (the bridge
    /// collector terminated), so waiting for its emission would suppress the
    /// feed's empty state forever.
    private func feedStreamFailed(operations: Bool, _ error: KotlinThrowable?) {
        logStreamFailure(error)
        showsErrorBanner = true
        markStreamArrived(operations: operations)
    }

    /// One stream of the current pair reported its first emission — clear the
    /// loading gate once BOTH streams are in (each vehicle switch starts a new
    /// generation in `subscribeSelectedVehicleData`).
    private func markStreamArrived(operations: Bool) {
        if operations {
            operationsArrived = true
        } else {
            odometerArrived = true
        }
        isLoadingFeed = !(operationsArrived && odometerArrived)
    }

    /// The full derived-feed pipeline, mirroring Android's `timelineUiState`
    /// (TimelineViewModel.kt:264-300): merge → option lists → coerce the pick
    /// → filter only while the filter bar shows → planned/history split.
    private func rebuildDerivedState() {
        latestOdometerKm = odometerEntries.map(\.km).max()
        // "Show odometer changes" OFF collapses the standalone readings to an
        // empty list BEFORE the merge — the operations and the hero's latest
        // km stay (Android: `changes = emptyList()`).
        let allRows = TimelineMerge.rows(
            operations: operations,
            odometerEntries: showOdometerChanges ? odometerEntries : [],
        )
        let years = TimelineFiltering.filterYears(in: allRows)
        let kinds = TimelineFiltering.filterKinds(in: allRows)
        filterYears = years
        filterKinds = kinds
        filterSelection = TimelineFiltering.coerce(pickedFilter, years: years, kinds: kinds)
        let visibleRows = showsFilterBar
            ? TimelineFiltering.filterRows(allRows, selection: filterSelection)
            : allRows
        // The planned/history split is the LAST step, after merge and filters
        // (Android: the screen splits `state.rows` — presentation only; the
        // today rule is the shared PartsLogic counterpart of the Android
        // LocalDate.now().toEpochDay()).
        let split = TimelineMerge.splitPlanned(
            from: TimelineMerge.dayGroups(from: visibleRows),
            todayEpochDay: PartsLogic.todayEpochDay(),
        )
        plannedDayGroups = split.planned
        dayGroups = split.history
    }

    /// Room observation flows never fail in normal operation (a corrupt
    /// database would). The per-vehicle feed failures additionally surface in
    /// the error banner (`feedStreamFailed`); the vehicles stream has no
    /// vehicle card to hang a banner under, so its failure stays log-only.
    private func logStreamFailure(_ error: KotlinThrowable?) {
        logger.error("timeline data stream failed: \(String(describing: error), privacy: .public)")
    }
}
