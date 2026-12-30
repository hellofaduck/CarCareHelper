import Foundation
import Observation
import os
import Shared

/// The status chip of one plan card — the Swift map of Android `WearBadge`
/// (ui/plan/PlanBadges.kt:46-78): OK and APPROACHING share the calm
/// «Скоро»/Soon chip (tertiary container there), CRITICAL and OVERDUE the
/// error ones («Критично»/«Просрочено»). The threshold itself comes from the
/// shared `ReminderEngine.planDueThreshold`, which for plans only ever
/// returns APPROACHING, OVERDUE or null — the full four-way mapping is kept
/// verbatim so a future threshold change cannot silently mislabel a chip.
/// `PartsThreshold` is reused as the WearThreshold mirror: one mirror per
/// app, exactly like `PartsFormatters.barColor` reuses the same enum.
enum PlanBadge: Equatable {
    case soon, critical, overdue

    init(_ threshold: PartsThreshold) {
        switch threshold {
        case .ok, .approaching: self = .soon
        case .critical: self = .critical
        case .overdue: self = .overdue
        }
    }

    /// The catalog key carrying the localized label (plan_wear_* keys,
    /// shared with the Android badge).
    var labelKey: String {
        switch self {
        case .soon: return "plan_wear_soon"
        case .critical: return "plan_wear_critical"
        case .overdue: return "plan_wear_overdue"
        }
    }

    /// Android tertiaryContainer (calm) vs errorContainer (alarming) — the
    /// Material palette lands in phase 6; until then the established iOS
    /// language is accent for calm and red for alarming.
    var isError: Bool {
        switch self {
        case .soon: return false
        case .critical, .overdue: return true
        }
    }
}

/// How a plan's due point is stored — both dimensions are optional, so the
/// due line takes one of four shapes (Android `reminderSubtitle`,
/// ui/plan/PlanListItems.kt:175-186). Pure decision; the view assembles the
/// localized text from the catalog.
enum PlanDueLine: Equatable {
    case date(Int64)
    case kilometers(Int32)
    case dateAndKilometers(Int64, Int32)
    case none
}

/// One open plan prepared for display: the stored row plus its live due
/// status — the Swift value-type mirror of what Android's `PlannedItemCard`
/// derives per card (ui/plan/PlanListItems.kt:207-278). Value semantics keep
/// the badge math trivially testable and give SwiftUI comparable card
/// content. Not Equatable — the Kotlin entity behind it has no Swift
/// Equatable conformance; tests compare individual fields instead.
struct PlanCard: Identifiable {
    let entity: PlannedMaintenanceEntity
    /// Nil for a quiet plan: no due date and the odometer short of the due km.
    let badge: PlanBadge?
    /// The due point split for the due line (`.none` when neither is set).
    let dueLine: PlanDueLine
    /// Days until the due date, shown as a countdown while the plan is not
    /// already overdue; nil when there is nothing to count.
    let daysLeft: Int64?

    var id: Int64 { entity.id }
}

/// Pure plan assembly: due thresholds, badge mapping and the due-line shape.
/// File-level (like `PartsLogic`) so tests exercise it without the view
/// model. The semantics mirror the Android Plan tab verbatim:
/// - `status` = `ReminderEngine.planDueThreshold(dueEpochDay, dueKm, today,
///   currentOdometerKm ?: 0)` (ui/plan/PlanBadges.kt:125-130);
/// - the open-plans list keeps the repository (id) order — Android passes the
///   DAO rows through `PlanStateBuilder.buildPlanUiState` (line 75) and
///   `PlanScreen` renders them in that order (PlanScreen.kt:271): the urgency
///   sort of `PlanReminders` applies only to the reminders block, which this
///   screen does not have.
enum PlanLogic {
    /// How a plan stands today — the badge engine's shared plan thresholds
    /// (ReminderEngine.kt:282-295): OVERDUE once the date has passed or the
    /// odometer reached the due km, APPROACHING within the engine's 14-day
    /// window, nil otherwise (also when neither due field is set). The
    /// current odometer defaults to 0 exactly like the Android `planStatus`
    /// does — a car with no readings cannot reach a due km yet.
    static func status(
        dueEpochDay: Int64?,
        dueKm: Int32?,
        currentOdometerKm: Int32?,
        today: Kotlinx_datetimeLocalDate,
    ) -> PartsThreshold? {
        // Boxed Kotlin optionals go IN boxed: the core takes Long?/Int?; the
        // Swift Int64?/Int32? values are boxed here, at the boundary (the
        // reverse unboxing happens in cards(from:), through locals).
        let threshold = ReminderEngine.shared.planDueThreshold(
            dueEpochDay: dueEpochDay.map { KotlinLong(longLong: $0) },
            dueKm: dueKm.map { KotlinInt(int: $0) },
            today: today,
            currentKm: currentOdometerKm ?? 0,
        )
        return threshold.map(PartsThreshold.init)
    }

    /// The due-line shape from whatever due dimensions the row has
    /// (PlanListItems.kt:175-186 — both may be present, then both are shown).
    static func dueLine(
        dueEpochDay: Int64?,
        dueKm: Int32?,
    ) -> PlanDueLine {
        switch (dueEpochDay, dueKm) {
        case let (day?, km?):
            return .dateAndKilometers(day, km)
        case let (day?, nil):
            return .date(day)
        case let (nil, km?):
            return .kilometers(km)
        default:
            return .none
        }
    }

    /// Days until the due date — shown only while there IS a date and the
    /// badge does not already say «Overdue»: Android's `InsuranceDaysBadge`
    /// (PlanBadges.kt:108-112) renders the number only for non-negative
    /// counts and the overdue chip instead of a negative one; a plan overdue
    /// by odometer while its date is still ahead would show a positive
    /// countdown that contradicts the chip, so the overdue threshold
    /// suppresses the line entirely (day 0 still reads «Days left: 0»).
    static func daysLeft(
        dueEpochDay: Int64?,
        threshold: PartsThreshold?,
        todayEpochDay: Int64,
    ) -> Int64? {
        guard let dueEpochDay, threshold != .overdue else { return nil }
        return dueEpochDay - todayEpochDay
    }

