import Foundation
import Observation
import os
import Shared

/// The validated vehicle form input — the Swift mirror of Android's
/// `VehicleFormInput` (ui/profile/ProfileViewModel.kt:37-44). The form layer
/// hands this over already trimmed; the optional fields arrive blank-free or
/// nil; `year` is Int32? (the Kotlin Int width).
struct VehicleFormInput: Equatable {
    let name: String
    let make: String
    let model: String
    let year: Int32?
    let vin: String?
    let stsNumber: String?
}

/// One "cost per calendar year" row of the statistics card.
struct VehicleYearCost: Equatable {
    let year: Int
    let total: Int64
}

/// One "kilometres per calendar year" row of the statistics card.
struct VehicleYearKm: Equatable {
    let year: Int
    let km: Int32
}

/// One top-spend row keyed by the stored category NAME — exactly like
/// Android's `Pair<String, Long>` rows (localized at the render site, an
/// unknown name falls back to itself there).
struct VehicleCategoryTotal: Equatable {
    let name: String
    let total: Int64
}

/// One top-spend row keyed by the operation's place.
struct VehiclePlaceTotal: Equatable {
    let name: String
    let total: Int64
}

/// Aggregated spend and mileage numbers for the statistics screen — the Swift
/// value-type mirror of Android's `VehicleStatsUiState`
/// (ui/profile/ProfileViewModel.kt:47-64). The row lists arrive pre-sorted the
/// way Android's `statsOf` leaves them: years newest first, the top lists
/// amount-descending.
struct VehicleStatsUiState: Equatable {
    var hasExpenses = false
    var totalCost: Int64 = 0
    /// Cost per calendar year, newest year first.
    var byYear: [VehicleYearCost] = []
    /// Kilometres driven per year (from the odometer log), newest year first.
    var kmByYear: [VehicleYearKm] = []
    /// Category names to total, top 3.
    var topCategories: [VehicleCategoryTotal] = []
    /// Places to total, top 3.
    var topPlaces: [VehiclePlaceTotal] = []
    /// Max minus min of the odometer log — distance covered while tracking.
    /// Nil until at least two readings exist: with a single point the span is
    /// always 0 km, which reads as a broken stat rather than a real value
    /// (Android's own caveat on the field).
    var mileageLoggedKm: Int32?
}

/// Pure fold of the operation log and the odometer log into display-ready
/// stats — the Swift mirror of Android's `statsOf` (ProfileViewModel.kt:293-337)
/// together with the `CostStats` / `OdometerStats.kmByYear` core math it
/// delegates to. Reimplemented as a value-type fold instead of calling the
/// Kotlin core because the results are ORDERED map/Pair collections whose
/// ordering does not survive the NSDictionary bridge; the semantics are
/// mirrored line by line (`TimelineMerge` takes the same approach for the
/// feed). File-level so tests exercise it without the view model.
enum ProfileStats {
    /// The `CostEntry` mirror: the operation fields the stats actually use.
    private typealias CostEntry = (
        epochDay: Int64,
        category: String,
        place: String?,
        totalCost: Int64,
    )

    /// Android TOP_N (ProfileViewModel.kt:351): the top lists cut at 3.
    private static let topLimit = 3

    /// A mileage span needs at least two distinct odometer points to be
    /// meaningful (ProfileViewModel.kt:354).
    private static let minOdometerPointsForSpan = 2

