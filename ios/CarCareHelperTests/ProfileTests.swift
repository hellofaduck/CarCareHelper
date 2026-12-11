import Foundation
import Testing
@testable import CarCareHelper
import Shared

/// The pure stats math of the profile screen (`ProfileStats`), fed with
/// entities built through the exported Kotlin initializers — no view model
/// involved (the TimelineMergeTests pattern). The expectations restate the
/// Android `statsOf` + `CostStats`/`OdometerStats` semantics the fold mirrors.
struct ProfileStatsTests {

    // MARK: - Fixtures

    private func operation(
        id: Int64,
        epochDay: Int64,
        totalCost: Int64? = nil,
        partsCost: Int64? = nil,
        laborCost: Int64? = nil,
        place: String? = nil,
        category: OperationCategory = .maintenance,
    ) -> OperationEntity {
        OperationEntity(
            id: id,
            vehicleId: 1,
            epochDay: epochDay,
            odometerKm: nil,
            category: category,
            title: "Работа",
            details: nil,
            partsCost: partsCost.map { KotlinLong(longLong: $0) },
            laborCost: laborCost.map { KotlinLong(longLong: $0) },
            totalCost: totalCost.map { KotlinLong(longLong: $0) },
            place: place,
            comment: nil,
            isMaintenance: false,
        )
    }

    private func odometerEntry(id: Int64, epochDay: Int64, km: Int32) -> OdometerEntryEntity {
        OdometerEntryEntity(id: id, vehicleId: 1, epochDay: epochDay, km: km, note: nil)
    }

    // MARK: - Cost fold (Android costOf)

    @Test("cost prefers the explicit total, else parts+labor; costless rows are skipped")
    func costFold() {
        let stats = ProfileStats.stats(
            odometerEntries: [],
            operations: [
                operation(id: 1, epochDay: 20_000, totalCost: 12_300),
                operation(id: 2, epochDay: 20_000, partsCost: 4_000, laborCost: 1_500),
                operation(id: 3, epochDay: 20_000, partsCost: 4_000, laborCost: nil),
                operation(id: 4, epochDay: 20_000), // neither total nor parts/labor
            ],
        )
        #expect(stats.hasExpenses)
        #expect(stats.totalCost == 12_300 + 5_500 + 4_000)
    }

    @Test("no costable operations leave the stats empty")
    func emptyStats() {
        let stats = ProfileStats.stats(
            odometerEntries: [odometerEntry(id: 1, epochDay: 20_000, km: 1_000)],
            operations: [operation(id: 1, epochDay: 20_000)],
        )
        #expect(!stats.hasExpenses)
        #expect(stats.totalCost == 0)
        #expect(stats.byYear.isEmpty)
        #expect(stats.kmByYear.isEmpty)
        #expect(stats.topCategories.isEmpty)
        #expect(stats.topPlaces.isEmpty)
        // A single odometer point is not a span.
        #expect(stats.mileageLoggedKm == nil)
    }

    // MARK: - By year (Android CostStats.byYear + descending sort)

