import Testing
@testable import CarCareHelper
import SwiftUI

/// The settings pure mappings (SettingsLogic): ThemeChoice → ColorScheme and
/// LanguageChoice → AppleLanguages overrides, mirroring Android's
/// `ThemeSetting` (settings/ThemeSetting.kt) and `AppLanguage`
/// (settings/AppLanguage.kt) — no view model, no database. The defaults
/// round-trip replays the exact write/remove calls SettingsTabView makes,
/// on a suite-specific store (never .standard), so the test is hermetic.
struct SettingsLogicTests {

    // MARK: - ThemeChoice → ColorScheme (ThemeSetting.kt)

    @Test("the theme choices map onto the forced schemes; system stays nil")
    func themeColorSchemes() {
        #expect(ThemeChoice.system.colorScheme == nil)
        #expect(ThemeChoice.light.colorScheme == .light)
        #expect(ThemeChoice.dark.colorScheme == .dark)
    }

    @Test("an unknown stored theme raw value fails to decode (the read site falls back)")
    func unknownThemeRawValueIsRejected() {
        // SharedPrefsThemeSettingsStore silently falls back to SYSTEM
        // (ThemeSetting.kt:45-49); on iOS the fallback lives where the
        // @AppStorage string is decoded — first the decode must fail.
        #expect(ThemeChoice(rawValue: "sepia") == nil)
        #expect(ThemeChoice(rawValue: "") == nil)
    }

    @Test("the theme raw values round-trip through the @AppStorage string", arguments: zip(
        [ThemeChoice.system, .light, .dark],
        ["system", "light", "dark"],
    ))
    func themeRawValueRoundTrip(choice: ThemeChoice, raw: String) {
        #expect(choice.rawValue == raw)
        #expect(ThemeChoice(rawValue: raw) == choice)
    }

    // MARK: - LanguageChoice → AppleLanguages (AppLanguage.kt)

    @Test("explicit picks carry their language tag; system removes the override")
    func appleLanguagesValues() {
        #expect(LanguageChoice.system.appleLanguagesValue == nil)
        #expect(LanguageChoice.russian.appleLanguagesValue == ["ru"])
        #expect(LanguageChoice.english.appleLanguagesValue == ["en"])
    }

    @Test("the language raw values round-trip", arguments: zip(
        [LanguageChoice.system, .russian, .english],
        ["system", "russian", "english"],
    ))
    func languageRawValueRoundTrip(choice: LanguageChoice, raw: String) {
        #expect(choice.rawValue == raw)
        #expect(LanguageChoice(rawValue: raw) == choice)
    }

    @Test("an AppleLanguages first tag reads back; unknown or nil means system")
    func appleLanguageTagDecoding() {
        #expect(LanguageChoice(appleLanguageTag: "ru") == .russian)
        #expect(LanguageChoice(appleLanguageTag: "en") == .english)
        // A device set to German (or a stripped override) reads as system —
        // toAppLanguage's else branch (AppLanguage.kt:32).
        #expect(LanguageChoice(appleLanguageTag: "de") == .system)
        #expect(LanguageChoice(appleLanguageTag: nil) == .system)
    }

    // MARK: - LanguageChoice.resolving — overrides written outside the process

    // The reads feed `storedLanguageChoice` (SettingsTabView): the app's own
    // persistent domain, the effective AppleLanguages list, and the
    // device-global list (CFPreferences kCFPreferencesAnyApplication). Pure
    // inputs only — no UserDefaults touched, hermetic by construction.