    /// Folds the raw rows into the display state (Android `statsOf`).
    static func stats(
        odometerEntries: [OdometerEntryEntity],
        operations: [OperationEntity],
    ) -> VehicleStatsUiState {
        let costEntries: [CostEntry] = operations.compactMap { operation in
            guard let cost = costOf(operation) else { return nil }
            return (
                epochDay: operation.epochDay,
                category: operation.category.name,
                place: operation.place,
                totalCost: cost,
            )
        }
        var state = VehicleStatsUiState()
        state.hasExpenses = !costEntries.isEmpty
        state.totalCost = costEntries.reduce(Int64(0)) { $0 + $1.totalCost }
        state.byYear = costsByYear(costEntries)
        state.kmByYear = kmByYear(odometerEntries)
        state.topCategories = topTotals(
            from: costEntries.map { (name: $0.category, total: $0.totalCost) },
        ).map { VehicleCategoryTotal(name: $0.name, total: $0.total) }
        state.topPlaces = topTotals(
            from: costEntries.compactMap { entry -> (name: String, total: Int64)? in
                // Null or blank places are excluded (CostStats.byPlace) —
                // they are not useful for "where do I spend most" lists; the
                // stored (untrimmed) text stays the row's key, like Android's.
                guard let place = entry.place,
                      !place.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else {
                    return nil
                }
                return (name: place, total: entry.totalCost)
            },
        ).map { VehiclePlaceTotal(name: $0.name, total: $0.total) }
        if odometerEntries.count >= minOdometerPointsForSpan,
           let maxKm = odometerEntries.map(\.km).max(),
           let minKm = odometerEntries.map(\.km).min() {
            state.mileageLoggedKm = maxKm - minKm
        }
        return state
    }

    /// Explicit total, else the sum of parts+labor when at least one is
    /// present, else the operation costs nothing (Android `costOf`,
    /// ProfileViewModel.kt:340-349). Boxed Kotlin optionals are unwrapped
    /// through locals first (the Swift 6.3 checker lesson).
    static func costOf(_ operation: OperationEntity) -> Int64? {
        let boxedTotal = operation.totalCost
        if let total = boxedTotal.map({ $0.int64Value }) { return total }
        let boxedParts = operation.partsCost
        let boxedLabor = operation.laborCost
        let parts = boxedParts.map { $0.int64Value }
        let labor = boxedLabor.map { $0.int64Value }
        guard parts != nil || labor != nil else { return nil }
        return (parts ?? 0) + (labor ?? 0)
    }

    /// The Gregorian year of an epoch day — kotlinx-datetime defines epoch
    /// days against the UTC day (`LocalDate.fromEpochDays`, CostStats.byYear),
    /// so the year is read off a Gregorian calendar pinned to UTC, the same
    /// zone rule `TimelineFormatters.date` uses for the feed's day headers.
    static func year(ofEpochDay epochDay: Int64) -> Int {
        var gregorian = Calendar(identifier: .gregorian)
        gregorian.timeZone = TimeZone(secondsFromGMT: 0)!
        return gregorian.component(
            .year,
            from: Date(timeIntervalSince1970: TimeInterval(epochDay) * 86_400),
        )
    }

    /// Total cost per calendar year, newest year first (CostStats.byYear plus
    /// the call-site `sortedByDescending`).
    private static func costsByYear(_ entries: [CostEntry]) -> [VehicleYearCost] {
        var totals: [Int: Int64] = [:]
        for entry in entries {
            totals[year(ofEpochDay: entry.epochDay), default: 0] += entry.totalCost
        }
        return totals.map { VehicleYearCost(year: $0.key, total: $0.value) }
            .sorted { $0.year > $1.year }
    }

