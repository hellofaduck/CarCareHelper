import SwiftUI
import Shared

/// Display formatting for the oil proposal card: catalog-driven due line on
/// top of the established timeline/parts helpers.
enum OilProposalFormatters {
    /// "Due by Dec 10" / "Due at 130,000 km" / both, whichever dimensions the
    /// proposal carries — Android `oilProposalDueText` (OilPlanProposalCard.kt:
    /// 132-142); nil when neither (the card then shows only its actions).
    /// The DUE LINE of the oil card reads the oil_plan_proposal_* keys (not
    /// the plan_* ones its plan-row cousin uses), so this is a separate
    /// assembly over the shared `PlanDueLine` shape.
    static func dueText(_ dueLine: PlanDueLine) -> String? {
        switch dueLine {
        case .date(let day):
            return PartsFormatters.format("oil_plan_proposal_due_date", TimelineFormatters.dayText(day))
        case .kilometers(let km):
            return PartsFormatters.format("oil_plan_proposal_due_km", PartsFormatters.groupedNumber(Int64(km)))
        case let .dateAndKilometers(day, km):
            return PartsFormatters.format(
                "oil_plan_proposal_due_both",
                TimelineFormatters.dayText(day),
                PartsFormatters.groupedNumber(Int64(km)),
            )
        case .none:
            return nil
        }
    }
}

/// The Plan tab's «Time to change the oil» card — the iOS counterpart of
/// Android's `OilPlanProposalCard` (ui/plan/OilPlanProposalCard.kt) with the
/// action set the iOS port adds: CREATE the proposed plan through the
/// plan-save path, plus the Android dismissal pair «Hide» and «Postpone
/// until…».
///
/// Dismissal mirrors Android's `OilProposalDismissalStore` persistence
/// (settings/OilProposalDismissalStore.kt) onto @AppStorage with stable raw
/// keys — one entry per vehicle, exactly like the Android SharedPreferences
/// map:
/// - «Hide» stores the proposal's due-window key; the card stays quiet while
///   that window is current and returns once the due day/km materially
///   changes (a fresh check, a changed interval — anything that moves the
///   window, see `OilPlanProposal.windowKey`);
/// - «Postpone until…» stores the last quiet epoch day (INCLUSIVE — today
///   counts as a choice); the card returns the day after, and the snooze
///   OUTRANKS window changes — a new due window does not bring the card
///   back before the chosen date;
/// - «Create the plan» dismisses the current window on top of saving the
///   plan — the card must not linger over the plan it just proposed; the
///   same window-change contract re-arms it when the cadence moves on.
/// The combined rule is `PlanLogic.isOilProposalHidden`, the verbatim port
/// of Android `isOilProposalHidden`.
struct OilProposalCard: View {
    private let proposal: OilProposalCardModel
    private let onCreatePlan: () -> Void
    @State private var snoozePresented = false

    /// Per-vehicle dismissal mirrors of the Android store — the raw key
    /// embeds the vehicle id, so switching cars switches stores, exactly
    /// like the Android vehicle-keyed SharedPreferences entries. The
    /// attribute placeholders are overridden in `init` with the real
    /// per-vehicle keys (the dynamic-@AppStorage-key pattern). @AppStorage
    /// cannot hold optionals, so the store's "no entry" reads as the
    /// sentinels below — an empty window key never matches a proposal's
    /// `"<day>|<km>"` key and day 0 is always in the past, both transparent
    /// no-ops for the visibility rule.
    @AppStorage("oil_proposal_dismissals.0") private var dismissedWindow = ""
    @AppStorage("oil_proposal_dismissals.snooze.0") private var snoozeUntilDay = 0

    init(
        proposal: OilProposalCardModel,
        onCreatePlan: @escaping () -> Void,
    ) {
        self.proposal = proposal
        self.onCreatePlan = onCreatePlan
        _dismissedWindow = AppStorage(wrappedValue: "", Self.dismissedKey(proposal.vehicleId))
        _snoozeUntilDay = AppStorage(wrappedValue: 0, Self.snoozeKey(proposal.vehicleId))
    }

    /// The Android store's file name ("oil_proposal_dismissals") with the
    /// vehicle key — Android maps vehicleId -> windowKey there.
    private static func dismissedKey(_ vehicleId: Int64) -> String {
        "oil_proposal_dismissals.\(vehicleId)"
    }

    /// The Android store's prefixed snooze entries ("snooze:<vehicleId>")
    /// mapped onto a dedicated raw key — vehicleId -> last quiet epoch day.
    private static func snoozeKey(_ vehicleId: Int64) -> String {
        "oil_proposal_dismissals.snooze.\(vehicleId)"
    }