    /// Notes render as secondary text when the row carries any non-blank one.
    static func displayNotes(_ notes: String?) -> String? {
        guard let trimmed = notes?.trimmingCharacters(in: .whitespacesAndNewlines),
              !trimmed.isEmpty else { return nil }
        return trimmed
    }

    /// Builds the display cards for the OPEN plans of one car, in input
    /// order. The repository delivers them ORDER BY id (PlannedMaintenanceDao
    /// observeOpenForVehicle) and Android renders exactly that order — no
    /// re-sort here on purpose; Swift's unstable `sorted` never enters the
    /// path. "Today" is a parameter so the view model recomputes it per
    /// rebuild (the badge must follow the time axis, Android PlanListItems
    /// comment at line 215-217).
    static func cards(
        from plans: [PlannedMaintenanceEntity],
        currentOdometerKm: Int32?,
        todayEpochDay: Int64,
    ) -> [PlanCard] {
        // kotlinx LocalDate from the epoch day for the core call — the
        // companion constructor (Shared.h LocalDateCompanion.fromEpochDays).
        // Real epoch days fit Int32 by a wide margin; the narrow conversion
        // is explicit because the core overload set splits by width.
        let today = Kotlinx_datetimeLocalDate.companion.fromEpochDays(epochDays: Int32(todayEpochDay))
        return plans.map { entity in
            // Boxed Kotlin optionals are unwrapped through locals first —
            // chaining `x?.intValue` off a KotlinInt? stalls the Swift 6.3
            // type-checker (iteration-1 lesson, TimelineRow.init).
            let boxedDay = entity.dueEpochDay
            let dueEpochDay = boxedDay.map { $0.int64Value }
            let boxedKm = entity.dueKm
            let dueKm = boxedKm.map { Int32($0.intValue) }
            let threshold = status(
                dueEpochDay: dueEpochDay,
                dueKm: dueKm,
                currentOdometerKm: currentOdometerKm,
                today: today,
            )
            return PlanCard(
                entity: entity,
                badge: threshold.map(PlanBadge.init),
                dueLine: dueLine(dueEpochDay: dueEpochDay, dueKm: dueKm),
                daysLeft: daysLeft(
                    dueEpochDay: dueEpochDay,
                    threshold: threshold,
                    todayEpochDay: todayEpochDay,
                ),
            )
        }
    }

    /// Builds the muted rows of the hidden cancelled section, in input order —
    /// the same repository (id) pass-through as `cards(from:)`. No badge and
    /// no countdown on purpose: a cancelled plan is off, its due point is
    /// moot (Android never lists these rows at all — cancel just removes the
    /// card from the open list; iOS keeps them reachable behind the collapsed
    /// section, so only the identifying lines stay).
    static func cancelledRows(
        from plans: [PlannedMaintenanceEntity],
    ) -> [CancelledPlanRow] {
        plans.map { entity in
            let boxedDay = entity.dueEpochDay
            let boxedKm = entity.dueKm
            return CancelledPlanRow(
                entity: entity,
                dueLine: dueLine(
                    dueEpochDay: boxedDay.map { $0.int64Value },
                    dueKm: boxedKm.map { Int32($0.intValue) },
                ),
            )
        }
    }

    /// The due date of the copy «Replan» creates when a plan is finished —
    /// the Swift mirror of `replannedDueEpochDay` (ui/plan/PlanReplan.kt:21):
    /// the entity tracks no created/started date, so the horizon comes from
    /// the only date it knows, measured against today. A plan finished early
    /// keeps its remaining lead; one finished late mirrors its overdue span
    /// forward from today.
    static func replannedDueEpochDay(
        dueEpochDay: Int64?,
        todayEpochDay: Int64,
    ) -> Int64? {
        guard let due = dueEpochDay else { return nil }
        return max(due, todayEpochDay) + abs(due - todayEpochDay)
    }

    /// The km twin of `replannedDueEpochDay` (PlanReplan.kt:27): shifted by
    /// the same rule against the current odometer, dropped when no reading
    /// anchors it. Computed in Int64 with a saturating store — doubling a
    /// realistic odometer value never approaches Int32, so this matches the
    /// Android arithmetic everywhere it can represent the result.
    static func replannedDueKm(
        dueKm: Int32?,
        currentOdometerKm: Int32?,
    ) -> Int32? {
        guard let km = dueKm, let current = currentOdometerKm else { return nil }
        let shifted = Int64(max(km, current)) + Int64(abs(km - current))
        return Int32(clamping: shifted)
    }

    // MARK: - Oil proposal (Android OilPlanProposalViewModel.cardFor)