    /// Kilometres driven per calendar year, newest year first — the exact
    /// `OdometerStats.kmByYear` semantics: each consecutive pair of readings
    /// (sorted by day) adds `later.km − earlier.km` to the LATER reading's
    /// year (a reading closes the interval it ends); the first reading only
    /// sets the baseline, and a negative delta (a corrected or wound-back
    /// odometer) counts as zero so one bad entry cannot eat a whole year.
    static func kmByYear(_ entries: [OdometerEntryEntity]) -> [VehicleYearKm] {
        guard entries.count >= 2 else { return [] }
        // Kotlin's sortedBy is stable; Swift's sorted is not — the source
        // index is the explicit tie-breaker (the established pattern).
        let sorted = entries.enumerated()
            .sorted { lhs, rhs in
                if lhs.element.epochDay != rhs.element.epochDay {
                    return lhs.element.epochDay < rhs.element.epochDay
                }
                return lhs.offset < rhs.offset
            }
            .map { $0.element }
        var totals: [Int: Int32] = [:]
        var previous = sorted[0]
        for point in sorted.dropFirst() {
            let driven = point.km - previous.km
            if driven > 0 {
                totals[year(ofEpochDay: point.epochDay), default: 0] += driven
            }
            previous = point
        }
        return totals.map { VehicleYearKm(year: $0.key, km: $0.value) }
            .sorted { $0.year > $1.year }
    }

    /// Groups by name → summed, amount-descending, ties keep first-appearance
    /// order (Kotlin: LinkedHashMap grouping + a STABLE sortedByDescending —
    /// the explicit first-appearance index reproduces the tie rule), cut at
    /// the top list's limit (CostStats.byCategory / CostStats.byPlace).
    private static func topTotals(
        from entries: [(name: String, total: Int64)],
    ) -> [(name: String, total: Int64)] {
        var order: [String] = []
        var totals: [String: Int64] = [:]
        for entry in entries {
            if totals[entry.name] == nil {
                order.append(entry.name)
            }
            totals[entry.name, default: 0] += entry.total
        }
        return order
            .enumerated()
            .map { (index: $0.offset, name: $0.element) }
            .sorted { lhs, rhs in
                let lhsTotal = totals[lhs.name] ?? 0
                let rhsTotal = totals[rhs.name] ?? 0
                if lhsTotal != rhsTotal {
                    return lhsTotal > rhsTotal
                }
                return lhs.index < rhs.index
            }
            .prefix(topLimit)
            .map { (name: $0.name, total: totals[$0.name] ?? 0) }
    }
}

/// The oil picture the profile screens render — the value-type mirror of the
/// fields Android's `OilOverview` carries into `OilCheckSection`
/// (data/repository/OilRepository.kt:24-28): the check history (newest first)
/// plus the reminder intervals (nil days = reminder off; nil km = days-only
/// cadence). `OilCheckEntity` rows stay as the bridge hands them over.
struct OilCheckUiState {
    var checks: [OilCheckEntity] = []
    var intervalDays: Int32?
    var intervalKm: Int32?
}

/// State holder behind both vehicle screens opened from the Timeline header —
/// the counterpart of Android's `ProfileViewModel` (ui/profile): the vehicle's
/// own fields, the statistics card, the oil checks card (the Android card
/// lives in VehicleStatsScreen, rendered by the same view model), the СТС
/// documents/attachments of the profile form and the danger zone. Data
/// arrives through the Kotlin Flow bridge — every callback runs on the main
/// thread (documented on `FlowBridgeKt.subscribe`), so @Observable state is
/// mutated in place.
@Observable
@MainActor
final class ProfileViewModel {
    private let dependencies: AppDependencies

    /// The car this screen was opened for — fixed at presentation. Android
    /// chases the selection store while its dialog is open (the switcher bar
    /// stays reachable above the dialog); the iOS cover/sheet blocks the
    /// Timeline header, so the id never changes under an open screen.
    let vehicleId: Int64

    /// The observed row of `vehicleId`; nil until the vehicles stream answers.
    private(set) var vehicle: VehicleEntity?
    /// The live statistics of the selected car.
    private(set) var stats = VehicleStatsUiState()
    /// The live oil picture of the selected car (checks + reminder intervals).
    private(set) var oil = OilCheckUiState()
    /// СТС front-side photo, at most the latest one (Android
    /// `ProfileUiState.stsFront`, ProfileViewModel.kt:70-72).
    private(set) var stsFront: AttachmentEntity?
    /// СТС back-side photo, at most the latest one.
    private(set) var stsBack: AttachmentEntity?
    /// Pre-two-sided-СТС attachments (generic VEHICLE files) kept visible;
    /// the form caps the thumbnail row (Android `otherAttachments`).
    private(set) var otherAttachments: [AttachmentEntity] = []