    @Test("costs group per year, newest year first, same-year costs summed")
    func costsByYear() {
        let stats = ProfileStats.stats(
            odometerEntries: [],
            operations: [
                operation(id: 1, epochDay: 20_100, totalCost: 15_000),
                operation(id: 2, epochDay: 19_900, totalCost: 40_000),
                operation(id: 3, epochDay: 19_950, totalCost: 1_500),
            ],
        )
        let year2025 = ProfileStats.year(ofEpochDay: 20_100)
        let year2024 = ProfileStats.year(ofEpochDay: 19_900)
        #expect(stats.byYear == [
            VehicleYearCost(year: year2025, total: 15_000),
            VehicleYearCost(year: year2024, total: 41_500),
        ])
    }

    // MARK: - km by year (Android OdometerStats.kmByYear)

    @Test("km deltas land in the later reading's year and negatives clamp to zero")
    func kmByYearAttribution() {
        // 2024: baseline 10_000 → 10_500 (+500, same year);
        // 2025: 10_500 → 12_300 (+1_800), then a wound-back 12_000 (clamped).
        let stats = ProfileStats.stats(
            odometerEntries: [
                odometerEntry(id: 1, epochDay: 19_900, km: 10_000),
                odometerEntry(id: 2, epochDay: 19_950, km: 10_500),
                odometerEntry(id: 3, epochDay: 20_100, km: 12_300),
                odometerEntry(id: 4, epochDay: 20_150, km: 12_000),
            ],
            operations: [],
        )
        let year2025 = ProfileStats.year(ofEpochDay: 20_100)
        let year2024 = ProfileStats.year(ofEpochDay: 19_900)
        #expect(stats.kmByYear == [
            VehicleYearKm(year: year2025, km: 1_800),
            VehicleYearKm(year: year2024, km: 500),
        ])
        // The wound-back log still yields the raw max−min span (Android
        // reports the math as-is so callers can detect suspicious data).
        // The span is Int32 — the subtraction expression must convert
        // explicitly (a bare Int expression compares unequal to Int32?).
        #expect(stats.mileageLoggedKm == Int32(12_300 - 10_000))
    }

    @Test("fewer than two odometer readings give neither km-per-year nor a span")
    func kmNeedsTwoPoints() {
        let stats = ProfileStats.stats(
            odometerEntries: [odometerEntry(id: 1, epochDay: 20_000, km: 5_000)],
            operations: [],
        )
        #expect(stats.kmByYear.isEmpty)
        #expect(stats.mileageLoggedKm == nil)
    }

    @Test("the mileage span is max minus min of the log")
    func mileageSpan() {
        let stats = ProfileStats.stats(
            odometerEntries: [
                odometerEntry(id: 1, epochDay: 19_900, km: 5_000),
                odometerEntry(id: 2, epochDay: 20_100, km: 7_250),
            ],
            operations: [],
        )
        #expect(stats.mileageLoggedKm == 2_250)
    }

    // MARK: - Top lists (Android CostStats.byCategory / byPlace, TOP_N = 3)

    @Test("top categories: top 3 by spend, ties keep first appearance")
    func topCategories() {
        let stats = ProfileStats.stats(
            odometerEntries: [],
            operations: [
                operation(id: 1, epochDay: 20_000, totalCost: 3_000, category: .other),
                operation(id: 2, epochDay: 20_000, totalCost: 5_000, category: .repair),
                operation(id: 3, epochDay: 20_000, totalCost: 3_000, category: .part),
                operation(id: 4, epochDay: 20_000, totalCost: 10_000, category: .maintenance),
                operation(id: 5, epochDay: 20_000, totalCost: 1_000, category: .tuning),
            ],
        )
        #expect(stats.topCategories.map(\.name) == [
            OperationCategory.maintenance.name,
            OperationCategory.repair.name,
            OperationCategory.other.name, // ties with PART at 3 000, came first
        ])
        #expect(stats.topCategories.map(\.total) == [10_000, 5_000, 3_000])
    }

    @Test("top places: blank or missing places excluded, top 3 by spend")
    func topPlaces() {
        let stats = ProfileStats.stats(
            odometerEntries: [],
            operations: [
                operation(id: 1, epochDay: 20_000, totalCost: 2_000, place: "Гараж"),
                operation(id: 2, epochDay: 20_000, totalCost: 6_000, place: nil),
                operation(id: 3, epochDay: 20_000, totalCost: 8_000, place: "  "),
                operation(id: 4, epochDay: 20_000, totalCost: 4_000, place: "Сервис"),
                operation(id: 5, epochDay: 20_000, totalCost: 1_000, place: "Магазин"),
            ],
        )
        #expect(stats.topPlaces.map(\.name) == ["Сервис", "Гараж", "Магазин"])
        #expect(stats.topPlaces.map(\.total) == [4_000, 2_000, 1_000])
    }
}

/// The vehicle profile form validation (`VehicleProfileFormState`) — mirrors
/// of the Android `ProfileFormState.validate()` rules.
struct VehicleProfileFormValidationTests {

    // MARK: - Fixtures

