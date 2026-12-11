import Foundation
import Observation
import os
import Shared

/// Swift mirror of the Kotlin `WearThreshold` enum class. The Kotlin entries
/// arrive as class statics (`WearThreshold.ok`, …) without exhaustive Swift
/// switching, so the mapping compares them one by one (`==` — KotlinBase
/// routes it to the enum's `equals`); a constant the app does not know yet
/// degrades to `.critical` — the strictest sane bucket: a freshly introduced
/// Kotlin threshold must never read as the harmless OK on a part card.
enum PartsThreshold: String, Equatable {
    case ok, approaching, critical, overdue

    init(_ kotlin: WearThreshold) {
        if kotlin == WearThreshold.ok {
            self = .ok
        } else if kotlin == WearThreshold.approaching {
            self = .approaching
        } else if kotlin == WearThreshold.critical {
            self = .critical
        } else if kotlin == WearThreshold.overdue {
            self = .overdue
        } else {
            self = .critical
        }
    }
}

/// Wear summary of one part; every field except [tracked] is nil when
/// untracked — the Swift value-type mirror of Android's `PartWear`
/// (ui/parts/PartsViewModel.kt). Pure value semantics keep the math
/// trivially testable and give SwiftUI comparable card content.
struct PartWear: Equatable {
    let tracked: Bool
    /// [0..1], the more consumed dimension wins (km vs days).
    let fraction: Float?
    let threshold: PartsThreshold?
    /// intervalKm − distanceDone; negative when past the interval.
    let remainingKm: Int32?
    /// Days until the months-interval due date; negative when past it.
    let remainingDays: Int64?
    let forecastEpochDay: Int64?
}

/// One part prepared for display: the stored row plus its live wear (Android
/// `PartUiModel`). ACTIVE cards render the wear, archive cards ignore it.
/// Not Equatable — the Kotlin entity behind it has no Swift Equatable
/// conformance; tests compare individual fields instead.
struct PartUiModel: Identifiable {
    let entity: PartEntity
    let wear: PartWear

    var id: Int64 { entity.id }
}

/// Pure parts assembly: wear math, active/archive split, remaining-text
/// segmentation. File-level (like the Android `computePartWear`) so tests
/// exercise it without the view model. The formulas mirror Android's
/// ui/parts/PartsViewModel.kt verbatim — same dummy-interval trick, same
/// month-into-days conversion, same forecast from the driving pace.
enum PartsLogic {
    /// Interval stand-in for a dimension the part does not track: `Wear`
    /// requires a positive interval, so an absent one feeds zero consumption
    /// with this dummy (Android `DUMMY_INTERVAL`, PartsViewModel.kt:586).
    static let dummyInterval: Int32 = 1

    /// Days from which the remaining time reads as months, not days.
    static let monthsThresholdDays: Int64 = 100

    /// The 30-day month the Android approximation uses (PartCard.kt:220).
    static let daysPerMonth: Int64 = 30

    // MARK: - Wear (PartsViewModel.kt:428-463)