    /// How many timeline records the car has — the vehicle delete confirm
    /// names it (Android `ProfileUiState.operationsCount`).
    var operationsCount: Int { operations.count }

    /// The private-storage writer for picked documents. The app default
    /// resolves against the real Documents dir; tests redirect it to a
    /// temporary root (the file paths and rows move together).
    private let attachmentStore: AttachmentStore

    private var isRunning = false
    private var vehiclesSubscription: FlowSubscription?
    private var operationsSubscription: FlowSubscription?
    private var odometerSubscription: FlowSubscription?
    private var oilOverviewSubscription: FlowSubscription?
    private var stsFrontSubscription: FlowSubscription?
    private var stsBackSubscription: FlowSubscription?
    private var otherAttachmentsSubscription: FlowSubscription?

    /// Raw emissions kept aside the derived state so the two per-vehicle
    /// streams can rebuild the stats together on either one's update.
    private var operations: [OperationEntity] = []
    private var odometerEntries: [OdometerEntryEntity] = []

    private let logger = Logger(
        subsystem: "com.carcarehelper.app.ios",
        category: "profile",
    )

    init(
        dependencies: AppDependencies,
        vehicleId: Int64,
        attachmentStore: AttachmentStore = AttachmentStore(),
    ) {
        self.dependencies = dependencies
        self.vehicleId = vehicleId
        self.attachmentStore = attachmentStore
    }

    /// The absolute file URL of a stored relative attachment path — the
    /// form's thumbnail decoder resolves files through this, so a redirected
    /// store keeps rows and files consistent.
    func attachmentURL(_ fileName: String) -> URL {
        attachmentStore.url(for: fileName)
    }

    /// Isolated deinit (SE-0371): runs on the main actor, so the Kotlin
    /// subscriptions (whose `cancel` is safe from any thread) are stopped
    /// exactly once, on the actor where they were created.
    isolated deinit {
        vehiclesSubscription?.cancel()
        operationsSubscription?.cancel()
        odometerSubscription?.cancel()
        oilOverviewSubscription?.cancel()
        stsFrontSubscription?.cancel()
        stsBackSubscription?.cancel()
        otherAttachmentsSubscription?.cancel()
    }

    /// Starts observing; call from onAppear. All streams run for the whole
    /// lifetime of the screen (the vehicle id is fixed).
    func start() {
        guard !isRunning else { return }
        isRunning = true
        subscribeVehicles()
        subscribeVehicleData()
        subscribeOilOverview()
        subscribeAttachments()
    }

    /// Stops every stream; call from onDisappear.
    func stop() {
        isRunning = false
        vehiclesSubscription?.cancel()
        operationsSubscription?.cancel()
        odometerSubscription?.cancel()
        oilOverviewSubscription?.cancel()
        stsFrontSubscription?.cancel()
        stsBackSubscription?.cancel()
        otherAttachmentsSubscription?.cancel()
        vehiclesSubscription = nil
        operationsSubscription = nil
        odometerSubscription = nil
        oilOverviewSubscription = nil
        stsFrontSubscription = nil
        stsBackSubscription = nil
        otherAttachmentsSubscription = nil
    }

    /// Updates the full profile of `existing`, keeping its creation date
    /// (Android `saveProfile`, ProfileViewModel.kt:174-192).
    func saveProfile(
        existing: VehicleEntity,
        input: VehicleFormInput,
    ) {
        let repository = dependencies.vehicleRepository
        Task {
            do {
                _ = try await repository.save(
                    params: VehicleParams(
                        id: existing.id,
                        name: input.name,
                        make: input.make,
                        model: input.model,
                        year: input.year.map { KotlinInt(int: $0) },
                        vin: input.vin,
                        stsNumber: input.stsNumber,
                        createdAtEpochDay: existing.createdAtEpochDay,
                    ),
                )
            } catch {
                logger.error("vehicle save failed: \(String(describing: error), privacy: .public)")
            }
        }
    }

