import Foundation
import Shared

/// One work of a given service, as shown in its history list — the Swift
/// mirror of Android's `ServiceWork` (ui/services/ServiceWork.kt). Value
/// semantics keep the assembly trivially testable and give SwiftUI comparable
/// row content.
struct ServiceWork: Equatable, Identifiable {
    /// Date of the operation as epoch day.
    let epochDay: Int64
    let title: String
    let odometerKm: Int32?

    /// Derived identity for the history list: two works are distinguishable
    /// by their content — the same combination Android renders through a
    /// keyless `itemsIndexed` (ServicesDependencies.kt), so a content
    /// collision is faithful to the original, not a defect.
    var id: String {
        "\(epochDay)#\(title)#\(odometerKm.map(String.init) ?? "-")"
    }
}

/// Pure services assembly: the work-history matcher and the maps hand-off
/// target. File-level (like `PartsLogic` and `PlanLogic`) so tests exercise it
/// without the view model. The semantics mirror the Android Services tab
/// verbatim (ui/services/ServiceWork.kt and ServiceMaps.kt).
enum ServicesLogic {
    // MARK: - Work history (worksForService, ServiceWork.kt)

    /// The works recorded at [serviceName]: timeline operations whose
    /// free-text `place` matches the service's name. Operations have no hard
    /// link to a preset (place is free text the user typed), so the match is a
    /// trimmed case-insensitive equality — the operation form's service picker
    /// inserts the exact preset name, while hand-typed variants of a different
    /// case still match without pulling unrelated workshops in (Android
    /// worksForService, ServiceWork.kt:23-39).
    ///
    /// Returns the works newest first (epoch day), matching the timeline
    /// order. Kotlin's `sortedByDescending` is stable, so same-day operations
    /// keep the repository order (the operations DAO delivers them
    /// epochDay DESC, id DESC) — Swift's `sorted` is not, hence the explicit
    /// source index tie-breaker (same technique as `PartsLogic.split`).
    static func worksForService(
        operations: [OperationEntity],
        serviceName: String,
    ) -> [ServiceWork] {
        let normalizedName = serviceName.trimmingCharacters(in: .whitespacesAndNewlines)
        if normalizedName.isEmpty {
            return []
        }
        return operations
            .enumerated()
            .filter { _, operation in
                // Kotlin String? trims through a safe call; the Swift mirror
                // chains it the same way so a nil place is excluded whole.
                guard let trimmedPlace = operation.place?
                    .trimmingCharacters(in: .whitespacesAndNewlines) else { return false }
                // Kotlin `equals(ignoreCase = true)` — a locale-independent
                // character-case comparison, which `caseInsensitiveCompare`
                // matches for the Latin/Cyrillic names the app serves.
                return trimmedPlace.caseInsensitiveCompare(normalizedName) == .orderedSame
            }
            .sorted { lhs, rhs in
                if lhs.element.epochDay != rhs.element.epochDay {
                    return lhs.element.epochDay > rhs.element.epochDay
                }
                return lhs.offset < rhs.offset
            }
            .map { _, operation in
                // Boxed Kotlin optionals are unwrapped through locals first —
                // chaining `x?.intValue` off a KotlinInt? stalls the Swift 6.3
                // type-checker (iteration-1 lesson, TimelineRow.init).
                let boxedOdometerKm = operation.odometerKm
                let odometerKm = boxedOdometerKm.map { Int32($0.intValue) }
                return ServiceWork(
                    epochDay: operation.epochDay,
                    title: operation.title,
                    odometerKm: odometerKm,
                )
            }
    }

    // MARK: - Maps hand-off (mapsTargetUri, ServiceMaps.kt)

    /// Resolves the URL string a service opens in the maps app with: a
    /// preset's direct [mapsUrl] wins; otherwise the [address] becomes an
    /// Apple Maps query the installed Maps app (and any `maps.` URL handler)
    /// handles. Nil when there is nothing to open.
    ///
    /// iOS counterpart of Android's `mapsTargetUri` (ServiceMaps.kt): Android
    /// builds a `geo:0,0?q=` URI, which iOS does not handle, so the query
    /// form is `https://maps.apple.com/?q=<address>` instead — the same
    /// intent, encoded for the platform (ServiceMaps.kt:32 fixes the `+`
    /// form-encoding quirk; `URLComponents` query encoding never produces it).
    ///
    /// Pure string logic: the caller parses the result into a `URL` for
    /// `UIApplication.open` — opening an external app needs no permissions.
    static func mapsTargetUrl(
        mapsUrl: String?,
        address: String?,
    ) -> String? {
        let trimmedUrl = mapsUrl?.trimmingCharacters(in: .whitespacesAndNewlines)
        if let trimmedUrl, !trimmedUrl.isEmpty {
            return trimmedUrl
        }
        guard let trimmedAddress = address?
            .trimmingCharacters(in: .whitespacesAndNewlines),
            !trimmedAddress.isEmpty else { return nil }
        var components = URLComponents()
        components.scheme = "https"
        components.host = "maps.apple.com"
        components.path = "/"
        // URLQueryItem percent-encodes the value: spaces become %20 (not the
        // `+` of form encoding — ServiceMaps.kt:28-32) and Cyrillic encodes
        // into ASCII escapes.
        components.queryItems = [URLQueryItem(name: "q", value: trimmedAddress)]
        return components.url?.absoluteString
    }
}
