import Foundation

/// Locale for number formatting whose LANGUAGE mirrors the app's active UI
/// localization — the AppleLanguages preference the system/per-app language
/// setting drives — instead of the raw device locale. Mirrors Android, where
/// `NumberFormat` follows the app locale: an English UI groups "43,730" with
/// commas even when the device sits on a Russia region (which would render
/// "43 730").
///
/// The device REGION is deliberately NOT carried over: on Apple ICU the
/// grouping separator is resolved from the locale's region whenever one is
/// present (`en_RU` formats "43 730", `ru_US` formats "43,730"), so copying
/// the region would keep the exact parity break this helper exists to fix.
/// A bare-language locale ("en", "ru") groups per the language's own
/// conventions; the measurement formatters that consume it request the unit
/// `.asProvided`, so "km"/"км" spelling stays correct without a region.
enum AppNumberLocale {
    /// Locale matching the app's UI language; `Locale.autoupdatingCurrent`
    /// when the bundle carries no known localization (device behavior).
    static var current: Locale {
        // The active UI localization, already matched against the user's
        // language preferences by the system (e.g. "en", "ru").
        guard
            let localization = Bundle.main.preferredLocalizations.first,
            let languageCode = Locale.Language(identifier: localization)
                .languageCode?.identifier,
            languageCode != "und"
        else { return .autoupdatingCurrent }
        return Locale(identifier: localization)
    }
}