    /// Inserts a NEW car from the create-mode profile form and returns its
    /// row id — the counterpart of Android's add flow (AppShell.kt:90-104 and
    /// TimelineScreen's empty-state AddVehicleDialog: `save` with
    /// `createdAtEpochDay = LocalDate.now().toEpochDay()`, then the new id
    /// lands in the selection store). The form hands the input over already
    /// validated by `VehicleProfileFormState` — the exact rules the edit path
    /// runs (make and model required, a present year must parse, texts save
    /// trimmed, optionals blank-free or nil). `id: 0` is the Room insert
    /// marker and `createdAtEpochDay` is today: the Kotlin default parameter
    /// is not exported to Swift, so both are supplied explicitly (the same
    /// shape ImportViewModel.createImportTargetVehicle passes). Unlike the
    /// fire-and-forget mutations above this call is `async`: the caller (the
    /// create-mode sheet) needs the new id to select the car right away.
    /// Returns nil when the insert failed (logged); the sheet stays open.
    func createVehicle(_ input: VehicleFormInput) async -> Int64? {
        let repository = dependencies.vehicleRepository
        do {
            let saved = try await repository.save(params: VehicleParams(
                id: 0,
                name: input.name,
                make: input.make,
                model: input.model,
                year: input.year.map { KotlinInt(int: $0) },
                vin: input.vin,
                stsNumber: input.stsNumber,
                createdAtEpochDay: PartsLogic.todayEpochDay(),
            ))
            // save bridges as `throws -> KotlinLong` (non-optional) — the
            // `saved?.int64Value` chaining ImportViewModel gets away with is
            // only because its call sits behind `try?`.
            return saved.int64Value
        } catch {
            logger.error("vehicle create failed: \(String(describing: error), privacy: .public)")
            return nil
        }
    }

    /// Deletes the car for good (Android `deleteVehicle`,
    /// ProfileViewModel.kt:159-171). The database cascades every child row —
    /// records, consumables, tire sets with their history, insurances, plans,
    /// odometer log, oil checks with their reminder config — while the
    /// attachment FILES go first, hand in hand with their rows: for each
    /// owner of `vehicleAttachmentOwners` the rows are read, each file is
    /// removed from private storage, then the rows themselves are dropped;
    /// only afterwards does the vehicle row go. There is no iOS selection
    /// store to reset: the Timeline keeps the selection in memory, and its
    /// `ensureVehicleSelection` re-picks the first car left as soon as the
    /// vehicles stream re-emits without the deleted row.
    func deleteVehicle(_ vehicle: VehicleEntity) {
        let repository = dependencies.vehicleRepository
        let attachmentRepository = dependencies.attachmentRepository
        let store = attachmentStore
        Task {
            do {
                for ownerType in Self.vehicleAttachmentOwners {
                    let rows = try await attachmentRepository.getFor(
                        ownerType: ownerType,
                        ownerId: vehicle.id,
                    )
                    for row in rows {
                        store.remove(fileName: row.fileName)
                    }
                    try await attachmentRepository.deleteForOwner(
                        ownerType: ownerType,
                        ownerId: vehicle.id,
                    )
                }
                _ = try await repository.deleteById(id: vehicle.id)
            } catch {
                logger.error("vehicle delete failed: \(String(describing: error), privacy: .public)")
            }
        }
    }

