import Foundation
import SwiftUI
import Testing
@testable import CarCareHelper
import Shared

/// The part form's pure logic (Android PartFormDialog/PartFormState
/// semantics): validation, params assembly, mode seeding, the «Снять»
/// cross-checks, the date⇄epochDay pair — plus one temp-DB round-trip
/// driving every mutation through the view model (the PartsViewModelTests
/// pattern).
struct PartsFormTests {

    // MARK: - Fixtures

    private func part(
        id: Int64,
        name: String = "Front brake pads",
        tag: String? = nil,
        installedEpochDay: Int64 = 19_400,
        installedKm: Int32? = nil,
        intervalKm: Int32? = nil,
        intervalMonths: Int32? = nil,
        status: PartStatus = .active,
        removedEpochDay: Int64? = nil,
        removedKm: Int32? = nil,
        notes: String? = nil,
        isRoutineService: Bool = false,
    ) -> PartEntity {
        PartEntity(
            id: id,
            vehicleId: 1,
            name: name,
            tag: tag,
            installedEpochDay: installedEpochDay,
            installedKm: installedKm.map { KotlinInt(int: $0) },
            intervalKm: intervalKm.map { KotlinInt(int: $0) },
            intervalMonths: intervalMonths.map { KotlinInt(int: $0) },
            status: status,
            removedEpochDay: removedEpochDay.map { KotlinLong(longLong: $0) },
            removedKm: removedKm.map { KotlinInt(int: $0) },
            operationId: nil,
            notes: notes,
            isRoutineService: isRoutineService,
        )
    }

    // MARK: - Validation (Android PartFormState)

    @Test("only the name is required; whitespace-only is still blank")
    func nameIsRequired() {
        #expect(PartFormInput().hasErrors) // a fresh form has no name yet
        var input = PartFormInput()
        input.name = "   "
        #expect(input.nameBlank)
        #expect(input.hasErrors)
        input.name = "Oil filter"
        #expect(!input.nameBlank)
        #expect(!input.hasErrors)
    }

    @Test("a parseable interval must be positive; garbage is not flagged and dropped on save")
    func intervalSemantics() {
        var input = PartFormInput()
        input.name = "X"

        input.intervalKmText = "0"
        #expect(input.intervalKmInvalid)
        input.intervalKmText = "-5"
        #expect(input.intervalKmInvalid)
        #expect(input.intervalMonthsInvalid == false) // untouched field stays clean

        input.intervalKmText = "abc"
        #expect(!input.intervalKmInvalid) // Android: toIntOrNull nil → not "invalid"
        #expect(input.toParams(vehicleId: 1).intervalKm == nil)

        input.intervalKmText = "99999999999" // Int64-parsable but Int32-overflow → not a number
        #expect(!input.intervalKmInvalid)
        #expect(input.toParams(vehicleId: 1).intervalKm == nil)

        input.intervalKmText = "15000"
        #expect(!input.intervalKmInvalid)
        #expect(!input.hasErrors)
        let boxedIntervalKm = input.toParams(vehicleId: 1).intervalKm
        #expect(boxedIntervalKm.map { $0.intValue } == 15_000)
    }

    @Test("odometer fields reject unparsable text but keep any valid reading")
    func odometerSemantics() {
        var input = PartFormInput()
        input.name = "X"

        #expect(!input.installOdometerInvalid) // blank is fine
        input.installOdometerText = "abc"
        #expect(input.installOdometerInvalid)
        #expect(input.hasErrors)
        input.installOdometerText = "99999999999" // Int32 overflow → invalid, Android parity
        #expect(input.installOdometerInvalid)
        input.installOdometerText = "-500"
        #expect(!input.installOdometerInvalid) // any parseable reading is kept, Android parity
        let boxedInstalledKm = input.toParams(vehicleId: 1).installedKm
        #expect(boxedInstalledKm.map { $0.intValue } == -500)

        input.installOdometerText = ""
        input.removalOdometerText = "12x"
        #expect(input.removalOdometerInvalid)
    }

    // MARK: - Assembly (Android PartFormState.toParams)

