import SwiftUI

/// The user's app-theme preference: follow the system, or force light/dark —
/// the Swift mirror of Android's `ThemeSetting` (settings/ThemeSetting.kt).
/// Raw values are the @AppStorage strings; CarCareHelperApp (the scheme
/// applier) and SettingsTabView (the writer) share `storageKey`, so the two
/// read sites cannot drift apart. Pure mapping file-level enum (like
/// `ServicesLogic`): no UserDefaults access here — the views own storage via
/// @AppStorage, keeping the mapping trivially testable.
enum ThemeChoice: String {
    /// The @AppStorage key both ends use: SettingsTabView writes it,
    /// CarCareHelperApp applies it to the app root.
    static let storageKey = "theme_choice"

    case system
    case light
    case dark

    /// The scheme forced on the app root; nil leaves iOS following the
    /// system — the `.system` case (Android's MainActivity wrapper does the
    /// same via its theme wrapper, ThemeSetting.kt:18-28).
    var colorScheme: ColorScheme? {
        switch self {
        case .system: return nil
        case .light: return .light
        case .dark: return .dark
        }
    }
}

/// The user's app-language preference: follow the system, or force
/// Russian/English — the Swift mirror of Android's `AppLanguage`
/// (settings/AppLanguage.kt). The choice persists as the `AppleLanguages`
/// user-default (["ru"]/["en"], absent = system) and, unlike Android where
/// appcompat recreates the activities live (AppLanguage.kt:6-9), iOS applies
/// it on the NEXT launch only — hence the Settings card's restart hint.
enum LanguageChoice: String {
    /// The user-default key Apple reads the app language from at launch.
    /// Written by SettingsTabView; the key's semantics belong to iOS itself.
    static let appleLanguagesKey = "AppleLanguages"

    case system
    case russian
    case english

    /// The [AppleLanguages] value this choice stands for; nil means "remove
    /// the override" — the empty locale list of Android's
    /// `AppLanguage.toLocaleList` (AppLanguage.kt:17-22).
    var appleLanguagesValue: [String]? {
        switch self {
        case .system: return nil
        case .russian: return ["ru"]
        case .english: return ["en"]
        }
    }

    /// The choice standing for an [AppleLanguages] first tag; any unknown or
    /// missing tag means "follow the system" — the mirror of
    /// `LocaleListCompat.toAppLanguage` (AppLanguage.kt:28-33).
    init(appleLanguageTag: String?) {
        self = switch appleLanguageTag {
        case "ru": .russian
        case "en": .english
        default: .system
        }
    }

    /// The choice for the language the app actually RUNS, reconstructed from
    /// the three reads SettingsTabView can make in-process (the pure half of
    /// `storedLanguageChoice`, so the disambiguation is unit-testable):
    ///
    /// - `appDomainTags` — the app's OWN persistent domain
    ///   (`persistentDomain(forName: bundleId)`): what this app wrote, no
    ///   fall-through. The mirror of appcompat's `currentLocales`.
    /// - `effectiveTags` — `stringArray(forKey: "AppleLanguages")`: the
    ///   EFFECTIVE list, the app-domain override when present, else falling
    ///   through to the device-global list.
    /// - `globalTags` — the device-global list the fall-through comes from,
    ///   read via `CFPreferencesCopyAppValue(_, kCFPreferencesAnyApplication)`
    ///   (the `.GlobalPreferences` persistentDomain read is nil in-process);
    ///   nil when the global domain is unavailable.
    ///
    /// An override written OUTSIDE the app process — iOS Settings → app →
    /// Language, the system per-app language page — never surfaces in
    /// `appDomainTags` in-process, while `effectiveTags` still carries it.
    /// An effective list EQUAL to the global one is the device languages
    /// (plain fall-through) and reads as System, no matter what it contains;
    /// a differing effective list with a READABLE global domain is an
    /// override and decodes via `init(appleLanguageTag:)`. When the global
    /// domain cannot be read the effective list cannot be proven to be an
    /// override, so the app-domain result stands, else System — a device
    /// language is never mis-marked as an explicit pick.
    static func resolving(
        appDomainTags: [String]?,
        effectiveTags: [String]?,
        globalTags: [String]?,
    ) -> LanguageChoice {
        // The app's own plist is the strongest signal — the write path
        // (applyLanguage) lands here and needs no disambiguation.
        if let tags = appDomainTags {
            return LanguageChoice(appleLanguageTag: tags.first)
        }
        // No app-domain override: without the global list the effective
        // list is indistinguishable from the device languages.
        guard let global = globalTags else { return .system }
        // Equal lists are the device languages falling through.
        guard effectiveTags != global else { return .system }
        // A differing effective list proves an external override.
        return LanguageChoice(appleLanguageTag: effectiveTags?.first)
    }
}