    /// Evaluates the «Time to change the oil» proposal for one car through
    /// the shared core — the pure Swift counterpart of
    /// `OilPlanProposalViewModel.cardFor` (OilPlanProposalViewModel.kt:
    /// 97-123) minus the dismissal half (the iOS card reads its @AppStorage
    /// dismissal at render time, so visibility lives in the view). Nil when
    /// the cadence is untracked (no check / no interval) or not yet due —
    /// the engine only speaks from 80% of the interval up
    /// (ReminderEngine.oilThreshold). `intervalKm` stays nil at the call
    /// site exactly like the Android VM's input (see `OilProposalCardModel`).
    static func oilProposal(
        vehicleId: Int64,
        lastCheckEpochDay: Int64?,
        intervalDays: Int32?,
        lastCheckKm: Int32?,
        intervalKm: Int32? = nil,
        currentKm: Int32,
        todayEpochDay: Int64,
    ) -> OilProposalCardModel? {
        // kotlinx LocalDate from the epoch day for the core call — the
        // established companion bridge (see cards(from:)).
        let today = Kotlinx_datetimeLocalDate.companion.fromEpochDays(epochDays: Int32(todayEpochDay))
        let proposal = OilPlanProposalEvaluator.shared.evaluate(input: OilPlanProposalInput(
            vehicleId: vehicleId,
            // Boxed Kotlin optionals are built here, at the boundary; the
            // reverse unboxing happens below through locals.
            lastCheckEpochDay: lastCheckEpochDay.map { KotlinLong(longLong: $0) },
            intervalDays: intervalDays.map { KotlinInt(int: $0) },
            lastCheckKm: lastCheckKm.map { KotlinInt(int: $0) },
            intervalKm: intervalKm.map { KotlinInt(int: $0) },
            currentKm: currentKm,
            today: today,
        ))
        guard let proposal else { return nil }
        let boxedDueDay = proposal.dueEpochDay
        let boxedDueKm = proposal.dueKm
        let dueEpochDay = boxedDueDay.map { $0.int64Value }
        let dueKm = boxedDueKm.map { Int32($0.intValue) }
        return OilProposalCardModel(
            vehicleId: vehicleId,
            dueEpochDay: dueEpochDay,
            dueKm: dueKm,
            windowKey: proposal.windowKey,
            dueLine: dueLine(dueEpochDay: dueEpochDay, dueKm: dueKm),
        )
    }

    /// The proposal card's visibility rule — the verbatim port of Android
    /// `isOilProposalHidden` (settings/OilProposalDismissalStore.kt:102-109).
    /// «Hide» keeps the card quiet while `proposalWindowKey` is the dismissed
    /// one; «Postpone until…» keeps it quiet through `snoozeUntilEpochDay`
    /// (the chosen day included) and OUTRANKS window changes — a new due day
    /// or due km does not bring the card back before the chosen date. The
    /// day AFTER the date the snooze expires and the card returns, unless the
    /// current window is the dismissed one.
    static func isOilProposalHidden(
        dismissedWindowKey: String?,
        snoozeUntilEpochDay: Int64?,
        proposalWindowKey: String,
        todayEpochDay: Int64,
    ) -> Bool {
        if dismissedWindowKey == proposalWindowKey { return true }
        guard let snoozeUntilEpochDay else { return false }
        return todayEpochDay <= snoozeUntilEpochDay
    }
}

/// One cancelled plan as listed in the hidden section: the stored row plus
/// its due-line shape (no badge/countdown — see `PlanLogic.cancelledRows`).
/// Value type like `PlanCard`, for the same testability reasons.
struct CancelledPlanRow: Identifiable {
    let entity: PlannedMaintenanceEntity
    /// The due point split for the due line (`.none` when neither is set).
    let dueLine: PlanDueLine

    var id: Int64 { entity.id }
}

/// One evaluated «Time to change the oil» proposal prepared for the card —
/// the Swift value-type mirror of Android's `OilPlanProposalCardState`
/// (ui/plan/OilPlanProposalViewModel.kt:38-41): the due window the shared
/// evaluator produced plus the `windowKey` the dismissal persists against.
struct OilProposalCardModel {
    let vehicleId: Int64
    /// The proposed due day (last check + days interval); nil without a
    /// days interval — Kotlin `OilPlanProposal.dueEpochDay`.
    let dueEpochDay: Int64?
    /// The proposed due odometer value (last check + km interval). Nil on
    /// iOS as on Android today: the proposal VM leaves the km interval out
    /// of the evaluator input (OilPlanProposalViewModel.kt:106-113), so the
    /// card is day-driven there even though `OilOverview` carries it.
    let dueKm: Int32?
    /// `"<dueEpochDay>|<dueKm>"` — the due-window identity the shared
    /// evaluator computes (core/reminders/OilPlanProposal.kt:33). Hide
    /// silences exactly this window; a materially changed window re-arms
    /// the card.
    let windowKey: String
    /// The due line shape for the card text (`.none` when neither dimension
    /// is due — the card then shows only the actions).
    let dueLine: PlanDueLine
}

/// State holder of the Plan tab (the counterpart of Android's
/// `PlanViewModel`): the OPEN plans list with due badges, the plan mutations
/// (form save, done with the replan ask, cancel, delete), the hidden
/// cancelled section, the personal to-do list with its archive and mutations
/// (issue #39), the insurance policies and the evaluated «Time to
/// change the oil» proposal card. The reminders block, the preset editor and
/// the calendar hand-off stay out of scope for now. Data arrives through the
/// Kotlin Flow bridge — every callback runs on the main thread (documented
/// on `FlowBridgeKt.subscribe`), so @Observable state is mutated in place.
@Observable
@MainActor
final class PlanViewModel {
    private let dependencies: AppDependencies
    /// The shared vehicle-selection store (VehicleSelectionStore) — the
    /// single source of truth every tab reads and writes, so a switch on one
    /// tab is the switch everywhere (Android threads one app-scoped store
    /// through its per-vehicle ViewModels). The model holds no id of its own.
    private let selection: VehicleSelectionStore
    /// Attachment file storage — the `<Documents>/attachments` convention
    /// (AttachmentStore). Injected so tests redirect the root alongside the
    /// temporary database (the ProfileViewModel pattern); the default is the
    /// app's real Documents directory.
    private let attachmentStore: AttachmentStore

