import Foundation
import Observation
import SwiftUI
import Testing
@testable import CarCareHelper
import Shared

/// Pure tire-set derivations — `TireSetLogic` mirrors the Kotlin `TireMileage`
/// state machine/lifetime math (core/tires/TireMileage.kt) and the tire half
/// of `buildPartsUiState` (ui/parts/PartsViewModel.kt). Every expectation
/// here pins the Android semantics the section renders; the VM tests below
/// cross-check the event→state derivations against the real Room tables the
/// demo DB carries (sqlite3 on the simulator DB is off-limits — the tests
/// are the SQL cross-check).
struct TireSetLogicTests {

    // MARK: - Helpers

    private func point(
        _ epochDay: Int64,
        _ installed: Bool,
        _ km: Int32?,
    ) -> TireSetHistoryPoint {
        TireSetHistoryPoint(epochDay: epochDay, installed: installed, km: km)
    }

    private func entity(
        id: Int64,
        status: TireSetStatus,
        installedEpochDay: Int64? = nil,
        installedKm: Int32? = nil,
        removedEpochDay: Int64? = nil,
        removedKm: Int32? = nil,
        brand: String = "Nokian",
        model: String? = nil,
        size: String? = nil,
        season: TireSeason = TireSeason.winter,
        notes: String? = nil,
    ) -> TireSetEntity {
        TireSetEntity(
            id: id,
            vehicleId: 1,
            brand: brand,
            model: model,
            size: size,
            season: season,
            status: status,
            installedEpochDay: installedEpochDay.map { KotlinLong(longLong: $0) },
            installedKm: installedKm.map { KotlinInt(int: $0) },
            removedEpochDay: removedEpochDay.map { KotlinLong(longLong: $0) },
            removedKm: removedKm.map { KotlinInt(int: $0) },
            notes: notes,
        )
    }

    private func event(
        tireSetId: Int64,
        epochDay: Int64,
        installed: Bool,
        km: Int32?,
    ) -> TireSetEventEntity {
        TireSetEventEntity(
            id: 0,
            tireSetId: tireSetId,
            epochDay: epochDay,
            installed: installed,
            km: km.map { KotlinInt(int: $0) },
        )
    }

    // MARK: - Lifetime math (TireMileage.lifetimeKm)

    @Test("an open cycle ends at the open-cycle end (the live odometer)")
    func openCycleUsesOpenEnd() {
        let km = TireSetLogic.lifetimeKm(
            history: [point(20_000, true, 100_000)],
            openCycleEndKm: 135_000,
        )
        #expect(km == 35_000)
    }

    @Test("a set with no history at all was never mounted — nil mileage")
    func neverMountedIsNil() {
        let km = TireSetLogic.lifetimeKm(history: [], openCycleEndKm: 135_000)
        #expect(km == nil)
    }

    @Test("every completed cycle is summed with the open one")
    func cyclesSumUp() {
        let km = TireSetLogic.lifetimeKm(
            history: [
                point(18_000, true, 40_000),
                point(19_200, false, 61_000),
                point(19_205, true, 61_000),
            ],
            openCycleEndKm: 83_000,
        )
        // 21 000 + 22 000
        #expect(km == 43_000)
    }

    @Test("cycles without both odometers are skipped, counted ones still sum")
    func unknownOdometerCyclesAreSkipped() {
        let km = TireSetLogic.lifetimeKm(
            history: [
                point(18_000, true, 40_000),
                point(19_000, false, nil),
                point(19_100, true, 50_000),
                point(19_200, false, 60_000),
            ],
            openCycleEndKm: nil,
        )
        // Only the second cycle is exact: 10 000.
        #expect(km == 10_000)
    }

    @Test("a nonsensical negative cycle clamps to zero, not a negative total")
    func negativeCycleClampsToZero() {
        let km = TireSetLogic.lifetimeKm(
            history: [
                point(18_000, true, 100_000),
                point(19_000, false, 90_000),
            ],
            openCycleEndKm: nil,
        )
        #expect(km == 0)
    }