    var body: some View {
        // Hidden renders nothing (Android OilPlanProposalSlot: `?: return`).
        if !isHidden {
            content
                .sheet(isPresented: $snoozePresented) {
                    OilProposalSnoozeSheet { untilEpochDay in
                        // Quiet through the picked day inclusive; the day
                        // after it the card returns (unless the current
                        // window is also the dismissed one).
                        snoozeUntilDay = Int(untilEpochDay)
                    }
                }
        }
    }

    private var content: some View {
        VStack(alignment: .leading, spacing: Theme.cardSpacing) {
            Text("oil_plan_proposal_title")
                .font(.subheadline.weight(.semibold))
            if let due = OilProposalFormatters.dueText(proposal.dueLine) {
                Text(verbatim: due)
                    .font(.footnote)
                    .foregroundStyle(.secondary)
            }
            HStack(spacing: Theme.cardSpacing) {
                Button("plan_add_plan", action: handleCreatePlan)
                    .buttonStyle(.borderedProminent)
                Button("oil_plan_proposal_hide", action: handleHide)
                Button("oil_plan_proposal_snooze") { snoozePresented = true }
            }
            // Individual hit areas inside the List row (the planRow
            // precedent); the prominent style above stays on its button.
            .buttonStyle(.borderless)
            .font(.subheadline)
        }
        .padding(.vertical, 4)
        .accessibilityElement(children: .combine)
    }

    /// «Hide»: quiet until the due window materially changes (Android
    /// `hideProposal` → `dismissalStore.dismiss(vehicleId, windowKey)`).
    private func handleHide() {
        dismissedWindow = proposal.windowKey
    }

    /// Creating the plan goes through the tab's save path (see
    /// `PlanViewModel.createOilPlan`); the current window is dismissed along
    /// so the card yields to the plan row it produced.
    private func handleCreatePlan() {
        onCreatePlan()
        dismissedWindow = proposal.windowKey
    }

    /// The visibility rule, evaluated per render — Android reads its store
    /// flows per emission, the @AppStorage values re-read per render here.
    /// The sentinels translate back to the store's missing entries.
    private var isHidden: Bool {
        PlanLogic.isOilProposalHidden(
            dismissedWindowKey: dismissedWindow.isEmpty ? nil : dismissedWindow,
            snoozeUntilEpochDay: snoozeUntilDay == 0 ? nil : Int64(snoozeUntilDay),
            proposalWindowKey: proposal.windowKey,
            todayEpochDay: PartsLogic.todayEpochDay(),
        )
    }
}

/// «Postpone until…»: a calendar to pick the last quiet day (inclusive) —
/// the iOS counterpart of Android's `OilPlanSnoozeDialog`
/// (OilPlanProposalCard.kt:144-204). Today counts as a choice too — the card
/// then returns tomorrow; days before today cannot be chosen.
private struct OilProposalSnoozeSheet: View {
    /// The confirm callback receives the picked day as an epoch day.
    private let onConfirm: (Int64) -> Void
    @Environment(\.dismiss) private var dismiss
    @State private var selectedDate = PartsLogic.date(PartsLogic.todayEpochDay())

    init(onConfirm: @escaping (Int64) -> Void) {
        self.onConfirm = onConfirm
    }

    var body: some View {
        NavigationStack {
            VStack(alignment: .leading, spacing: Theme.cardSpacing) {
                Text("oil_plan_snooze_dialog_text")
                    .font(.footnote)
                    .foregroundStyle(.secondary)
                // Only today and the days ahead can be chosen — the picker
                // range stands in for Android's SelectableDates gate.
                DatePicker(
                    "",
                    selection: $selectedDate,
                    in: PartsLogic.date(PartsLogic.todayEpochDay())...,
                    displayedComponents: .date,
                )
                .datePickerStyle(.graphical)
                .labelsHidden()
                .accessibilityLabel(Text("oil_plan_snooze_dialog_title"))
                Spacer()
            }
            .padding()
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("action_cancel") { dismiss() }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button("plan_action_snooze_confirm") {
                        if let untilEpochDay = PlanFormLogic.epochDay(from: selectedDate) {
                            onConfirm(untilEpochDay)
                        }
                        dismiss()
                    }
                }
            }
            .navigationTitle(Text("oil_plan_snooze_dialog_title"))
            .navigationBarTitleDisplayMode(.inline)
        }
    }
}