    private(set) var vehicles: [VehicleEntity] = []
    /// The selected car's id — read straight from the shared store: nil until
    /// the first resolution; defaults to the first vehicle.
    var selectedVehicleId: Int64? { selection.selectedVehicleId }
    /// Highest recorded reading of the selected car — the current odometer
    /// every plan's due km is measured against.
    private(set) var latestOdometerKm: Int32?
    /// The car's open plans with their due badges, repository (id) order.
    private(set) var cards: [PlanCard] = []
    /// The car's cancelled plans behind the collapsed hidden section,
    /// repository (id) order — the rows cancel kept (Android PlanViewModel
    /// docstring: "cancel keeps the row with CANCELLED status").
    private(set) var cancelledRows: [CancelledPlanRow] = []
    /// The selected car's ACTIVE personal to-dos (`completedAtEpochDay == nil`),
    /// repository (id) order — the Tasks section above the plans (issue #39,
    /// the iOS counterpart of the Android Plan tab's to-do list).
    private(set) var activeTodos: [TodoItemEntity] = []
    /// The selected car's archived (completed) to-dos, newest completion
    /// first (observeArchivedForVehicle orders by completedAtEpochDay DESC) —
    /// the collapsed task archive below the active rows.
    private(set) var archivedTodos: [TodoItemEntity] = []
    /// The car's insurance policies, repository (id) order — the section
    /// under the plans (Android observes the same
    /// `insuranceRepository.observeForVehicle`, PlanViewModel.kt:181).
    private(set) var insurances: [InsuranceEntity] = []
    /// The evaluated «Time to change the oil» proposal for the selected car,
    /// nil when the cadence is untracked or not yet due. The card view
    /// additionally gates on the user's dismissal (@AppStorage) — this state
    /// is only "the engine says it is due".
    private(set) var oilProposal: OilProposalCardModel?
    /// Every service preset — the plan form's picker options (Android
    /// observes the same `servicePresetRepository.observeAll`).
    private(set) var presets: [ServicePresetEntity] = []
    /// Attachments of the policy currently open in the insurance editor
    /// sheet, repository (id) order — the Swift counterpart of Android's
    /// `insuranceAttachments` StateFlow (PlanViewModel.kt:147-153, a
    /// flatMapLatest on the open dialog's id). Only the OPEN policy's rows
    /// are ever held: `observeInsuranceAttachments` re-subscribes per id and
    /// clears the snapshot when the sheet closes.
    private(set) var insuranceAttachments: [AttachmentEntity] = []
    /// True until the first vehicles emission lands; gates the empty state so
    /// first launch never flashes «no car yet» over the loading frame.
    private(set) var initialLoading = true

    /// The selected car, for the header's quiet "make · model" line.
    var selectedVehicle: VehicleEntity? {
        vehicles.first { $0.id == selectedVehicleId }
    }

    private var isRunning = false
    private var vehiclesSubscription: FlowSubscription?
    private var presetsSubscription: FlowSubscription?
    private var plansSubscription: FlowSubscription?
    private var odometerSubscription: FlowSubscription?
    private var cancelledSubscription: FlowSubscription?
    private var insuranceSubscription: FlowSubscription?
    private var oilOverviewSubscription: FlowSubscription?
    private var todosActiveSubscription: FlowSubscription?
    private var todosArchivedSubscription: FlowSubscription?
    /// The per-open-policy attachment stream of the editor sheet — owned
    /// explicitly by `observeInsuranceAttachments`, not by start()/stop()
    /// (a sheet can be up while the tab streams run, and the ephemeral
    /// sheet-scoped model instance never runs the tab streams at all).
    private var insuranceAttachmentsSubscription: FlowSubscription?

    /// Raw emissions kept aside the derived state so the per-vehicle
    /// streams can rebuild the cards together on any one's update.
    private var plans: [PlannedMaintenanceEntity] = []
    private var cancelled: [PlannedMaintenanceEntity] = []
    private var odometerEntries: [OdometerEntryEntity] = []
    /// The oil picture of the selected car (checks + reminder intervals) —
    /// the proposal's evaluator input (Android `OilOverview`).
    private var oilOverview: OilOverview?

    private let logger = Logger(
        subsystem: "com.carcarehelper.app",
        category: "plan",
    )

    init(
        dependencies: AppDependencies,
        selection: VehicleSelectionStore,
        attachmentStore: AttachmentStore = AttachmentStore(),
    ) {
        self.dependencies = dependencies
        self.selection = selection
        self.attachmentStore = attachmentStore
    }

    /// Isolated deinit (SE-0371): runs on the main actor, so the Kotlin
    /// subscriptions (whose `cancel` is safe from any thread) are stopped
    /// exactly once, on the actor where they were created.
    isolated deinit {
        vehiclesSubscription?.cancel()
        presetsSubscription?.cancel()
        plansSubscription?.cancel()
        odometerSubscription?.cancel()
        cancelledSubscription?.cancel()
        insuranceSubscription?.cancel()
        oilOverviewSubscription?.cancel()
        todosActiveSubscription?.cancel()
        todosArchivedSubscription?.cancel()
        insuranceAttachmentsSubscription?.cancel()
    }

    /// Starts observing; call from onAppear. The vehicles and presets streams
    /// run for the whole lifetime of the screen, the per-vehicle streams
    /// follow the selection (re-subscribed on every change).
    func start() {
        guard !isRunning else { return }
        isRunning = true
        subscribeVehicles()
        subscribePresets()
        // Returning to the tab keeps the selected car's cards on screen while
        // the re-opened streams deliver fresh snapshots; also avoid a second
        // subscribe if vehicles emitted synchronously during subscribeVehicles.
        if selectedVehicleId != nil, plansSubscription == nil, odometerSubscription == nil,
           insuranceSubscription == nil, oilOverviewSubscription == nil,
           todosActiveSubscription == nil, todosArchivedSubscription == nil {
            subscribeSelectedVehicleData(clearExisting: false)
        }
    }