    /// A form seeded from a fully-filled vehicle; tests mutate what they test.
    private func seededForm() -> VehicleProfileFormState {
        VehicleProfileFormState(vehicle: VehicleEntity(
            id: 7,
            name: "Daily",
            make: "Toyota",
            model: "Corolla",
            year: KotlinInt(int: 2019),
            vin: "JTDBR9EE70J123456",
            stsNumber: "99 15 123456",
            createdAtEpochDay: 20_000,
        ))
    }

    // MARK: - Seeding

    @Test("the form seeds every field from the vehicle being edited")
    func seedsFromVehicle() {
        let state = seededForm()
        #expect(state.name == "Daily")
        #expect(state.make == "Toyota")
        #expect(state.model == "Corolla")
        #expect(state.yearText == "2019")
        #expect(state.vin == "JTDBR9EE70J123456")
        #expect(state.stsNumber == "99 15 123456")
        #expect(!state.makeError && !state.modelError && !state.yearError)
    }

    @Test("a vehicle without optionals seeds empty texts")
    func seedsBlanksFromSparseVehicle() {
        let state = VehicleProfileFormState(vehicle: VehicleEntity(
            id: 1,
            name: "",
            make: "Lada",
            model: "Vesta",
            year: nil,
            vin: nil,
            stsNumber: nil,
            createdAtEpochDay: 20_000,
        ))
        #expect(state.name.isEmpty)
        #expect(state.yearText.isEmpty)
        #expect(state.vin.isEmpty)
        #expect(state.stsNumber.isEmpty)
    }

    // MARK: - Validation (Android validate())

    @Test("blank make and model raise every required-field error at once")
    func requiredFields() {
        var state = seededForm()
        state.make = "   "
        state.model = ""
        let input = state.validatedInput()
        #expect(input == nil)
        #expect(state.makeError)
        #expect(state.modelError)
        #expect(!state.yearError)
    }

    @Test("a non-numeric year is flagged without touching make/model errors")
    func invalidYear() {
        var state = seededForm()
        state.yearText = "20x9"
        let input = state.validatedInput()
        #expect(input == nil)
        #expect(state.yearError)
        #expect(!state.makeError)
        #expect(!state.modelError)
    }

    @Test("a valid form trims texts, parses the year and drops blank optionals")
    func validForm() throws {
        var state = seededForm()
        state.name = "  Daily  "
        state.make = " Toyota "
        state.model = " Corolla "
        state.yearText = " 2019 "
        state.vin = "  "
        state.stsNumber = " 99 15 "
        // #require cannot wrap the call itself — validatedInput() is `mutating`
        // and the macro's check closure takes the receiver immutably.
        let validated = state.validatedInput()
        let input = try #require(validated)
        #expect(input.name == "Daily")
        #expect(input.make == "Toyota")
        #expect(input.model == "Corolla")
        #expect(input.year == 2019)
        #expect(input.vin == nil)
        #expect(input.stsNumber == "99 15")
    }

    @Test("an out-of-range year is rejected like Kotlin's toIntOrNull")
    func yearOutOfRange() {
        var state = seededForm()
        state.yearText = "99999999999"
        #expect(state.validatedInput() == nil)
        #expect(state.yearError)
    }
}

/// Save round trip and live stats for `ProfileViewModel` backed by an isolated
/// temporary Room database — the same isolated-temp-DB pattern as
/// `PlanViewModelTests`/`TimelineViewModelTests`. Seeds write through the
/// repository exactly like the plan fixtures do.
@MainActor
struct ProfileViewModelTests {

    // MARK: - Helpers