    /// Copies a picked СТС photo of `side` into private storage and registers
    /// it (Android `attachStsPhoto`, ProfileViewModel.kt:253-279). The write
    /// is ADD-only — every pick stores a fresh
    /// `attachments/<prefix>-<epoch millis>` file and a NEW row; nothing
    /// deletes the previous one (the button's «Replace» wording
    /// notwithstanding, ProfileScreen.kt:297-305). The screen simply shows the
    /// latest row (the DAO orders by id); older rows and files live on until
    /// the vehicle delete walks them all away.
    func attachStsPhoto(
        side: AttachmentOwnerType,
        data: Data?,
        mime: String?,
    ) {
        precondition(side == .stsFront || side == .stsBack, "not a СТС side: \(side)")
        let repository = dependencies.attachmentRepository
        let store = attachmentStore
        let vehicleId = vehicleId
        Task {
            // Android: `mimeType ?: resolver.getType(uri) ?: FALLBACK_MIME`
            // (AttachmentSaver.kt:49) — the picker item carries UTTypes; a
            // missing one falls back to the same octet-stream.
            let type = mime ?? Self.fallbackMime
            guard let data,
                  let saved = store.save(
                      data: data,
                      mime: type,
                      prefix: side == .stsFront ? Self.stsFrontPrefix : Self.stsBackPrefix,
                  ) else {
                // Android emits `attachmentFailures` → a toast; the iOS
                // screens surface failures in the log (the Plan tab's
                // convention).
                logger.error("attachment save failed")
                return
            }
            do {
                _ = try await repository.add(params: AttachmentParams(
                    ownerType: side,
                    ownerId: vehicleId,
                    fileName: saved.fileName,
                    mimeType: saved.mimeType,
                    createdAtEpochDay: PartsLogic.todayEpochDay(),
                ))
            } catch {
                logger.error(
                    "attachment register failed: \(String(describing: error), privacy: .public)",
                )
            }
        }
    }

    /// Persists the oil check reminder interval; nil turns the reminder off
    /// (Android `setOilReminderInterval`, ProfileViewModel.kt:198-203).
    /// A newly recorded check resets the countdown whatever the interval is.
    func setOilReminderInterval(_ days: Int32?) {
        let repository = dependencies.oilRepository
        let vehicleId = vehicleId
        Task {
            do {
                try await repository.setReminderInterval(
                    vehicleId: vehicleId,
                    intervalDays: days.map { KotlinInt(int: $0) },
                )
            } catch {
                logger.error("oil interval save failed: \(String(describing: error), privacy: .public)")
            }
        }
    }

    /// Persists the optional mileage interval of the oil reminder; nil clears
    /// it (Android `setOilReminderIntervalKm`, ProfileViewModel.kt:210-215).
    /// No-op while the reminder itself is off — there is no config row to
    /// extend, and a km cadence never runs on its own (the repository
    /// early-returns; the call is still fire-and-forget).
    func setOilReminderIntervalKm(_ km: Int32?) {
        let repository = dependencies.oilRepository
        let vehicleId = vehicleId
        Task {
            do {
                try await repository.setReminderIntervalKm(
                    vehicleId: vehicleId,
                    intervalKm: km.map { KotlinInt(int: $0) },
                )
            } catch {
                logger.error("oil km interval save failed: \(String(describing: error), privacy: .public)")
            }
        }
    }