    @Test("a removal without its install covers no distance by itself")
    func removalWithoutInstallCoversNothing() {
        let km = TireSetLogic.lifetimeKm(
            history: [point(19_000, false, 50_000)],
            openCycleEndKm: 80_000,
        )
        #expect(km == nil)
    }

    @Test("same-day points order installs before removals")
    func sameDayInstallsFirst() {
        // Swap day: the old set came off at 61 000, the new one went on at
        // the same 61 000 the same day — the order decides the cycles.
        let km = TireSetLogic.lifetimeKm(
            history: [
                point(19_200, false, 61_000),
                point(19_200, true, 40_000),
            ],
            openCycleEndKm: 61_000,
        )
        // Install@40k closed by remove@61k → 21 000, nothing open.
        #expect(km == 21_000)
    }

    // MARK: - Transitions (TireMileage.validateTransition)

    @Test("the lifecycle matrix: installed↔awaiting, both →retired, retired is final")
    func transitionMatrix() {
        #expect(TireSetLogic.isValidTransition(from: .installed, to: .installed) == false)
        #expect(TireSetLogic.isValidTransition(from: .installed, to: .awaiting) == true)
        #expect(TireSetLogic.isValidTransition(from: .installed, to: .retired) == true)
        #expect(TireSetLogic.isValidTransition(from: .awaiting, to: .installed) == true)
        #expect(TireSetLogic.isValidTransition(from: .awaiting, to: .awaiting) == false)
        #expect(TireSetLogic.isValidTransition(from: .awaiting, to: .retired) == true)
        #expect(TireSetLogic.isValidTransition(from: .retired, to: .installed) == false)
        #expect(TireSetLogic.isValidTransition(from: .retired, to: .awaiting) == false)
        #expect(TireSetLogic.isValidTransition(from: .retired, to: .retired) == false)
    }

    // MARK: - Per-set mileage (computeTireMileageKm)

    @Test("an installed set accrues from the live odometer via its history")
    func installedUsesLiveOdometer() {
        let set = entity(id: 1, status: .installed, installedKm: 100_000)
        let km = TireSetLogic.mileageKm(
            set: set,
            allSets: [set],
            history: [point(20_000, true, 100_000)],
            currentOdometerKm: 135_000,
        )
        #expect(km == 35_000)
    }

    @Test("an awaiting set freezes at the row's removal odometer, not the live one")
    func awaitingPrefersRowRemoval() {
        let set = entity(
            id: 1,
            status: .awaiting,
            installedEpochDay: 18_000,
            installedKm: 100_000,
            removedEpochDay: 19_200,
            removedKm: 125_000,
        )
        let km = TireSetLogic.mileageKm(
            set: set,
            allSets: [set],
            history: [
                point(18_000, true, 100_000),
                point(19_200, false, 125_000),
            ],
            currentOdometerKm: 140_000,
        )
        #expect(km == 25_000)
    }

    @Test("a legacy removal-less row derives its end from the next set's install")
    func awaitingDerivesFromNextSetInstall() {
        // A legacy row: mounted (day + odometer known) but no removal stamp.
        let set = entity(id: 1, status: .awaiting, installedEpochDay: 18_000, installedKm: 100_000)
        let next = entity(id: 2, status: .installed, installedKm: 118_000)
        let km = TireSetLogic.mileageKm(
            set: set,
            allSets: [set, next],
            history: [],
            currentOdometerKm: 140_000,
        )
        // The swap mounts the next set exactly where this one came off.
        #expect(km == 18_000)
    }

    @Test("without any removal knowledge the open end falls back to the live odometer")
    func awaitingFallsBackToCurrentOdometer() {
        let set = entity(id: 1, status: .awaiting, installedEpochDay: 18_000, installedKm: 100_000)
        let km = TireSetLogic.mileageKm(
            set: set,
            allSets: [set],
            history: [],
            currentOdometerKm: 140_000,
        )
        #expect(km == 40_000)
    }

