import SwiftUI
import UIKit
import Shared

/// The Services tab: the user's workshops with contacts and a maps hand-off;
/// a tap on a service opens its work history (timeline operations recorded at
/// that place) — the iOS counterpart of Android's ServicesScreen
/// (ui/services/ServicesDependencies.kt), on live Room data. Creating and
/// editing reuses the Plan tab's preset form (ServicesPresetForm) — the same
/// rows feed both tabs.
struct ServicesTabView: View {
    /// One-time seed: the manual-DI container is a process-wide singleton
    /// injected from RootView (carcare-conventions — no DI framework).
    @State private var model: ServicesViewModel
    /// The service snapshot shown in the full-screen history cover — captured
    /// at tap time so the cover content survives the model resetting on
    /// dismissal (a plain isPresented cover would re-read a nil service
    /// mid-animation).
    @State private var historyCover: HistoryCover?
    /// The open preset form's target (Android `presetFormTargetId`,
    /// ServicesDependencies.kt:98-100); nil = no form.
    @State private var presetFormTarget: PresetFormTarget?
    /// Shown when the maps hand-off finds nothing able to open the target
    /// (Android falls back to a `services_no_maps_app` Toast).
    @State private var mapsAlertPresented = false

    /// Presentation-only snapshot of the open service (the model keeps the
    /// source-of-truth id + derived history).
    private struct HistoryCover: Identifiable {
        let service: ServicePresetEntity
        var id: Int64 { service.id }
    }

    /// The form target: id 0 = a new service, otherwise the edited preset's
    /// id with its snapshot at tap time. After process death Android cannot
    /// restore the entity either and re-resolves the id against the live
    /// list (ServicesDependencies.kt:98-100, 142-145); the sheet is recreated
    /// per presentation so the snapshot cannot go stale mid-edit (same
    /// reasoning as HistoryCover).
    private struct PresetFormTarget: Identifiable {
        let id: Int64
        /// nil = creating a new service (id 0).
        let editing: ServicePresetEntity?

        static let newService = PresetFormTarget(id: 0, editing: nil)
    }

    init(dependencies: AppDependencies) {
        _model = State(initialValue: ServicesViewModel(dependencies: dependencies))
    }

    var body: some View {
        NavigationStack {
            content
                // The Android ServicesScreen's own TopAppBar key
                // (ServicesDependencies.kt:105, R.string.services_title) —
                // not the tab_ bar key.
                .navigationTitle(Text("services_title"))
                // The Android Scaffold's FAB (ServicesDependencies.kt:107-114)
                // as the bar's primary action.
                .toolbar {
                    ToolbarItem(placement: .primaryAction) {
                        Button {
                            presetFormTarget = .newService
                        } label: {
                            Image(systemName: "plus")
                        }
                        .accessibilityLabel(Text("action_add_service"))
                    }
                }
        }
        .onAppear { model.start() }
        .onDisappear { model.stop() }
        .fullScreenCover(item: $historyCover, onDismiss: { model.closeHistory() }) { cover in
            ServiceHistoryView(
                service: cover.service,
                history: model.history,
                onBack: { historyCover = nil },
            )
        }
        .sheet(item: $presetFormTarget) { target in
            ServicesPresetForm(
                editing: target.editing,
                onSave: { input in
                    // Dismiss first, then save (Android ServicesDependencies.kt:150-153).
                    presetFormTarget = nil
                    model.saveService(input)
                },
                onDelete: {
                    if let service = target.editing {
                        model.deleteService(service.id)
                    }
                    presetFormTarget = nil
                },
            )
        }
        .alert("services_no_maps_app", isPresented: $mapsAlertPresented) {
            // No actions: the system supplies the default OK button,
            // localized by the OS — the catalog carries no key for it
            // (Android shows a plain Toast here, ServicesDependencies.kt:182).
        }
    }

    @ViewBuilder
    private var content: some View {
        if model.services.isEmpty {
            // No presets at all (Android EmptyStatePlaceholder,
            // ServicesDependencies.kt:116-123) — with the same add action the
            // Android empty state carries now that the form exists.
            ContentUnavailableView {
                Label("services_empty_title", systemImage: "list.clipboard")
            } description: {
                Text("services_empty_text")
            } actions: {
                Button("action_add_service") {
                    presetFormTarget = .newService
                }
                .buttonStyle(.borderedProminent)
            }
        } else {
            servicesList
        }
    }

    private var servicesList: some View {
        List {
            ForEach(model.services, id: \.id) { service in
                ServiceCardRow(
                    service: service,
                    onOpenHistory: {
                        model.openHistory(service.id)
                        historyCover = HistoryCover(service: service)
                    },
                    onEdit: {
                        presetFormTarget = PresetFormTarget(id: service.id, editing: service)
                    },
                    onOpenInMaps: { target in
                        openInMaps(target)
                    },
                )
            }
        }
    }