    /// Wear of one part against its km and/or months interval — whichever
    /// dimension is more consumed wins (`core/wear/Wear.kt`). Dimensions
    /// without data are neutralized by a zero consumption with a dummy
    /// positive interval, exactly like the Android original.
    static func wear(
        part: PartEntity,
        currentOdometerKm: Int32?,
        odometerPoints: [OdometerPoint],
        todayEpochDay: Int64,
    ) -> PartWear {
        // Boxed Kotlin optionals are unwrapped through locals first —
        // chaining `x?.intValue` off a KotlinInt? stalls the Swift 6.3
        // type-checker (iteration-1 lesson, TimelineRow.init).
        let boxedIntervalKm = part.intervalKm
        let intervalKm = boxedIntervalKm.map { Int32($0.intValue) }
        let boxedInstalledKm = part.installedKm
        let installedKm = boxedInstalledKm.map { Int32($0.intValue) }
        let boxedIntervalMonths = part.intervalMonths
        let intervalMonths = boxedIntervalMonths.map { Int32($0.intValue) }
        let tracksDistance = intervalKm != nil && installedKm != nil && currentOdometerKm != nil
        if !tracksDistance && intervalMonths == nil {
            return untracked
        }

        let doneKm = distanceDoneKm(
            installedKm: installedKm,
            currentOdometerKm: currentOdometerKm,
            tracksDistance: tracksDistance,
        )
        let intervalKmArg = intervalKm ?? dummyInterval
        let time = timeArgs(
            installedEpochDay: part.installedEpochDay,
            intervalMonths: intervalMonths,
            todayEpochDay: todayEpochDay,
        )
        let dueEpochDay = intervalMonths.map { plusMonths(epochDay: part.installedEpochDay, months: $0) }

        let fraction = Wear.shared.overallFraction(
            distanceDoneKm: doneKm,
            intervalKm: intervalKmArg,
            daysElapsed: time.daysElapsed,
            intervalDays: time.intervalDays,
        )
        let threshold = PartsThreshold(Wear.shared.threshold(
            distanceDoneKm: doneKm,
            intervalKm: intervalKmArg,
            daysElapsed: time.daysElapsed,
            intervalDays: time.intervalDays,
        ))
        return PartWear(
            tracked: true,
            fraction: fraction,
            threshold: threshold,
            // Android: intervalKm − distanceDoneKm, only when the distance
            // interval really is tracked (PartsViewModel.kt:454-459).
            remainingKm: tracksDistance ? intervalKm.map { $0 - doneKm } : nil,
            remainingDays: dueEpochDay.map { $0 - todayEpochDay },
            forecastEpochDay: forecastEpochDay(
                installedKm: installedKm,
                intervalKm: intervalKm,
                currentOdometerKm: currentOdometerKm,
                odometerPoints: odometerPoints,
                todayEpochDay: todayEpochDay,
            ),
        )
    }

    /// The wear of a part without any computable dimension.
    static var untracked: PartWear {
        PartWear(
            tracked: false,
            fraction: nil,
            threshold: nil,
            remainingKm: nil,
            remainingDays: nil,
            forecastEpochDay: nil,
        )
    }

    /// Kilometers the part ran since its install point, floored at zero
    /// (PartsViewModel.kt:475-487); zero when distance is not tracked.
    private static func distanceDoneKm(
        installedKm: Int32?,
        currentOdometerKm: Int32?,
        tracksDistance: Bool,
    ) -> Int32 {
        if tracksDistance, let installedKm, let currentOdometerKm {
            return max(currentOdometerKm - installedKm, 0)
        }
        return 0
    }

    /// Elapsed/interval days for the time dimension, zeroed when absent
    /// (PartsViewModel.kt:489-511): the months interval converts to days via
    /// the real month length (java-time `plusMonths` clamping), floored at 1.
    private static func timeArgs(
        installedEpochDay: Int64,
        intervalMonths: Int32?,
        todayEpochDay: Int64,
    ) -> (daysElapsed: Int32, intervalDays: Int32) {
        guard let intervalMonths else {
            return (daysElapsed: 0, intervalDays: dummyInterval)
        }
        let intervalDays = max(plusMonths(epochDay: installedEpochDay, months: intervalMonths) - installedEpochDay, 1)
        let daysElapsed = max(todayEpochDay - installedEpochDay, 0)
        return (daysElapsed: Int32(daysElapsed), intervalDays: Int32(intervalDays))
    }

    /// Forecast date from the driving pace, while the km interval still has
    /// room (PartsViewModel.kt:514-533). The pace itself comes from the shared
    /// `OdometerStats` — the same projection the Android app renders.
    private static func forecastEpochDay(
        installedKm: Int32?,
        intervalKm: Int32?,
        currentOdometerKm: Int32?,
        odometerPoints: [OdometerPoint],
        todayEpochDay: Int64,
    ) -> Int64? {
        guard let installedKm, let intervalKm, let currentOdometerKm else { return nil }
        let remainingKm = intervalKm - max(currentOdometerKm - installedKm, 0)
        let targetKm = installedKm + intervalKm
        guard remainingKm > 0 else { return nil }
        let today = todayLocalDate(todayEpochDay)
        return OdometerStats.shared.projectTargetDate(
            points: odometerPoints,
            currentKm: currentOdometerKm,
            targetKm: targetKm,
            today: today,
        )?.toEpochDays()
    }

    // MARK: - Split and ordering (buildPartsUiState, PartsViewModel.kt:358-420)