    @Test("a row with an odometer but no install day has no span to fall back on")
    func odometerWithoutInstallDayIsNil() {
        let set = entity(id: 1, status: .awaiting, installedKm: 100_000)
        let km = TireSetLogic.mileageKm(
            set: set,
            allSets: [set],
            history: [],
            currentOdometerKm: 140_000,
        )
        // The row-span fallback needs the install day to open its cycle —
        // without it the set reads as never (provably) mounted.
        #expect(km == nil)
    }

    @Test("a history-less set falls back to the span its row describes")
    func rowSpanFallbackWithoutHistory() {
        let set = entity(
            id: 1,
            status: .awaiting,
            installedEpochDay: 18_000,
            installedKm: 100_000,
            removedEpochDay: 19_200,
            removedKm: 121_000,
        )
        let km = TireSetLogic.mileageKm(
            set: set,
            allSets: [set],
            history: [],
            currentOdometerKm: 140_000,
        )
        #expect(km == 21_000)
    }

    @Test("a never-mounted set has no mileage regardless of status")
    func neverMountedHasNoMileage() {
        let set = entity(id: 1, status: .awaiting)
        let km = TireSetLogic.mileageKm(
            set: set,
            allSets: [set],
            history: [],
            currentOdometerKm: 140_000,
        )
        #expect(km == nil)
    }

    // MARK: - Display name (TireSetCard.displayName)

    @Test("the display name is brand plus model, size as the stand-in")
    func displayNamePrefersModel() {
        #expect(TireSetLogic.displayName(entity(id: 1, status: .awaiting, model: "Hakkapeliitta R3")) == "Nokian Hakkapeliitta R3")
        #expect(TireSetLogic.displayName(entity(id: 2, status: .awaiting, size: "205/55 R16")) == "Nokian 205/55 R16")
        #expect(TireSetLogic.displayName(entity(id: 3, status: .awaiting)) == "Nokian")
    }

    // MARK: - Screen split (buildPartsUiState tire half)

    @Test("the split keeps repository order for active sets, latest retire first for retired ones")
    func uiModelsSplitAndOrder() {
        let sets = [
            entity(id: 3, status: .retired, installedKm: 40_000),
            entity(id: 1, status: .installed, installedKm: 61_000),
            entity(id: 4, status: .retired),
            entity(id: 2, status: .awaiting),
        ]
        let events = [
            // Set 3 came off on day 19 200 at 61 000.
            event(tireSetId: 3, epochDay: 19_200, installed: false, km: 61_000),
            // Set 4 was retired without a recorded removal (never mounted).
        ]
        let split = TireSetLogic.uiModels(sets: sets, events: events, currentOdometerKm: 80_000)
        #expect(split.active.map { $0.entity.id } == [1, 2])
        #expect(split.retired.map { $0.entity.id } == [3, 4])
        #expect(split.retired[0].retireEpochDay == 19_200)
        #expect(split.retired[0].retireKm == 61_000)
        #expect(split.retired[1].retireEpochDay == nil)
        #expect(split.retired[1].retireKm == nil)
    }

    @Test("the retire point is the latest removal event, not the first")
    func retirePointIsTheLatestRemoval() {
        let sets = [entity(id: 1, status: .retired, installedKm: 40_000)]
        let events = [
            event(tireSetId: 1, epochDay: 19_000, installed: false, km: 50_000),
            event(tireSetId: 1, epochDay: 19_100, installed: true, km: 50_000),
            event(tireSetId: 1, epochDay: 19_200, installed: false, km: 61_000),
        ]
        let split = TireSetLogic.uiModels(sets: sets, events: events, currentOdometerKm: 80_000)
        #expect(split.retired[0].retireEpochDay == 19_200)
        #expect(split.retired[0].retireKm == 61_000)
    }

    // MARK: - Season mirror

    @Test("the season choice round-trips every Kotlin entry")
    func seasonRoundTrip() {
        for kotlin in [TireSeason.summer, TireSeason.winter, TireSeason.allSeason] {
            #expect(SeasonChoice(kotlin).kotlin == kotlin)
        }
        #expect(SeasonChoice.summer.labelKey == "tire_season_summer")
        #expect(SeasonChoice.winter.labelKey == "tire_season_winter")
        #expect(SeasonChoice.allSeason.labelKey == "tire_season_all_season")
    }

