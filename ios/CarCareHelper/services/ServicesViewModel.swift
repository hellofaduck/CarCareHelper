import Foundation
import Observation
import os
import Shared

/// State holder of the Services tab (the counterpart of Android's
/// `ServicesViewModel`): the preset list, one service's work history and the
/// preset CRUD shared with the Plan tab's editor (save + delete — Android
/// `saveService`/`deleteService`). Data arrives
/// through the Kotlin Flow bridge — every callback runs on the main thread
/// (documented on `FlowBridgeKt.subscribe`), so @Observable state is mutated
/// in place. Unlike the timeline/parts/plan screens the tab is
/// cross-vehicle: the service history spans all the user's cars (Android
/// observes the global `OperationRepository.observeAll()` too).
@Observable
@MainActor
final class ServicesViewModel {
    private let dependencies: AppDependencies

    /// The user's service presets, DAO order pass-through (observeAll is
    /// ORDER BY name ASC, id ASC — NOT re-sorted here, Android renders the
    /// combine output unchanged).
    private(set) var services: [ServicePresetEntity] = []
    /// Id of the service whose history is open; nil = the plain list view.
    private(set) var historyServiceId: Int64?
    /// The history rows of the open service, newest first; empty whenever no
    /// service is open or the selection has no works.
    private(set) var history: [ServiceWork] = []

    private var isRunning = false
    private var presetsSubscription: FlowSubscription?
    private var operationsSubscription: FlowSubscription?

    /// Raw operation emissions kept aside the derived state so the two
    /// streams can rebuild the history together on either one's update.
    private var operations: [OperationEntity] = []

    private let logger = Logger(
        subsystem: "com.carcarehelper.app.ios",
        category: "services",
    )

    /// The service whose history is open, resolved against the live list;
    /// nil for the plain list view or a selection whose preset was deleted
    /// upstream (Android: `selectedId?.let { services.firstOrNull … }`).
    var historyService: ServicePresetEntity? {
        guard let historyServiceId else { return nil }
        return services.first { $0.id == historyServiceId }
    }

    init(dependencies: AppDependencies) {
        self.dependencies = dependencies
    }

    /// Isolated deinit (SE-0371): runs on the main actor, so the Kotlin
    /// subscriptions (whose `cancel` is safe from any thread) are stopped
    /// exactly once, on the actor where they were created.
    isolated deinit {
        presetsSubscription?.cancel()
        operationsSubscription?.cancel()
    }

    /// Starts observing; call from onAppear. Both streams run for the whole
    /// lifetime of the screen — no per-selection re-subscription is needed,
    /// the history is rebuilt locally from the raw emissions.
    func start() {
        guard !isRunning else { return }
        isRunning = true
        subscribePresets()
        subscribeOperations()
    }

    /// Stops every stream; call from onDisappear. Kept state (list, open
    /// history) survives so returning to the tab re-subscribes onto the same
    /// screen.
    func stop() {
        isRunning = false
        presetsSubscription?.cancel()
        presetsSubscription = nil
        operationsSubscription?.cancel()
        operationsSubscription = nil
    }

    /// Opens the work history of the service (Android `openHistory`).
    func openHistory(_ id: Int64) {
        historyServiceId = id
        recomputeHistory()
    }

    /// Returns to the plain list view (Android `closeHistory`).
    func closeHistory() {
        historyServiceId = nil
        recomputeHistory()
    }

    /// Saves a service created or edited in the preset form (Android
    /// `saveService`, ServicesViewModel.kt:67-81); `input.id == 0` inserts.
    /// Fire-and-forget: the saved row re-emits through the presets stream,
    /// no manual list patching.
    func saveService(_ input: PresetFormInput) {
        Task {
            do {
                // The row id comes back but the stream is the source of
                // truth — ignored, same as Android (ServicesViewModel.kt:69-80).
                let _ = try await dependencies.servicePresetRepository.save(
                    params: ServicePresetParams(
                        id: input.id,
                        name: input.name,
                        contact: input.contact,
                        address: input.address,
                        typicalWork: input.typicalWork,
                        mapsUrl: input.mapsUrl,
                    )
                )
            } catch {
                logWriteFailure("save", error)
            }
        }
    }

    /// Deletes a service. Timeline operations that named it keep their rows
    /// (place is free text, no link), plans created from the preset keep
    /// their titles — same soft-link semantics as the Plan tab (Android
    /// `deleteService`, ServicesViewModel.kt:83-90).
    func deleteService(_ id: Int64) {
        Task {
            do {
                try await dependencies.servicePresetRepository.deleteById(id: id)
            } catch {
                logWriteFailure("delete", error)
            }
        }
    }

    // MARK: - Subscriptions

    private func subscribePresets() {
        presetsSubscription = FlowBridgeKt.subscribe(
            dependencies.servicePresetRepository.observeAll(),
            onEach: { [weak self] element in
                guard let self, self.isRunning else { return }
                // Flow<List<ServicePresetEntity>> erases its element type at
                // the bridge; the emission lands as NSArray of entities.
                self.services = (element as? [ServicePresetEntity]) ?? []
                self.recomputeHistory()
            },
            onError: { [weak self] error in self?.logStreamFailure(error) },
            onDone: {},
        )
    }

    private func subscribeOperations() {
        operationsSubscription = FlowBridgeKt.subscribe(
            dependencies.operationRepository.observeAll(),
            onEach: { [weak self] element in
                guard let self, self.isRunning else { return }
                self.operations = (element as? [OperationEntity]) ?? []
                self.recomputeHistory()
            },
            onError: { [weak self] error in self?.logStreamFailure(error) },
            onDone: {},
        )
    }

    /// The history half of Android's `combine` body: the works of the open
    /// service, or nothing when no service is open (or the open id no longer
    /// resolves — a preset deleted upstream keeps its free-text place rows on
    /// the timeline but cannot be opened anymore).
    private func recomputeHistory() {
        guard let service = historyService else {
            history = []
            return
        }
        history = ServicesLogic.worksForService(
            operations: operations,
            serviceName: service.name,
        )
    }

    /// Room observation flows never fail in normal operation (a corrupt
    /// database would); the failure surfaces in the log instead of a banner
    /// string the catalog does not have yet.
    private func logStreamFailure(_ error: KotlinThrowable?) {
        logger.error("services data stream failed: \(String(describing: error), privacy: .public)")
    }

    /// Write failures surface in the log only — same no-banner policy as the
    /// stream failures (the catalog carries no error-string key yet).
    private func logWriteFailure(_ operation: String, _ error: any Error) {
        logger.error(
            "services preset \(operation, privacy: .public) failed: \(String(describing: error), privacy: .public)"
        )
    }
}