    /// Splits the vehicle's rows into ACTIVE parts (most worn first) and the
    /// archive (most recently taken off first, no removal date last).
    ///
    /// Kotlin's `sortedByDescending` is stable, so same-fraction parts keep
    /// repository order — Swift's `sorted` is not, hence the explicit source
    /// index tie-breaker. The archive ties on removal day explicitly by id.
    static func split(
        parts: [PartEntity],
        currentOdometerKm: Int32?,
        odometerPoints: [OdometerPoint],
        todayEpochDay: Int64,
    ) -> (active: [PartUiModel], archived: [PartUiModel]) {
        let active = parts
            .enumerated()
            .filter { $0.element.status == PartStatus.active }
            .map { index, entity in
                PartUiModel(
                    entity: entity,
                    wear: wear(
                        part: entity,
                        currentOdometerKm: currentOdometerKm,
                        odometerPoints: odometerPoints,
                        todayEpochDay: todayEpochDay,
                    ),
                )
            }
            .sorted { lhs, rhs in
                let lhsFraction = lhs.wear.fraction ?? -1
                let rhsFraction = rhs.wear.fraction ?? -1
                if lhsFraction != rhsFraction {
                    return lhsFraction > rhsFraction
                }
                return lhs.entity.id < rhs.entity.id
            }
        let archived = parts
            .filter { $0.status != PartStatus.active }
            .map { PartUiModel(entity: $0, wear: untracked) }
            .sorted { lhs, rhs in
                // Boxed KotlinLong? unwrapped through locals — optional
                // chaining straight into a boxed number stalls the Swift
                // 6.3 type-checker (iteration-1 lesson).
                let lhsDay = lhs.entity.removedEpochDay.map { $0.int64Value } ?? Int64.min
                let rhsDay = rhs.entity.removedEpochDay.map { $0.int64Value } ?? Int64.min
                if lhsDay != rhsDay {
                    return lhsDay > rhsDay
                }
                return lhs.entity.id > rhs.entity.id
            }
        return (active: active, archived: archived)
    }

    // MARK: - Remaining-text segmentation (PartCard.kt:151-184)

    /// Which shape the remaining line takes: the error-colored markers, the
    /// quiet untracked note, or the joined `parts_remaining` segments.
    enum RemainingSummary: Equatable {
        case overdue
        case untracked
        case dueNow
        case remaining(km: Int32?, days: Int64?)
    }

    /// The decision part of Android `PartWear.remainingText` — display strings
    /// are assembled on the view side from the catalog.
    static func remainingSummary(_ wear: PartWear) -> RemainingSummary {
        if wear.threshold == .overdue {
            return .overdue
        }
        if wear.remainingKm == nil && wear.remainingDays == nil {
            return .untracked
        }
        let km = wear.remainingKm.flatMap { $0 > 0 ? $0 : nil }
        let days = wear.remainingDays.flatMap { $0 > 0 ? $0 : nil }
        if km == nil && days == nil {
            return .dueNow
        }
        return .remaining(km: km, days: days)
    }

    /// The time segment of the remaining line: months from 100 days up
    /// (30-day months, floored at 1), days otherwise.
    enum TimeSegment: Equatable {
        case months(Int)
        case days(Int)
    }

    static func timeSegment(days: Int64) -> TimeSegment {
        if days >= monthsThresholdDays {
            return .months(Int(max(days / daysPerMonth, 1)))
        }
        return .days(Int(days))
    }

    // MARK: - Epoch-day calendar math (java.time LocalDate, proleptic ISO)

    /// Today's epoch day in the given calendar day (device zone by default) —
    /// the Swift counterpart of `LocalDate.now().toEpochDay()` the Android VM
    /// reads (PartsViewModel.kt:137).
    static func todayEpochDay(now: Date = Date(), timeZone: TimeZone = .current) -> Int64 {
        epochDay(from: now, timeZone: timeZone)
    }

    /// The civil day the given instant falls on, as an epoch day — the exact
    /// mirror-inverse of [date] (and of `TimelineFormatters.date`, which uses
    /// the same Gregorian-UTC decomposition of the day number internally):
    /// decompose y/m/d in a Gregorian calendar of the zone the DatePicker
    /// binding was built in, then count days since 1970-01-01. Only the civil
    /// day is read — the picker's time-of-day never leaks into the number.
    static func epochDay(from date: Date, timeZone: TimeZone = .current) -> Int64 {
        var gregorian = Calendar(identifier: .gregorian)
        gregorian.timeZone = timeZone
        let components = gregorian.dateComponents([.year, .month, .day], from: date)
        return daysFromCivil(
            Int32(components.year ?? 1970),
            Int32(components.month ?? 1),
            Int32(components.day ?? 1),
        )
    }