    /// Stops every stream; call from onDisappear. Kept state (selection,
    /// cards) survives so returning to the tab re-subscribes onto a populated
    /// screen.
    func stop() {
        isRunning = false
        vehiclesSubscription?.cancel()
        presetsSubscription?.cancel()
        plansSubscription?.cancel()
        odometerSubscription?.cancel()
        cancelledSubscription?.cancel()
        insuranceSubscription?.cancel()
        oilOverviewSubscription?.cancel()
        todosActiveSubscription?.cancel()
        todosArchivedSubscription?.cancel()
        insuranceAttachmentsSubscription?.cancel()
        vehiclesSubscription = nil
        presetsSubscription = nil
        plansSubscription = nil
        odometerSubscription = nil
        cancelledSubscription = nil
        insuranceSubscription = nil
        oilOverviewSubscription = nil
        todosActiveSubscription = nil
        todosArchivedSubscription = nil
        insuranceAttachmentsSubscription = nil
        insuranceAttachments = []
    }

    /// Switches the cards to another car from the header picker — the pick
    /// lands in the shared store, so every other tab converges on it.
    func selectVehicle(_ id: Int64) {
        guard id != selectedVehicleId, vehicles.contains(where: { $0.id == id }) else { return }
        selection.select(id)
        if isRunning {
            subscribeSelectedVehicleData(clearExisting: true)
        } else {
            clearSelectedVehicleData()
        }
    }

    // MARK: - Subscriptions

    private func subscribeVehicles() {
        vehiclesSubscription = FlowBridgeKt.subscribe(
            dependencies.vehicleRepository.observeAll(),
            onEach: { [weak self] element in
                guard let self, self.isRunning else { return }
                // Flow<List<VehicleEntity>> erases its element type at the
                // bridge; the emission lands as NSArray of entities.
                self.vehicles = (element as? [VehicleEntity]) ?? []
                self.initialLoading = false
                self.ensureVehicleSelection()
            },
            onError: { [weak self] error in self?.logStreamFailure(error) },
            onDone: {},
        )
    }

    /// Picks the default vehicle and re-subscribes the per-vehicle streams —
    /// also heals a selection whose vehicle was deleted upstream. The
    /// resolution is WRITTEN back into the shared store (Android's staleness
    /// rule: the stored id wins while its vehicle exists, stale/unset falls
    /// back to the first vehicle), so all tabs converge on the same car.
    private func ensureVehicleSelection() {
        if let selected = selectedVehicleId, vehicles.contains(where: { $0.id == selected }) {
            return
        }
        let nextId = vehicles.first?.id
        guard nextId != selectedVehicleId else { return }
        selection.select(nextId)
        subscribeSelectedVehicleData(clearExisting: true)
    }

    private func clearSelectedVehicleData() {
        plans = []
        cancelled = []
        odometerEntries = []
        oilOverview = nil
        activeTodos = []
        archivedTodos = []
        rebuildDerivedState()
    }

    /// (Re)subscribes the OPEN plans + CANCELLED plans + odometer +
    /// insurances + oil overview + to-dos (active and archived, issue #39) of
    /// the selected car, cancelling the previous subscriptions first — the
    /// bridge keeps collecting until cancelled. The status split lives in the
    /// repository queries themselves (observeOpenForVehicle /
    /// observeCancelledForVehicle / observeActiveForVehicle /
    /// observeArchivedForVehicle — id order, except the archive, newest
    /// completion first, like Android reads them).
    private func subscribeSelectedVehicleData(clearExisting: Bool) {
        plansSubscription?.cancel()
        odometerSubscription?.cancel()
        cancelledSubscription?.cancel()
        insuranceSubscription?.cancel()
        oilOverviewSubscription?.cancel()
        todosActiveSubscription?.cancel()
        todosArchivedSubscription?.cancel()
        plansSubscription = nil
        odometerSubscription = nil
        cancelledSubscription = nil
        insuranceSubscription = nil
        oilOverviewSubscription = nil
        todosActiveSubscription = nil
        todosArchivedSubscription = nil
        if clearExisting {
            clearSelectedVehicleData()
        }
        guard isRunning, let vehicleId = selectedVehicleId else { return }
        plansSubscription = FlowBridgeKt.subscribe(
            dependencies.plannedMaintenanceRepository.observeOpenForVehicle(vehicleId: vehicleId),
            onEach: { [weak self] element in
                guard let self, self.isRunning, self.selectedVehicleId == vehicleId else { return }
                self.plans = (element as? [PlannedMaintenanceEntity]) ?? []
                self.rebuildDerivedState()
            },
            onError: { [weak self] error in self?.logStreamFailure(error) },
            onDone: {},
        )
        cancelledSubscription = FlowBridgeKt.subscribe(
            dependencies.plannedMaintenanceRepository.observeCancelledForVehicle(vehicleId: vehicleId),
            onEach: { [weak self] element in
                guard let self, self.isRunning, self.selectedVehicleId == vehicleId else { return }
                self.cancelled = (element as? [PlannedMaintenanceEntity]) ?? []
                self.rebuildDerivedState()
            },
            onError: { [weak self] error in self?.logStreamFailure(error) },
            onDone: {},
        )
        odometerSubscription = FlowBridgeKt.subscribe(
            dependencies.odometerRepository.observeAllForVehicle(vehicleId: vehicleId),
            onEach: { [weak self] element in
                guard let self, self.isRunning, self.selectedVehicleId == vehicleId else { return }
                self.odometerEntries = (element as? [OdometerEntryEntity]) ?? []
                self.rebuildDerivedState()
            },
            onError: { [weak self] error in self?.logStreamFailure(error) },
            onDone: {},
        )
        // Insurance policies of the selected car (repository (id) order, the
        // Android PlanViewModel.kt:181 stream).
        insuranceSubscription = FlowBridgeKt.subscribe(
            dependencies.insuranceRepository.observeForVehicle(vehicleId: vehicleId),
            onEach: { [weak self] element in
                guard let self, self.isRunning, self.selectedVehicleId == vehicleId else { return }
                self.insurances = (element as? [InsuranceEntity]) ?? []
            },
            onError: { [weak self] error in self?.logStreamFailure(error) },
            onDone: {},
        )
        // The oil picture (checks + reminder intervals) — one input of the
        // proposal evaluation; the odometer max comes from the stream above.
        oilOverviewSubscription = FlowBridgeKt.subscribe(
            dependencies.oilRepository.observeOverviewForVehicle(vehicleId: vehicleId),
            onEach: { [weak self] element in
                guard let self, self.isRunning, self.selectedVehicleId == vehicleId else { return }
                self.oilOverview = element as? OilOverview
                self.rebuildDerivedState()
            },
            onError: { [weak self] error in self?.logStreamFailure(error) },
            onDone: {},
        )
        // The personal to-dos of the selected car (issue #39): the active /
        // archived split lives in the two repository queries, the rows need
        // no derivation — the entities land in state directly, like the
        // insurances stream above does.
        todosActiveSubscription = FlowBridgeKt.subscribe(
            dependencies.todoItemRepository.observeActiveForVehicle(vehicleId: vehicleId),
            onEach: { [weak self] element in
                guard let self, self.isRunning, self.selectedVehicleId == vehicleId else { return }
                self.activeTodos = (element as? [TodoItemEntity]) ?? []
            },
            onError: { [weak self] error in self?.logStreamFailure(error) },
            onDone: {},
        )
        todosArchivedSubscription = FlowBridgeKt.subscribe(
            dependencies.todoItemRepository.observeArchivedForVehicle(vehicleId: vehicleId),
            onEach: { [weak self] element in
                guard let self, self.isRunning, self.selectedVehicleId == vehicleId else { return }
                self.archivedTodos = (element as? [TodoItemEntity]) ?? []
            },
            onError: { [weak self] error in self?.logStreamFailure(error) },
            onDone: {},
        )
    }