    // MARK: - Form state (TireSetFormInput)

    @Test("toParams trims, blanks become nil, the lifecycle rides along")
    func formParamsKeepIdentityAndTrim() {
        let initial = TireSetFormMode.edit(entity(
            id: 7,
            status: .installed,
            installedEpochDay: 20_000,
            installedKm: 100_000,
            model: "Primacy 4",
            notes: "Studs worn",
        )).initialParams(vehicleId: 1)
        var input = TireSetFormInput(from: initial)
        input.brand = "  Michelin "
        input.model = "  Primacy 4  "
        input.size = "   "
        input.season = .summer
        input.notes = ""
        let params = input.toParams(from: initial)
        #expect(params.id == 7)
        #expect(params.vehicleId == 1)
        #expect(params.brand == "Michelin")
        #expect(params.model == "Primacy 4")
        #expect(params.size == nil)
        #expect(params.notes == nil)
        #expect(params.season == TireSeason.summer)
        // The lifecycle and identity survive untouched (Android initial.copy).
        #expect(params.status == TireSetStatus.installed)
        #expect(params.installedEpochDay == KotlinLong(longLong: 20_000))
        #expect(params.installedKm == KotlinInt(int: 100_000))
    }

    @Test("a new-mode save lands in storage (AWAITING) with no lifecycle stamps")
    func newModeStartsAwaiting() {
        let initial = TireSetFormMode.new.initialParams(vehicleId: 3)
        var input = TireSetFormInput(from: initial)
        input.brand = "Kama"
        let params = input.toParams(from: initial)
        #expect(params.id == 0)
        #expect(params.status == TireSetStatus.awaiting)
        #expect(params.season == TireSeason.summer)
        #expect(params.installedEpochDay == nil)
        #expect(params.removedEpochDay == nil)
    }

    @Test("whitespace-only brand is blank — the required-field error")
    func brandBlank() {
        let initial = TireSetFormMode.new.initialParams(vehicleId: 1)
        var input = TireSetFormInput(from: initial)
        input.brand = "   "
        #expect(input.brandBlank)
        input.brand = "Nokian"
        #expect(!input.brandBlank)
    }

    // MARK: - Title keys (the verbatim-Text trap guard)

    @Test("the sheet title is a localized key per mode, not a verbatim string")
    func titleKeyPerMode() {
        let newSheet = TireSetFormSheet(
            mode: .new,
            vehicleId: 1,
            onSave: { _ in },
            onCancel: {},
        )
        let editSheet = TireSetFormSheet(
            mode: .edit(entity(id: 5, status: .awaiting)),
            vehicleId: 1,
            onSave: { _ in },
            onCancel: {},
        )
        // The explicit LocalizedStringKey element type only compiles while
        // titleKey really is a LocalizedStringKey — the verbatim-Text trap
        // rendered the raw key on screen once already (PartsFormSheet).
        let keys: [LocalizedStringKey] = [newSheet.titleKey, editSheet.titleKey]
        #expect(keys[0] == "tire_form_title")
        #expect(keys[1] == "tire_form_edit_title")
    }

    @Test("the install input requires a numeric odometer and defaults the old set to storage")
    func installInputSemantics() {
        var input = TireInstallInput(todayEpochDay: 20_796, defaultOdometerKm: 120_000)
        #expect(input.epochDay == 20_796)
        #expect(input.odometerText == "120000")
        #expect(input.odometerKm == 120_000)
        #expect(input.oldSetToStorage)
        input.odometerText = "abc"
        #expect(input.odometerKm == nil)
        input.odometerText = "99999999999"
        #expect(input.odometerKm == nil)
    }
}

/// Lifecycle and mutation regressions for the tire half of `PartsViewModel`,
/// backed by an isolated temporary Room database — the same pattern as
/// `PartsViewModelTests`. The events table is read straight back through
/// `getAllEvents` to pin the install/store/retire stamps the Android
/// repository writes.
@MainActor
struct TireSetViewModelTests {

    // MARK: - Helpers