    /// The DatePicker binding date for an epoch day: local midnight of the
    /// civil date (the total counterpart of `TimelineFormatters.date`, whose
    /// zone rules this mirrors exactly — the day number is decoded in a
    /// Gregorian UTC calendar, the instant is built in the target zone).
    static func date(_ epochDay: Int64, timeZone: TimeZone = .current) -> Date {
        var utc = Calendar(identifier: .gregorian)
        utc.timeZone = TimeZone(secondsFromGMT: 0)!
        let components = utc.dateComponents(
            [.year, .month, .day],
            from: Date(timeIntervalSince1970: TimeInterval(epochDay) * 86_400),
        )
        var localGregorian = Calendar(identifier: .gregorian)
        localGregorian.timeZone = timeZone
        guard let date = localGregorian.date(from: components) else {
            // A valid civil y/m/d decoded from an epoch day is always
            // constructible — reaching this line means the calendar math
            // above is broken, which must be loud.
            preconditionFailure("civil y/m/d from epoch day \(epochDay) is not constructible")
        }
        return date
    }

    /// A kotlinx LocalDate for the given epoch day (the forecast call takes a
    /// `LocalDate` today argument).
    static func todayLocalDate(_ epochDay: Int64) -> Kotlinx_datetimeLocalDate {
        let civil = civilFromDays(epochDay)
        return Kotlinx_datetimeLocalDate(year: civil.year, month: civil.month, day: civil.day)
    }

    /// Adds months with java-time clamping (Jan 31 + 1 month → Feb 28/29).
    /// The month index is 0-based: floorDiv/floorMod by 12 (through Swift's
    /// truncating quotientAndRemainder, adjusted when the remainder goes
    /// negative), then back to 1-based months.
    static func plusMonths(epochDay: Int64, months: Int32) -> Int64 {
        let civil = civilFromDays(epochDay)
        let monthIndex = Int64(civil.month) - 1 + Int64(months)
        let shift = monthIndex.quotientAndRemainder(dividingBy: 12)
        var year = civil.year + Int32(shift.quotient)
        var month = Int32(shift.remainder) + 1
        if month <= 0 {
            month += 12
            year -= 1
        }
        let lastDay = daysInMonth(year: year, month: month)
        return daysFromCivil(year, month, min(civil.day, lastDay))
    }

    /// Proleptic-Gregorian days-from-civil (Howard Hinnant's algorithm) — the
    /// exact epoch-day convention kotlinx `LocalDate` and java.time use.
    static func daysFromCivil(_ year: Int32, _ month: Int32, _ day: Int32) -> Int64 {
        let y = Int64(month <= 2 ? year - 1 : year)
        let era = (y >= 0 ? y : y - 399) / 400
        let yoe = y - era * 400
        let mp = Int64(month > 2 ? month - 3 : month + 9)
        let doy = (153 * mp + 2) / 5 + Int64(day) - 1
        let doe = yoe * 365 + yoe / 4 - yoe / 100 + doy
        return era * 146_097 + doe - 719_468
    }

    /// Inverse of [daysFromCivil].
    static func civilFromDays(_ epochDay: Int64) -> (year: Int32, month: Int32, day: Int32) {
        let z = epochDay + 719_468
        let era = (z >= 0 ? z : z - 146_096) / 146_097
        let doe = z - era * 146_097
        let yoe = (doe - doe / 1460 + doe / 36_524 - doe / 146_096) / 365
        let y = Int32(yoe) + Int32(era) * 400
        let doy = doe - (365 * yoe + yoe / 4 - yoe / 100)
        let mp = (5 * doy + 2) / 153
        let day = Int32(doy - (153 * mp + 2) / 5 + 1)
        let month = Int32(mp + (mp < 10 ? 3 : -9))
        return (year: y + (month <= 2 ? 1 : 0), month: month, day: day)
    }

    private static func daysInMonth(year: Int32, month: Int32) -> Int32 {
        switch month {
        case 1, 3, 5, 7, 8, 10, 12: return 31
        case 4, 6, 9, 11: return 30
        default: return isLeapYear(year) ? 29 : 28
        }
    }

