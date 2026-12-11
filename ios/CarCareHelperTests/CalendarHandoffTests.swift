import Foundation
import Testing
@testable import CarCareHelper
import Shared

/// The calendar hand-off's pure halves: the all-day draft shape built from
/// the due epoch day (the Android intent extras of launchCalendarForItem,
/// PlanDialogs.kt:314-322), the notes assembly mirroring the buildString
/// there (PlanDialogs.kt:300-313), and the access→step routing (granted
/// with a draft → the system editor, everything else → the
/// plan_no_calendar_app fallback alert). No EventKit and no prompts — the
/// EK bridge itself needs a device.
struct CalendarHandoffTests {

    // MARK: - Fixtures

    /// Epoch day 20000 = 2024-10-04 (the date the plan/timeline tests pin).
    private let dueEpochDay: Int64 = 20_000

    private func preset(
        name: String = "Oil service",
        contact: String? = nil,
        address: String? = nil,
        typicalWork: String? = nil,
    ) -> ServicePresetEntity {
        ServicePresetEntity(
            id: 1,
            name: name,
            contact: contact,
            address: address,
            typicalWork: typicalWork,
            mapsUrl: nil,
        )
    }

    /// The expected assembly: the lines joined and trimmed, an empty result
    /// collapsing to nil — the same rule `eventNotes` applies (Kotlin's
    /// final .trim() over the buildString).
    private func expectedNotes(_ lines: String...) -> String? {
        let joined = lines.joined(separator: "\n")
            .trimmingCharacters(in: .whitespacesAndNewlines)
        return joined.isEmpty ? nil : joined
    }

    // MARK: - Draft shape (the Android intent extras)

    @Test("the draft mirrors the intent extras: plan title, all-day, END = BEGIN + 1 day")
    func draftMirrorsIntentExtras() throws {
        let draft = try #require(CalendarHandoff.eventDraft(
            title: "Oil change",
            dueEpochDay: dueEpochDay,
            preset: preset(),
            dueKm: nil,
            notes: nil,
        ))
        #expect(draft.title == "Oil change")
        #expect(draft.isAllDay)
        // END = BEGIN + 1 day, like Android's beginMillis + 1 day
        // (PlanDialogs.kt:319-320).
        #expect(draft.endDate.timeIntervalSince(draft.startDate) == 86_400)
        // The calendar DAY is preserved: the draft's local Y/M/D equal the
        // UTC Y/M/D of the epoch day (2024-10-04), whatever the test zone is
        // — the gregorian-UTC anchor reuses TimelineFormatters.date.
        var utc = Calendar(identifier: .gregorian)
        utc.timeZone = TimeZone(secondsFromGMT: 0)!
        let expectedDay = utc.dateComponents(
            [.year, .month, .day],
            from: Date(timeIntervalSince1970: TimeInterval(dueEpochDay) * 86_400),
        )
        let draftDay = Calendar(identifier: .gregorian)
            .dateComponents([.year, .month, .day], from: draft.startDate)
        #expect(draftDay == expectedDay)
    }

    @Test("with only a preset the notes are just its name")
    func presetNameOnlyNotes() {
        let notes = CalendarHandoff.eventNotes(
            preset: preset(),
            dueKm: nil,
            notes: nil,
        )
        #expect(notes == "Oil service")
    }

    // MARK: - Notes assembly (PlanDialogs.kt:300-313 line order)

    @Test("notes follow the Android line order: name, contact, address, work, km line, notes")
    func notesAssemblyMirrorsAndroidLineOrder() {
        let notes = CalendarHandoff.eventNotes(
            preset: preset(
                contact: "+7 900 000-00-00",
                address: "ул. Садовая, 1",
                typicalWork: "Замена масла",
            ),
            dueKm: 150_000,
            notes: "Buy the filter",
        )
        #expect(notes == expectedNotes(
            "Oil service",
            "+7 900 000-00-00",
            "ул. Садовая, 1",
            "Замена масла",
            PlanFormatters.dueAtKm(150_000),
            "Buy the filter",
        ))
    }

    @Test("blank segments drop out, the rest keeps the raw values")
    func blankSegmentsDropFromNotes() {
        let notes = CalendarHandoff.eventNotes(
            preset: preset(contact: "   ", address: nil, typicalWork: ""),
            dueKm: nil,
            notes: "  \n  ",
        )
        #expect(notes == "Oil service")
    }

    @Test("without a preset the km line and notes still go in")
    func noPresetKeepsKmLineAndNotes() {
        let notes = CalendarHandoff.eventNotes(
            preset: nil,
            dueKm: 150_000,
            notes: "Buy the filter",
        )
        #expect(notes == expectedNotes(PlanFormatters.dueAtKm(150_000), "Buy the filter"))
    }

    @Test("all-blank input collapses to nil notes")
    func allBlankInputCollapsesToNilNotes() {
        #expect(CalendarHandoff.eventNotes(preset: nil, dueKm: nil, notes: "   ") == nil)
        #expect(CalendarHandoff.eventNotes(preset: nil, dueKm: nil, notes: nil) == nil)
    }

    // MARK: - Access → step routing

    @Test("granted access with a draft opens the editor, every blocker falls back to the alert")
    func stepRoutingSendsEveryBlockerToTheFallbackAlert() throws {
        let draft = try #require(CalendarHandoff.eventDraft(
            title: "Oil change",
            dueEpochDay: dueEpochDay,
            preset: nil,
            dueKm: nil,
            notes: nil,
        ))
        #expect(CalendarHandoff.step(after: .granted, draft: draft) == .presentEditor(draft))
        // Denied or errored prompt → the plan_no_calendar_app fallback.
        #expect(CalendarHandoff.step(after: .denied, draft: draft) == .fallbackAlert)
        #expect(CalendarHandoff.step(after: .undetermined, draft: draft) == .fallbackAlert)
        // No writable default calendar — the bridge folds it into a nil draft.
        #expect(CalendarHandoff.step(after: .granted, draft: nil) == .fallbackAlert)
    }
}