    @Test("toParams trims, blanks become nil, removal is gated by the archived flag")
    func toParamsAssembly() {
        var active = PartFormInput()
        active.name = "  Oil filter  "
        active.tag = "   "
        active.notes = "  ok  "
        active.installEpochDay = 20_500
        active.installOdometerText = "120000"
        active.removalEpochDay = 20_600 // must NOT survive an ACTIVE save
        active.removalOdometerText = "130000"
        let activeParams = active.toParams(vehicleId: 7)
        #expect(activeParams.name == "Oil filter")
        #expect(activeParams.tag == nil)
        #expect(activeParams.notes == "ok")
        #expect(activeParams.vehicleId == 7)
        #expect(activeParams.id == 0) // insert per the PartRepository contract
        #expect(activeParams.status == PartStatus.active)
        #expect(activeParams.removedEpochDay == nil)
        #expect(activeParams.removedKm == nil)
        let boxedInstalledKm = activeParams.installedKm
        #expect(boxedInstalledKm.map { $0.intValue } == 120_000)
        #expect(activeParams.isRoutineService == false)

        var archived = PartFormInput()
        archived.id = 5
        archived.status = PartStatus.replaced
        archived.archived = true
        archived.name = "Pads"
        archived.operationId = KotlinLong(longLong: 77)
        archived.isRoutineService = true
        archived.installEpochDay = 19_400
        archived.removalEpochDay = 20_350
        archived.removalOdometerText = "106500"
        let archivedParams = archived.toParams(vehicleId: 7)
        #expect(archivedParams.id == 5) // update, identity untouched
        #expect(archivedParams.status == PartStatus.replaced)
        #expect(archivedParams.operationId == KotlinLong(longLong: 77))
        #expect(archivedParams.isRoutineService == true)
        let boxedRemovedEpochDay = archivedParams.removedEpochDay
        #expect(boxedRemovedEpochDay.map { $0.int64Value } == 20_350)
        let boxedRemovedKm = archivedParams.removedKm
        #expect(boxedRemovedKm.map { $0.intValue } == 106_500)
    }

    // MARK: - Mode seeding (Android PartFormMode.initialParams)

    @Test("new mode starts empty at today with the current reading")
    func newModeSeeds() {
        let input = PartFormMode.new.makeInput(todayEpochDay: 20_796, defaultOdometerKm: 120_000)
        #expect(input.id == 0)
        #expect(input.status == PartStatus.active)
        #expect(!input.archived)
        #expect(input.name.isEmpty)
        #expect(input.installEpochDay == 20_796)
        #expect(input.installOdometerText == "120000")
        #expect(input.removalEpochDay == 20_796) // defaults to the install date
        #expect(input.hasErrors) // the name is still required

        let withoutReading = PartFormMode.new.makeInput(todayEpochDay: 20_796, defaultOdometerKm: nil)
        #expect(withoutReading.installOdometerText.isEmpty)
    }

    @Test("edit mode mirrors the stored row; unknown install day falls back from removal to install")
    func editModeSeeds() {
        let archived = part(
            id: 7,
            tag: "brakes",
            installedKm: 90_000,
            intervalKm: 20_000,
            status: .replaced,
            removedEpochDay: 20_350,
            removedKm: 106_500,
            notes: "glued pads",
            isRoutineService: true,
        )
        let input = PartFormMode.edit(archived).makeInput(todayEpochDay: 20_796, defaultOdometerKm: 120_000)
        #expect(input.archived)
        #expect(input.id == 7)
        #expect(input.status == PartStatus.replaced)
        #expect(input.name == "Front brake pads")
        #expect(input.tag == "brakes")
        #expect(input.intervalKmText == "20000")
        #expect(input.installEpochDay == 19_400)
        #expect(input.installOdometerText == "90000")
        #expect(input.isRoutineService == true)
        #expect(input.removalEpochDay == 20_350)
        #expect(input.removalOdometerText == "106500")
        #expect(input.notes == "glued pads")
        #expect(!input.hasErrors)

        // 0/negative is the "date unknown" placeholder: clamped to zero, and
        // a row without a removal date starts at the install date instead.
        let imported = part(id: 3, name: "Mystery", installedEpochDay: -5)
        let importedInput = PartFormMode.edit(imported).makeInput(todayEpochDay: 20_796, defaultOdometerKm: nil)
        #expect(!importedInput.archived)
        #expect(importedInput.installEpochDay == 0)
        #expect(importedInput.removalEpochDay == 0)
    }