    private static func isLeapYear(_ year: Int32) -> Bool {
        (year % 4 == 0 && year % 100 != 0) || year % 400 == 0
    }
}

/// State holder of the Parts tab (the counterpart of Android's
/// `PartsViewModel`: wear cards, archive, the part mutations and the tire
/// sets — cards, form and the install/store/retire lifecycle). Data arrives
/// through the Kotlin Flow bridge — every callback runs on the main thread
/// (documented on `FlowBridgeKt.subscribe`), so @Observable state is mutated
/// in place; mutations go through the same shared `PartRepository` the
/// Android app uses, and the live observation streams refresh the cards.
@Observable
@MainActor
final class PartsViewModel {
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
    /// Highest recorded reading of the selected car — the current odometer
    /// every part's wear is measured against.
    private(set) var latestOdometerKm: Int32?
    /// Parts on the car right now, most worn first.
    private(set) var activeParts: [PartUiModel] = []
    /// Parts that came off — replaced or removed — with their install/removal
    /// history; no live wear there.
    private(set) var archivedParts: [PartUiModel] = []
    /// Sets on the car or in storage: everything but the retired ones,
    /// repository order (Android `PartsUiState.tireSets`).
    private(set) var tireSets: [TireSetUiModel] = []
    /// Written-off sets for the collapsed retired block, latest retire first
    /// (Android `PartsUiState.retiredTires`).
    private(set) var retiredTires: [TireSetUiModel] = []
    /// True until the first vehicles emission lands; gates the empty state so
    /// first launch never flashes «no car yet» over the loading frame.
    private(set) var initialLoading = true

    /// The selected car, for the header's quiet "make · model" line.
    var selectedVehicle: VehicleEntity? {
        vehicles.first { $0.id == selectedVehicleId }
    }

    private var isRunning = false
    private var vehiclesSubscription: FlowSubscription?
    private var partsSubscription: FlowSubscription?
    private var odometerSubscription: FlowSubscription?
    private var tireSetsSubscription: FlowSubscription?
    private var tireEventsSubscription: FlowSubscription?

    /// Raw emissions kept aside the derived state so the per-vehicle
    /// streams can rebuild the cards together on any one's update.
    private var parts: [PartEntity] = []
    private var odometerEntries: [OdometerEntryEntity] = []
    private var tireSetEntities: [TireSetEntity] = []
    private var tireEvents: [TireSetEventEntity] = []

    private let logger = Logger(
        subsystem: "com.carcarehelper.app.ios",
        category: "parts",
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
        partsSubscription?.cancel()
        odometerSubscription?.cancel()
        tireSetsSubscription?.cancel()
        tireEventsSubscription?.cancel()
    }

    /// Starts observing; call from onAppear. The vehicles stream runs for the
    /// whole lifetime of the screen, the per-vehicle streams follow the
    /// selection (re-subscribed on every change).
    func start() {
        guard !isRunning else { return }
        isRunning = true
        subscribeVehicles()
        // Returning to the tab keeps the selected car's cards on screen while
        // the re-opened streams deliver fresh snapshots; also avoid a second
        // subscribe if vehicles emitted synchronously during subscribeVehicles.
        if selectedVehicleId != nil, partsSubscription == nil, odometerSubscription == nil,
           tireSetsSubscription == nil, tireEventsSubscription == nil {
            subscribeSelectedVehicleData(clearExisting: false)
        }
    }

    /// Stops every stream; call from onDisappear. Kept state (selection,
    /// cards) survives so returning to the tab re-subscribes onto a populated
    /// screen.
    func stop() {
        isRunning = false
        vehiclesSubscription?.cancel()
        partsSubscription?.cancel()
        odometerSubscription?.cancel()
        tireSetsSubscription?.cancel()
        tireEventsSubscription?.cancel()
        vehiclesSubscription = nil
        partsSubscription = nil
        odometerSubscription = nil
        tireSetsSubscription = nil
        tireEventsSubscription = nil
    }

