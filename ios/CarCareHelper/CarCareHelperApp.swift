import SwiftUI

@main
struct CarCareHelperApp: App {
    /// Manual DI container (the repo convention — no DI framework); the real
    /// database/repositories land here in phase 4.
    @State private var dependencies = AppDependencies()

    /// The ONE shared vehicle-selection store (VehicleSelectionStore): every
    /// tab's switcher and the CSV import target read and write it. Kept
    /// INDEPENDENT of AppDependencies on purpose — the backup/restore
    /// hand-off below swaps this whole container (the @State successor
    /// install), while the selection must SURVIVE that swap: the store stays,
    /// and each tab's first vehicles emission on the fresh container
    /// re-resolves the stored id, healing a stale one to the first vehicle
    /// (Android's staleness rule, resolveSelection).
    @State private var selection = VehicleSelectionStore()

    /// The app theme, as chosen on the Settings tab: the same @AppStorage key
    /// that view writes, applied at the root — system → nil leaves iOS in
    /// charge (the ThemeSettingsStore + MainActivity loop of Android).
    @AppStorage(ThemeChoice.storageKey) private var themeChoice: ThemeChoice = .system

    var body: some Scene {
        WindowGroup {
            RootView()
                .environment(dependencies)
                .environment(selection)
                // Backup/restore hand-off: the Settings flow closed this
                // container's database (clean WAL checkpoint) and prepared a
                // rebuilt container in `successor` (AppDependencies.swap
                // seam). Installing it swaps this @State — the environment
                // re-fills app-wide, and every tab's view models resolve
                // against the fresh database on next access. Safe only
                // because the swap is triggered from Settings: the other
                // tabs are off-screen (their onDisappear already stopped
                // every Flow subscription) and their tab content is torn
                // down, so they re-resolve the environment when reopened.
                // The identity Equatable on AppDependencies exists for this
                // comparison; the nil-guard also stops the echo of the
                // fresh container's (nil) successor from re-swapping.
                .onChange(of: dependencies.successor) { _, successor in
                    guard let successor else { return }
                    dependencies = successor
                }
                .preferredColorScheme(themeChoice.colorScheme)
        }
    }
}
