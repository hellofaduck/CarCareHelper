import Testing
@testable import CarCareHelper
import Shared

/// The pure services assembly (ServicesLogic): the work-history matcher
/// mirroring Android's `worksForService` (ui/services/ServiceWork.kt) and the
/// maps hand-off target mirroring `mapsTargetUri` (ui/services/ServiceMaps.kt,
/// re-encoded for iOS as an Apple Maps query) — no view model, no database.
struct ServicesLogicTests {

    // MARK: - Fixtures

    private func operation(
        id: Int64,
        epochDay: Int64,
        title: String = "Work",
        odometerKm: Int32? = nil,
        place: String? = nil,
    ) -> OperationEntity {
        OperationEntity(
            id: id,
            vehicleId: 1,
            epochDay: epochDay,
            odometerKm: odometerKm.map { KotlinInt(int: $0) },
            category: .maintenance,
            title: title,
            details: nil,
            partsCost: nil,
            laborCost: nil,
            totalCost: nil,
            place: place,
            comment: nil,
            isMaintenance: false,
        )
    }

    // MARK: - worksForService: the place matcher (ServiceWork.kt:23-39)

    @Test("an operation whose place equals the service name matches exactly")
    func exactMatch() {
        let operations = [operation(id: 1, epochDay: 20_000, place: "Автосервис на Садовой")]
        let works = ServicesLogic.worksForService(
            operations: operations,
            serviceName: "Автосервис на Садовой",
        )
        #expect(works.count == 1)
        #expect(works[0].title == "Work")
    }

    @Test("a different case on either side still matches")
    func caseInsensitiveMatch() {
        let operations = [
            operation(id: 1, epochDay: 20_000, title: "Matched", place: "автосервис на садовой"),
            operation(id: 2, epochDay: 20_001, title: "Elsewhere", place: "ДРУГОЕ МЕСТО"),
        ]
        let works = ServicesLogic.worksForService(
            operations: operations,
            serviceName: "АВТОСЕРВИС НА САДОВОЙ",
        )
        #expect(works.count == 1)
        #expect(works[0].title == "Matched")
    }

    @Test("whitespace on both sides is trimmed before the match")
    func whitespaceOnBothSidesStillMatches() {
        let operations = [operation(id: 1, epochDay: 20_000, place: "  автосервис  ")]
        let works = ServicesLogic.worksForService(
            operations: operations,
            serviceName: "   АвтоСервис   ",
        )
        #expect(works.count == 1)
    }

    @Test("an empty or blank service name matches nothing")
    func emptyServiceNameMatchesNothing() {
        let operations = [operation(id: 1, epochDay: 20_000, place: "Автосервис")]
        #expect(ServicesLogic.worksForService(operations: operations, serviceName: "").isEmpty)
        #expect(ServicesLogic.worksForService(operations: operations, serviceName: "   ").isEmpty)
    }

    @Test("nil, blank and non-matching places are excluded")
    func unmatchedPlacesAreExcluded() {
        let operations = [
            operation(id: 1, epochDay: 20_002, place: nil),
            operation(id: 2, epochDay: 20_001, place: "   "),
            operation(id: 3, epochDay: 20_000, place: "Другой сервис"),
        ]
        let works = ServicesLogic.worksForService(
            operations: operations,
            serviceName: "Автосервис",
        )
        #expect(works.isEmpty)
    }

    @Test("the works come newest first, same-day rows keep the input order")
    func newestFirstOrdering() {
        // Fed in shuffled (oldest first) order on purpose.
        let operations = [
            operation(id: 1, epochDay: 19_900, title: "Old", place: "Автосервис"),
            operation(id: 2, epochDay: 20_100, title: "New", place: "Автосервис"),
            operation(id: 3, epochDay: 20_100, title: "New too", place: "Автосервис"),
            operation(id: 4, epochDay: 20_000, title: "Middle", place: "Автосервис"),
        ]
        let works = ServicesLogic.worksForService(
            operations: operations,
            serviceName: "Автосервис",
        )
        // Kotlin's `sortedByDescending` is stable: same-day operations keep
        // the repository (input) order — the tie-break mirrors that.
        #expect(works.map(\.title) == ["New", "New too", "Middle", "Old"])
        #expect(works.map(\.epochDay) == [20_100, 20_100, 20_000, 19_900])
    }

    @Test("a missing odometer stays nil in the row, a present one round-trips")
    func odometerRoundTrip() {
        let operations = [
            operation(id: 1, epochDay: 20_000, odometerKm: 120_000, place: "Автосервис"),
            operation(id: 2, epochDay: 19_900, odometerKm: nil, place: "Автосервис"),
        ]
        let works = ServicesLogic.worksForService(
            operations: operations,
            serviceName: "Автосервис",
        )
        #expect(works[0].odometerKm == 120_000)
        #expect(works[1].odometerKm == nil)
    }

    // MARK: - mapsTargetUrl (ServiceMaps.kt, re-encoded for iOS)

    @Test("a direct maps URL wins and comes back trimmed")
    func directUrlWinsTrimmed() {
        let target = ServicesLogic.mapsTargetUrl(
            mapsUrl: "  https://yandex.ru/maps/?pt=30.3,59.9  ",
            address: "ул. Садовая, 1",
        )
        #expect(target == "https://yandex.ru/maps/?pt=30.3,59.9")
    }

    @Test("a whitespace-only maps URL falls through to the address")
    func whitespaceUrlFallsThrough() {
        let target = ServicesLogic.mapsTargetUrl(mapsUrl: "   ", address: "ул. Гаражная, 2")
        #expect(target != nil)
        #expect(target?.hasPrefix("https://maps.apple.com/?q=") == true)
    }

    @Test("the address becomes an Apple Maps query with %20 spaces")
    func addressBecomesQueryWithPercentTwenty() throws {
        let target = try #require(
            ServicesLogic.mapsTargetUrl(mapsUrl: nil, address: "123 Main Street"),
        )
        #expect(target.hasPrefix("https://maps.apple.com/?q="))
        #expect(target.contains("123%20Main%20Street"))
        // The `+` of form encoding (the quirk ServiceMaps.kt:28-32 fixes) and
        // raw spaces must both stay out.
        #expect(!target.contains("+"))
        #expect(!target.contains(" "))
    }

    @Test("a Cyrillic address percent-encodes into ASCII and round-trips")
    func cyrillicAddressPercentEncodes() throws {
        let target = try #require(
            ServicesLogic.mapsTargetUrl(mapsUrl: nil, address: "ул. Садовая, 1"),
        )
        // Nothing outside the URL-safe escapes survives. (Computed outside
        // #expect: the macro's rethrow-expansion of `allSatisfy` chokes on
        // the keypath argument.)
        let allAscii = target.allSatisfy(\.isASCII)
        #expect(allAscii)
        // Decoding the query yields the trimmed address back.
        let components = try #require(URLComponents(string: target))
        let query = try #require(components.queryItems?.first { $0.name == "q" }?.value)
        #expect(query == "ул. Садовая, 1")
    }

    @Test("nothing to open resolves to nil")
    func nothingToOpenIsNil() {
        #expect(ServicesLogic.mapsTargetUrl(mapsUrl: nil, address: nil) == nil)
        #expect(ServicesLogic.mapsTargetUrl(mapsUrl: "", address: "") == nil)
        #expect(ServicesLogic.mapsTargetUrl(mapsUrl: "  ", address: " \n ") == nil)
    }
}