    /// Switches the cards to another car from the header picker — the pick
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
        parts = []
        odometerEntries = []
        tireSetEntities = []
        tireEvents = []
        rebuildDerivedState()
    }

    /// (Re)subscribes ALL part rows + odometer + tire data of the selected
    /// car, cancelling the previous group first — the bridge keeps collecting
    /// until cancelled. Parts are observed across ALL statuses: the
    /// active/archive split is a local concern of this screen (Android does
    /// the same); tire sets likewise arrive across ALL statuses and split
    /// into active/retired here.
    private func subscribeSelectedVehicleData(clearExisting: Bool) {
        partsSubscription?.cancel()
        odometerSubscription?.cancel()
        tireSetsSubscription?.cancel()
        tireEventsSubscription?.cancel()
        partsSubscription = nil
        odometerSubscription = nil
        tireSetsSubscription = nil
        tireEventsSubscription = nil
        if clearExisting {
            clearSelectedVehicleData()
        }
        guard isRunning, let vehicleId = selectedVehicleId else { return }
        partsSubscription = FlowBridgeKt.subscribe(
            dependencies.partRepository.observeAllForVehicle(vehicleId: vehicleId),
            onEach: { [weak self] element in
                guard let self, self.isRunning, self.selectedVehicleId == vehicleId else { return }
                self.parts = (element as? [PartEntity]) ?? []
                self.rebuildDerivedState()
            },
            onError: { [weak self] error in self?.logStreamFailure(error) },
            onDone: {},
        )
        odometerSubscription = FlowBridgeKt.subscribe(
            dependencies.odometerRepository.observeAllForVehicle(vehicleId: vehicleId),
            onEach: { [weak self] element in
                guard let self, self.isRunning, self.selectedVehicleId == vehicleId else { return }
                self.odometerEntries = (element as? [OdometerEntryEntity]) ?? []
                self.rebuildDerivedState()
            },
            onError: { [weak self] error in self?.logStreamFailure(error) },
            onDone: {},
        )
        tireSetsSubscription = FlowBridgeKt.subscribe(
            dependencies.tireSetRepository.observeForVehicle(vehicleId: vehicleId),
            onEach: { [weak self] element in
                guard let self, self.isRunning, self.selectedVehicleId == vehicleId else { return }
                self.tireSetEntities = (element as? [TireSetEntity]) ?? []
                self.rebuildDerivedState()
            },
            onError: { [weak self] error in self?.logStreamFailure(error) },
            onDone: {},
        )
        tireEventsSubscription = FlowBridgeKt.subscribe(
            dependencies.tireSetRepository.observeEventsForVehicle(vehicleId: vehicleId),
            onEach: { [weak self] element in
                guard let self, self.isRunning, self.selectedVehicleId == vehicleId else { return }
                self.tireEvents = (element as? [TireSetEventEntity]) ?? []
                self.rebuildDerivedState()
            },
            onError: { [weak self] error in self?.logStreamFailure(error) },
            onDone: {},
        )
    }

    private func rebuildDerivedState() {
        latestOdometerKm = odometerEntries.map(\.km).max()
        let split = PartsLogic.split(
            parts: parts,
            currentOdometerKm: latestOdometerKm,
            odometerPoints: odometerEntries.map { OdometerPoint(epochDay: $0.epochDay, km: $0.km) },
            todayEpochDay: PartsLogic.todayEpochDay(),
        )
        activeParts = split.active
        archivedParts = split.archived
        let tireSplit = TireSetLogic.uiModels(
            sets: tireSetEntities,
            events: tireEvents,
            currentOdometerKm: latestOdometerKm,
        )
        tireSets = tireSplit.active
        retiredTires = tireSplit.retired
    }

    // MARK: - Mutations (Android PartsViewModel, ui/parts/PartsViewModel.kt)

    /// Persists a new (id == 0) or updated part (Android `savePart`).
    func savePart(_ params: PartParams) {
        Task { [weak self] in
            guard let self else { return }
            do {
                _ = try await dependencies.partRepository.save(params: params)
            } catch {
                logMutationFailure(error)
            }
        }
    }

    /// «Снять»: the part leaves the car for the archive for good, with the
    /// day and odometer of the removal kept next to its install point
    /// (Android `removePart` → `archivePart(REMOVED)`).
    func removePart(
        id: Int64,
        epochDay: Int64,
        odometerKm: Int32?,
    ) {
        Task { [weak self] in
            guard let self else { return }
            await archivePart(id: id, status: PartStatus.removed, epochDay: epochDay, odometerKm: odometerKm)
        }
    }

    /// «Сбросить износ»: the part is serviced in place — the same row
    /// restarts its service life from today at the vehicle's current
    /// odometer, staying ACTIVE with nothing archived and no new row created
    /// (Android `resetPartWear`; the same "current odometer" the wear math
    /// reads: the highest logged km).
    func resetPartWear(id: Int64) {
        Task { [weak self] in
            guard let self else { return }
            do {
                guard let part = try await dependencies.partRepository.getById(id: id) else { return }
                guard part.status == PartStatus.active else { return }
                let currentKm = odometerEntries.map(\.km).max()
                try await dependencies.partRepository.resetWear(
                    id: id,
                    installedEpochDay: PartsLogic.todayEpochDay(),
                    installedKm: currentKm.map { KotlinInt(int: $0) },
                )
            } catch {
                logMutationFailure(error)
            }
        }
    }

    /// Deletes a part row. Guarded to non-ACTIVE parts: an installed part's
    /// install point feeds the wear math, so deleting it would corrupt wear
    /// history (Android `deletePart`) — ACTIVE parts leave through their
    /// remove lifecycle instead, after which the row can be deleted.
    func deletePart(id: Int64) {
        Task { [weak self] in
            guard let self else { return }
            do {
                guard let part = try await dependencies.partRepository.getById(id: id) else { return }
                guard part.status != PartStatus.active else { return }
                try await dependencies.partRepository.deleteById(id: id)
            } catch {
                logMutationFailure(error)
            }
        }
    }

    // MARK: - Tire mutations (Android PartsViewModel, ui/parts/PartsViewModel.kt)

    /// Persists a new or updated tire set (Android `saveTireSet`): the form
    /// passes the row's identity/lifecycle through `TireSetParams` unchanged,
    /// with no history — the recorded tire_set_events stay exactly as they are.
    func saveTireSet(_ params: TireSetParams) {
        Task { [weak self] in
            guard let self else { return }
            do {
                _ = try await dependencies.tireSetRepository.save(params: params)
            } catch {
                logMutationFailure(error)
            }
        }
    }

    /// Installs a set (Android `installTireSet`, step by step): the currently
    /// installed sets (normally one) move to AWAITING — or RETIRED, per the
    /// dialog choice — with their removal point recorded at this swap's
    /// date/odometer, so their mileage freezes at the exact value; the chosen
    /// set becomes INSTALLED at the same point (a stale removal point from
    /// its previous span goes with it — `recordInstall` clears the columns),
    /// a TIRE_SERVICE operation is logged and the odometer reading recorded.
    /// The transition guard runs against the repository, not the possibly
    /// stale card cache — a retired set can never come back (domain rule).
    func installTireSet(
        setId: Int64,
        epochDay: Int64,
        odometerKm: Int32,
        operationTitle: String,
        oldSetToStorage: Bool = true,
    ) {
        Task { [weak self] in
            guard let self else { return }
            guard let vehicleId = selectedVehicleId else { return }
            do {
                guard let target = try await dependencies.tireSetRepository.getById(id: setId) else { return }
                guard TireSetLogic.isValidTransition(from: target.status, to: TireSetStatus.installed) else { return }
                let installed = try await dependencies.tireSetRepository.getInstalledForVehicle(vehicleId: vehicleId)
                for installedSet in installed where installedSet.id != target.id {
                    try await dependencies.tireSetRepository.recordRemoval(
                        id: installedSet.id,
                        status: oldSetToStorage ? TireSetStatus.awaiting : TireSetStatus.retired,
                        removedEpochDay: epochDay,
                        removedKm: KotlinInt(int: odometerKm),
                    )
                }
                try await dependencies.tireSetRepository.save(params: TireSetParams(
                    id: target.id,
                    vehicleId: target.vehicleId,
                    brand: target.brand,
                    model: target.model,
                    size: target.size,
                    season: target.season,
                    status: TireSetStatus.installed,
                    installedEpochDay: KotlinLong(longLong: epochDay),
                    installedKm: KotlinInt(int: odometerKm),
                    // Nil: re-mounting clears any stale removal point from the
                    // set's previous installed span (Android omits them too).
                    removedEpochDay: nil,
                    removedKm: nil,
                    notes: target.notes,
                    history: nil,
                ))
                try await dependencies.tireSetRepository.recordInstall(
                    id: target.id,
                    epochDay: epochDay,
                    odometerKm: KotlinInt(int: odometerKm),
                )
                try await dependencies.operationRepository.save(params: OperationParams(
                    id: 0,
                    vehicleId: vehicleId,
                    epochDay: epochDay,
                    odometerKm: KotlinInt(int: odometerKm),
                    category: OperationCategory.tireService,
                    title: operationTitle,
                    details: nil,
                    partsCost: nil,
                    laborCost: nil,
                    totalCost: nil,
                    place: nil,
                    comment: nil,
                    isMaintenance: false,
                    items: [],
                ))
                await recordOdometer(vehicleId: vehicleId, epochDay: epochDay, odometerKm: odometerKm)
            } catch {
                logMutationFailure(error)
            }
        }
    }

    /// Retires a set (Android `retireTireSet`); retired sets can no longer
    /// change status (domain rule). A set retired straight from the car gets
    /// its removal point captured here — the retire dialog collects no
    /// date/odometer, so "now" and the latest known odometer stand in. A
    /// stored (AWAITING) set keeps the removal point its swap already
    /// recorded (or none, for never-mounted and legacy rows).
    func retireTireSet(setId: Int64) {
        Task { [weak self] in
            guard let self else { return }
            do {
                guard let set = try await dependencies.tireSetRepository.getById(id: setId) else { return }
                guard TireSetLogic.isValidTransition(from: set.status, to: TireSetStatus.retired) else { return }
                if set.status == TireSetStatus.installed {
                    let latest = try await dependencies.odometerRepository.latestForVehicle(vehicleId: set.vehicleId)
                    try await dependencies.tireSetRepository.recordRemoval(
                        id: setId,
                        status: TireSetStatus.retired,
                        removedEpochDay: PartsLogic.todayEpochDay(),
                        removedKm: latest.map { KotlinInt(int: $0.km) },
                    )
                } else {
                    try await dependencies.tireSetRepository.setStatus(
                        id: setId,
                        status: TireSetStatus.retired,
                    )
                }
            } catch {
                logMutationFailure(error)
            }
        }
    }

    /// Archives an ACTIVE part; anything else is left alone (Android
    /// `archivePart`: the status check runs against the repository, not the
    /// possibly-stale card cache).
    private func archivePart(
        id: Int64,
        status: PartStatus,
        epochDay: Int64,
        odometerKm: Int32?,
    ) async {
        do {
            guard let part = try await dependencies.partRepository.getById(id: id) else { return }
            guard part.status == PartStatus.active else { return }
            try await dependencies.partRepository.markRemoved(
                id: id,
                status: status,
                removedEpochDay: epochDay,
                removedKm: odometerKm.map { KotlinInt(int: $0) },
            )
            await recordOdometer(vehicleId: part.vehicleId, epochDay: epochDay, odometerKm: odometerKm)
        } catch {
            logMutationFailure(error)
        }
    }

    /// A removal is a moment the owner looked at the odometer: a reading
    /// that differs from the latest one is worth keeping — it is the baseline
    /// every other part's wear is measured against (Android `recordOdometer`).
    private func recordOdometer(
        vehicleId: Int64,
        epochDay: Int64,
        odometerKm: Int32?,
    ) async {
        guard let odometerKm else { return }
        do {
            let latest = try await dependencies.odometerRepository.latestForVehicle(vehicleId: vehicleId)
            let latestKm = latest?.km
            if latest == nil || latestKm != odometerKm {
                _ = try await dependencies.odometerRepository.add(
                    params: OdometerEntryParams(vehicleId: vehicleId, epochDay: epochDay, km: odometerKm, note: nil),
                )
            }
        } catch {
            logMutationFailure(error)
        }
    }

    /// Room observation flows never fail in normal operation (a corrupt
    /// database would); the failure surfaces in the log instead of a banner
    /// string the catalog does not have yet.
    private func logStreamFailure(_ error: KotlinThrowable?) {
        logger.error("parts data stream failed: \(String(describing: error), privacy: .public)")
    }

    /// Mutations fail only on the same corrupt-database edge; same policy as
    /// [logStreamFailure] — the log carries it, the streams heal the state.
    private func logMutationFailure(_ error: Error) {
        logger.error("parts mutation failed: \(String(describing: error), privacy: .public)")
    }
}
