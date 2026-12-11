import Foundation
import Testing
@testable import CarCareHelper
import Shared

/// Vehicle CREATION from the Timeline header (Android's AddVehicleDialog
/// flow, AppShell.kt:90-104 + TimelineScreen's empty-state dialog): the
/// create-mode form state, `ProfileViewModel.createVehicle` against an
/// isolated temporary Room database, and the selection convergence after the
/// insert (`TimelineViewModel.selectCreatedVehicle` writing the shared
/// store). The same temp-DB pattern as `ProfileViewModelTests`/
/// `TimelineViewModelTests`.
@MainActor
struct VehicleCreateTests {

    // MARK: - Helpers

    private func makeTempDirectory() -> URL {
        FileManager.default.temporaryDirectory
            .appendingPathComponent("cch-create-tests-\(UUID().uuidString)", isDirectory: true)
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

    /// The create-mode view model — the exact construction the create-mode
    /// sheet uses (the id-0 placeholder, never started: no subscriptions).
    private func makeCreateModel(dependencies: AppDependencies) -> ProfileViewModel {
        ProfileViewModel(dependencies: dependencies, vehicleId: 0)
    }

    // MARK: - Create-mode form state (Android AddVehicleDialog's blanks)

    @Test("the create-mode state starts all-empty with no error flags")
    func createFormStateStartsEmpty() {
        // validatedInput() is mutating (it raises the error flags) — var.
        var form = VehicleProfileFormState()
        #expect(form.name.isEmpty)
        #expect(form.make.isEmpty)
        #expect(form.model.isEmpty)
        #expect(form.yearText.isEmpty)
        #expect(form.vin.isEmpty)
        #expect(form.stsNumber.isEmpty)
        #expect(!form.makeError && !form.modelError && !form.yearError)
        // The untouched form cannot save: make and model are required.
        #expect(form.validatedInput() == nil)
    }

    // MARK: - createVehicle (Android AppShell.kt:99-103 save)

    @Test("createVehicle inserts a row with a fresh id, today's creation date and the given fields")
    func createInsertsRow() async throws {
        let root = makeTempDirectory()
        let dbURL = root.appendingPathComponent("carcare.db", isDirectory: false)
        var dependencies: AppDependencies? = AppDependencies(databaseURL: dbURL)
        var model: ProfileViewModel? = makeCreateModel(dependencies: dependencies!)
        defer {
            model = nil
            dependencies = nil
            try? FileManager.default.removeItem(at: root)
        }

        let created = try #require(await model!.createVehicle(VehicleFormInput(
            name: "Weekend",
            make: "Mazda",
            model: "CX-5",
            year: 2022,
            vin: "JM3KFBCY0J0123456",
            stsNumber: nil,
        )))
        // The insert row id — never the id-0 insert marker.
        #expect(created != 0)

        let row = try #require(await dependencies!.vehicleRepository.getById(id: created))
        #expect(row.name == "Weekend")
        #expect(row.make == "Mazda")
        #expect(row.model == "CX-5")
        let boxedYear = row.year
        #expect(boxedYear?.intValue == 2022)
        #expect(row.vin == "JM3KFBCY0J0123456")
        #expect(row.stsNumber == nil)
        // Android stamps `LocalDate.now().toEpochDay()` — the same «today»
        // the shared PartsLogic computes (device-default zone).
        #expect(row.createdAtEpochDay == PartsLogic.todayEpochDay())
    }

    @Test("a validation failure produces no row — the sheet's guard never reaches the insert")
    func validationFailureProducesNoRow() async throws {
        let root = makeTempDirectory()
        let dbURL = root.appendingPathComponent("carcare.db", isDirectory: false)
        var dependencies: AppDependencies? = AppDependencies(databaseURL: dbURL)
        var model: ProfileViewModel? = makeCreateModel(dependencies: dependencies!)
        defer {
            model = nil
            dependencies = nil
            try? FileManager.default.removeItem(at: root)
        }

        // The create-mode blank form with only a name typed — make and model
        // are still blank, so the SAME guard the sheet's save runs yields nil
        // and the insert is never attempted (Android AddVehicleDialog flags
        // both fields at once and returns).
        var form = VehicleProfileFormState()
        form.name = "Half-typed"
        let sheetSaveGuard = form.validatedInput()
        #expect(sheetSaveGuard == nil)
        #expect(form.makeError && form.modelError)
        #expect(!form.yearError)
        if let input = sheetSaveGuard {
            _ = await model!.createVehicle(input)
        }

        let rows = try await dependencies!.vehicleRepository.getAll()
        #expect(rows.isEmpty)
    }

    // MARK: - Selection convergence (Android AppShell.kt:102 setSelectedVehicleId)

    @Test("after a create the shared store holds the new id and the feed switches to the new car")
    func selectionConvergesAfterCreate() async throws {
        let root = makeTempDirectory()
        let dbURL = root.appendingPathComponent("carcare.db", isDirectory: false)
        var dependencies: AppDependencies? = AppDependencies(databaseURL: dbURL)
        let store = SelectionStoreFixtures.ephemeral()
        var model: TimelineViewModel? = TimelineViewModel(dependencies: dependencies!, selection: store)
        var createModel: ProfileViewModel? = makeCreateModel(dependencies: dependencies!)
        defer {
            model?.stop()
            model = nil
            createModel = nil
            dependencies = nil
            try? FileManager.default.removeItem(at: root)
        }

        // The empty garage: nothing selected (the first-run empty state the
        // header's plus button and the empty-state action both serve).
        model!.start()
        let emptySettled = await waitUntil { !model!.initialLoading }
        #expect(emptySettled)
        #expect(model!.vehicles.isEmpty)
        #expect(store.selectedVehicleId == nil)

        // The sheet's insert, then its completion: the new id goes through
        // selectCreatedVehicle while the vehicles stream has not re-emitted
        // yet — the usual (out-of-band) ordering Android's immediate store
        // write reproduces.
        let newId = try #require(await createModel!.createVehicle(VehicleFormInput(
            name: "",
            make: "Lada",
            model: "Vesta",
            year: nil,
            vin: nil,
            stsNumber: nil,
        )))
        model!.selectCreatedVehicle(newId)
        #expect(store.selectedVehicleId == newId)
        #expect(model!.selectedVehicleId == newId)

        // The vehicles re-emission lists the new car and the stored id
        // survives ensureVehicleSelection (it is valid now).
        let listed = await waitUntil { model!.vehicles.count == 1 }
        #expect(listed)
        #expect(model!.selectedVehicleId == newId)

        // The per-vehicle streams follow the new car: after the loading gate
        // settles (the new car's feed is legitimately empty), a reading
        // seeded on the NEW id reaches the hero — the only km the garage
        // holds, so any value here proves the subscription switched.
        let feedSettled = await waitUntil { !model!.isLoadingFeed }
        #expect(feedSettled)
        #expect(model!.dayGroups.isEmpty)
        _ = try await dependencies!.odometerRepository.add(params: OdometerEntryParams(
            vehicleId: newId,
            epochDay: 20_100,
            km: 12_400,
            note: nil,
        ))
        let streamed = await waitUntil { model!.latestOdometerKm == 12_400 }
        #expect(streamed)
    }

    @Test("selectCreatedVehicle reuses the plain switch once the vehicles stream already lists the car")
    func selectionConvergesWhenRowAlreadyStreamed() async throws {
        let root = makeTempDirectory()
        let dbURL = root.appendingPathComponent("carcare.db", isDirectory: false)
        var dependencies: AppDependencies? = AppDependencies(databaseURL: dbURL)
        let store = SelectionStoreFixtures.ephemeral()
        var model: TimelineViewModel? = TimelineViewModel(dependencies: dependencies!, selection: store)
        var createModel: ProfileViewModel? = makeCreateModel(dependencies: dependencies!)
        defer {
            model?.stop()
            model = nil
            createModel = nil
            dependencies = nil
            try? FileManager.default.removeItem(at: root)
        }

        // An existing car selects itself first (the store's fallback), then
        // the insert lands AND streams in before the completion callback
        // runs — the other ordering selectCreatedVehicle must handle.
        let firstId = try await dependencies!.vehicleRepository.save(params: VehicleParams(
            id: 0,
            name: "Daily",
            make: "Toyota",
            model: "Corolla",
            year: nil,
            vin: nil,
            stsNumber: nil,
            createdAtEpochDay: 20_000,
        )).int64Value
        model!.start()
        let loaded = await waitUntil {
            model!.selectedVehicleId == firstId && !model!.isLoadingFeed && !model!.vehicles.isEmpty
        }
        #expect(loaded)

        let newId = try #require(await createModel!.createVehicle(VehicleFormInput(
            name: "",
            make: "Mazda",
            model: "CX-5",
            year: nil,
            vin: nil,
            stsNumber: nil,
        )))
        // Wait out the vehicles re-emission so the new row IS listed — the
        // in-band ordering (a plain selectVehicle underneath).
        let listed = await waitUntil { model!.vehicles.contains(where: { $0.id == newId }) }
        #expect(listed)

        model!.selectCreatedVehicle(newId)
        #expect(store.selectedVehicleId == newId)
        #expect(model!.selectedVehicleId == newId)
        let switched = await waitUntil { !model!.isLoadingFeed && model!.latestOdometerKm == nil }
        #expect(switched)
        #expect(model!.dayGroups.isEmpty)
    }
}
