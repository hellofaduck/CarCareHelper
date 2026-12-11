import Foundation
import Shared

/// One tire set prepared for display: the stored row plus its lifetime
/// mileage and retire point — the Swift value-type mirror of Android's
/// `TireSetUiModel` (ui/parts/PartsViewModel.kt). [mileageKm] sums every
/// season the set ran, nil when never installed. For a RETIRED set,
/// [retireEpochDay]/[retireKm] are the day and odometer of its last recorded
/// removal (the latest installed=false point of its history); nil when the
/// history has none.
struct TireSetUiModel: Identifiable {
    let entity: TireSetEntity
    let mileageKm: Int32?
    let retireEpochDay: Int64?
    let retireKm: Int32?

    var id: Int64 { entity.id }
}

/// One point of a set's history — mounted on or taken off that day, with the
/// odometer if known. The Swift value-type mirror of the Kotlin
/// `TireHistoryPoint` (core/tires/TireMileage.kt) under a distinct name —
/// the Kotlin class itself is also exposed to Swift, and the two names would
/// be ambiguous in any file importing both modules. A local mirror keeps the
/// lifetime math free of boxed-optional bridging and trivially testable.
struct TireSetHistoryPoint: Equatable {
    let epochDay: Int64
    let installed: Bool
    let km: Int32?
}

/// Pure tire-set derivations, file-level (like `PartsLogic`): the
/// `TireMileage` state machine and lifetime math (core/tires/TireMileage.kt),
/// the tire half of Android's `buildPartsUiState` (active/retired split,
/// per-set retire point), and the card display name. Everything mirrors the
/// Kotlin original verbatim — the same tie-breakers, the same nil rules.
enum TireSetLogic {

    // MARK: - Display name (TireSetCard.kt displayName)

    /// "Nokian Hakkapeliitta" — brand plus model (or size when the model is
    /// blank); the card's headline.
    static func displayName(_ entity: TireSetEntity) -> String {
        var parts: [String] = [entity.brand]
        // Boxed Kotlin optionals are unwrapped through locals first —
        // chaining `x?.stringValue` off a Kotlin object? stalls the Swift
        // 6.3 type-checker (iteration-1 lesson, PartsLogic.split).
        let boxedModel = entity.model
        let boxedSize = entity.size
        if let model = boxedModel {
            parts.append(model)
        } else if let size = boxedSize {
            parts.append(size)
        }
        return parts.joined(separator: " ")
    }

    // MARK: - Lifecycle state machine (TireMileage.validateTransition)

    /// Legal status transitions: a mounted set can be taken off for rotation
    /// (AWAITING) or retired; a stored set can be re-mounted or retired; a
    /// retired set is final. Staying in the same status is not a transition.
    static func isValidTransition(
        from: TireSetStatus,
        to: TireSetStatus,
    ) -> Bool {
        if from == TireSetStatus.installed {
            return to == TireSetStatus.awaiting || to == TireSetStatus.retired
        }
        if from == TireSetStatus.awaiting {
            return to == TireSetStatus.installed || to == TireSetStatus.retired
        }
        return false
    }

    // MARK: - Lifetime mileage (TireMileage.lifetimeKm)

    /// Lifetime mileage of a set: every completed install→remove cycle of its
    /// history is summed, plus the still-open cycle up to [openCycleEndKm] —
    /// the odometer now while the set is on the car, otherwise the best known
    /// removal odometer. A cycle counts only when both of its odometers are
    /// known, and never negatively. Nil when no cycle could be counted at all
    /// (a set that was never mounted, or one without any odometer).
    static func lifetimeKm(
        history: [TireSetHistoryPoint],
        openCycleEndKm: Int32?,
    ) -> Int32? {
        // Kotlin: sortedWith(compareBy({ epochDay }, { !installed })) —
        // installs (false < true in Kotlin's Boolean ordering) before
        // removals on the same day.
        let ordered = history.sorted { lhs, rhs in
            if lhs.epochDay != rhs.epochDay {
                return lhs.epochDay < rhs.epochDay
            }
            return lhs.installed && !rhs.installed
        }
        var total: Int32?
        var openInstallKm: Int32?
        var isOpen = false
        for point in ordered {
            if point.installed {
                isOpen = true
                openInstallKm = point.km
            } else if isOpen {
                if let km = cycleKm(from: openInstallKm, to: point.km) {
                    total = (total ?? 0) + km
                }
                isOpen = false
                openInstallKm = nil
            }
            // A removal whose install is missing from the history covers no
            // distance by itself.
        }
        if isOpen, let km = cycleKm(from: openInstallKm, to: openCycleEndKm) {
            total = (total ?? 0) + km
        }
        return total
    }

    /// One cycle's kilometers — end minus start, floored at 0 so a
    /// nonsensical `removedKm < installedKm` yields 0; nil without both ends.
    private static func cycleKm(from: Int32?, to: Int32?) -> Int32? {
        guard let from, let to else { return nil }
        return max(to - from, 0)
    }

    // MARK: - Per-set mileage (buildPartsUiState → computeTireMileageKm)