    // MARK: - Replacement prefill (Android asReplacementInstalledAt)

    @Test("replacement prefill carries the template fields and resets the row identity")
    func replacementPrefillCarriesTemplate() {
        let source = part(
            id: 9,
            name: "Front brake pads",
            tag: "brakes",
            installedEpochDay: 19_400,
            installedKm: 90_000,
            intervalKm: 20_000,
            intervalMonths: 12,
            status: .removed,
            removedEpochDay: 20_350,
            removedKm: 106_500,
            notes: "glued pads",
            isRoutineService: true,
        )
        let input = PartFormMode.replacement(
            source: source,
            installedEpochDay: 20_350,
            installedKm: 106_500,
        ).makeInput(todayEpochDay: 20_796, defaultOdometerKm: 130_000)

        // Carried from the removed row: name, tag, service life, notes,
        // the routine flag (Android asReplacementInstalledAt keeps exactly
        // these plus the install point).
        #expect(input.name == "Front brake pads")
        #expect(input.tag == "brakes")
        #expect(input.intervalKmText == "20000")
        #expect(input.intervalMonthsText == "12")
        #expect(input.notes == "glued pads")
        #expect(input.isRoutineService == true)

        // The install point moves to the removal stamp — the form's
        // today/odometer defaults are ignored in this mode.
        #expect(input.installEpochDay == 20_350)
        #expect(input.installOdometerText == "106500")

        // Fresh row: the old identity and removal history never carry over —
        // id 0 inserts, status stays ACTIVE, the removal section is hidden.
        #expect(input.id == 0)
        #expect(input.status == PartStatus.active)
        #expect(input.operationId == nil)
        #expect(!input.archived)
        #expect(input.removalOdometerText.isEmpty)

        // The carried name satisfies the only required field.
        #expect(!input.hasErrors)
    }

    @Test("a removal without a reading prefills an empty install odometer")
    func replacementPrefillWithoutOdometer() {
        let source = part(id: 4, name: "Wipers", removedEpochDay: 20_300)
        let input = PartFormMode.replacement(
            source: source,
            installedEpochDay: 20_300,
            installedKm: nil,
        ).makeInput(todayEpochDay: 20_796, defaultOdometerKm: 130_000)
        #expect(input.installEpochDay == 20_300)
        #expect(input.installOdometerText.isEmpty)
        #expect(input.name == "Wipers")
    }

    @Test("the prefilled replacement saves as a fresh ACTIVE insert at the removal point")
    func replacementParamsAssembly() {
        let source = part(
            id: 9,
            name: "Engine oil",
            tag: "масло",
            installedEpochDay: 19_400,
            installedKm: 90_000,
            intervalKm: 10_000,
            intervalMonths: 12,
            status: .removed,
            removedEpochDay: 20_350,
            removedKm: 106_500,
            notes: "5W-30",
        )
        let input = PartFormMode.replacement(
            source: source,
            installedEpochDay: 20_350,
            installedKm: 106_500,
        ).makeInput(todayEpochDay: 20_796, defaultOdometerKm: nil)
        let params = input.toParams(vehicleId: source.vehicleId)
        #expect(params.id == 0) // insert per the PartRepository contract
        #expect(params.vehicleId == 1)
        #expect(params.name == "Engine oil")
        #expect(params.status == PartStatus.active)
        #expect(params.installedEpochDay == 20_350)
        let boxedInstalledKm = params.installedKm
        #expect(boxedInstalledKm.map { $0.intValue } == 106_500)
        let boxedIntervalKm = params.intervalKm
        #expect(boxedIntervalKm.map { $0.intValue } == 10_000)
        let boxedIntervalMonths = params.intervalMonths
        #expect(boxedIntervalMonths.map { $0.intValue } == 12)
        let boxedNotes = params.notes
        #expect(boxedNotes == "5W-30")
        #expect(params.removedEpochDay == nil) // ACTIVE: no removal point
        #expect(params.removedKm == nil)
        #expect(params.operationId == nil) // the old row's link never carries
    }