    private func makeTempDirectory() -> URL {
        FileManager.default.temporaryDirectory
            .appendingPathComponent("cch-tire-tests-\(UUID().uuidString)", isDirectory: true)
    }

    private func waitUntil(
        timeoutNanoseconds: UInt64 = 2_000_000_000,
        condition: @MainActor () -> Bool,
    ) async -> Bool {
        let step: UInt64 = 10_000_000 // 10 ms
        var elapsed: UInt64 = 0
        while !condition() {
            if elapsed >= timeoutNanoseconds { return false }
            try? await Task.sleep(nanoseconds: step)
            elapsed += step
        }
        return true
    }

    private func seedVehicle(
        in dependencies: AppDependencies,
        name: String,
    ) async throws -> Int64 {
        let id = try await dependencies.vehicleRepository.save(
            params: VehicleParams(
                id: 0,
                name: name,
                make: "Toyota",
                model: "Camry",
                year: nil,
                vin: nil,
                stsNumber: nil,
                createdAtEpochDay: 20_000,
            )
        )
        return id.int64Value
    }

    private func seedTireSet(
        in dependencies: AppDependencies,
        vehicleId: Int64,
        brand: String,
        season: TireSeason = TireSeason.winter,
    ) async throws -> Int64 {
        let saved = try await dependencies.tireSetRepository.save(
            params: TireSetParams(
                id: 0,
                vehicleId: vehicleId,
                brand: brand,
                model: nil,
                size: nil,
                season: season,
                status: TireSetStatus.awaiting,
                installedEpochDay: nil,
                installedKm: nil,
                removedEpochDay: nil,
                removedKm: nil,
                notes: nil,
                history: nil,
            )
        )
        return saved.int64Value
    }

    private func setById(
        in model: PartsViewModel,
        _ id: Int64,
    ) -> TireSetUiModel? {
        (model.tireSets + model.retiredTires).first { $0.entity.id == id }
    }

    /// A holder for the operations stream subscription (a plain array would
    /// be captured by value in the escaping onEach closure).
    private final class OperationsBox {
        var operations: [OperationEntity] = []
        var subscription: FlowSubscription?
    }

    private func subscribeOperations(
        in dependencies: AppDependencies,
        vehicleId: Int64,
    ) -> OperationsBox {
        let box = OperationsBox()
        box.subscription = FlowBridgeKt.subscribe(
            dependencies.operationRepository.observeAllForVehicle(vehicleId: vehicleId),
            onEach: { element in
                box.operations = (element as? [OperationEntity]) ?? []
            },
            onError: { _ in },
            onDone: {},
        )
        return box
    }

    // MARK: - Install (the swap)