/// The @AppStorage keys of the two timeline feed preferences and their ship
/// defaults — the Swift counterpart of Android's
/// `SharedPrefsTimelineSettingsStore` (settings/TimelineSettingsStore.kt).
/// SettingsTabView writes, TimelineTabView reads; both wrap the SAME key in
/// @AppStorage, so a flip on the Settings tab re-renders the feed live. The
/// defaults mirror the Android store exactly: an absent key means the
/// odometer rows are SHOWN and the filters are HIDDEN.
enum TimelineSettingsKeys {
    /// «Show odometer changes» — standalone odometer readings keep their own
    /// feed rows.
    static let showOdometerChanges = "timeline_show_odometer_changes"

    /// «Show timeline filters» — the year / work-type pickers under the
    /// mileage hero.
    static let showTimelineFilters = "timeline_show_timeline_filters"

    /// Android `DEFAULT_SHOW_ODOMETER = true` (TimelineSettingsStore.kt:63).
    static let defaultShowOdometerChanges = true

    /// Android `DEFAULT_SHOW_FILTERS = false` (TimelineSettingsStore.kt:65).
    static let defaultShowTimelineFilters = false
}

/// The currency whose symbol cost displays render — the Swift mirror of
/// Android's `CurrencySetting` (settings/CurrencySetting.kt). DISPLAY ONLY:
/// stored amounts are the plain Int64s the user typed, and a pick never
/// converts or rewrites them; the rendered symbol is the whole change (the
/// app is local-only — no rates, no network, ever). Raw values are the ISO
/// codes persisted under `storageKey`; codes and symbols are invariant data
/// (like the language endonyms), so no catalog strings participate. Pure
/// mapping enum (like `ThemeChoice`): no UserDefaults access in the members —
/// the one storage read is the explicit `stored` helper, and the views own
/// their live updates via @AppStorage on the same key.
enum CurrencyChoice: String, CaseIterable {
    /// The @AppStorage key both ends use: SettingsTabView writes it, the cost
    /// displays read it — same pattern as ThemeChoice.storageKey. The value
    /// matches Android's SharedPreferences key.
    static let storageKey = "currency_code"

    /// What ships and what an absent or unknown stored code falls back to —
    /// existing users see zero change (Android `CurrencySetting.DEFAULT`).
    static let defaultValue: CurrencyChoice = .ruble

    case ruble = "RUB"
    case usd = "USD"
    case eur = "EUR"
    case kzt = "KZT"
    case uah = "UAH"
    case gbp = "GBP"
    case `try` = "TRY"
    case pln = "PLN"
    case cny = "CNY"

    /// The symbol rendered next to costs (Android `CurrencySetting.symbol`).
    var symbol: String {
        switch self {
        case .ruble: return "₽"
        case .usd: return "$"
        case .eur: return "€"
        case .kzt: return "₸"
        case .uah: return "₴"
        case .gbp: return "£"
        case .try: return "₺"
        case .pln: return "zł"
        case .cny: return "¥"
        }
    }

    /// "RUB ₽" — the picker and summary label; invariant data, verbatim text.
    var pickerLabel: String {
        "\(rawValue) \(symbol)"
    }

    /// The choice currently stored in `UserDefaults.standard`, falling back to
    /// [defaultValue] for an absent or unknown code (the mirror of
    /// `SharedPrefsCurrencySettingsStore.readCurrency`). Formatters call this
    /// at body-evaluation time; the re-render trigger is each view's own
    /// @AppStorage on [storageKey].
    static var stored: CurrencyChoice {
        guard let raw = UserDefaults.standard.string(forKey: storageKey) else {
            return defaultValue
        }
        return CurrencyChoice(rawValue: raw) ?? defaultValue
    }
}
