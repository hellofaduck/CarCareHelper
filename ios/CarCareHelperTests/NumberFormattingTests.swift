import Testing
import Foundation
@testable import CarCareHelper

/// Number grouping must follow the explicit (or default: app UI language)
/// locale, not the device region — the iOS counterpart of Android's
/// app-locale-driven NumberFormat: an English UI renders "43,730" even on a
/// Russia-region device, a Russian one renders "43 730" (space separator).
@Suite("Number grouping follows the app language")
struct NumberFormattingTests {
    private static let en = Locale(identifier: "en_US")
    private static let ru = Locale(identifier: "ru_RU")

    /// The space-family separator ICU emits for ru grouping: U+00A0
    /// NO-BREAK SPACE on current Apple ICU (older/newer ICU versions use
    /// U+202F NARROW NO-BREAK SPACE) — never the en comma.
    private static func hasRuSpaceGrouping(_ string: String) -> Bool {
        string.contains("43\u{00A0}730") || string.contains("43\u{202F}730")
    }

    @Test("groupedNumber: en groups with commas, ru with a space")
    func groupedNumberFollowsExplicitLocale() {
        let en = PartsFormatters.groupedNumber(43_730, locale: Self.en)
        let ru = PartsFormatters.groupedNumber(43_730, locale: Self.ru)
        #expect(en == "43,730")
        #expect(Self.hasRuSpaceGrouping(ru))
        #expect(!ru.contains(","))
        #expect(en != ru)
    }

    @Test("timeline kilometers keeps the grouped number inside the unit string")
    func timelineKilometersFollowsExplicitLocale() {
        let en = TimelineFormatters.kilometers(43_730, locale: Self.en)
        let ru = TimelineFormatters.kilometers(43_730, locale: Self.ru)
        #expect(en == "43,730 km")
        #expect(ru == "43\u{00A0}730 км" || ru == "43\u{202F}730 км")
    }

    @Test("parts kilometersText groups the number inside the catalog string")
    func partsKilometersTextFollowsExplicitLocale() {
        // The unit text depends on the test host's language — assert the
        // NUMBER part only.
        let en = PartsFormatters.kilometersText(43_730, locale: Self.en)
        let ru = PartsFormatters.kilometersText(43_730, locale: Self.ru)
        #expect(en.contains("43,730"))
        #expect(!en.contains("\u{00A0}"))
        #expect(Self.hasRuSpaceGrouping(ru))
        #expect(!ru.contains(","))
    }

    @Test("cost: en comma vs ru space before the ₽ sign")
    func costFollowsExplicitLocale() {
        let en = TimelineFormatters.cost(43_730, symbol: CurrencyChoice.ruble.symbol, locale: Self.en)
        let ru = TimelineFormatters.cost(43_730, symbol: CurrencyChoice.ruble.symbol, locale: Self.ru)
        #expect(en == "43,730 ₽")
        #expect(ru == "43\u{00A0}730 ₽" || ru == "43\u{202F}730 ₽")
    }

    @Test("cost: the chosen currency's symbol is appended verbatim, grouping unchanged")
    func costAppendsTheSelectedSymbol() {
        #expect(TimelineFormatters.cost(43_730, symbol: CurrencyChoice.eur.symbol, locale: Self.en) == "43,730 €")
        #expect(TimelineFormatters.cost(43_730, symbol: CurrencyChoice.pln.symbol, locale: Self.en) == "43,730 zł")
        let ru = TimelineFormatters.cost(43_730, symbol: CurrencyChoice.usd.symbol, locale: Self.ru)
        #expect(ru.hasSuffix(" $"))
    }

    @Test("AppNumberLocale.current resolves to a locale the app serves")
    func appNumberLocaleIsValid() throws {
        let locale = AppNumberLocale.current
        #expect(!locale.identifier.isEmpty)
        let languageCode = try #require(locale.language.languageCode?.identifier)
        let served = Bundle.main.preferredLocalizations.compactMap {
            Locale.Language(identifier: $0).languageCode?.identifier
        }
        #expect(!served.isEmpty)
        #expect(served.contains(languageCode))
    }
}
