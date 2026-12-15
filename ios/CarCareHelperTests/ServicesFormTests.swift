import Foundation
import Testing
@testable import CarCareHelper
import Shared

/// Validation of the service-preset form state (pure, no database) plus a
/// save/edit/delete round-trip backed by an isolated temporary Room database
/// — the same isolated-temp-DB pattern as `ServicesViewModelTests`.
@MainActor
struct ServicesFormTests {

    // MARK: - Helpers

    private func makeTempDirectory() -> URL {
        FileManager.default.temporaryDirectory
            .appendingPathComponent("cch-services-form-tests-\(UUID().uuidString)", isDirectory: true)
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

    // MARK: - Pure validation (ServicesPresetFormState)

    @Test("a blank name fails the save attempt and flags the error until the user types again")
    func blankNameBlocksSave() {
        var state = ServicesPresetFormState(editing: nil)
        state.setName("   ")
        #expect(state.attemptSave() == nil)
        #expect(state.showsNameError)

        // The next keystroke clears the error (PresetFormDialog.kt:60-63).
        state.setName("Ш")
        #expect(!state.showsNameError)
    }

    @Test("an untouched empty form fails the save attempt the same way")
    func emptyFormBlocksSave() {
        var state = ServicesPresetFormState(editing: nil)
        #expect(state.attemptSave() == nil)
        #expect(state.showsNameError)
    }

    @Test("a valid form trims the name and collapses blank optionals to nil")
    func validFormNormalizesFields() throws {
        var state = ServicesPresetFormState(editing: nil)
        state.setName("  Автосервис на Садовой  ")
        state.contact = "  "
        state.address = " ул. Садовая, 1 "
        state.typicalWork = ""
        state.mapsUrl = "  https://yandex.ru/maps/?pt=30.3,59.9&z=16 "

        // attemptSave mutates the state, so it must run OUTSIDE #require —
        // the macro's expansion would call it on an immutable $0.
        let maybeInput = state.attemptSave()
        let input = try #require(maybeInput)
        #expect(input.id == 0) // a new service inserts
        #expect(input.name == "Автосервис на Садовой")
        #expect(input.contact == nil)
        #expect(input.address == "ул. Садовая, 1")
        #expect(input.typicalWork == nil)
        #expect(input.mapsUrl == "https://yandex.ru/maps/?pt=30.3,59.9&z=16")
    }

    @Test("editing an existing preset prefills its fields and keeps its id")
    func editingPrefillsEntity() throws {
        let state = ServicesPresetFormState(
            editing: ServicePresetEntity(
                id: 7,
                name: "Гараж на Садовой",
                contact: "+7 900 000-00-00",
                address: nil,
                typicalWork: "Замена масла",
                mapsUrl: nil,
            )
        )
        #expect(state.name == "Гараж на Садовой")
        #expect(state.contact == "+7 900 000-00-00")
        #expect(state.address == "")
        #expect(state.typicalWork == "Замена масла")
        #expect(state.mapsUrl == "")

        var mutable = state
        let maybeInput = mutable.attemptSave()
        let input = try #require(maybeInput)
        #expect(input.id == 7) // the edit updates the same row
    }

    // MARK: - Save/edit/delete round-trip (temporary Room database)

    @Test("saving, editing and deleting a preset round-trips through the live list")
    func saveEditDeleteRoundTrip() async throws {
        let root = makeTempDirectory()
        let dbURL = root.appendingPathComponent("carcare.db", isDirectory: false)
        var dependencies: AppDependencies? = AppDependencies(databaseURL: dbURL)
        var model: ServicesViewModel? = ServicesViewModel(dependencies: dependencies!)
        defer {
            model?.stop()
            model = nil
            dependencies = nil
            try? FileManager.default.removeItem(at: root)
        }

        model!.start()
        let initialLoaded = await waitUntil { model!.services.isEmpty }
        #expect(initialLoaded)

        // CREATE — the raw fields go through the form's normalization first:
        // the ViewModel takes the form's ALREADY-normalized output (Android
        // PresetFormDialog.kt:106-119 normalizes in onConfirm; the raw strings
        // would land in the database untouched, as the first run proved).
        var createState = ServicesPresetFormState(editing: nil)
        createState.setName("  Автосервис на Садовой  ")
        createState.contact = "   "
        createState.address = " ул. Садовая, 1 "
        createState.typicalWork = ""
        createState.mapsUrl = "  https://yandex.ru/maps/?pt=30.3,59.9&z=16 "
        let maybeCreateInput = createState.attemptSave()
        model!.saveService(try #require(maybeCreateInput))
        let created = await waitUntil { model!.services.count == 1 }
        #expect(created)
        let createdPreset = try #require(model!.services.first)
        #expect(createdPreset.name == "Автосервис на Садовой")
        #expect(createdPreset.contact == nil) // whitespace-only collapsed to nil
        #expect(createdPreset.address == "ул. Садовая, 1")
        #expect(createdPreset.typicalWork == nil)
        #expect(createdPreset.mapsUrl == "https://yandex.ru/maps/?pt=30.3,59.9&z=16")

        // EDIT — same id, new name, the address cleared (already normalized,
        // exactly what a blank form yields).
        let savedId = createdPreset.id
        model!.saveService(
            PresetFormInput(
                id: savedId,
                name: "Шиномонтаж напротив",
                contact: nil,
                address: nil,
                typicalWork: nil,
                mapsUrl: nil,
            )
        )
        let edited = await waitUntil { model!.services.first?.name == "Шиномонтаж напротив" }
        #expect(edited)
        #expect(model!.services.count == 1) // an edit must not duplicate the row
        let editedPreset = try #require(model!.services.first)
        #expect(editedPreset.id == savedId)
        #expect(editedPreset.address == nil)

        // DELETE — the row leaves the stream (free-text timeline places are
        // untouched by design; not exercised here).
        model!.deleteService(savedId)
        let deleted = await waitUntil { model!.services.isEmpty }
        #expect(deleted)
    }
}