    // MARK: - «Снять» cross-checks (Android PartRemovalDialog)

    @Test("removal is cross-checked against the install point")
    func removalValidation() {
        let installed = part(id: 1, installedEpochDay: 20_500, installedKm: 100_000)
        var input = PartRemovalInput(todayEpochDay: 20_796, defaultOdometerKm: 120_000)
        #expect(input.epochDay == 20_796)
        #expect(input.odometerText == "120000")
        #expect(!input.isInvalid(for: installed))

        input.epochDay = 20_499
        #expect(input.dateTooEarly(for: installed))
        #expect(input.isInvalid(for: installed))
        input.epochDay = 20_500 // the install day itself is allowed
        #expect(!input.dateTooEarly(for: installed))

        input.odometerText = "99999"
        #expect(input.odometerBelowInstall(for: installed))
        input.odometerText = "100000"
        #expect(!input.odometerBelowInstall(for: installed))
        input.odometerText = "abc" // garbage reads as "no reading", never "below"
        #expect(!input.odometerBelowInstall(for: installed))
        #expect(input.odometerKm == nil) // …and drops the reading at confirm
        input.odometerText = ""
        #expect(!input.isInvalid(for: installed))

        // A day-0 install placeholder has no install point to check against.
        let imported = part(id: 2, installedEpochDay: 0, installedKm: nil)
        input.epochDay = 1
        #expect(!input.isInvalid(for: imported))
    }

    // MARK: - Date ⇄ epoch day (mirror of TimelineFormatters.date)

    @Test(
        "epochDay round-trips through the picker date in every zone",
        arguments: [
            0, // UTC
            10_800, // +03:00 (Moscow)
            -18_000, // -05:00 (New York standard)
            46_800, // +13:00 (Auckland DST)
            20_700, // +05:45 (Kathmandu)
        ],
        [Int64(0), Int64(1), Int64(10_000), Int64(20_000), Int64(20_796), Int64(45_000)],
    )
    func dateRoundTrip(gmtOffsetSeconds: Int, day: Int64) {
        let zone = TimeZone(secondsFromGMT: gmtOffsetSeconds)!
        #expect(PartsLogic.epochDay(from: PartsLogic.date(day, timeZone: zone), timeZone: zone) == day)
    }

    @Test("the picker date matches the timeline's day renderer one-to-one")
    func matchesTimelineRenderer() {
        for day in [Int64(0), Int64(20_000), Int64(20_796)] {
            #expect(PartsLogic.date(day) == TimelineFormatters.date(day))
            #expect(PartsLogic.epochDay(from: PartsLogic.date(day)) == day)
        }
    }

    @Test(
        "known civil dates decode to the expected day numbers",
        arguments: [
            (year: Int32(1970), month: Int32(1), day: Int32(1), expected: Int64(0)),
            (year: Int32(2024), month: Int32(2), day: Int32(29), expected: Int64(19_782)),
            (year: Int32(2026), month: Int32(12), day: Int32(9), expected: Int64(20_796)),
        ],
    )
    func knownDates(civil: (year: Int32, month: Int32, day: Int32, expected: Int64)) {
        #expect(PartsLogic.daysFromCivil(civil.year, civil.month, civil.day) == civil.expected)
        let zone = TimeZone(secondsFromGMT: 10_800)!
        #expect(PartsLogic.epochDay(from: PartsLogic.date(civil.expected, timeZone: zone), timeZone: zone) == civil.expected)
    }

    @Test("a non-midnight picked date still yields its own civil day")
    func timeOfDayDoesNotLeak() {
        let zone = TimeZone(secondsFromGMT: 10_800)!
        var gregorian = Calendar(identifier: .gregorian)
        gregorian.timeZone = zone
        let evening = gregorian.date(
            bySettingHour: 23,
            minute: 41,
            second: 7,
            of: PartsLogic.date(20_796, timeZone: zone),
        )!
        #expect(PartsLogic.epochDay(from: evening, timeZone: zone) == 20_796)
        let nextEvening = gregorian.date(byAdding: .day, value: 1, to: evening)!
        #expect(PartsLogic.epochDay(from: nextEvening, timeZone: zone) == 20_797)
    }

    // MARK: - Tag menu data (PartTagLocalizer reuse)

