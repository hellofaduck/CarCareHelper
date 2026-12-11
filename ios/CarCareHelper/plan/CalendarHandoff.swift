import EventKit
import EventKitUI
import Foundation
import ObjectiveC
import Shared
import UIKit

/// The Plan tab's «To calendar» hand-off — the iOS counterpart of Android's
/// `launchCalendarForItem` (ui/plan/PlanDialogs.kt:294-327). Android fires an
/// ACTION_INSERT intent the user confirms in the Calendar app; iOS prefills
/// an `EKEvent` and presents the SYSTEM `EKEventEditViewController`, so the
/// app never writes an event silently — the save/cancel happens in the
/// system editor, after a one-time write-only permission prompt (the
/// platform's own gate; EventKit is a local OS service, no network).
///
/// The pure half (draft building, the access→step routing) is EventKit-free
/// and unit-tested; the bridge half is the small UIKit helper the modal
/// editor needs (same pragmatism as the maps hand-off's
/// `UIApplication.shared.open`).
enum CalendarHandoff {
    /// The event fields the system editor gets prefilled with — the pure,
    /// EventKit-free mirror of the Android intent extras (all-day one-day
    /// event on the plan's due date, the plan's title, the assembled notes).
    struct EventDraft: Equatable {
        let title: String
        /// Nil when nothing but blank lines would go into the notes.
        let notes: String?
        /// Local midnight of the due day — all-day events are day-granular
        /// in EventKit, so the day number is the only user-visible part.
        let startDate: Date
        let endDate: Date
        let isAllDay: Bool
    }

    /// How the one-time write-only access request settled.
    enum AccessOutcome: Equatable {
        /// The user allowed write-only calendar access.
        case granted
        /// The user denied it.
        case denied
        /// The request itself errored (rare).
        case undetermined
    }

    /// What the tab does next. The fallback reuses Android's
    /// plan_no_calendar_app text: there the toast fires when the
    /// ACTION_INSERT intent has no receiver, i.e. the hand-off is impossible
    /// — a denied prompt (or no writable default calendar) is exactly that
    /// moment on iOS.
    enum HandoffStep: Equatable {
        case presentEditor(EventDraft)
        case fallbackAlert
    }

    /// The pure state machine the bridge routes through: the editor shows
    /// only when access was granted AND an event could be prepared; every
    /// other combination lands in the fallback alert.
    static func step(
        after access: AccessOutcome,
        draft: EventDraft?,
    ) -> HandoffStep {
        if access == .granted, let draft {
            return .presentEditor(draft)
        }
        return .fallbackAlert
    }

    /// Builds the draft from the plan row — the pure mirror of the Android
    /// intent extras (PlanDialogs.kt:314-322): an all-day event spanning the
    /// due day (BEGIN = epoch day * ms/day, END = BEGIN + 1 day), the plan's
    /// own title (the Plan tab path puts item.title into TITLE — the
    /// ReminderTexts template belongs to the notification path only), and
    /// the assembled notes (`eventNotes`). Nil when the due day cannot be
    /// turned into a Date (defensive; realistic epoch days always can).
    static func eventDraft(
        title: String,
        dueEpochDay: Int64,
        preset: ServicePresetEntity?,
        dueKm: Int32?,
        notes: String?,
    ) -> EventDraft? {
        // The tested gregorian-UTC day anchor (TimelineFormatters.date): the
        // epoch day is defined in UTC and recovered as local midnight of the
        // same calendar day — for an all-day event the zone shift is never
        // user-visible.
        guard let dayStart = TimelineFormatters.date(dueEpochDay) else { return nil }
        return EventDraft(
            title: title,
            notes: eventNotes(preset: preset, dueKm: dueKm, notes: notes),
            startDate: dayStart,
            endDate: dayStart.addingTimeInterval(86_400),
            isAllDay: true,
        )
    }

    /// The event notes — the verbatim port of the Android buildString
    /// (PlanDialogs.kt:300-313): the preset's name first (unconditionally,
    /// like there), then its contact / address / typical work and the user
    /// notes each only when not blank, then the "due at N km" line (the
    /// plan_due_at_km catalog key, the same string Android reads) — one per
    /// line, the whole assembly trimmed at the end. Nil when everything came
    /// out blank.
    static func eventNotes(
        preset: ServicePresetEntity?,
        dueKm: Int32?,
        notes: String?,
    ) -> String? {
        var lines: [String] = []
        if let preset {
            lines.append(preset.name)
            appendIfNotBlank(&lines, preset.contact)
            appendIfNotBlank(&lines, preset.address)
            appendIfNotBlank(&lines, preset.typicalWork)
        }
        if let dueKm {
            lines.append(PlanFormatters.dueAtKm(dueKm))
        }
        // The Kotlin isNotBlank check (PlanDialogs.kt:312) — the same rule
        // the notes display already applies.
        if let trimmedNotes = PlanLogic.displayNotes(notes) {
            lines.append(trimmedNotes)
        }
        let joined = lines.joined(separator: "\n")
            .trimmingCharacters(in: .whitespacesAndNewlines)
        return joined.isEmpty ? nil : joined
    }