    private func makeTempDirectory() -> URL {
        FileManager.default.temporaryDirectory
            .appendingPathComponent("cch-profile-tests-\(UUID().uuidString)", isDirectory: true)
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

    private func seedVehicle(in dependencies: AppDependencies) async throws -> VehicleEntity {
        let id = try await dependencies.vehicleRepository.save(
            params: VehicleParams(
                id: 0,
                name: "Daily",
                make: "Toyota",
                model: "Corolla",
                year: KotlinInt(int: 2019),
                vin: nil,
                stsNumber: nil,
                createdAtEpochDay: 20_000,
            )
        )
        return try #require(await dependencies.vehicleRepository.getById(id: id.int64Value))
    }

    private func seedOperation(
        in dependencies: AppDependencies,
        vehicleId: Int64,
        epochDay: Int64,
        partsCost: Int64? = nil,
        laborCost: Int64? = nil,
        totalCost: Int64? = nil,
        place: String? = nil,
        category: OperationCategory = .maintenance,
    ) async throws {
        _ = try await dependencies.operationRepository.save(
            params: OperationParams(
                id: 0,
                vehicleId: vehicleId,
                epochDay: epochDay,
                odometerKm: nil,
                category: category,
                title: "Работа",
                details: nil,
                partsCost: partsCost.map { KotlinLong(longLong: $0) },
                laborCost: laborCost.map { KotlinLong(longLong: $0) },
                totalCost: totalCost.map { KotlinLong(longLong: $0) },
                place: place,
                comment: nil,
                isMaintenance: false,
                // The works/parts table params — no default is bridged to
                // Swift, so the seed passes the empty list explicitly.
                items: [],
            )
        )
    }

    private func seedOdometer(
        in dependencies: AppDependencies,
        vehicleId: Int64,
        epochDay: Int64,
        km: Int32,
    ) async throws {
        _ = try await dependencies.odometerRepository.add(
            params: OdometerEntryParams(
                vehicleId: vehicleId,
                epochDay: epochDay,
                km: km,
                note: nil,
            )
        )
    }

    // MARK: - Save round trip

    @Test("saveProfile rewrites the fields and keeps the creation date")
    func saveRoundTrip() async throws {
        let root = makeTempDirectory()
        let dbURL = root.appendingPathComponent("carcare.db", isDirectory: false)
        var dependencies: AppDependencies? = AppDependencies(databaseURL: dbURL)
        var model: ProfileViewModel? = nil
        defer {
            model?.stop()
            model = nil
            dependencies = nil
            try? FileManager.default.removeItem(at: root)
        }

        let vehicle = try await seedVehicle(in: dependencies!)
        model = ProfileViewModel(dependencies: dependencies!, vehicleId: vehicle.id)
        model!.start()
        let loaded = await waitUntil { model?.vehicle?.id == vehicle.id }
        #expect(loaded)

        model!.saveProfile(
            existing: vehicle,
            input: VehicleFormInput(
                name: "Renamed",
                make: "Volga",
                model: "Sigma",
                year: 2021,
                vin: "VIN123",
                stsNumber: nil,
            ),
        )
        let streamed = await waitUntil { model?.vehicle?.name == "Renamed" }
        #expect(streamed)

        // The stored row carries the whole round trip.
        let updated = try #require(await dependencies!.vehicleRepository.getById(id: vehicle.id))
        #expect(updated.name == "Renamed")
        #expect(updated.make == "Volga")
        #expect(updated.model == "Sigma")
        let boxedYear = updated.year
        #expect(boxedYear?.intValue == 2021)
        #expect(updated.vin == "VIN123")
        #expect(updated.stsNumber == nil)
        #expect(updated.createdAtEpochDay == vehicle.createdAtEpochDay)
    }

    // MARK: - Live stats

    @Test("observed operations and odometer fold into live stats")
    func statsObservation() async throws {
        let root = makeTempDirectory()
        let dbURL = root.appendingPathComponent("carcare.db", isDirectory: false)
        var dependencies: AppDependencies? = AppDependencies(databaseURL: dbURL)
        var model: ProfileViewModel? = nil
        defer {
            model?.stop()
            model = nil
            dependencies = nil
            try? FileManager.default.removeItem(at: root)
        }

        let year2024 = ProfileStats.year(ofEpochDay: 19_900)
        let year2025 = ProfileStats.year(ofEpochDay: 20_100)
        let vehicle = try await seedVehicle(in: dependencies!)
        // 2024: an explicit 40 000 total in «Гараж».
        try await seedOperation(
            in: dependencies!,
            vehicleId: vehicle.id,
            epochDay: 19_900,
            totalCost: 40_000,
            place: "Гараж",
            category: .maintenance,
        )
        // 2025: no explicit total — parts+labor fold to 15 000, no place.
        try await seedOperation(
            in: dependencies!,
            vehicleId: vehicle.id,
            epochDay: 20_100,
            partsCost: 10_000,
            laborCost: 5_000,
            category: .part,
        )
        try await seedOdometer(in: dependencies!, vehicleId: vehicle.id, epochDay: 19_900, km: 104_000)
        try await seedOdometer(in: dependencies!, vehicleId: vehicle.id, epochDay: 20_100, km: 116_300)

        model = ProfileViewModel(dependencies: dependencies!, vehicleId: vehicle.id)
        model!.start()
        let loaded = await waitUntil {
            model?.stats.hasExpenses == true && model?.stats.totalCost == 55_000
        }
        #expect(loaded)
        #expect(model!.stats.byYear == [
            VehicleYearCost(year: year2025, total: 15_000),
            VehicleYearCost(year: year2024, total: 40_000),
        ])
        #expect(model!.stats.kmByYear == [VehicleYearKm(year: year2025, km: 12_300)])
        #expect(model!.stats.mileageLoggedKm == 12_300)
        #expect(model!.stats.topCategories.map(\.name) == [
            OperationCategory.maintenance.name,
            OperationCategory.part.name,
        ])
        #expect(model!.stats.topPlaces.map(\.name) == ["Гараж"])
    }

    @Test("a vehicle without records stays empty without crashing")
    func emptyVehicleObservation() async throws {
        let root = makeTempDirectory()
        let dbURL = root.appendingPathComponent("carcare.db", isDirectory: false)
        var dependencies: AppDependencies? = AppDependencies(databaseURL: dbURL)
        var model: ProfileViewModel? = nil
        defer {
            model?.stop()
            model = nil
            dependencies = nil
            try? FileManager.default.removeItem(at: root)
        }

        let vehicleId = try await seedVehicle(in: dependencies!).id
        model = ProfileViewModel(dependencies: dependencies!, vehicleId: vehicleId)
        model!.start()
        let loaded = await waitUntil { model?.vehicle != nil }
        #expect(loaded)
        #expect(model!.vehicle?.name == "Daily")
        #expect(!model!.stats.hasExpenses)
        #expect(model!.stats.mileageLoggedKm == nil)
    }

    // MARK: - Danger zone (Android deleteVehicle)

    @Test("deleteVehicle removes the car and cascades every child row")
    func deleteVehicleCascades() async throws {
        let root = makeTempDirectory()
        let dbURL = root.appendingPathComponent("carcare.db", isDirectory: false)
        var dependencies: AppDependencies? = AppDependencies(databaseURL: dbURL)
        var model: ProfileViewModel? = nil
        defer {
            model?.stop()
            model = nil
            dependencies = nil
            try? FileManager.default.removeItem(at: root)
        }

        // One of every child kind the confirm text names: a timeline record,
        // an odometer reading, an oil check and the reminder config.
        let vehicle = try await seedVehicle(in: dependencies!)
        try await seedOperation(in: dependencies!, vehicleId: vehicle.id, epochDay: 20_100, totalCost: 4_000)
        try await seedOdometer(in: dependencies!, vehicleId: vehicle.id, epochDay: 20_100, km: 100_000)
        try await dependencies!.oilRepository.recordCheck(params: OilCheckParams(
            vehicleId: vehicle.id,
            epochDay: 20_150,
            odometerKm: nil,
            levelPercent: 80,
        ))
        try await dependencies!.oilRepository.setReminderInterval(
            vehicleId: vehicle.id,
            intervalDays: KotlinInt(int: 14),
        )

        model = ProfileViewModel(dependencies: dependencies!, vehicleId: vehicle.id)
        model!.start()
        let loaded = await waitUntil {
            model?.operationsCount == 1 && model?.oil.intervalDays == 14 && model?.oil.checks.count == 1
        }
        #expect(loaded)

        model!.deleteVehicle(vehicle)

        // The vehicles stream re-emits without the row — the screen's own
        // state empties; the Timeline's ensureVehicleSelection re-picks the
        // first car left from the same emission.
        let gone = await waitUntil { model?.vehicle == nil && model?.operationsCount == 0 }
        #expect(gone)
        #expect(model!.oil.checks.isEmpty)
        #expect(model!.oil.intervalDays == nil)
        // The stored rows are gone for good: the car itself, its oil check
        // chain and the reminder config (Room foreign keys cascade; the
        // operations and odometer rows share the same mechanism).
        let stored = try await dependencies!.vehicleRepository.getById(id: vehicle.id)
        #expect(stored == nil)
        let latestCheck = try await dependencies!.oilRepository.latestCheckForVehicle(vehicleId: vehicle.id)
        #expect(latestCheck == nil)
        let reminder = try await dependencies!.oilRepository.reminderForVehicle(vehicleId: vehicle.id)
        #expect(reminder == nil)
    }

    // MARK: - СТС documents (Android attachStsPhoto + the delete walk)

    /// A view model whose attachment store writes into the same temporary
    /// root the database lives in — rows and files move together.
    private func makeAttachmentModel(
        dependencies: AppDependencies,
        vehicleId: Int64,
        root: URL,
    ) -> ProfileViewModel {
        ProfileViewModel(
            dependencies: dependencies,
            vehicleId: vehicleId,
            attachmentStore: AttachmentStore(documentsRoot: root),
        )
    }

    @Test("attachStsPhoto writes the file and registers the row with the right owner and prefix")
    func attachStsPhotoFront() async throws {
        let root = makeTempDirectory()
        let dbURL = root.appendingPathComponent("carcare.db", isDirectory: false)
        var dependencies: AppDependencies? = AppDependencies(databaseURL: dbURL)
        var model: ProfileViewModel? = nil
        defer {
            model?.stop()
            model = nil
            dependencies = nil
            try? FileManager.default.removeItem(at: root)
        }

        let vehicle = try await seedVehicle(in: dependencies!)
        model = makeAttachmentModel(dependencies: dependencies!, vehicleId: vehicle.id, root: root)
        model!.start()

        model!.attachStsPhoto(side: .stsFront, data: Data([0x01, 0x02]), mime: "image/jpeg")
        let attached = await waitUntil { model?.stsFront != nil }
        #expect(attached)

        let row = try #require(model!.stsFront)
        #expect(row.ownerType == AttachmentOwnerType.stsFront)
        #expect(row.ownerId == vehicle.id)
        #expect(row.mimeType == "image/jpeg")
        // Android prefix + saver layout: `attachments/doc-sts-front-<millis>.jpg`.
        #expect(row.fileName.hasPrefix("attachments/doc-sts-front-"))
        #expect(row.fileName.hasSuffix(".jpg"))
        #expect(row.createdAtEpochDay == PartsLogic.todayEpochDay())
        // The file went to <root>/<fileName> and carries the picked bytes.
        let written = try Data(contentsOf: root.appendingPathComponent(row.fileName))
        #expect(written == Data([0x01, 0x02]))
    }

    @Test("a second front photo ADDS a row and a file — the screen shows the latest")
    func secondAttachAddsInsteadOfReplacing() async throws {
        let root = makeTempDirectory()
        let dbURL = root.appendingPathComponent("carcare.db", isDirectory: false)
        var dependencies: AppDependencies? = AppDependencies(databaseURL: dbURL)
        var model: ProfileViewModel? = nil
        defer {
            model?.stop()
            model = nil
            dependencies = nil
            try? FileManager.default.removeItem(at: root)
        }

        let vehicle = try await seedVehicle(in: dependencies!)
        model = makeAttachmentModel(dependencies: dependencies!, vehicleId: vehicle.id, root: root)
        model!.start()

        model!.attachStsPhoto(side: .stsFront, data: Data([0x01]), mime: "image/png")
        let firstAttached = await waitUntil { model?.stsFront != nil }
        #expect(firstAttached)
        let first = try #require(model!.stsFront)
        // Space the picks out: a same-millisecond name collision merges the
        // files into one (Android has the same epoch-millis property).
        try await Task.sleep(nanoseconds: 20_000_000)

        // Android attachStsPhoto (ProfileViewModel.kt:253-279) never deletes
        // the previous row or file — the button's «Replace» wording is
        // cosmetic; the second pick just adds a newer row.
        model!.attachStsPhoto(side: .stsFront, data: Data([0x02]), mime: "image/png")
        let secondAttached = await waitUntil { model?.stsFront?.fileName != first.fileName }
        #expect(secondAttached)

        let rows = try await dependencies!.attachmentRepository.getFor(
            ownerType: .stsFront,
            ownerId: vehicle.id,
        )
        #expect(rows.count == 2)
        // BOTH files still exist on disk — nothing replaced anything.
        for row in rows {
            #expect(FileManager.default.fileExists(
                atPath: root.appendingPathComponent(row.fileName).path,
            ))
        }
        // The screen shows the LATEST row (the DAO orders by id — Android
        // `stsFront.lastOrNull()`, ProfileViewModel.kt:135).
        #expect(model!.stsFront?.fileName == rows.last?.fileName)
    }

    @Test("deleteVehicle removes attachment rows AND files before the car goes")
    func deleteVehicleRemovesAttachmentFiles() async throws {
        let root = makeTempDirectory()
        let dbURL = root.appendingPathComponent("carcare.db", isDirectory: false)
        var dependencies: AppDependencies? = AppDependencies(databaseURL: dbURL)
        var model: ProfileViewModel? = nil
        defer {
            model?.stop()
            model = nil
            dependencies = nil
            try? FileManager.default.removeItem(at: root)
        }

        let vehicle = try await seedVehicle(in: dependencies!)
        model = makeAttachmentModel(dependencies: dependencies!, vehicleId: vehicle.id, root: root)
        model!.start()

        // One attachment per owner the Android walk covers: СТС front, СТС
        // back and a generic VEHICLE file (Android VEHICLE_ATTACHMENT_OWNERS,
        // ProfileViewModel.kt:286-288).
        model!.attachStsPhoto(side: .stsFront, data: Data([0x0F]), mime: "image/jpeg")
        model!.attachStsPhoto(side: .stsBack, data: Data([0x0B]), mime: "image/jpeg")
        let bothSides = await waitUntil { model?.stsFront != nil && model?.stsBack != nil }
        #expect(bothSides)
        _ = try await dependencies!.attachmentRepository.add(params: AttachmentParams(
            ownerType: .vehicle,
            ownerId: vehicle.id,
            fileName: "attachments/other-legacy.bin",
            mimeType: "application/octet-stream",
            createdAtEpochDay: 20_000,
        ))
        // The legacy file exists by hand (the store's dir was created by the
        // two СТС saves above).
        try Data([0x0E]).write(to: root.appendingPathComponent("attachments/other-legacy.bin"))

        model!.deleteVehicle(vehicle)
        let gone = await waitUntil { model?.vehicle == nil }
        #expect(gone)

        // Every owner's ROWS dropped (Android deleteForOwner per owner,
        // ProfileViewModel.kt:161-165).
        let owners: [AttachmentOwnerType] = [.stsFront, .stsBack, .vehicle]
        for owner in owners {
            let rows = try await dependencies!.attachmentRepository.getFor(
                ownerType: owner,
                ownerId: vehicle.id,
            )
            #expect(rows.isEmpty)
        }
        // And the FILES with them — nothing left under attachments/
        // (the walk removes each file before its rows, then deletes the car).
        let attachmentsDir = root.appendingPathComponent("attachments", isDirectory: true)
        let leftovers = try FileManager.default.contentsOfDirectory(
            at: attachmentsDir,
            includingPropertiesForKeys: nil,
        )
        #expect(leftovers.isEmpty)
        #expect(try await dependencies!.vehicleRepository.getById(id: vehicle.id) == nil)
    }
}