    private func rebuildDerivedState() {
        latestOdometerKm = odometerEntries.map(\.km).max()
        // Per Android's PlannedItemCard comment (PlanListItems.kt:215-217)
        // the badge must follow the time axis even while no row changed —
        // "today" is recomputed on every rebuild rather than remembered.
        let todayEpochDay = PartsLogic.todayEpochDay()
        cards = PlanLogic.cards(
            from: plans,
            currentOdometerKm: latestOdometerKm,
            todayEpochDay: todayEpochDay,
        )
        cancelledRows = PlanLogic.cancelledRows(from: cancelled)
        // The proposal mirrors Android cardFor (OilPlanProposalViewModel.kt:
        // 97-123): the LAST check's day/odometer, the days interval, the
        // current odometer (0 with no readings) and today — the km interval
        // stays out of the input exactly like there (day-driven proposals).
        guard let vehicleId = selectedVehicleId, let overview = oilOverview else {
            oilProposal = nil
            return
        }
        let boxedIntervalDays = overview.reminderIntervalDays
        let firstCheck = overview.checks.first
        let boxedCheckKm = firstCheck?.odometerKm
        oilProposal = PlanLogic.oilProposal(
            vehicleId: vehicleId,
            lastCheckEpochDay: firstCheck.map { $0.epochDay },
            intervalDays: boxedIntervalDays.map { Int32($0.intValue) },
            lastCheckKm: boxedCheckKm.map { Int32($0.intValue) },
            currentKm: latestOdometerKm ?? 0,
            todayEpochDay: todayEpochDay,
        )
    }

    /// Every preset, once per screen lifetime — the plan form's picker
    /// options (Android `uiState.presets`, PlanViewModel.kt:161).
    private func subscribePresets() {
        presetsSubscription = FlowBridgeKt.subscribe(
            dependencies.servicePresetRepository.observeAll(),
            onEach: { [weak self] element in
                guard let self, self.isRunning else { return }
                self.presets = (element as? [ServicePresetEntity]) ?? []
            },
            onError: { [weak self] error in self?.logStreamFailure(error) },
            onDone: {},
        )
    }

    // MARK: - Mutations (Android PlanViewModel.kt:200-263)

    /// Creates a plan, or updates the row `input.id` names — status untouched
    /// (Android savePlan: the edited row keeps its status, read from the open
    /// list; open rows are always PLANNED there, so the same pass-through
    /// preserves it verbatim; `id == 0` inserts).
    func savePlan(_ input: PlanFormInput) {
        guard let vehicleId = selectedVehicleId else { return }
        let existingStatus = plans.first { $0.id == input.id }?.status
        let repository = dependencies.plannedMaintenanceRepository
        Task {
            do {
                try await repository.save(
                    params: PlannedMaintenanceParams(
                        id: input.id,
                        vehicleId: vehicleId,
                        presetId: input.presetId.map { KotlinLong(longLong: $0) },
                        title: input.title,
                        dueEpochDay: input.dueEpochDay.map { KotlinLong(longLong: $0) },
                        dueKm: input.dueKm.map { KotlinInt(int: $0) },
                        status: existingStatus ?? .planned,
                        notes: input.notes,
                    ),
                )
            } catch {
                logWriteFailure(error)
            }
        }
    }

