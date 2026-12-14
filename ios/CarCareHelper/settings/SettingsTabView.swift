import SwiftUI

/// The Settings tab: the app-scoped cards — Appearance (theme picker),
/// Language (picker + restart hint), Timeline (the two feed toggles),
/// Currency (the cost-display symbol picker), Backup (v1: manual database
/// export through the system file exporter) and Data (legacy import: CSV +
/// MyCar JSON from user-picked local files) — the iOS counterpart of
/// Android's SettingsScreen. The tab reads the manual DI container from the
/// environment; the app-wide state (the theme, the timeline toggles, the
/// currency) still rides @AppStorage.
struct SettingsTabView: View {
    /// Manual DI container (injected at the root by RootView); handed to the
    /// import section, whose pipelines write through its repositories.
    @Environment(AppDependencies.self) private var dependencies
    /// The theme pick persists as the raw string of ThemeChoice;
    /// CarCareHelperApp reads the same key and applies .preferredColorScheme,
    /// so the scheme flips live — the ThemeSettingsStore loop (ThemeSetting.kt).
    @AppStorage(ThemeChoice.storageKey) private var themeChoice: ThemeChoice = .system

    /// The two timeline feed toggles (TimelineSettingsKeys): the Timeline tab
    /// wraps the same keys, so a flip here re-renders the feed live — the
    /// TimelineSettingsStore loop (TimelineSettingsStore.kt).
    @AppStorage(TimelineSettingsKeys.showOdometerChanges) private var showOdometerChanges =
        TimelineSettingsKeys.defaultShowOdometerChanges
    @AppStorage(TimelineSettingsKeys.showTimelineFilters) private var showTimelineFilters =
        TimelineSettingsKeys.defaultShowTimelineFilters

    /// The cost-display currency (CurrencyChoice.storageKey): the Timeline
    /// and stats screens wrap the same key, so a pick re-renders their costs
    /// live — the CurrencySettingsStore loop (CurrencySetting.kt).
    @AppStorage(CurrencyChoice.storageKey) private var currencyChoice = CurrencyChoice.defaultValue

    /// The language shown as selected. The persisted truth is the
    /// AppleLanguages user-default, read back per launch in init — this
    /// property only drives the picker and the onChange writer.
    @State private var languageChoice: LanguageChoice = .system

    /// True right after a language pick: the one-button restart hint
    /// (settings_language_restart_hint). iOS has no live in-app switch —
    /// AppleLanguages applies on the next launch only.
    @State private var showRestartHint = false

    /// The shared vehicle-selection store (VehicleSelectionStore), handed in
    /// by RootView and plumbed through to the import section's view model —
    /// the CSV import target resolves through it. Plumbing only.
    private let selection: VehicleSelectionStore

    init(selection: VehicleSelectionStore) {
        self.selection = selection
        // Read the language the app actually runs back: a plain
        // `standard.stringArray` would fall through to the device-wide
        // AppleLanguages and mark the device language as an in-app pick,
        // while the app-domain read alone misses overrides written outside
        // the process — LanguageChoice.resolving disambiguates the two.
        _languageChoice = State(initialValue: Self.storedLanguageChoice())
    }

    var body: some View {
        NavigationStack {
            Form {
                appearanceSection
                languageSection
                timelineSection
                currencySection
                // Android's SettingsScreen stacks Import right after Backup
                // (before Appearance); iOS keeps that pairing — Backup then
                // Data — after Timeline per the port's fixed order.
                BackupSection(dependencies: dependencies)
                // The container identity keys the import section: the backup
                // flow swaps the environment's AppDependencies (close → copy
                // → rebuild, see AppDependencies), but a section's @State
                // view model survives plain re-renders and would keep the
                // CLOSED container in its importers forever. Re-identifying
                // on the container recreates the section (and its model)
                // against the fresh one. BackupSection needs no such key —
                // its model takes the container per invocation.
                ImportSection(dependencies: dependencies, selection: selection)
                    .id(dependencies)
            }
            // Android TopAppBar key (SettingsScreen.kt:185, R.string.settings_title).
            .navigationTitle(Text("settings_title"))
            .onChange(of: languageChoice) { _, newValue in
                applyLanguage(newValue)
            }
            .alert("language_section_title", isPresented: $showRestartHint) {
                // No custom actions: SwiftUI supplies the system-localized OK.
            } message: {
                Text("settings_language_restart_hint")
            }
        }
    }

    // MARK: - Sections