    @Test("each known tag appears once in the menu and resolves to its own key")
    func tagMenuOptions() {
        let options = PartTagLocalizer.knownTagOptions
        #expect(!options.isEmpty)
        #expect(options.count == Set(options.map { $0.key }).count) // deduped by catalog key
        for option in options {
            #expect(PartTagLocalizer.localizedKey(option.tag) == option.key)
            #expect(PartsFormatters.tagText(option.tag) == option.display)
        }
        let displays = options.map { $0.display }
        #expect(displays == displays.sorted { $0.localizedLowercase < $1.localizedLowercase })
    }

    // MARK: - Title keys (the verbatim-Text trap guard)

    @Test("the sheet title is a localized key per mode, not a verbatim string")
    func titleKeyPerMode() {
        let newSheet = PartFormSheet(
            mode: .new,
            vehicleId: 1,
            defaultOdometerKm: nil,
            onSave: { _ in },
            onCancel: {},
        )
        let editSheet = PartFormSheet(
            mode: .edit(part(id: 5)),
            vehicleId: 1,
            defaultOdometerKm: nil,
            onSave: { _ in },
            onCancel: {},
        )
        let replacementSheet = PartFormSheet(
            mode: .replacement(source: part(id: 5), installedEpochDay: 20_796, installedKm: nil),
            vehicleId: 1,
            defaultOdometerKm: nil,
            onSave: { _ in },
            onCancel: {},
        )
        // The explicit LocalizedStringKey element type only compiles while
        // titleKey really is a LocalizedStringKey — the String property this
        // shipped with rendered the raw key verbatim on screen.
        let keys: [LocalizedStringKey] = [newSheet.titleKey, editSheet.titleKey, replacementSheet.titleKey]
        #expect(keys[0] == "part_form_title")
        #expect(keys[1] == "part_form_edit_title")
        #expect(keys[2] == "part_form_replacement_title")
    }

    @Test("the replacement form offers Install/Skip, the others Save/Cancel")
    func buttonKeysPerMode() {
        func sheet(_ mode: PartFormMode) -> PartFormSheet {
            PartFormSheet(
                mode: mode,
                vehicleId: 1,
                defaultOdometerKm: nil,
                onSave: { _ in },
                onCancel: {},
            )
        }
        // Same LocalizedStringKey pinning as the titles — these strings all
        // predate this change in the catalog (no new keys were added).
        let replacementConfirm: LocalizedStringKey = sheet(.replacement(
            source: part(id: 5),
            installedEpochDay: 20_796,
            installedKm: nil,
        )).confirmKey
        let replacementCancel: LocalizedStringKey = sheet(.replacement(
            source: part(id: 5),
            installedEpochDay: 20_796,
            installedKm: nil,
        )).cancelKey
        #expect(replacementConfirm == "action_install")
        #expect(replacementCancel == "action_skip")

        let plainConfirm: LocalizedStringKey = sheet(.new).confirmKey
        let plainCancel: LocalizedStringKey = sheet(.new).cancelKey
        let editConfirm: LocalizedStringKey = sheet(.edit(part(id: 5))).confirmKey
        let editCancel: LocalizedStringKey = sheet(.edit(part(id: 5))).cancelKey
        #expect(plainConfirm == "action_save")
        #expect(plainCancel == "action_cancel")
        #expect(editConfirm == "action_save")
        #expect(editCancel == "action_cancel")
    }

    // MARK: - Temp-DB mutation round-trip (PartsViewModelTests pattern)

    @MainActor
    private func makeTempDirectory() -> URL {
        FileManager.default.temporaryDirectory
            .appendingPathComponent("cch-parts-form-tests-\(UUID().uuidString)", isDirectory: true)
    }

    @MainActor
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

    @MainActor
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

    @MainActor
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