    /// «Done»: the finished plan goes DONE and leaves the tab (done plans are
    /// not listed). With `replan` the same works return as a new PLANNED row,
    /// due one horizon later — the shift derived from the fields the entity
    /// has (Android finishPlan + PlanReplan.kt).
    func finishPlan(
        id: Int64,
        replan: Bool,
    ) {
        let source = plans.first { $0.id == id }
        let vehicleId = selectedVehicleId
        let currentOdometerKm = latestOdometerKm
        let repository = dependencies.plannedMaintenanceRepository
        Task {
            do {
                try await repository.setStatus(id: id, status: .done)
                if replan, let vehicleId, let source {
                    // Boxed optionals through locals (see PlanLogic.cards).
                    let boxedDay = source.dueEpochDay
                    let boxedKm = source.dueKm
                    try await repository.save(
                        params: PlannedMaintenanceParams(
                            id: 0,
                            vehicleId: vehicleId,
                            presetId: source.presetId,
                            title: source.title,
                            dueEpochDay: PlanLogic.replannedDueEpochDay(
                                dueEpochDay: boxedDay.map { $0.int64Value },
                                todayEpochDay: PartsLogic.todayEpochDay(),
                            ).map { KotlinLong(longLong: $0) },
                            dueKm: PlanLogic.replannedDueKm(
                                dueKm: boxedKm.map { Int32($0.intValue) },
                                currentOdometerKm: currentOdometerKm,
                            ).map { KotlinInt(int: $0) },
                            status: .planned,
                            notes: source.notes,
                        ),
                    )
                }
            } catch {
                logWriteFailure(error)
            }
        }
    }

    /// Cancel keeps the row with the CANCELLED status — no confirmation ask
    /// on Android either (PlanActions.onCancelPlan → cancelPlan); the row
    /// just leaves the open list for the hidden section.
    func cancelPlan(id: Int64) {
        let repository = dependencies.plannedMaintenanceRepository
        Task {
            do {
                try await repository.setStatus(id: id, status: .cancelled)
            } catch {
                logWriteFailure(error)
            }
        }
    }

    /// Removes a plan row outright — the way out of the hidden section
    /// (Android deletePlan; "cancel" keeps the row, delete discards it).
    func deletePlan(id: Int64) {
        let repository = dependencies.plannedMaintenanceRepository
        Task {
            do {
                try await repository.deleteById(id: id)
            } catch {
                logWriteFailure(error)
            }
        }
    }

    // MARK: - Todo mutations (issue #39, the Android Plan tab's to-do list)

    /// Creates a to-do, or updates the row `input.id` names — fire-and-forget
    /// write with the stream as source of truth (`id == 0` inserts). The
    /// creation day is preserved on edit: a new row is born at today's epoch
    /// day, an edited row keeps the `createdAtEpochDay` of the row the form
    /// loaded (the params carry the field explicitly, so the original is read
    /// back from the observed active list here — the Android saveTodo
    /// counterpart).
    func saveTodo(_ input: TodoFormInput) {
        guard let vehicleId = selectedVehicleId else { return }
        let createdAtEpochDay = activeTodos.first { $0.id == input.id }?.createdAtEpochDay
            ?? PartsLogic.todayEpochDay()
        let repository = dependencies.todoItemRepository
        Task {
            do {
                // Boxed Kotlin optionals are built here, at the boundary —
                // the established convention (see savePlan).
                _ = try await repository.save(params: TodoItemParams(
                    id: input.id,
                    vehicleId: vehicleId,
                    title: input.title,
                    note: input.note,
                    dueAtEpochDay: input.dueAtEpochDay.map { KotlinLong(longLong: $0) },
                    remindBeforeMinutes: input.remindBeforeMinutes.map { KotlinInt(int: $0) },
                    createdAtEpochDay: createdAtEpochDay,
                ))
            } catch {
                logWriteFailure(error)
            }
        }
    }

    /// Toggles a to-do's completion: done archives the row at today's epoch
    /// day (`completedAtEpochDay`), restore sends it back to the active list
    /// with the completion cleared (Android setTodoCompleted counterpart;
    /// the row itself is untouched apart from that one column).
    func setTodoCompleted(
        id: Int64,
        completed: Bool,
    ) {
        let repository = dependencies.todoItemRepository
        Task {
            do {
                // Boxed Kotlin optional captured into a local first — the
                // established boundary convention (see savePlan).
                let completedAtEpochDay = completed
                    ? KotlinLong(longLong: PartsLogic.todayEpochDay())
                    : nil
                try await repository.setCompletedAt(
                    id: id,
                    completedAtEpochDay: completedAtEpochDay,
                )
            } catch {
                logWriteFailure(error)
            }
        }
    }

    /// Removes a to-do row outright — the way out of the task archive
    /// (Android deleteTodo; completing keeps the row in the archive, delete
    /// discards it).
    func deleteTodo(id: Int64) {
        let repository = dependencies.todoItemRepository
        Task {
            do {
                try await repository.deleteById(id: id)
            } catch {
                logWriteFailure(error)
            }
        }
    }

    /// Creates an insurance policy, or updates the row `input.id` names —
    /// fire-and-forget write with the stream as source of truth (Android
    /// PlanViewModel.saveInsurance, PlanViewModel.kt:302-324; `id == 0`
    /// inserts).
    func saveInsurance(_ input: InsuranceFormInput) {
        guard let vehicleId = selectedVehicleId else { return }
        let repository = dependencies.insuranceRepository
        Task {
            do {
                try await repository.save(params: InsuranceParams(
                    id: input.id,
                    vehicleId: vehicleId,
                    typeName: input.typeName,
                    insurer: input.insurer,
                    policyNumber: input.policyNumber,
                    startEpochDay: input.startEpochDay.map { KotlinLong(longLong: $0) },
                    endEpochDay: input.endEpochDay,
                    cost: input.cost.map { KotlinLong(longLong: $0) },
                    notes: input.notes,
                ))
            } catch {
                logWriteFailure(error)
            }
        }
    }