    private var appearanceSection: some View {
        Section {
            Picker("appearance_section_title", selection: $themeChoice) {
                Text("theme_option_system").tag(ThemeChoice.system)
                Text("theme_option_light").tag(ThemeChoice.light)
                Text("theme_option_dark").tag(ThemeChoice.dark)
            }
        } header: {
            Text("appearance_section_title")
        }
    }

    private var languageSection: some View {
        Section {
            Picker("language_section_title", selection: $languageChoice) {
                // Language options keep their endonyms (Русский/English);
                // only the System option translates — LanguageSection.kt:62-68.
                Text("language_option_system").tag(LanguageChoice.system)
                Text("language_option_russian").tag(LanguageChoice.russian)
                Text("language_option_english").tag(LanguageChoice.english)
            }
        } header: {
            Text("language_section_title")
        }
    }

    /// The Timeline card, placed after Language exactly where Android puts it
    /// (SettingsScreen.kt:254-263: appearance, language, timeline). The two
    /// switches mirror TimelineSection.kt: «show odometer changes» (on by
    /// default) and «show timeline filters» (off by default). The header key
    /// is Android's own — TimelineSection.kt renders R.string.timeline_title.
    private var timelineSection: some View {
        Section {
            Toggle("settings_show_odometer_changes", isOn: $showOdometerChanges)
            Toggle("settings_show_timeline_filters", isOn: $showTimelineFilters)
        } header: {
            Text("timeline_title")
        }
    }

    /// The Currency card right after the Timeline card, where Android stacks
    /// CurrencySection (SettingsScreen.kt:348-355). Display-only: the picker
    /// changes the SYMBOL of stored costs, never the amounts — the footer
    /// states it. The options render their invariant "code symbol" pairs
    /// (CurrencyChoice.pickerLabel — no catalog strings, like the language
    /// endonyms' non-System options).
    private var currencySection: some View {
        Section {
            Picker("settings_currency", selection: $currencyChoice) {
                ForEach(CurrencyChoice.allCases, id: \.self) { choice in
                    Text(verbatim: choice.pickerLabel).tag(choice)
                }
            }
        } header: {
            Text("settings_currency")
        } footer: {
            Text("settings_currency_summary")
        }
    }

    // MARK: - Language persistence

    /// Persists [choice] as the AppleLanguages override — ["ru"]/["en"] for
    /// explicit picks, removeObject for system (reveals the device languages
    /// again, the empty-locale-list case of AppLanguage.toLocaleList) — and
    /// pops the restart hint. The key applies on the NEXT launch only; the
    /// Android card flips live instead (LanguageSection.kt:24-31), so the
    /// hint is the honest iOS counterpart of that instant recreation.
    private func applyLanguage(_ choice: LanguageChoice) {
        if let value = choice.appleLanguagesValue {
            UserDefaults.standard.set(value, forKey: LanguageChoice.appleLanguagesKey)
        } else {
            UserDefaults.standard.removeObject(forKey: LanguageChoice.appleLanguagesKey)
        }
        showRestartHint = true
    }

    /// The language the app actually RUNS, reconstructed from the three
    /// in-process reads `LanguageChoice.resolving` consumes (the
    /// disambiguation contract lives there; this is the real-I/O half). The
    /// app-domain read alone misses overrides written outside this process —
    /// iOS Settings → app → Language — so the effective list is compared
    /// against the device-global one to tell such overrides from the plain
    /// device-language fall-through. Android reads appcompat's per-app
    /// locales for the same reason (LanguageSettingsController.kt:18).
    private static func storedLanguageChoice() -> LanguageChoice {
        let standard = UserDefaults.standard
        // The app's own plist — what this app wrote, no fall-through.
        let appDomainTags = standard.persistentDomain(
            forName: Bundle.main.bundleIdentifier ?? "",
        )?[LanguageChoice.appleLanguagesKey] as? [String]
        // The effective list: the app-domain override when present, else the
        // device-global list.
        let effectiveTags = standard.stringArray(forKey: LanguageChoice.appleLanguagesKey)
        // The device-global list the fall-through comes from — read through
        // CFPreferences (`kCFPreferencesAnyApplication`): the
        // `.GlobalPreferences` persistentDomain read is nil in-process
        // (measured on the iOS 27.2 simulator), while the CF read serves the
        // real global list. nil keeps System — see LanguageChoice.resolving.
        let globalTags = CFPreferencesCopyAppValue(
            LanguageChoice.appleLanguagesKey as CFString,
            kCFPreferencesAnyApplication,
        ) as? [String]
        return LanguageChoice.resolving(
            appDomainTags: appDomainTags,
            effectiveTags: effectiveTags,
            globalTags: globalTags,
        )
    }
}