    /// Writes one recorded oil level check into the car's history (Android
    /// `recordOilCheck`, ProfileViewModel.kt:218-246). A reading ABOVE the
    /// car's current one also moves the odometer log in the background — the
    /// timeline then shows the combined "level + mileage" row for this check.
    func recordOilCheck(_ input: OilCheckInput) {
        let repository = dependencies.oilRepository
        let odometerRepository = dependencies.odometerRepository
        let vehicleId = vehicleId
        Task {
            do {
                _ = try await repository.recordCheck(params: OilCheckParams(
                    vehicleId: vehicleId,
                    epochDay: input.epochDay,
                    odometerKm: input.odometerKm.map { KotlinInt(int: $0) },
                    // levelPercent is a NON-null Kotlin Int — it bridges as a
                    // plain Int32 (only nullable Ints arrive boxed).
                    levelPercent: input.levelPercent,
                ))
                let km = input.odometerKm
                if let km {
                    let latest = try await odometerRepository.latestForVehicle(vehicleId: vehicleId)
                    let latestKm = latest?.km
                    // Android: `latest == null || km > latest.km` — the km
                    // column is non-null, so a nil here means no entry at all.
                    if latestKm.map({ km > $0 }) ?? true {
                        _ = try await odometerRepository.add(params: OdometerEntryParams(
                            vehicleId: vehicleId,
                            epochDay: input.epochDay,
                            km: km,
                            note: nil,
                        ))
                    }
                }
            } catch {
                logger.error("oil check save failed: \(String(describing: error), privacy: .public)")
            }
        }
    }

    /// Drops a mistyped oil check from the car's history (Android
    /// `deleteOilCheck`, ProfileViewModel.kt:249-251). Deleting the LAST one
    /// also rewinds the reminder countdown (OilRepository.deleteCheck).
    func deleteOilCheck(id: Int64) {
        let repository = dependencies.oilRepository
        Task {
            do {
                _ = try await repository.deleteCheck(id: id)
            } catch {
                logger.error("oil check delete failed: \(String(describing: error), privacy: .public)")
            }
        }
    }

    // MARK: - Subscriptions

    /// The vehicle's own row (the screen's loading gate + the form's save
    /// anchor). Android resolves it through the selection store's flow; the
    /// fixed id reduces that to a lookup by id over the same `observeAll`.
    private func subscribeVehicles() {
        vehiclesSubscription = FlowBridgeKt.subscribe(
            dependencies.vehicleRepository.observeAll(),
            onEach: { [weak self] element in
                guard let self, self.isRunning else { return }
                // Flow<List<VehicleEntity>> erases its element type at the
                // bridge; the emission lands as NSArray of entities.
                let vehicles = (element as? [VehicleEntity]) ?? []
                self.vehicle = vehicles.first { $0.id == self.vehicleId }
            },
            onError: { [weak self] error in self?.logStreamFailure(error) },
            onDone: {},
        )
    }

    /// (Re)subscribes the operations + odometer of the car, cancelling the
    /// previous pair first — the bridge keeps collecting until cancelled.
    private func subscribeVehicleData() {
        operationsSubscription?.cancel()
        odometerSubscription?.cancel()
        operationsSubscription = nil
        odometerSubscription = nil
        operations = []
        odometerEntries = []
        operationsSubscription = FlowBridgeKt.subscribe(
            dependencies.operationRepository.observeAllForVehicle(vehicleId: vehicleId),
            onEach: { [weak self] element in
                guard let self, self.isRunning else { return }
                self.operations = (element as? [OperationEntity]) ?? []
                self.rebuildStats()
            },
            onError: { [weak self] error in self?.logStreamFailure(error) },
            onDone: {},
        )
        odometerSubscription = FlowBridgeKt.subscribe(
            dependencies.odometerRepository.observeAllForVehicle(vehicleId: vehicleId),
            onEach: { [weak self] element in
                guard let self, self.isRunning else { return }
                self.odometerEntries = (element as? [OdometerEntryEntity]) ?? []
                self.rebuildStats()
            },
            onError: { [weak self] error in self?.logStreamFailure(error) },
            onDone: {},
        )
    }

    /// The stats re-fold from scratch on every emission — the fold is cheap
    /// and the row counts are small (the Android combine does the same).
    private func rebuildStats() {
        stats = ProfileStats.stats(
            odometerEntries: odometerEntries,
            operations: operations,
        )
    }