    /// Opens the service in the maps app: its direct link, else a query built
    /// from the address (ServicesLogic.mapsTargetUrl). Nothing able to open
    /// the URL (rare) — tell the user instead of crashing.
    private func openInMaps(_ target: String) {
        guard let url = URL(string: target) else {
            mapsAlertPresented = true
            return
        }
        UIApplication.shared.open(url) { success in
            if !success {
                mapsAlertPresented = true
            }
        }
    }
}

/// One service in the list: contacts on the left, edit at the right, maps
/// below — Android ServiceCard (ServicesDependencies.kt:188-246). The text
/// block opens the work history; the pencil (services_edit_cd) and the maps
/// button stay their own targets.
private struct ServiceCardRow: View {
    let service: ServicePresetEntity
    let onOpenHistory: () -> Void
    let onEdit: () -> Void
    let onOpenInMaps: (String) -> Void

    /// The hand-off target of this card's preset — the button renders only
    /// when there is something to open (Android checks the same condition).
    private var mapsTarget: String? {
        ServicesLogic.mapsTargetUrl(mapsUrl: service.mapsUrl, address: service.address)
    }

    var body: some View {
        HStack(spacing: Theme.cardSpacing) {
            // Only the text block is tappable for the history — the edit
            // button must not fall inside the tap target (Android puts its
            // IconButton outside the card's Surface onClick).
            VStack(alignment: .leading, spacing: 2) {
                Text(verbatim: service.name)
                    .font(.headline)
                if let address = service.address {
                    Text(verbatim: address)
                        .foregroundStyle(.secondary)
                }
                if let contact = service.contact {
                    Text(verbatim: contact)
                        .foregroundStyle(.secondary)
                }
                if let mapsTarget {
                    Button {
                        onOpenInMaps(mapsTarget)
                    } label: {
                        Label("services_open_in_maps", systemImage: "mappin.and.ellipse")
                    }
                    .padding(.top, 4)
                }
            }
            .padding(.vertical, 4)
            .frame(maxWidth: .infinity, alignment: .leading)
            .contentShape(Rectangle())
            .onTapGesture(perform: onOpenHistory)
            // Android's trailing edit IconButton
            // (ServicesDependencies.kt:227-232).
            Button(action: onEdit) {
                Image(systemName: "pencil")
            }
            .accessibilityLabel(Text("services_edit_cd"))
        }
        // Borderless gives the maps and edit buttons their own hit targets:
        // with the DEFAULT button style a List row funnels one tap into ALL
        // its buttons at once, so opening maps also fired the edit sheet
        // (the planRow / OilProposalCard precedent).
        .buttonStyle(.borderless)
    }
}

/// The works recorded at one service, newest first: date, title and the
/// odometer of every visit, across all vehicles (a service is not tied to one
/// car) — Android ServiceHistoryDialog (ServicesDependencies.kt:253-333) as a
/// full-screen cover over the list.
private struct ServiceHistoryView: View {
    let service: ServicePresetEntity
    let history: [ServiceWork]
    let onBack: () -> Void

    var body: some View {
        NavigationStack {
            Group {
                if history.isEmpty {
                    VStack(spacing: 8) {
                        Text("services_history_empty_title")
                            .font(.headline)
                        Text("services_history_empty_text")
                            .foregroundStyle(.secondary)
                            .multilineTextAlignment(.center)
                    }
                    .padding(24)
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
                } else {
                    // List separators stand in for the Android
                    // HorizontalDivider between the visit rows.
                    List(history) { work in
                        ServiceHistoryRow(work: work)
                    }
                }
            }
            // Android TopAppBar: compact bar with the back navigation icon.
            .navigationTitle(Text(verbatim: ServicesFormatters.historyTitle(service.name)))
            .navigationBarTitleDisplayMode(.inline)
            .navigationBarBackButtonHidden(true)
            .toolbar {
                ToolbarItem(placement: .topBarLeading) {
                    Button(action: onBack) {
                        Image(systemName: "chevron.left")
                    }
                    .accessibilityLabel(Text("services_history_back_cd"))
                }
            }
        }
    }
}

/// One visit row: date, work title, the odometer it was done at — Android
/// ServiceHistoryDialog row (ServicesDependencies.kt:306-328).
private struct ServiceHistoryRow: View {
    let work: ServiceWork

    var body: some View {
        VStack(alignment: .leading, spacing: 2) {
            Text(verbatim: TimelineFormatters.dayText(work.epochDay))
                .font(.caption)
                .foregroundStyle(.secondary)
            Text(verbatim: work.title)
            if let odometerKm = work.odometerKm {
                Text(verbatim: TimelineFormatters.kilometers(odometerKm))
                    .font(.footnote)
                    .foregroundStyle(.secondary)
            }
        }
        .padding(.vertical, 4)
    }
}

/// Display formatting for the services screen: catalog-driven text assembly
/// on top of the established timeline/parts helpers (nothing new).
enum ServicesFormatters {
    /// "Works at <name>" — services_history_title takes the service name
    /// (runtime key — cannot be a Text literal, same as PartsFormatters).
    static func historyTitle(_ serviceName: String) -> String {
        PartsFormatters.format("services_history_title", serviceName)
    }
}