    /// Removes an insurance policy outright (Android deleteInsurance,
    /// PlanViewModel.kt:354-359). An IMPROVEMENT over Android, which drops
    /// the attachment ROWS only and leaves their FILES orphaned in
    /// app-private storage (the Android bug — nothing reads them again):
    /// here the rows are read first, every file is removed from storage
    /// hand in hand with its row (the ProfileViewModel.deleteVehicle
    /// order), and only then does the policy row go.
    func deleteInsurance(id: Int64) {
        let repository = dependencies.insuranceRepository
        let attachmentRepository = dependencies.attachmentRepository
        let store = attachmentStore
        Task {
            do {
                // Rows read BEFORE any delete — the file names exist only
                // there (attachments carry no foreign key).
                let rows = try await attachmentRepository.getFor(
                    ownerType: .insurance,
                    ownerId: id,
                )
                for row in rows {
                    store.remove(fileName: row.fileName)
                }
                try await attachmentRepository.deleteForOwner(
                    ownerType: .insurance,
                    ownerId: id,
                )
                try await repository.deleteById(id: id)
            } catch {
                logWriteFailure(error)
            }
        }
    }

    // MARK: - Insurance attachments (Android PlanViewModel.kt:147-153, 326-351)

    /// Subscribes the attachment stream of the policy open in the editor
    /// sheet — the Swift counterpart of Android's per-open-id flatMapLatest
    /// (PlanViewModel.kt:147-153): a new id cancels the previous collection
    /// and starts fresh, `nil` stops it and clears the snapshot. The editor
    /// sheet drives this on appear/disappear (Android: the stream lives
    /// while the dialog is open and delivers only that dialog's rows).
    func observeInsuranceAttachments(insuranceId: Int64?) {
        insuranceAttachmentsSubscription?.cancel()
        insuranceAttachmentsSubscription = nil
        insuranceAttachments = []
        guard let insuranceId else { return }
        insuranceAttachmentsSubscription = FlowBridgeKt.subscribe(
            dependencies.attachmentRepository.observeFor(
                ownerType: .insurance,
                ownerId: insuranceId,
            ),
            onEach: { [weak self] element in
                guard let self else { return }
                // Flow<List<AttachmentEntity>> erases its element type at
                // the bridge; the emission lands as NSArray of entities.
                self.insuranceAttachments = (element as? [AttachmentEntity]) ?? []
            },
            onError: { [weak self] error in self?.logStreamFailure(error) },
            onDone: {},
        )
    }

    /// The absolute file URL of a stored relative attachment path — the
    /// editor sheet's thumbnails and QuickLook viewer resolve files through
    /// the same store delegation as the profile form
    /// (`ProfileViewModel.attachmentURL`).
    func attachmentURL(_ fileName: String) -> URL {
        attachmentStore.url(for: fileName)
    }

    /// Copies a picked photo or document into private storage and registers
    /// the row (Android attachInsuranceFile, PlanViewModel.kt:326-351: save
    /// under the `insurance-<id>` prefix, then add with today's epoch day).
    /// The pickers hand raw bytes here — the sheet reads PhotosPicker items
    /// and fileImporter URLs in the view, the way VehicleProfileForm's
    /// consumePickedPhoto does.
    func attachInsuranceFile(
        data: Data?,
        mime: String?,
        insuranceId: Int64,
    ) {
        let repository = dependencies.attachmentRepository
        let store = attachmentStore
        Task {
            // Android: `mimeType ?: resolver.getType(uri) ?: FALLBACK_MIME`
            // (AttachmentSaver.kt:49) — a pick whose type the system cannot
            // report degrades to the same octet-stream.
            let type = mime ?? Self.attachmentFallbackMime
            guard let data,
                  let saved = store.save(
                      data: data,
                      mime: type,
                      prefix: Self.insuranceAttachmentPrefix(insuranceId),
                  ) else {
                // Android emits `attachmentFailures` → a toast; the iOS
                // screens surface failures in the log (the established
                // convention, ProfileViewModel.attachStsPhoto).
                logger.error("attachment save failed")
                return
            }
            do {
                _ = try await repository.add(params: AttachmentParams(
                    ownerType: .insurance,
                    ownerId: insuranceId,
                    fileName: saved.fileName,
                    mimeType: saved.mimeType,
                    createdAtEpochDay: PartsLogic.todayEpochDay(),
                ))
            } catch {
                logger.error(
                    "attachment register failed: \(String(describing: error), privacy: .public)",
                )
            }
        }
    }

    /// Android `FALLBACK_MIME` (AttachmentSaver.kt:75) — a pick the system
    /// cannot type.
    private static let attachmentFallbackMime = "application/octet-stream"

    /// Prefix of policy documents attached to an insurance row (Android
    /// `insuranceAttachmentPrefix`, AttachmentSaver.kt:82-83).
    private static func insuranceAttachmentPrefix(_ id: Int64) -> String {
        "insurance-\(id)"
    }

    /// Creates the PLANNED plan the proposal card offers — the proposed due
    /// window becomes the row's due point (Android has no create action on
    /// the card: iOS adds the constructive path the proposal is FOR, through
    /// the very plan-save path the form uses, `PlannedMaintenanceParams`).
    /// The title reuses the card's catalog line, like a reminder label would.
    func createOilPlan(from proposal: OilProposalCardModel) {
        savePlan(PlanFormInput(
            id: 0,
            title: TimelineFormatters.localizedLabel("oil_plan_proposal_title"),
            presetId: nil,
            dueEpochDay: proposal.dueEpochDay,
            dueKm: proposal.dueKm,
            notes: nil,
        ))
    }

    /// Room observation flows never fail in normal operation (a corrupt
    /// database would); the failure surfaces in the log instead of a banner
    /// string the catalog does not have yet.
    private func logStreamFailure(_ error: KotlinThrowable?) {
        logger.error("plan data stream failed: \(String(describing: error), privacy: .public)")
    }

    /// The write calls surface failures the same way — the catalog has no
    /// write-error banner string, and Android toasts only its attachment
    /// saver, not the Room writes.
    private func logWriteFailure(_ error: Error) {
        logger.error("plan write failed: \(String(describing: error), privacy: .public)")
    }
}