    /// The car's oil picture — checks (newest first) + reminder intervals in
    /// one stream (Android VehicleStatsScreen.kt:64-71 keeps the same dedicated
    /// Room stream instead of folding it into the uiState combine). Runs for
    /// the whole screen lifetime, like the other per-vehicle streams here.
    private func subscribeOilOverview() {
        oilOverviewSubscription = FlowBridgeKt.subscribe(
            dependencies.oilRepository.observeOverviewForVehicle(vehicleId: vehicleId),
            onEach: { [weak self] element in
                guard let self, self.isRunning else { return }
                let overview = element as? OilOverview
                let boxedDays = overview?.reminderIntervalDays
                let boxedKm = overview?.reminderIntervalKm
                self.oil = OilCheckUiState(
                    checks: overview?.checks ?? [],
                    intervalDays: boxedDays.map { Int32($0.intValue) },
                    intervalKm: boxedKm.map { Int32($0.intValue) },
                )
            },
            onError: { [weak self] error in self?.logStreamFailure(error) },
            onDone: {},
        )
    }

    /// The car's СТС front/back photos and its generic VEHICLE attachments —
    /// three Room streams (Android combines the same `observeFor` calls into
    /// its uiState, ProfileViewModel.kt:128-136). Each runs for the whole
    /// screen lifetime, like the other per-vehicle streams here.
    private func subscribeAttachments() {
        stsFrontSubscription = FlowBridgeKt.subscribe(
            dependencies.attachmentRepository.observeFor(ownerType: .stsFront, ownerId: vehicleId),
            onEach: { [weak self] element in
                guard let self, self.isRunning else { return }
                // The DAO orders rows by id, so the LAST row is the latest —
                // Android's `stsFront.lastOrNull()` (ProfileViewModel.kt:135).
                self.stsFront = ((element as? [AttachmentEntity]) ?? []).last
            },
            onError: { [weak self] error in self?.logStreamFailure(error) },
            onDone: {},
        )
        stsBackSubscription = FlowBridgeKt.subscribe(
            dependencies.attachmentRepository.observeFor(ownerType: .stsBack, ownerId: vehicleId),
            onEach: { [weak self] element in
                guard let self, self.isRunning else { return }
                self.stsBack = ((element as? [AttachmentEntity]) ?? []).last
            },
            onError: { [weak self] error in self?.logStreamFailure(error) },
            onDone: {},
        )
        otherAttachmentsSubscription = FlowBridgeKt.subscribe(
            dependencies.attachmentRepository.observeFor(ownerType: .vehicle, ownerId: vehicleId),
            onEach: { [weak self] element in
                guard let self, self.isRunning else { return }
                // The full list — the form caps the visible thumbnails
                // (Android passes `others` wholesale, ProfileViewModel.kt:137).
                self.otherAttachments = (element as? [AttachmentEntity]) ?? []
            },
            onError: { [weak self] error in self?.logStreamFailure(error) },
            onDone: {},
        )
    }

    /// The attachment owner types whose rows belong to the car itself —
    /// Android `VEHICLE_ATTACHMENT_OWNERS` (ProfileViewModel.kt:286-288).
    private static let vehicleAttachmentOwners: [AttachmentOwnerType] = [.stsFront, .stsBack, .vehicle]

    /// Android `STS_FRONT_PREFIX` (ProfileViewModel.kt:283).
    private static let stsFrontPrefix = "doc-sts-front"

    /// Android `STS_BACK_PREFIX` (ProfileViewModel.kt:284).
    private static let stsBackPrefix = "doc-sts-back"

    /// Android `FALLBACK_MIME` (AttachmentSaver.kt:75) — a pick the system
    /// reports no mime for keeps the same opaque type.
    private static let fallbackMime = "application/octet-stream"

    /// Room observation flows never fail in normal operation (a corrupt
    /// database would); the failure surfaces in the log instead of a banner
    /// string the catalog does not have yet (the Plan tab's convention).
    private func logStreamFailure(_ error: KotlinThrowable?) {
        logger.error("profile data stream failed: \(String(describing: error), privacy: .public)")
    }
}