    @MainActor
    @Test("create, edit, reset wear, remove and delete round-trip through the live streams")
    func mutationRoundTrip() async throws {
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
        try await seedOdometer(in: dependencies!, vehicleId: vehicleId, epochDay: 20_000, km: 50_000)

        model!.start()
        let loadedEmpty = await waitUntil {
            model!.selectedVehicleId == vehicleId && model!.activeParts.isEmpty && !model!.initialLoading
        }
        #expect(loadedEmpty)

        // 1. Create — the form's toParams with id == 0 inserts.
        var create = PartFormMode.new.makeInput(todayEpochDay: 20_001, defaultOdometerKm: 50_000)
        create.name = "  Engine oil  "
        create.tag = "масло"
        create.intervalKmText = "10000"
        create.intervalMonthsText = "12"
        model!.savePart(create.toParams(vehicleId: vehicleId))
        let createdLoaded = await waitUntil { model!.activeParts.count == 1 }
        #expect(createdLoaded)
        let created = try #require(model!.activeParts.first)
        #expect(created.entity.name == "Engine oil") // trimmed by the form
        let boxedTag = created.entity.tag
        #expect(boxedTag == "масло")
        #expect(created.entity.installedEpochDay == 20_001)
        let boxedInstalledKm = created.entity.installedKm
        #expect(boxedInstalledKm.map { $0.intValue } == 50_000)
        let boxedIntervalMonths = created.entity.intervalMonths
        #expect(boxedIntervalMonths.map { $0.intValue } == 12)
        let partId = created.entity.id
        #expect(partId != 0)

        // 2. Edit through the form's edit mode (mirrors the row, id survives).
        var edit = PartFormMode.edit(created.entity).makeInput(todayEpochDay: 20_002, defaultOdometerKm: nil)
        #expect(edit.id == partId)
        #expect(!edit.archived)
        edit.name = "Synthetic oil"
        edit.intervalKmText = "12000"
        model!.savePart(edit.toParams(vehicleId: vehicleId))
        let editedLoaded = await waitUntil {
            model!.activeParts.first?.entity.name == "Synthetic oil"
        }
        #expect(editedLoaded)
        let edited = try #require(model!.activeParts.first)
        let boxedEditedIntervalKm = edited.entity.intervalKm
        #expect(boxedEditedIntervalKm.map { $0.intValue } == 12_000)

        // 3. Reset wear: the same row restarts from today at the highest
        // logged km — still ACTIVE, nothing archived.
        try await seedOdometer(in: dependencies!, vehicleId: vehicleId, epochDay: 20_003, km: 55_000)
        let readingLoaded = await waitUntil { model!.latestOdometerKm == 55_000 }
        #expect(readingLoaded)
        let expectedToday = PartsLogic.todayEpochDay()
        model!.resetPartWear(id: partId)
        let resetLoaded = await waitUntil {
            model!.activeParts.first?.entity.installedEpochDay == expectedToday
        }
        #expect(resetLoaded)
        let reset = try #require(model!.activeParts.first)
        let boxedResetKm = reset.entity.installedKm
        #expect(boxedResetKm.map { $0.intValue } == 55_000)
        #expect(reset.entity.status == PartStatus.active)
        #expect(model!.archivedParts.isEmpty)

        // 4. «Снять»: archived with the removal point; the fresh reading
        // differs from the latest one, so it is recorded on the odometer.
        model!.removePart(id: partId, epochDay: 20_004, odometerKm: 60_000)
        let removedLoaded = await waitUntil {
            model!.activeParts.isEmpty
                && model!.archivedParts.count == 1
                && model!.latestOdometerKm == 60_000
        }
        #expect(removedLoaded)
        let removed = try #require(model!.archivedParts.first)
        #expect(removed.entity.id == partId)
        #expect(removed.entity.status == PartStatus.removed)
        let boxedRemovedEpochDay = removed.entity.removedEpochDay
        #expect(boxedRemovedEpochDay.map { $0.int64Value } == 20_004)
        let boxedRemovedKm = removed.entity.removedKm
        #expect(boxedRemovedKm.map { $0.intValue } == 60_000)

        // 5. Deleting an ACTIVE part is a no-op (the wear-history guard).
        var second = PartFormMode.new.makeInput(todayEpochDay: 20_004, defaultOdometerKm: 60_000)
        second.name = "Cabin filter"
        model!.savePart(second.toParams(vehicleId: vehicleId))
        let secondLoaded = await waitUntil { model!.activeParts.count == 1 }
        #expect(secondLoaded)
        let secondId = try #require(model!.activeParts.first).entity.id
        model!.deletePart(id: secondId)
        try? await Task.sleep(nanoseconds: 150_000_000)
        #expect(model!.activeParts.count == 1) // still there

        // 6. Deleting the REMOVED part works.
        model!.deletePart(id: partId)
        let deletedLoaded = await waitUntil { model!.archivedParts.isEmpty }
        #expect(deletedLoaded)
        #expect(model!.activeParts.count == 1) // the untouched part remains
    }

