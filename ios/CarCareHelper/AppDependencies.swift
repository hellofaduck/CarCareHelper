import Foundation
import Observation
import Shared

/// Manual DI container — same convention as the Android `:app` (no DI
/// framework). Owns the Room database behind the Kotlin `IosAppContainer`
/// (BundledSQLiteDriver, migrations 1→8 registered) and exposes the
/// repositories the SwiftUI screens observe through the Flow bridge
/// (`FlowBridgeKt.subscribe`). Constructed once by the app (and previews);
/// `deinit` closes the database, so the container must outlive every
/// subscription built on its repositories.
///
/// The backup/restore flows swap the container: `closeDatabase()` CHECKPOINTs
/// and closes the Room database so the file on disk is complete, and
/// `rebuildAfterClose()` builds the successor container at the SAME
/// `databaseURL` — recorded in the observable `successor` property, which the
/// app root (CarCareHelperApp) watches to replace its `@State` container.
/// Because `@State` view models are created once per screen lifetime, the
/// swap is only safe while every other tab is off-screen (Settings is the
/// swap's only entry point: a TabView tears down off-screen tab content, and
/// each tab's `onDisappear { model.stop() }` has already cancelled its Flow
/// subscriptions — no live reader survives into the swap).
@Observable
@MainActor
final class AppDependencies {
    let vehicleRepository: VehicleRepository
    let odometerRepository: OdometerRepository
    let operationRepository: OperationRepository
    let partRepository: PartRepository
    let plannedMaintenanceRepository: PlannedMaintenanceRepository
    let servicePresetRepository: ServicePresetRepository
    let insuranceRepository: InsuranceRepository
    let oilRepository: OilRepository
    let tireSetRepository: TireSetRepository
    let attachmentRepository: AttachmentRepository
    let todoItemRepository: TodoItemRepository

    /// Kept alive for the repositories it hands out — closing it invalidates
    /// the database connection pool (see `IosAppContainer.close`).
    private let container: IosAppContainer

    /// The database file this container serves. Stored so the backup/restore
    /// flows can rebuild a fresh container at the SAME file after the clean
    /// close (`rebuildAfterClose`); the convenience init's Documents default
    /// stays the single definition of where the app database lives.
    let databaseURL: URL

    /// The container `rebuildAfterClose()` prepared — the app root watches
    /// this property and installs it into its `@State` (CarCareHelperApp's
    /// onChange), which re-fills the environment so every screen's next
    /// view-model access resolves against the fresh database. Observable (not
    /// just a plain stored property) because the hand-off must re-render the
    /// root; `nil` on every container that was not swapped out of the app.
    private(set) var successor: AppDependencies?

    /// Set by `closeDatabase()` so `deinit` does not close the already-closed
    /// database a second time when the swapped-out container is released.
    private var isDatabaseClosed = false

    convenience init() {
        let documents = FileManager.default
            .urls(for: .documentDirectory, in: .userDomainMask)[0]
        self.init(
            databaseURL: documents.appendingPathComponent("carcare.db", isDirectory: false),
        )
    }

    init(databaseURL: URL) {
        // The driver creates the DATABASE FILE on first open, not its parent
        // directory (documented on IosAppContainer) — make sure it exists.
        try? FileManager.default.createDirectory(
            at: databaseURL.deletingLastPathComponent(),
            withIntermediateDirectories: true,
        )
        self.databaseURL = databaseURL
        container = IosAppContainerKt.createIosAppContainer(databasePath: databaseURL.path)
        vehicleRepository = container.vehicleRepository
        odometerRepository = container.odometerRepository
        operationRepository = container.operationRepository
        partRepository = container.partRepository
        plannedMaintenanceRepository = container.plannedMaintenanceRepository
        servicePresetRepository = container.servicePresetRepository
        insuranceRepository = container.insuranceRepository
        oilRepository = container.oilRepository
        tireSetRepository = container.tireSetRepository
        attachmentRepository = container.attachmentRepository
        todoItemRepository = container.todoItemRepository
    }

    isolated deinit {
        if !isDatabaseClosed {
            container.close()
        }
    }

    // MARK: - Backup/restore swap seam (see the class doc)

    /// Backup/restore step 1: closes the database cleanly. Room checkpoints
    /// the WAL on close (IosAppContainer.close), so the file on disk becomes
    /// complete and copyable without racing a live reader/pool. This
    /// container is UNUSABLE afterwards — `rebuildAfterClose` must follow,
    /// and the file copy in between must run while the pool is closed.
    func closeDatabase() {
        container.close()
        isDatabaseClosed = true
    }

    /// Backup/restore step 2 (after the file work): builds a fresh container
    /// at the SAME `databaseURL`, records it in the observable `successor`
    /// for the app root to install into its `@State`, and returns it. Run
    /// ALWAYS — on a failed backup/restore too — so a closed database is
    /// never left installed in the app (this container is dead).
    @discardableResult
    func rebuildAfterClose() -> AppDependencies {
        precondition(isDatabaseClosed, "rebuildAfterClose must follow closeDatabase")
        let fresh = AppDependencies(databaseURL: databaseURL)
        successor = fresh
        return fresh
    }
}

/// Identity equality/hashing for the two comparison sites the swap needs:
/// the app root's `onChange(of: successor)` and SettingsTabView's
/// `.id(dependencies)` (which re-creates stale @State sections against the
/// fresh container). The only comparison ever needed is "is this the same
/// box" — never structural state.
extension AppDependencies: Hashable {
    static func == (lhs: AppDependencies, rhs: AppDependencies) -> Bool {
        lhs === rhs
    }

    func hash(into hasher: inout Hasher) {
        hasher.combine(ObjectIdentifier(self))
    }
}