    /// Lifetime mileage of one set: its recorded history if the set has any,
    /// otherwise the span its row describes (a set never mounted has no span
    /// at all). The open cycle's end is the live odometer while the set is
    /// INSTALLED; once it came off, the removal odometer stored on the row
    /// (exact since schema v2) and, for legacy rows that never got one, the
    /// smallest install odometer of another set above ours — a swap mounts
    /// the next set exactly where this one came off.
    static func mileageKm(
        set: TireSetEntity,
        allSets: [TireSetEntity],
        history: [TireSetHistoryPoint],
        currentOdometerKm: Int32?,
    ) -> Int32? {
        let boxedInstalledKm = set.installedKm
        let installedKm = boxedInstalledKm.map { Int32($0.intValue) }

        // allSets.mapNotNull { other.installedKm }.filter { installed != nil && km > installed }.minOrNull()
        var derivedRemovalKm: Int32?
        if let installedKm {
            for other in allSets where other.id != set.id {
                let boxedOtherKm = other.installedKm
                guard let km = boxedOtherKm.map({ Int32($0.intValue) }), km > installedKm else { continue }
                if let current = derivedRemovalKm {
                    if km < current {
                        derivedRemovalKm = km
                    }
                } else {
                    derivedRemovalKm = km
                }
            }
        }

        let openCycleEndKm: Int32?
        if set.status == TireSetStatus.installed {
            // An installed set accrues from the live odometer, whatever stale
            // removal columns a re-mounted row may still carry.
            openCycleEndKm = currentOdometerKm
        } else {
            let boxedRemovedKm = set.removedKm
            openCycleEndKm = boxedRemovedKm.map { Int32($0.intValue) } ?? derivedRemovalKm ?? currentOdometerKm
        }

        var spanHistory: [TireSetHistoryPoint] = []
        if let fromKm = installedKm {
            let boxedInstalledDay = set.installedEpochDay
            if let day = boxedInstalledDay.map({ $0.int64Value }) {
                spanHistory.append(TireSetHistoryPoint(epochDay: day, installed: true, km: fromKm))
            }
            let boxedRemovedDay = set.removedEpochDay
            if let day = boxedRemovedDay.map({ $0.int64Value }) {
                let boxedRemovedKm = set.removedKm
                spanHistory.append(TireSetHistoryPoint(
                    epochDay: day,
                    installed: false,
                    km: boxedRemovedKm.map { Int32($0.intValue) },
                ))
            }
        }
        return lifetimeKm(history: history.isEmpty ? spanHistory : history, openCycleEndKm: openCycleEndKm)
    }

    // MARK: - Screen split (buildPartsUiState, tire half)

    /// Assembles one ui model per set — mileage plus the retire point (the
    /// latest install=false event of the set's history) — then splits into
    /// the sets on the car or in storage (repository order) and the retired
    /// ones, most recently written off first; sets without a recorded removal
    /// (retired from storage, never mounted) go last, by id descending.
    static func uiModels(
        sets: [TireSetEntity],
        events: [TireSetEventEntity],
        currentOdometerKm: Int32?,
    ) -> (active: [TireSetUiModel], retired: [TireSetUiModel]) {
        var eventsBySet: [Int64: [TireSetEventEntity]] = [:]
        for event in events {
            eventsBySet[event.tireSetId, default: []].append(event)
        }
        let models = sets.map { set -> TireSetUiModel in
            let setEvents = eventsBySet[set.id] ?? []
            let history = setEvents.map { event in
                TireSetHistoryPoint(
                    epochDay: event.epochDay,
                    installed: event.installed,
                    km: event.km.map { Int32($0.intValue) },
                )
            }
            let retirePoint = setEvents.last { !$0.installed }
            let boxedRetireKm = retirePoint?.km
            return TireSetUiModel(
                entity: set,
                mileageKm: mileageKm(
                    set: set,
                    allSets: sets,
                    history: history,
                    currentOdometerKm: currentOdometerKm,
                ),
                retireEpochDay: retirePoint?.epochDay,
                retireKm: boxedRetireKm.map { Int32($0.intValue) },
            )
        }
        let active = models.filter { $0.entity.status != TireSetStatus.retired }
        let retired = models
            .filter { $0.entity.status == TireSetStatus.retired }
            .sorted { lhs, rhs in
                let lhsDay = lhs.retireEpochDay ?? Int64.min
                let rhsDay = rhs.retireEpochDay ?? Int64.min
                if lhsDay != rhsDay {
                    return lhsDay > rhsDay
                }
                return lhs.entity.id > rhs.entity.id
            }
        return (active: active, retired: retired)
    }
}

/// The Kotlin `TireSeason` enum mirrored as a Swift value type — the form's
/// selection type and the card's season-label source. Unknown future entries
/// degrade to `.summer`, the Kotlin default for new sets.
enum SeasonChoice: String, CaseIterable, Identifiable {
    case summer, winter, allSeason

    var id: String { rawValue }

    /// The catalog key of the localized season name (tire_season_*).
    var labelKey: String {
        switch self {
        case SeasonChoice.summer: return "tire_season_summer"
        case SeasonChoice.winter: return "tire_season_winter"
        case SeasonChoice.allSeason: return "tire_season_all_season"
        }
    }

    /// The Kotlin entries arrive as class statics (`TireSeason.summer`, …)
    /// without exhaustive Swift switching — same mapping style as
    /// `PartsThreshold` (PartsViewModel.swift).
    init(_ kotlin: TireSeason) {
        if kotlin == TireSeason.summer {
            self = .summer
        } else if kotlin == TireSeason.winter {
            self = .winter
        } else if kotlin == TireSeason.allSeason {
            self = .allSeason
        } else {
            self = .summer
        }
    }

    var kotlin: TireSeason {
        switch self {
        case SeasonChoice.summer: return TireSeason.summer
        case SeasonChoice.winter: return TireSeason.winter
        case SeasonChoice.allSeason: return TireSeason.allSeason
        }
    }
}