    @MainActor
    @Test("«Снять» chains into the replacement offer: install creates the fresh row, prefill from the archive")
    func removeReplaceRoundTrip() async throws {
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

        let vehicleId = try await seedVehicle(in: dependencies!, name: "Swapper")
        try await seedOdometer(in: dependencies!, vehicleId: vehicleId, epochDay: 20_000, km: 90_000)

        model!.start()
        let loadedEmpty = await waitUntil {
            model!.selectedVehicleId == vehicleId && model!.activeParts.isEmpty && !model!.initialLoading
        }
        #expect(loadedEmpty)

        // The part that will come off.
        var create = PartFormMode.new.makeInput(todayEpochDay: 20_001, defaultOdometerKm: 90_000)
        create.name = "Front brake pads"
        create.tag = "тормозные колодки"
        create.intervalKmText = "20000"
        create.intervalMonthsText = "12"
        create.notes = "ceramic"
        model!.savePart(create.toParams(vehicleId: vehicleId))
        let createdLoaded = await waitUntil { model!.activeParts.count == 1 }
        #expect(createdLoaded)
        let sourceId = try #require(model!.activeParts.first).entity.id

        // «Снять» at a stamp with a fresh odometer reading — exactly what the
        // removal sheet's confirm hands the tab.
        model!.removePart(id: sourceId, epochDay: 20_004, odometerKm: 106_500)
        let removedLoaded = await waitUntil {
            model!.activeParts.isEmpty && model!.archivedParts.count == 1
        }
        #expect(removedLoaded)
        let removed = try #require(model!.archivedParts.first)
        #expect(removed.entity.status == PartStatus.removed)

        // The removal confirm chains straight into the replacement offer: the
        // tab builds this mode from the removed row plus the removal stamp.
        // The template is read from the ARCHIVE row, like Android's
        // state.part(replacementSourceId) finding it there.
        let input = PartFormMode.replacement(
            source: removed.entity,
            installedEpochDay: 20_004,
            installedKm: 106_500,
        ).makeInput(todayEpochDay: 20_004, defaultOdometerKm: nil)
        #expect(input.name == "Front brake pads")
        #expect(input.tag == "тормозные колодки")
        #expect(input.intervalKmText == "20000")
        #expect(input.intervalMonthsText == "12")
        #expect(input.notes == "ceramic")
        #expect(input.installEpochDay == 20_004)
        #expect(input.installOdometerText == "106500")
        #expect(input.id == 0)

        // Install: Save on the prefilled form creates the new ACTIVE part.
        model!.savePart(input.toParams(vehicleId: vehicleId))
        let replacedLoaded = await waitUntil { model!.activeParts.count == 1 }
        #expect(replacedLoaded)
        let replacement = try #require(model!.activeParts.first)
        #expect(replacement.entity.id != sourceId) // a new row, not an update
        #expect(replacement.entity.name == "Front brake pads")
        #expect(replacement.entity.status == PartStatus.active)
        #expect(replacement.entity.installedEpochDay == 20_004)
        let boxedInstalledKm = replacement.entity.installedKm
        #expect(boxedInstalledKm.map { $0.intValue } == 106_500)
        let boxedIntervalKm = replacement.entity.intervalKm
        #expect(boxedIntervalKm.map { $0.intValue } == 20_000)
        let boxedIntervalMonths = replacement.entity.intervalMonths
        #expect(boxedIntervalMonths.map { $0.intValue } == 12)
        let boxedNotes = replacement.entity.notes
        #expect(boxedNotes == "ceramic")
        #expect(replacement.entity.removedEpochDay == nil) // fresh row has no removal
        #expect(model!.archivedParts.count == 1) // the removed part stays archived

        // Skip would have only closed the sheet — no write path to assert.
    }
}