    @Test("installing a set stores the old one with a removal stamp and logs everything")
    func installSwapsOldSetToStorage() async throws {
        let root = makeTempDirectory()
        let dbURL = root.appendingPathComponent("carcare.db", isDirectory: false)
        var dependencies: AppDependencies? = AppDependencies(databaseURL: dbURL)
        var model: PartsViewModel? = PartsViewModel(dependencies: dependencies!, selection: SelectionStoreFixtures.ephemeral())
        defer {
            model?.stop()
            model = nil
            dependencies = nil
            try? FileManager.default.removeItem(at: root)
        }

        let vehicleId = try await seedVehicle(in: dependencies!, name: "Daily")
        try await dependencies!.odometerRepository.add(
            params: OdometerEntryParams(vehicleId: vehicleId, epochDay: 19_900, km: 100_000, note: nil),
        )
        let winterId = try await seedTireSet(in: dependencies!, vehicleId: vehicleId, brand: "Nokian")
        let summerId = try await seedTireSet(in: dependencies!, vehicleId: vehicleId, brand: "Michelin")

        model!.start()
        let loaded = await waitUntil { model!.tireSets.count == 2 && model!.latestOdometerKm == 100_000 }
        #expect(loaded)
        // Both sets are in storage, never mounted — no mileage yet.
        #expect(setById(in: model!, winterId)?.mileageKm == nil)
        #expect(setById(in: model!, summerId)?.mileageKm == nil)

        // Season one: mount the winter set at the current reading.
        model!.installTireSet(
            setId: winterId,
            epochDay: 19_900,
            odometerKm: 100_000,
            operationTitle: "Tire swap: Nokian",
            oldSetToStorage: true,
        )
        let mounted = await waitUntil { model!.tireSets.first { $0.entity.id == winterId }?.entity.status == .installed }
        #expect(mounted)

        // Season two: the swap. The currently installed winter set gets its
        // removal point recorded and goes back to storage.
        let operations = subscribeOperations(in: dependencies!, vehicleId: vehicleId)
        let title = "Tire swap: Michelin"
        model!.installTireSet(
            setId: summerId,
            epochDay: 20_000,
            odometerKm: 105_000,
            operationTitle: title,
            oldSetToStorage: true,
        )
        let swapped = await waitUntil {
            let summer = model!.tireSets.first { $0.entity.id == summerId }
            let winter = model!.tireSets.first { $0.entity.id == winterId }
            return summer?.entity.status == .installed
                && winter?.entity.status == .awaiting
                && model!.latestOdometerKm == 105_000
        }
        #expect(swapped)

        // The winter set froze at the swap odometer; the summer one accrues
        // from the live odometer (0 km so far).
        #expect(setById(in: model!, winterId)?.mileageKm == 5_000)
        #expect(setById(in: model!, summerId)?.mileageKm == 0)

        // The events table carries the whole winter life: mount, then the
        // removal stamp of the swap. The summer one opens its span.
        let events = try await dependencies!.tireSetRepository.getAllEvents()
        let winterEvents = events.filter { $0.tireSetId == winterId }
        #expect(winterEvents.count == 2)
        let winterRemoval = winterEvents.first { !$0.installed }
        let winterInstall = winterEvents.first { $0.installed }
        #expect(winterInstall?.epochDay == 19_900)
        #expect(winterInstall?.km?.intValue == 100_000)
        #expect(winterRemoval?.epochDay == 20_000)
        #expect(winterRemoval?.km?.intValue == 105_000)
        let summerEvents = events.filter { $0.tireSetId == summerId }
        #expect(summerEvents.count == 1)
        #expect(summerEvents.first?.installed == true)
        #expect(summerEvents.first?.epochDay == 20_000)
        #expect(summerEvents.first?.km?.intValue == 105_000)

        // Every install is a TIRE_SERVICE operation; the swap also stamped
        // the odometer log.
        let operationsLogged = await waitUntil { operations.operations.count == 2 }
        #expect(operationsLogged)
        #expect(operations.operations.contains { $0.title == title && $0.category == OperationCategory.tireService })
        #expect(operations.operations.contains { $0.epochDay == 20_000 })
        let latest = try await dependencies!.odometerRepository.latestForVehicle(vehicleId: vehicleId)
        #expect(latest?.km == 105_000)
        operations.subscription?.cancel()
    }

    @Test("installing can retire the old set for good at the swap odometer")
    func installRetiresOldSet() async throws {
        let root = makeTempDirectory()
        let dbURL = root.appendingPathComponent("carcare.db", isDirectory: false)
        var dependencies: AppDependencies? = AppDependencies(databaseURL: dbURL)
        var model: PartsViewModel? = PartsViewModel(dependencies: dependencies!, selection: SelectionStoreFixtures.ephemeral())
        defer {
            model?.stop()
            model = nil
            dependencies = nil
            try? FileManager.default.removeItem(at: root)
        }

        let vehicleId = try await seedVehicle(in: dependencies!, name: "Daily")
        try await dependencies!.odometerRepository.add(
            params: OdometerEntryParams(vehicleId: vehicleId, epochDay: 19_900, km: 100_000, note: nil),
        )
        let wornId = try await seedTireSet(in: dependencies!, vehicleId: vehicleId, brand: "Kama")
        let freshId = try await seedTireSet(in: dependencies!, vehicleId: vehicleId, brand: "Michelin")

        model!.start()
        let loaded = await waitUntil { model!.tireSets.count == 2 }
        #expect(loaded)

        // Mount the worn set first — only a currently INSTALLED set is
        // offered to the install dialog as "the old set".
        model!.installTireSet(
            setId: wornId,
            epochDay: 19_900,
            odometerKm: 100_000,
            operationTitle: "Tire swap: Kama",
            oldSetToStorage: true,
        )
        let mounted = await waitUntil { model!.tireSets.first { $0.entity.id == wornId }?.entity.status == .installed }
        #expect(mounted)

        model!.installTireSet(
            setId: freshId,
            epochDay: 20_000,
            odometerKm: 105_000,
            operationTitle: "Tire swap: Michelin",
            oldSetToStorage: false,
        )
        let swapped = await waitUntil {
            model!.tireSets.first { $0.entity.id == freshId }?.entity.status == .installed
                && model!.retiredTires.first { $0.entity.id == wornId } != nil
        }
        #expect(swapped)

        // The old set went straight to the retired block, stamped with the
        // swap point; its mileage froze at the same odometer.
        let worn = model!.retiredTires.first { $0.entity.id == wornId }
        #expect(worn?.retireEpochDay == 20_000)
        #expect(worn?.retireKm == 105_000)
        #expect(worn?.mileageKm == 5_000)
    }