    @Test(
        "an effective list equal to the device-global list is the device language, not a pick",
        arguments: zip(
            [
                ["en-RU", "ru-RU"], // this simulator's device languages
                ["en"], // a plain-English device
                ["ru", "en"], // a Russian-primary device
            ],
            [
                ["en-RU", "ru-RU"],
                ["en"],
                ["ru", "en"],
            ],
        ),
    )
    func effectiveEqualGlobalIsSystem(effective: [String]?, global: [String]?) {
        #expect(
            LanguageChoice.resolving(
                appDomainTags: nil,
                effectiveTags: effective,
                globalTags: global,
            ) == .system,
        )
    }

    @Test(
        "a differing effective list with a readable global domain is an external override",
        arguments: [
            // The iOS Settings → app → Language shape: the system page writes
            // the pick where the app domain shows nothing, and the effective
            // list diverges from the device languages.
            (effective: ["en"], global: ["en-RU", "ru-RU"], expected: LanguageChoice.english),
            (effective: ["ru"], global: ["en-RU", "ru-RU"], expected: LanguageChoice.russian),
            (effective: ["ru"], global: ["en"], expected: LanguageChoice.russian),
            (effective: ["en"], global: ["ru", "en"], expected: LanguageChoice.english),
        ],
    )
    func externalOverrideDecodesAsPick(
        effective: [String]?,
        global: [String]?,
        expected: LanguageChoice,
    ) {
        #expect(
            LanguageChoice.resolving(
                appDomainTags: nil,
                effectiveTags: effective,
                globalTags: global,
            ) == expected,
        )
    }

    @Test(
        "a regional effective first tag is not a pick even with a differing global",
        arguments: [["en-RU"], ["en-RU", "ru-RU"]],
    )
    func regionalEffectiveTagIsSystem(effective: [String]?) {
        #expect(
            LanguageChoice.resolving(
                appDomainTags: nil,
                effectiveTags: effective,
                globalTags: ["en-RU", "ru-RU"],
            ) == .system,
        )
    }

    @Test(
        "an unreadable (nil) global domain falls back to the app-domain result, else system",
        arguments: [
            // The app-domain override still decodes…
            (appDomain: ["ru"], effective: ["ru"], expected: LanguageChoice.russian),
            (appDomain: ["en"], effective: nil, expected: LanguageChoice.english),
            // …but without it the effective list cannot be proven to be an
            // override, so a device language is never mis-marked as a pick.
            (appDomain: nil, effective: ["en"], expected: LanguageChoice.system),
            (appDomain: nil, effective: nil, expected: LanguageChoice.system),
        ],
    )
    func nilGlobalFallsBackToAppDomain(
        appDomain: [String]?,
        effective: [String]?,
        expected: LanguageChoice,
    ) {
        #expect(
            LanguageChoice.resolving(
                appDomainTags: appDomain,
                effectiveTags: effective,
                globalTags: nil,
            ) == expected,
        )
    }

    @Test("nil everywhere reads as system")
    func nilEverywhereIsSystem() {
        #expect(
            LanguageChoice.resolving(
                appDomainTags: nil,
                effectiveTags: nil,
                globalTags: nil,
            ) == .system,
        )
    }

    @Test(
        "the app's own persistent-domain override wins without disambiguation",
        arguments: [
            // The applyLanguage write path lands in the app domain and decodes
            // directly — even when the pick matches the device languages (the
            // runtime language is identical either way, and the stored
            // override is the honest thing to show).
            (
                appDomain: ["en"],
                effective: ["en"],
                global: ["en"],
                expected: LanguageChoice.english,
            ),
            (
                appDomain: ["ru"],
                effective: ["ru"],
                global: ["en-RU", "ru-RU"],
                expected: LanguageChoice.russian,
            ),
        ],
    )
    func appDomainOverrideDecodesDirectly(
        appDomain: [String]?,
        effective: [String]?,
        global: [String]?,
        expected: LanguageChoice,
    ) {
        #expect(
            LanguageChoice.resolving(
                appDomainTags: appDomain,
                effectiveTags: effective,
                globalTags: global,
            ) == expected,
        )
    }

    // MARK: - The fall-through premise resolving's contract stands on

    @Test("an empty domain's AppleLanguages read falls through to the device-global list")
    func appleLanguagesFallsThroughToGlobalDomain() throws {
        // Hermetic: a transient suite domain, removed afterwards — the same
        // pattern as the round-trip test below. Asserts EQUALITY with the
        // global domain, never its content: the device languages are the
        // device's call.
        let suite = "SettingsLogicTests.\(UUID().uuidString)"
        let defaults = try #require(UserDefaults(suiteName: suite))
        defer { UserDefaults().removePersistentDomain(forName: suite) }

        let globalTags = CFPreferencesCopyAppValue(
            LanguageChoice.appleLanguagesKey as CFString,
            kCFPreferencesAnyApplication,
        ) as? [String]

        // No override anywhere: the suite read shows the device languages…
        let effective = defaults.stringArray(forKey: LanguageChoice.appleLanguagesKey)
        #expect(effective == globalTags)
        // …and LanguageChoice.resolving reads exactly that shape as System.
        #expect(
            LanguageChoice.resolving(
                appDomainTags: defaults.persistentDomain(forName: suite)?[
                    LanguageChoice.appleLanguagesKey,
                ] as? [String],
                effectiveTags: effective,
                globalTags: globalTags,
            ) == .system,
        )

        // An override shadows the fall-through…
        defaults.set(["en"], forKey: LanguageChoice.appleLanguagesKey)
        #expect(defaults.stringArray(forKey: LanguageChoice.appleLanguagesKey) == ["en"])

        // …and removing it reveals the device languages again.
        defaults.removeObject(forKey: LanguageChoice.appleLanguagesKey)
        #expect(defaults.stringArray(forKey: LanguageChoice.appleLanguagesKey) == globalTags)
    }

    // MARK: - AppleLanguages write/remove round-trip (the view's exact calls)

    @Test("an explicit pick writes the tag array; system removes it again")
    func appleLanguagesUserDefaultsRoundTrip() throws {
        // Suite-specific store: hermetic against the device's real defaults
        // and against parallel tests (the round-trip replays
        // SettingsTabView.applyLanguage verbatim).
        let suite = "SettingsLogicTests.\(UUID().uuidString)"
        let defaults = try #require(UserDefaults(suiteName: suite))
        defer { UserDefaults().removePersistentDomain(forName: suite) }

        // An explicit pick lands as the tag array and reads back as the pick…
        let english = try #require(LanguageChoice.english.appleLanguagesValue)
        defaults.set(english, forKey: LanguageChoice.appleLanguagesKey)
        #expect(defaults.stringArray(forKey: LanguageChoice.appleLanguagesKey) == ["en"])
        #expect(
            LanguageChoice(
                appleLanguageTag: defaults.stringArray(forKey: LanguageChoice.appleLanguagesKey)?.first,
            ) == .english,
        )

        // …a later pick replaces the override whole…
        let russian = try #require(LanguageChoice.russian.appleLanguagesValue)
        defaults.set(russian, forKey: LanguageChoice.appleLanguagesKey)
        #expect(defaults.stringArray(forKey: LanguageChoice.appleLanguagesKey) == ["ru"])

        // …and system runs the removeObject path: the override leaves the
        // suite's own domain whole (asserted on the domain dict — a raw read
        // now falls through to the DEVICE's global AppleLanguages, which is
        // machine-dependent: on this simulator it is ["en-RU", "ru-RU"]).
        // Whether the revealed device languages decode as system is the
        // device's call, not this test's.
        defaults.removeObject(forKey: LanguageChoice.appleLanguagesKey)
        let stored = defaults.persistentDomain(forName: suite)?[
            LanguageChoice.appleLanguagesKey,
        ] as? [String]
        #expect(stored == nil)
    }

    // MARK: - CurrencyChoice → cost symbol (CurrencySetting.kt)

    @Test("rubles are the default choice, and the picker lists RUB first")
    func rubleIsDefaultAndFirst() {
        #expect(CurrencyChoice.defaultValue == .ruble)
        #expect(CurrencyChoice.allCases.first == .ruble)
        #expect(CurrencyChoice.allCases.count == 9)
    }

    @Test(
        "every choice carries its ISO code and symbol (invariant data, no catalog)",
        arguments: [
            (CurrencyChoice.ruble, "RUB", "₽"),
            (CurrencyChoice.usd, "USD", "$"),
            (CurrencyChoice.eur, "EUR", "€"),
            (CurrencyChoice.kzt, "KZT", "₸"),
            (CurrencyChoice.uah, "UAH", "₴"),
            (CurrencyChoice.gbp, "GBP", "£"),
            (CurrencyChoice.`try`, "TRY", "₺"),
            (CurrencyChoice.pln, "PLN", "zł"),
            (CurrencyChoice.cny, "CNY", "¥"),
        ],
    )
    func codeAndSymbolMap(choice: CurrencyChoice, code: String, symbol: String) {
        #expect(choice.rawValue == code)
        #expect(choice.symbol == symbol)
        #expect(choice.pickerLabel == "\(code) \(symbol)")
    }

    @Test("the currency raw values round-trip through the @AppStorage string")
    func currencyRawValueRoundTrip() {
        for choice in CurrencyChoice.allCases {
            #expect(CurrencyChoice(rawValue: choice.rawValue) == choice)
        }
        // Android SharedPrefsCurrencySettingsStore falls back on unknown
        // codes; on iOS the decode must fail so `stored` can fall back.
        #expect(CurrencyChoice(rawValue: "XXX") == nil)
        #expect(CurrencyChoice(rawValue: "") == nil)
    }

    @Test("stored: an unknown or absent code falls back to the default, a known one decodes")
    func storedReadsAndFallsBack() {
        // Hermetic against parallel suites: save and restore whatever the
        // standard store carried before the test touched the key.
        let previous = UserDefaults.standard.string(forKey: CurrencyChoice.storageKey)
        defer {
            if let previous {
                UserDefaults.standard.set(previous, forKey: CurrencyChoice.storageKey)
            } else {
                UserDefaults.standard.removeObject(forKey: CurrencyChoice.storageKey)
            }
        }

        UserDefaults.standard.set("XXX", forKey: CurrencyChoice.storageKey)
        #expect(CurrencyChoice.stored == CurrencyChoice.defaultValue)

        UserDefaults.standard.set("EUR", forKey: CurrencyChoice.storageKey)
        #expect(CurrencyChoice.stored == .eur)

        UserDefaults.standard.removeObject(forKey: CurrencyChoice.storageKey)
        #expect(CurrencyChoice.stored == .ruble)
    }
}
