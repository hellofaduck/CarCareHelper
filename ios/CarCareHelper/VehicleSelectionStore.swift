import Foundation
import Observation
import Shared

/// The ONE shared vehicle-selection store of the iOS app — the Swift
/// counterpart of Android's `VehicleSelectionStore` (settings/
/// VehicleSelectionStore.kt): the id of the vehicle picked in the top
/// switcher, persisted in UserDefaults and read/written by EVERY tab, so a
/// switch on one tab is the switch everywhere (Android threads one
/// app-scoped instance through its per-vehicle ViewModels; here the same
/// store is injected into each tab's view model and into the import target
/// resolution).
///
/// Kept INDEPENDENT of `AppDependencies` on purpose: the backup/restore flow
/// swaps the whole DI container (`AppDependencies.successor`, watched by the
/// app root), while the selection must survive that swap — the store lives in
/// the app root NEXT TO the container, and each tab's first vehicles emission
/// on the fresh container re-resolves the stored id, healing a stale one to
/// the first vehicle (Android's staleness rule).
@Observable
@MainActor
final class VehicleSelectionStore {
    /// The persisted key — the same key name the Android store uses
    /// (`VehicleSelectionStore.kt` KEY_SELECTED_VEHICLE); per-platform
    /// domains, kept name-identical for the parity's sake.
    static let storageKey = "selected_vehicle_id"

    private let defaults: UserDefaults

    /// The stored id, or nil when no explicit selection exists yet (an
    /// ABSENT key means "never chosen" — no sentinel value in between).
    private(set) var selectedVehicleId: Int64?

    /// Reads the persisted selection. [defaults] is injectable so tests run
    /// against an isolated suite instead of the app's real defaults.
    init(defaults: UserDefaults = .standard) {
        self.defaults = defaults
        selectedVehicleId = Self.storedVehicleId(in: defaults)
    }

    /// Persists [id] as the selection; nil clears it (the key is REMOVED —
    /// back to the "never chosen" state, Android `setSelectedVehicleId(null)`).
    func select(_ id: Int64?) {
        if let id {
            defaults.set(NSNumber(value: id), forKey: Self.storageKey)
        } else {
            defaults.removeObject(forKey: Self.storageKey)
        }
        selectedVehicleId = id
    }

    /// The resolution rule used by EVERY consumer of the selection — the
    /// Android `resolveSelection` twin (VehicleSelectionStore.kt:59-62): the
    /// stored id wins when its vehicle still exists in [vehicles]; an unset
    /// or stale id (deleted vehicle, fresh install) falls back to the first
    /// vehicle; an empty garage resolves to nil (first-run empty state).
    func resolve(vehicles: [VehicleEntity]) -> VehicleEntity? {
        if let selectedVehicleId, let match = vehicles.first(where: { $0.id == selectedVehicleId }) {
            return match
        }
        return vehicles.first
    }

    /// Persisted id, or nil when nothing has been stored yet. Read as an
    /// NSNumber so the presence check and the width come from one cast —
    /// no -1 sentinel (an absent key IS "never chosen", unlike Android,
    /// whose SharedPreferences bridge needs one).
    private static func storedVehicleId(in defaults: UserDefaults) -> Int64? {
        guard let stored = defaults.object(forKey: storageKey) as? NSNumber else { return nil }
        return stored.int64Value
    }
}