    // MARK: - Retire

    @Test("retiring an installed set stamps it with today and the latest odometer")
    func retireFromCarStampsLatestOdometer() async throws {
        let root = makeTempDirectory()
        let dbURL = root.appendingPathComponent("carcare.db", isDirectory: false)
        var dependencies: AppDependencies? = AppDependencies(databaseURL: dbURL)
        var model: PartsViewModel? = PartsViewModel(dependencies: dependencies!, selection: SelectionStoreFixtures.ephemeral())
        defer {
            model?.stop()
            model = nil
            dependencies = nil
            try? FileManager.default.removeItem(at: root)
        }

        let vehicleId = try await seedVehicle(in: dependencies!, name: "Daily")
        try await dependencies!.odometerRepository.add(
            params: OdometerEntryParams(vehicleId: vehicleId, epochDay: 19_900, km: 100_000, note: nil),
        )
        let setId = try await seedTireSet(in: dependencies!, vehicleId: vehicleId, brand: "Nokian")

        model!.start()
        let loaded = await waitUntil { model!.tireSets.count == 1 }
        #expect(loaded)

        model!.installTireSet(
            setId: setId,
            epochDay: 19_900,
            odometerKm: 100_000,
            operationTitle: "Tire swap: Nokian",
            oldSetToStorage: true,
        )
        let installed = await waitUntil { model!.tireSets.first?.entity.status == .installed }
        #expect(installed)

        model!.retireTireSet(setId: setId)
        let retired = await waitUntil { model!.retiredTires.count == 1 && model!.tireSets.isEmpty }
        #expect(retired)

        let retiredSet = model!.retiredTires.first
        // The retire dialog collects no date/odometer — "now" (an epoch day
        // past the swap) and the latest known reading stand in.
        #expect((retiredSet?.retireEpochDay ?? 0) > 19_900)
        #expect(retiredSet?.retireKm == 100_000)
        #expect(retiredSet?.mileageKm == 0)

        let events = try await dependencies!.tireSetRepository.getAllEvents()
        let removals = events.filter { $0.tireSetId == setId && !$0.installed }
        #expect(removals.count == 1)
        #expect(removals.first?.km?.intValue == 100_000)
    }

    @Test("retiring a stored set keeps its removal point (or none) and adds no event")
    func retireFromStorageKeepsRemovalPoint() async throws {
        let root = makeTempDirectory()
        let dbURL = root.appendingPathComponent("carcare.db", isDirectory: false)
        var dependencies: AppDependencies? = AppDependencies(databaseURL: dbURL)
        var model: PartsViewModel? = PartsViewModel(dependencies: dependencies!, selection: SelectionStoreFixtures.ephemeral())
        defer {
            model?.stop()
            model = nil
            dependencies = nil
            try? FileManager.default.removeItem(at: root)
        }

        let vehicleId = try await seedVehicle(in: dependencies!, name: "Daily")
        let setId = try await seedTireSet(in: dependencies!, vehicleId: vehicleId, brand: "Kama")

        model!.start()
        let loaded = await waitUntil { model!.tireSets.count == 1 }
        #expect(loaded)

        model!.retireTireSet(setId: setId)
        let retired = await waitUntil { model!.retiredTires.count == 1 && model!.tireSets.isEmpty }
        #expect(retired)

        // A never-mounted set was retired without any stamps: no removal
        // event was written, the card shows the dash on both sides.
        let retiredSet = model!.retiredTires.first
        #expect(retiredSet?.retireEpochDay == nil)
        #expect(retiredSet?.retireKm == nil)
        #expect(retiredSet?.mileageKm == nil)
        let events = try await dependencies!.tireSetRepository.getAllEvents()
        #expect(events.filter { $0.tireSetId == setId }.isEmpty)
    }