    /// Kotlin's `segment?.takeIf(String::isNotBlank)` per line.
    private static func appendIfNotBlank(_ lines: inout [String], _ value: String?) {
        guard let value,
              !value.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else { return }
        lines.append(value)
    }

    // The associated-object key pinning the editor's completion relay to the
    // editor's lifetime (EventKit keeps `editViewDelegate` weak). Never
    // dereferenced.
    nonisolated(unsafe) private static var relayKey: UInt8 = 0
}

// MARK: - UIKit/EventKit bridge

@MainActor
extension CalendarHandoff {
    /// Requests the one-time write-only access (the OS remembers the
    /// answer), prepares the `EKEvent` and presents the system editor.
    /// Every "cannot proceed" path lands in `onUnavailable` — the tab shows
    /// the plan_no_calendar_app fallback alert. Call from the button's
    /// action on the main actor.
    static func runHandoff(
        draft: EventDraft?,
        onUnavailable: @escaping @MainActor () -> Void,
    ) {
        // The button is gated on a due date, so a nil draft here mirrors
        // Android's `dueEpochDay ?: return` (PlanDialogs.kt:299) — nothing
        // to hand off.
        guard let draft else {
            onUnavailable()
            return
        }
        Task {
            let store = EKEventStore()
            let access: AccessOutcome
            do {
                access = try await store.requestWriteOnlyAccessToEvents() ? .granted : .denied
            } catch {
                access = .undetermined
            }
            // The default (primary) writable calendar — the iOS mirror of
            // Android pickCalendar's primary preference; the editor lets the
            // user pick another calendar anyway.
            let event = access == .granted ? makeEvent(from: draft, in: store) : nil
            switch step(after: access, draft: event == nil ? nil : draft) {
            case .presentEditor:
                guard let event else { return }
                present(event: event, onUnavailable: onUnavailable)
            case .fallbackAlert:
                onUnavailable()
            }
        }
    }

    /// The prefilled event: the default writable calendar plus the draft
    /// fields as-is (title/notes/all-day span; `EKEvent.notes` is the
    /// DESCRIPTION slot the Android intent fills).
    private static func makeEvent(
        from draft: EventDraft,
        in store: EKEventStore,
    ) -> EKEvent? {
        guard let calendar = store.defaultCalendarForNewEvents else { return nil }
        let event = EKEvent(eventStore: store)
        event.calendar = calendar
        event.title = draft.title
        event.notes = draft.notes
        event.isAllDay = draft.isAllDay
        event.startDate = draft.startDate
        event.endDate = draft.endDate
        return event
    }

    /// Presents the system editor from the key scene's topmost view
    /// controller — EKEventEditViewController is a UIKit modal and needs a
    /// presenting controller; SwiftUI has no native host for it (same
    /// pragmatism as the maps hand-off's UIApplication.shared.open,
    /// ServicesTabView.openInMaps).
    private static func present(
        event: EKEvent,
        onUnavailable: @escaping @MainActor () -> Void,
    ) {
        let editor = EKEventEditViewController()
        editor.event = event
        let relay = EditCompletionRelay()
        // `editViewDelegate` is the editor's completion callback slot
        // (EKEventEditViewDelegate); EventKit keeps it weak — pin the relay
        // to the editor's lifetime so it survives until the user finishes
        // the edit.
        editor.editViewDelegate = relay
        objc_setAssociatedObject(
            editor,
            &relayKey,
            relay,
            .OBJC_ASSOCIATION_RETAIN_NONATOMIC,
        )
        guard let host = topViewController() else {
            onUnavailable()
            return
        }
        host.present(editor, animated: true)
    }

    /// The topmost presented controller of the scene that owns the key
    /// window, or nil when no scene/window hierarchy exists yet. Only the
    /// key scene reports a `keyWindow`, so this naturally prefers it; the
    /// app is single-window.
    private static func topViewController() -> UIViewController? {
        let windowScenes = UIApplication.shared.connectedScenes
            .compactMap { $0 as? UIWindowScene }
        guard var top = windowScenes.lazy
            .compactMap({ $0.keyWindow?.rootViewController }).first else { return nil }
        while let presented = top.presentedViewController {
            top = presented
        }
        return top
    }
}

/// Dismisses the system editor whatever the user chose (saved / canceled /
/// deleted) — the save itself happened inside EventKit through the system
/// editor, the app has no result handling of its own, exactly like Android
/// returning from its ACTION_INSERT activity without reading a result back.
/// Nonisolated on purpose: the EKEventEditViewDelegate requirement is
/// nonisolated, and EventKitUI delivers it on the main thread (the editor
/// is a UIKit modal) — asserted, not hopped.
private final class EditCompletionRelay: NSObject, EKEventEditViewDelegate {
    func eventEditViewController(
        _ controller: EKEventEditViewController,
        didCompleteWith action: EKEventEditViewAction,
    ) {
        MainActor.assumeIsolated {
            controller.dismiss(animated: true)
        }
    }
}
