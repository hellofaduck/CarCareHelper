import SwiftUI

/// Top-level tabs, mirroring the Android shell (TopLevelRoute.kt).
/// Labels resolve from Localizable.xcstrings by key — the same keys the
/// Android bottom bar uses (tab_*), so the strings-parity test keeps both
/// platforms honest.
enum Tab: String, CaseIterable, Identifiable {
    case timeline, parts, plan, services, settings

    var id: String { rawValue }

    var titleKey: LocalizedStringKey {
        switch self {
        case .timeline: return "tab_timeline"
        case .parts: return "tab_parts"
        case .plan: return "tab_plan"
        case .services: return "tab_services"
        case .settings: return "tab_settings"
        }
    }

    var systemImage: String {
        switch self {
        case .timeline: return "clock.arrow.circlepath"
        case .parts: return "wrench.and.screwdriver"
        case .plan: return "calendar"
        case .services: return "list.clipboard"
        case .settings: return "gearshape"
        }
    }
}

struct RootView: View {
    @Environment(AppDependencies.self) private var dependencies
    /// The shared vehicle selection, handed through the tab constructions —
    /// the tabs' @State models are built in their inits, where @Environment
    /// is unavailable, so the store travels as an explicit parameter.
    @Environment(VehicleSelectionStore.self) private var selection

    var body: some View {
        TabView {
            ForEach(Tab.allCases) { tab in
                tabContent(tab)
                    .tabItem { Label(tab.titleKey, systemImage: tab.systemImage) }
            }
        }
    }

    @ViewBuilder
    private func tabContent(_ tab: Tab) -> some View {
        // All five tabs are live (phase 4 done): the switch stays exhaustive
        // — no default fallthrough, a new tab fails to compile until wired.
        switch tab {
        case .timeline: TimelineTabView(dependencies: dependencies, selection: selection)
        case .parts: PartsTabView(dependencies: dependencies, selection: selection)
        case .plan: PlanTabView(dependencies: dependencies, selection: selection)
        case .services: ServicesTabView(dependencies: dependencies)
        case .settings: SettingsTabView(selection: selection)
        }
    }
}

#Preview {
    RootView()
        .environment(AppDependencies())
        .environment(VehicleSelectionStore())
}