    // MARK: - Save (the form)

    @Test("the form's save lands a new AWAITING row in the live stream")
    func saveTireSetPersistsNewRow() async throws {
        let root = makeTempDirectory()
        let dbURL = root.appendingPathComponent("carcare.db", isDirectory: false)
        var dependencies: AppDependencies? = AppDependencies(databaseURL: dbURL)
        var model: PartsViewModel? = PartsViewModel(dependencies: dependencies!, selection: SelectionStoreFixtures.ephemeral())
        defer {
            model?.stop()
            model = nil
            dependencies = nil
            try? FileManager.default.removeItem(at: root)
        }

        let vehicleId = try await seedVehicle(in: dependencies!, name: "Daily")
        model!.start()
        let loaded = await waitUntil { model!.selectedVehicleId == vehicleId && !model!.initialLoading }
        #expect(loaded)

        let initial = TireSetFormMode.new.initialParams(vehicleId: vehicleId)
        var input = TireSetFormInput(from: initial)
        input.brand = "Nokian"
        input.model = "Hakkapeliitta R3"
        input.season = .winter
        model!.saveTireSet(input.toParams(from: initial))

        let saved = await waitUntil { model!.tireSets.count == 1 }
        #expect(saved)
        let set = model!.tireSets.first
        #expect(set?.entity.brand == "Nokian")
        #expect(set?.entity.model == "Hakkapeliitta R3")
        #expect(set?.entity.status == .awaiting)
        #expect(set?.mileageKm == nil)
    }

    // MARK: - Guards

    @Test("a retired set can never be installed or retired again")
    func retiredSetRejectsTransitions() async throws {
        let root = makeTempDirectory()
        let dbURL = root.appendingPathComponent("carcare.db", isDirectory: false)
        var dependencies: AppDependencies? = AppDependencies(databaseURL: dbURL)
        var model: PartsViewModel? = PartsViewModel(dependencies: dependencies!, selection: SelectionStoreFixtures.ephemeral())
        defer {
            model?.stop()
            model = nil
            dependencies = nil
            try? FileManager.default.removeItem(at: root)
        }

        let vehicleId = try await seedVehicle(in: dependencies!, name: "Daily")
        let setId = try await seedTireSet(in: dependencies!, vehicleId: vehicleId, brand: "Kama")

        model!.start()
        let loaded = await waitUntil { model!.tireSets.count == 1 }
        #expect(loaded)
        model!.retireTireSet(setId: setId)
        let retired = await waitUntil { model!.retiredTires.count == 1 }
        #expect(retired)

        // Both mutations are no-ops against the repository state machine.
        model!.installTireSet(
            setId: setId,
            epochDay: 21_000,
            odometerKm: 110_000,
            operationTitle: "Tire swap: Kama",
            oldSetToStorage: true,
        )
        model!.retireTireSet(setId: setId)
        let settled = await waitUntil {
            let set = (model!.retiredTires + model!.tireSets).first { $0.entity.id == setId }
            return set?.entity.status == .retired
        }
        #expect(settled)
        #expect(model!.tireSets.isEmpty)
        #expect(model!.retiredTires.count == 1)
        // No second retirement event slipped in either.
        let events = try await dependencies!.tireSetRepository.getAllEvents()
        #expect(events.filter { $0.tireSetId == setId }.isEmpty)
    }
}
