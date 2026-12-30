import Foundation
import Testing
@testable import CarCareHelper
import Shared

/// The personal to-do list of the Plan tab (issue #39): the active/archived
/// split across the two repository streams, the save/complete/restore/delete
/// mutations against an isolated temporary Room database — the same
/// temp-DB pattern as `PlanViewModelTests` — plus the fixed reminder-lead
/// mapping and the pure form layer (`TodoFormState`), no localized LABEL
/// strings asserted anywhere (the catalog entries arrive with the Android
/// merge; the label KEY is the fixed contract and is fair game, like
/// `PlanLogicTests` asserts its badge keys).
@MainActor
struct PlanTodoTests {

    // MARK: - Helpers

    private func makeTempDirectory() -> URL {
        FileManager.default.temporaryDirectory
            .appendingPathComponent("cch-todo-tests-\(UUID().uuidString)", isDirectory: true)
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

    private func seedTodo(
        in dependencies: AppDependencies,
        vehicleId: Int64,
        title: String,
        note: String? = nil,
        dueAtEpochDay: Int64? = nil,
        remindBeforeMinutes: Int32? = nil,
        completedAtEpochDay: Int64? = nil,
        createdAtEpochDay: Int64 = 19_900,
    ) async throws {
        // completedAtEpochDay is not part of TodoItemParams — save always
        // inserts an ACTIVE row and the archive stamp goes through the
        // repository's own setCompletedAt (the exact API the toggle uses).
        let id = try await dependencies.todoItemRepository.save(params: TodoItemParams(
            id: 0,
            vehicleId: vehicleId,
            title: title,
            note: note,
            dueAtEpochDay: dueAtEpochDay.map { KotlinLong(longLong: $0) },
            remindBeforeMinutes: remindBeforeMinutes.map { KotlinInt(int: $0) },
            createdAtEpochDay: createdAtEpochDay,
        ))
        if let completedAtEpochDay {
            try await dependencies.todoItemRepository.setCompletedAt(
                id: id.int64Value,
                completedAtEpochDay: KotlinLong(longLong: completedAtEpochDay),
            )
        }
    }

    /// A wall-clock date in the calendar the form logic defaults to
    /// (.current), so the epoch-day decomposition sees what the picker sees
    /// (PlanFormTests.date).
    private func date(
        _ year: Int,
        _ month: Int,
        _ day: Int,
        hour: Int = 12,
    ) -> Date? {
        var components = DateComponents()
        components.year = year
        components.month = month
        components.day = day
        components.hour = hour
        var gregorian = Calendar(identifier: .gregorian)
        gregorian.timeZone = Calendar.current.timeZone
        return gregorian.date(from: components)
    }

    /// A stored to-do row for the pure form-state tests — boxed Kotlin
    /// optionals built at the boundary, the PlanFormTests.entity shape.
    private func entity(
        id: Int64,
        title: String = "Buy oil",
        note: String? = nil,
        dueAtEpochDay: Int64? = nil,
        remindBeforeMinutes: Int32? = nil,
        completedAtEpochDay: Int64? = nil,
        createdAtEpochDay: Int64 = 19_900,
    ) -> TodoItemEntity {
        TodoItemEntity(
            id: id,
            vehicleId: 1,
            title: title,
            note: note,
            dueAtEpochDay: dueAtEpochDay.map { KotlinLong(longLong: $0) },
            remindBeforeMinutes: remindBeforeMinutes.map { KotlinInt(int: $0) },
            completedAtEpochDay: completedAtEpochDay.map { KotlinLong(longLong: $0) },
            createdAtEpochDay: createdAtEpochDay,
        )
    }

    // MARK: - Active/archived split (the two repository streams)

    @Test("active and archived to-dos stream into their own lists, in the DAO's own orders")
    func activeArchivedSplit() async throws {
        let root = makeTempDirectory()
        let dbURL = root.appendingPathComponent("carcare.db", isDirectory: false)
        var dependencies: AppDependencies? = AppDependencies(databaseURL: dbURL)
        var model: PlanViewModel? = PlanViewModel(dependencies: dependencies!, selection: SelectionStoreFixtures.ephemeral())
        defer {
            model?.stop()
            model = nil
            dependencies = nil
            try? FileManager.default.removeItem(at: root)
        }

        let vehicleId = try await seedVehicle(in: dependencies!, name: "Daily")
        // Seeded in shuffled id order on purpose — the streams pass the rows
        // through unchanged (the active query is ORDER BY id; the archived
        // one, newest completion first, is order-free with a single row).
        try await seedTodo(in: dependencies!, vehicleId: vehicleId, title: "Second active")
        try await seedTodo(
            in: dependencies!,
            vehicleId: vehicleId,
            title: "Done last week",
            note: "5W-30, 4 l",
            completedAtEpochDay: 19_950,
        )
        try await seedTodo(
            in: dependencies!,
            vehicleId: vehicleId,
            title: "First active",
            dueAtEpochDay: 20_010,
            remindBeforeMinutes: 1440,
        )

        model!.start()
        let loaded = await waitUntil {
            model!.activeTodos.count == 2 && model!.archivedTodos.count == 1
        }
        #expect(loaded)
        #expect(model!.activeTodos.map(\.title) == ["Second active", "First active"])
        #expect(model!.activeTodos.allSatisfy { $0.completedAtEpochDay == nil })
        #expect(model!.archivedTodos.map(\.title) == ["Done last week"])
        #expect(model!.archivedTodos.first?.note == "5W-30, 4 l")
        // Boxed KotlinLong? unboxes through a local — chaining off the
        // property path stalls the Swift type-checker (the bridge lesson,
        // PlanLogic.cards).
        let archivedRow = model!.archivedTodos.first
        let completedDay = archivedRow?.completedAtEpochDay
        #expect(completedDay?.int64Value == 19_950)
    }

    // MARK: - Save (create stamps today, edit preserves createdAtEpochDay)

    @Test("create stamps today's epoch day, edit keeps the original creation day")
    func savePreservesCreatedAtOnEdit() async throws {
        let root = makeTempDirectory()
        let dbURL = root.appendingPathComponent("carcare.db", isDirectory: false)
        var dependencies: AppDependencies? = AppDependencies(databaseURL: dbURL)
        var model: PlanViewModel? = PlanViewModel(dependencies: dependencies!, selection: SelectionStoreFixtures.ephemeral())
        defer {
            model?.stop()
            model = nil
            dependencies = nil
            try? FileManager.default.removeItem(at: root)
        }

        let vehicleId = try await seedVehicle(in: dependencies!, name: "Daily")
        // A row with a FIXED creation day, seeded straight through the
        // repository — the edit path must keep exactly this value.
        try await seedTodo(
            in: dependencies!,
            vehicleId: vehicleId,
            title: "Buy oil",
            createdAtEpochDay: 19_000,
        )

        model!.start()
        let seeded = await waitUntil { model!.activeTodos.count == 1 }
        #expect(seeded)
        let rowId = model!.activeTodos[0].id

        // Edit the loaded row — the title changes, the creation day must not.
        model!.saveTodo(TodoFormInput(
            id: rowId,
            title: "Buy oil 5W-30",
            note: "4.5 l",
            dueAtEpochDay: 20_010,
            remindBeforeMinutes: 720,
        ))
        let edited = await waitUntil { model!.activeTodos.first?.title == "Buy oil 5W-30" }
        #expect(edited)
        #expect(model!.activeTodos.count == 1)
        #expect(model!.activeTodos[0].id == rowId)
        #expect(model!.activeTodos[0].createdAtEpochDay == 19_000)
        #expect(model!.activeTodos[0].note == "4.5 l")
        // Boxed optionals unbox through locals (the bridge lesson).
        let editedRow = model!.activeTodos[0]
        let boxedDueDay = editedRow.dueAtEpochDay
        let boxedLead = editedRow.remindBeforeMinutes
        #expect(boxedDueDay?.int64Value == 20_010)
        #expect(boxedLead?.intValue == 720)

        // A NEW row (id == 0) is born at today's epoch day.
        model!.saveTodo(TodoFormInput(
            id: 0,
            title: "Check tires",
            note: nil,
            dueAtEpochDay: nil,
            remindBeforeMinutes: nil,
        ))
        let created = await waitUntil { model!.activeTodos.count == 2 }
        #expect(created)
        let fresh = model!.activeTodos.first { $0.title == "Check tires" }
        #expect(fresh?.createdAtEpochDay == PartsLogic.todayEpochDay())
    }

    // MARK: - Completion toggle (archive ↔ restore)

    @Test("completing archives the row with today's epoch day, restore clears it")
    func completionToggleMovesRowAndStampsToday() async throws {
        let root = makeTempDirectory()
        let dbURL = root.appendingPathComponent("carcare.db", isDirectory: false)
        var dependencies: AppDependencies? = AppDependencies(databaseURL: dbURL)
        var model: PlanViewModel? = PlanViewModel(dependencies: dependencies!, selection: SelectionStoreFixtures.ephemeral())
        defer {
            model?.stop()
            model = nil
            dependencies = nil
            try? FileManager.default.removeItem(at: root)
        }

        let vehicleId = try await seedVehicle(in: dependencies!, name: "Daily")
        try await seedTodo(in: dependencies!, vehicleId: vehicleId, title: "Wash the car")

        model!.start()
        let loaded = await waitUntil { model!.activeTodos.count == 1 }
        #expect(loaded)
        let rowId = model!.activeTodos[0].id

        // Done → the row crosses into the archive with today's epoch day.
        model!.setTodoCompleted(id: rowId, completed: true)
        let archived = await waitUntil {
            model!.activeTodos.isEmpty && model!.archivedTodos.count == 1
        }
        #expect(archived)
        #expect(model!.archivedTodos[0].id == rowId)
        // Boxed KotlinLong? unboxes through a local (the bridge lesson).
        let doneRow = model!.archivedTodos[0]
        let doneDay = doneRow.completedAtEpochDay
        #expect(doneDay?.int64Value == PartsLogic.todayEpochDay())

        // Restore → back to the active list, the completion cleared.
        model!.setTodoCompleted(id: rowId, completed: false)
        let restored = await waitUntil {
            model!.archivedTodos.isEmpty && model!.activeTodos.count == 1
        }
        #expect(restored)
        #expect(model!.activeTodos[0].id == rowId)
        #expect(model!.activeTodos[0].completedAtEpochDay == nil)
    }

    // MARK: - Delete

    @Test("delete removes the row outright, from the archive or the active list")
    func deleteRemovesRow() async throws {
        let root = makeTempDirectory()
        let dbURL = root.appendingPathComponent("carcare.db", isDirectory: false)
        var dependencies: AppDependencies? = AppDependencies(databaseURL: dbURL)
        var model: PlanViewModel? = PlanViewModel(dependencies: dependencies!, selection: SelectionStoreFixtures.ephemeral())
        defer {
            model?.stop()
            model = nil
            dependencies = nil
            try? FileManager.default.removeItem(at: root)
        }

        let vehicleId = try await seedVehicle(in: dependencies!, name: "Daily")
        try await seedTodo(in: dependencies!, vehicleId: vehicleId, title: "Keeper")
        try await seedTodo(
            in: dependencies!,
            vehicleId: vehicleId,
            title: "Doomed",
            completedAtEpochDay: 19_950,
        )

        model!.start()
        let loaded = await waitUntil {
            model!.activeTodos.count == 1 && model!.archivedTodos.count == 1
        }
        #expect(loaded)

        model!.deleteTodo(id: model!.archivedTodos[0].id)
        let deleted = await waitUntil { model!.archivedTodos.isEmpty && model!.activeTodos.count == 1 }
        #expect(deleted)
        #expect(model!.activeTodos.map(\.title) == ["Keeper"])
    }

    // MARK: - Reminder-lead mapping (the fixed option table, issue #39)

    @Test("the six fixed leads carry the contract minutes")
    func leadMinutesTable() {
        #expect(TodoReminderLead.allCases.count == 6)
        #expect(TodoReminderLead.off.minutes == nil)
        #expect(TodoReminderLead.h12.minutes == 720)
        #expect(TodoReminderLead.d1.minutes == 1440)
        #expect(TodoReminderLead.d2.minutes == 2880)
        #expect(TodoReminderLead.d3.minutes == 4320)
        #expect(TodoReminderLead.d7.minutes == 10080)
    }

    @Test("the six fixed leads carry the shared catalog keys")
    func leadLabelKeys() {
        // The KEY is the fixed contract (the Android picker reads the same
        // todo_remind_* entries); the localized text itself is never
        // asserted here.
        #expect(TodoReminderLead.off.labelKey == "todo_remind_off")
        #expect(TodoReminderLead.h12.labelKey == "todo_remind_12h")
        #expect(TodoReminderLead.d1.labelKey == "todo_remind_1d")
        #expect(TodoReminderLead.d2.labelKey == "todo_remind_2d")
        #expect(TodoReminderLead.d3.labelKey == "todo_remind_3d")
        #expect(TodoReminderLead.d7.labelKey == "todo_remind_7d")
    }

    @Test("stored minutes resolve back to their lead; nil and strays read as off")
    func leadFromStoredMinutes() {
        #expect(TodoReminderLead(minutes: nil) == .off)
        #expect(TodoReminderLead(minutes: 720) == .h12)
        #expect(TodoReminderLead(minutes: 1440) == .d1)
        #expect(TodoReminderLead(minutes: 2880) == .d2)
        #expect(TodoReminderLead(minutes: 4320) == .d3)
        #expect(TodoReminderLead(minutes: 10080) == .d7)
        // A value outside the fixed set (a foreign row) degrades to off.
        #expect(TodoReminderLead(minutes: 1) == .off)
        #expect(TodoReminderLead(minutes: -720) == .off)
    }

    // MARK: - Pure form layer (TodoFormState)

    @Test("a blank title fails validation and flags the field")
    func blankTitleFailsValidation() {
        var state = TodoFormState(editing: nil)
        state.title = "   "
        #expect(state.validatedInput() == nil)
        #expect(state.titleError)
    }

    @Test("a valid input trims title and note, drops the blank note and the unarmed date")
    func validInputTrimsAndDropsBlanks() throws {
        var state = TodoFormState(editing: nil)
        state.title = "  Buy oil  "
        state.note = "  5W-30, 4.5 l  "
        let candidate = state.validatedInput()
        let input = try #require(candidate)
        #expect(input == TodoFormInput(
            id: 0,
            title: "Buy oil",
            note: "5W-30, 4.5 l",
            dueAtEpochDay: nil,
            remindBeforeMinutes: nil,
        ))
        // A whitespace-only note is no note at all.
        state.note = "   "
        let revalidated = state.validatedInput()
        let trimmed = try #require(revalidated)
        #expect(trimmed.note == nil)
        // The date toggle is unarmed: even a stale picked date saves nothing.
        state.dueDate = date(2024, 10, 4)
        state.reminderLead = .d7
        let unarmed = state.validatedInput()
        let dated = try #require(unarmed)
        #expect(dated.dueAtEpochDay == nil)
        #expect(dated.remindBeforeMinutes == nil)
    }

    @Test("an armed due date converts to the picker's epoch day and carries the lead")
    func armedDateConvertsWithLead() throws {
        var state = TodoFormState(editing: nil)
        state.title = "Buy oil"
        state.hasDueDate = true
        // 2024-10-04 = epoch day 20_000, the date the timeline/parts tests pin.
        state.dueDate = try #require(date(2024, 10, 4))
        state.reminderLead = .d2
        let candidate = state.validatedInput()
        let input = try #require(candidate)
        #expect(input.dueAtEpochDay == 20_000)
        #expect(input.remindBeforeMinutes == 2880)
    }

    @Test("editing seeds the state from the row and round-trips it unchanged")
    func editSeedsAndRoundTrips() throws {
        // validatedInput is mutating, so the seeded state cannot be a let.
        var state = TodoFormState(editing: entity(
            id: 7,
            title: "Wash the car",
            note: "Wax after",
            dueAtEpochDay: 20_010,
            remindBeforeMinutes: 1440,
            createdAtEpochDay: 19_000,
        ))
        #expect(state.editingId == 7)
        #expect(state.title == "Wash the car")
        #expect(state.note == "Wax after")
        #expect(state.hasDueDate)
        #expect(state.reminderLead == .d1)
        let candidate = state.validatedInput()
        let input = try #require(candidate)
        #expect(input == TodoFormInput(
            id: 7,
            title: "Wash the car",
            note: "Wax after",
            dueAtEpochDay: 20_010,
            remindBeforeMinutes: 1440,
        ))

        // A stray stored lead outside the fixed set reads as off; a row
        // without a note opens with an empty note field.
        let odd = TodoFormState(editing: entity(id: 8, note: nil, remindBeforeMinutes: 90))
        #expect(odd.reminderLead == .off)
        #expect(odd.note == "")
        #expect(!odd.hasDueDate)
    }
}
