import Testing
@testable import CarCareHelper
import Shared

/// The pure parts assembly (PartsLogic): wear math mirroring Android's
/// PartsViewModel expectations, remaining-text segmentation, active/archive
/// split and the tag dictionary — no view model, no database.
struct PartsLogicTests {

    // MARK: - Fixtures

    private func part(
        id: Int64,
        name: String = "Engine oil",
        tag: String? = nil,
        installedEpochDay: Int64 = 20_000,
        installedKm: Int32? = nil,
        intervalKm: Int32? = nil,
        intervalMonths: Int32? = nil,
        status: PartStatus = .active,
        removedEpochDay: Int64? = nil,
        removedKm: Int32? = nil,
    ) -> PartEntity {
        PartEntity(
            id: id,
            vehicleId: 1,
            name: name,
            tag: tag,
            installedEpochDay: installedEpochDay,
            installedKm: installedKm.map { KotlinInt(int: $0) },
            intervalKm: intervalKm.map { KotlinInt(int: $0) },
            intervalMonths: intervalMonths.map { KotlinInt(int: $0) },
            status: status,
            removedEpochDay: removedEpochDay.map { KotlinLong(longLong: $0) },
            removedKm: removedKm.map { KotlinInt(int: $0) },
            operationId: nil,
            notes: nil,
            isRoutineService: false,
        )
    }

    private func wear(
        _ entity: PartEntity,
        currentKm: Int32? = nil,
        points: [OdometerPoint] = [],
        today: Int64 = 20_000,
    ) -> PartWear {
        PartsLogic.wear(
            part: entity,
            currentOdometerKm: currentKm,
            odometerPoints: points,
            todayEpochDay: today,
        )
    }

    // MARK: - Tracked / untracked classification

    @Test("a part without any interval is untracked")
    func noIntervalIsUntracked() {
        let result = wear(part(id: 1), currentKm: 50_000)
        #expect(!result.tracked)
        #expect(result.fraction == nil)
        #expect(result.threshold == nil)
        #expect(result.remainingKm == nil)
        #expect(result.remainingDays == nil)
        #expect(result.forecastEpochDay == nil)
    }

    @Test("an untracked km dimension with no months interval stays untracked")
    func kmWithoutIntervalStaysUntracked() {
        // installed km + current odometer without an intervalKm: nothing to
        // measure against — the Android guard needs intervalKm first.
        let entity = part(id: 1, installedKm: 40_000)
        #expect(!wear(entity, currentKm: 50_000).tracked)
    }

    @Test("an odometer log alone never makes a part tracked")
    func odometerLogAloneIsNotTracked() {
        let points = [OdometerPoint(epochDay: 19_000, km: 40_000), OdometerPoint(epochDay: 20_000, km: 50_000)]
        #expect(!wear(part(id: 1), currentKm: 50_000, points: points).tracked)
    }

    // MARK: - Wear against the km interval (Android's OK/APPROACHING/OVERDUE cases)

    @Test("half of the km interval is OK with the remaining km intact")
    func halfIntervalIsOk() {
        let entity = part(id: 1, installedKm: 100_000, intervalKm: 10_000)
        let result = wear(entity, currentKm: 105_000)
        #expect(result.tracked)
        #expect(abs(result.fraction! - 0.5) < 0.0001)
        #expect(result.threshold == .ok)
        #expect(result.remainingKm == 5_000)
    }

    @Test("85% of the interval is approaching")
    func approachingThreshold() {
        let entity = part(id: 1, installedKm: 100_000, intervalKm: 10_000)
        let result = wear(entity, currentKm: 108_500)
        #expect(abs(result.fraction! - 0.85) < 0.0001)
        #expect(result.threshold == .approaching)
    }

    @Test("97% of the interval is critical")
    func criticalThreshold() {
        let entity = part(id: 1, installedKm: 100_000, intervalKm: 10_000)
        let result = wear(entity, currentKm: 109_700)
        #expect(abs(result.fraction! - 0.97) < 0.0001)
        #expect(result.threshold == .critical)
    }

    @Test("past the interval is overdue with negative remaining km")
    func pastIntervalIsOverdue() {
        let entity = part(id: 1, installedKm: 100_000, intervalKm: 10_000)
        let result = wear(entity, currentKm: 111_000)
        // The saturated fraction tops out at 1 even when overdone.
        #expect(result.fraction == 1.0)
        #expect(result.threshold == .overdue)
        #expect(result.remainingKm == -1_000)
    }

    @Test("a wound-back odometer never drives the wear negative")
    func woundBackOdomerStaysAtZero() {
        let entity = part(id: 1, installedKm: 100_000, intervalKm: 10_000)
        let result = wear(entity, currentKm: 90_000)
        #expect(result.fraction == 0.0)
        #expect(result.threshold == .ok)
        #expect(result.remainingKm == 10_000)
    }

    // MARK: - Wear against the months interval

    @Test("a months-only part converts the interval to real month lengths")
    func monthsOnlyPartTracksTime() throws {
        let installed = PartsLogic.daysFromCivil(2025, 1, 1)
        // January has 31 days, so a 1-month interval lasts 31.
        let entity = part(id: 1, installedEpochDay: installed, intervalMonths: 1)
        let result = wear(entity, today: installed + 10)
        #expect(result.tracked)
        #expect(abs(result.fraction! - 10.0 / 31.0) < 0.0001)
        #expect(result.threshold == .ok)
        #expect(result.remainingKm == nil)
        #expect(result.remainingDays == 21)
    }

    @Test("a months interval gone by is overdue through the time dimension")
    func overdueByTime() throws {
        let installed = PartsLogic.daysFromCivil(2025, 1, 1)
        let entity = part(id: 1, installedEpochDay: installed, intervalMonths: 1)
        let result = wear(entity, today: installed + 32)
        #expect(result.threshold == .overdue)
        #expect(result.remainingDays == -1)
    }

    @Test("both dimensions compose and the more consumed one wins")
    func moreConsumedDimensionWins() throws {
        // 40% of the km interval (4_000/10_000) but 62/31 = 2x the months one.
        let installed = PartsLogic.daysFromCivil(2025, 1, 1)
        let entity = part(id: 1, installedEpochDay: installed, installedKm: 100_000, intervalKm: 10_000, intervalMonths: 1)
        let result = wear(entity, currentKm: 104_000, today: installed + 62)
        #expect(result.fraction == 1.0)
        #expect(result.threshold == .overdue)
        #expect(result.remainingKm == 6_000)
        #expect(result.remainingDays == -31)
    }

    // MARK: - Forecast from the driving pace

    @Test("the forecast projects the target km at the logged pace")
    func forecastProjectsTargetDate() throws {
        let points = [
            OdometerPoint(epochDay: 19_900, km: 100_000),
            OdometerPoint(epochDay: 20_000, km: 110_000), // 100 km/day
        ]
        let entity = part(id: 1, installedKm: 100_000, intervalKm: 20_000)
        let result = wear(entity, currentKm: 115_000, points: points, today: 20_000)
        // 5_000 km left at 100 km/day, rounded up → day 20_050.
        #expect(result.forecastEpochDay == 20_050)
    }

    @Test("no forecast once the target km is behind")
    func noForecastWithoutRoom() {
        let points = [
            OdometerPoint(epochDay: 19_900, km: 100_000),
            OdometerPoint(epochDay: 20_000, km: 110_000),
        ]
        let entity = part(id: 1, installedKm: 100_000, intervalKm: 10_000)
        let result = wear(entity, currentKm: 110_000, points: points, today: 20_000)
        #expect(result.forecastEpochDay == nil)
    }

    @Test("no forecast without a log to read the pace from")
    func noForecastWithoutPace() {
        let entity = part(id: 1, installedKm: 100_000, intervalKm: 10_000)
        let result = wear(entity, currentKm: 105_000, points: [], today: 20_000)
        #expect(result.forecastEpochDay == nil)
    }

    // MARK: - Remaining-text segmentation (PartCard.kt remainingText/timeSegment)

    @Test("km only segments as the unit_km part")
    func segmentsKmOnly() {
        let summary = PartsLogic.remainingSummary(PartWear(
            tracked: true, fraction: 0.5, threshold: .ok,
            remainingKm: 5_000, remainingDays: nil, forecastEpochDay: nil,
        ))
        #expect(summary == .remaining(km: 5_000, days: nil))
    }

    @Test("days below 100 stay in days")
    func segmentsDaysBelowHundred() {
        let summary = PartsLogic.remainingSummary(PartWear(
            tracked: true, fraction: 0.5, threshold: .ok,
            remainingKm: nil, remainingDays: 90, forecastEpochDay: nil,
        ))
        #expect(PartsLogic.timeSegment(days: 90) == .days(90))
        #expect(summary == .remaining(km: nil, days: 90))
    }

    @Test("days from 100 up read as 30-day months, floored at one")
    func segmentsMonthsAboveHundred() {
        #expect(PartsLogic.timeSegment(days: 100) == .months(3))
        #expect(PartsLogic.timeSegment(days: 120) == .months(4))
        #expect(PartsLogic.timeSegment(days: 1) == .days(1))
    }

    @Test("zero remaining on both dimensions is due now")
    func zeroRemainingIsDueNow() {
        let summary = PartsLogic.remainingSummary(PartWear(
            tracked: true, fraction: 1.0, threshold: .critical,
            remainingKm: 0, remainingDays: 0, forecastEpochDay: nil,
        ))
        #expect(summary == .dueNow)
    }

    @Test("overdue wins over any remaining segments")
    func overdueBeatsSegments() {
        let summary = PartsLogic.remainingSummary(PartWear(
            tracked: true, fraction: 1.0, threshold: .overdue,
            remainingKm: 0, remainingDays: -30, forecastEpochDay: nil,
        ))
        #expect(summary == .overdue)
    }

    @Test("untracked wear summarizes as untracked")
    func untrackedSummarizesAsUntracked() {
        #expect(PartsLogic.remainingSummary(PartsLogic.untracked) == .untracked)
    }

    // MARK: - Active/archive split and ordering

    @Test("active parts sort most worn first and keep repo order on ties")
    func activePartsSortByFraction() {
        // fresh 0.1, worn 1.0 (critical), tied 0.1 — the fresh/tied tie keeps
        // repository order, Kotlin's stable sortByDescending behavior.
        let fresh = part(id: 1, name: "Fresh", installedKm: 100_000, intervalKm: 100_000)
        let worn = part(id: 2, name: "Worn", installedKm: 100_000, intervalKm: 10_000)
        let tied = part(id: 3, name: "Tied", installedKm: 90_000, intervalKm: 200_000)
        let split = PartsLogic.split(
            parts: [fresh, worn, tied],
            currentOdometerKm: 110_000,
            odometerPoints: [],
            todayEpochDay: 20_000,
        )
        #expect(split.active.map(\.entity.id) == [2, 1, 3])
        #expect(split.active[0].wear.threshold == .critical)
        #expect(split.active[1].wear.threshold == .ok)
        #expect(split.archived.isEmpty)
    }

    @Test("archive sorts latest removal first, no-removal-date rows last")
    func archiveSortsLatestRemovalFirst() {
        let early = part(id: 1, status: .replaced, removedEpochDay: 20_000, removedKm: 90_000)
        let late = part(id: 2, status: .removed, removedEpochDay: 20_300, removedKm: 99_000)
        let sameDayOlder = part(id: 3, status: .replaced, removedEpochDay: 20_300, removedKm: 91_000)
        let unknown = part(id: 4, installedEpochDay: 19_000, status: .replaced)
        let split = PartsLogic.split(parts: [early, unknown, late, sameDayOlder], currentOdometerKm: nil, odometerPoints: [], todayEpochDay: 20_400)
        // Same removal day: higher id (later row) first; nil removal last.
        #expect(split.archived.map(\.entity.id) == [3, 2, 1, 4])
    }

    // MARK: - Epoch-day calendar math

    @Test("plusMonths clamps to the month length like java.time")
    func plusMonthsClamps() throws {
        let jan31 = PartsLogic.daysFromCivil(2025, 1, 31)
        #expect(PartsLogic.plusMonths(epochDay: jan31, months: 1) == PartsLogic.daysFromCivil(2025, 2, 28))
        let jan31Leap = PartsLogic.daysFromCivil(2024, 1, 31)
        #expect(PartsLogic.plusMonths(epochDay: jan31Leap, months: 1) == PartsLogic.daysFromCivil(2024, 2, 29))
        let jan1 = PartsLogic.daysFromCivil(2025, 1, 1)
        #expect(PartsLogic.plusMonths(epochDay: jan1, months: 12) == PartsLogic.daysFromCivil(2026, 1, 1))
    }

    @Test("civil math round-trips and matches the UTC day convention")
    func civilMathRoundTrip() throws {
        let day = Int64(20_000) // 2024-10-04, per the timeline tests
        let civil = PartsLogic.civilFromDays(day)
        #expect(civil.year == 2024)
        #expect(civil.month == 10)
        #expect(civil.day == 4)
        #expect(PartsLogic.daysFromCivil(civil.year, civil.month, civil.day) == day)
    }

    @Test("todayEpochDay follows the local calendar day of the zone")
    func todayEpochDayFollowsZone() throws {
        // 2024-10-04T23:30Z is still Oct 4 in Los Angeles but Oct 5 in
        // Kiritimati (UTC+14).
        let instant = Date(timeIntervalSince1970: 20_000 * 86_400 + 23 * 3_600 + 1_800)
        let losAngeles = try #require(TimeZone(identifier: "America/Los_Angeles"))
        let kiritimati = try #require(TimeZone(identifier: "Pacific/Kiritimati"))
        #expect(PartsLogic.todayEpochDay(now: instant, timeZone: losAngeles) == 20_000)
        #expect(PartsLogic.todayEpochDay(now: instant, timeZone: kiritimati) == 20_001)
    }

    // MARK: - Tag dictionary (Android PartTagLocalizer)

    @Test("known RU tags resolve to their part_tag_* keys")
    func knownTagsResolve() {
        #expect(PartTagLocalizer.localizedKey("фильтр") == "part_tag_filter")
        #expect(PartTagLocalizer.localizedKey("свечи зажигания") == "part_tag_spark_plugs")
        #expect(PartTagLocalizer.localizedKey("двигатель") == "part_tag_engine")
        #expect(PartTagLocalizer.localizedKey("жидкость омывателя") == "part_tag_washer_fluid")
    }

    @Test("tag lookup trims and ignores case, importer spellings included")
    func tagLookupNormalizes() {
        #expect(PartTagLocalizer.localizedKey("  Масло  ") == "part_tag_oil")
        #expect(PartTagLocalizer.localizedKey("СВЕЧИ") == "part_tag_spark_plugs")
        #expect(PartTagLocalizer.localizedKey("Запчасть") == "part_tag_spare_part")
    }

    @Test("unknown, blank and nil tags pass through as raw text")
    func unknownTagsPassThrough() {
        #expect(PartTagLocalizer.localizedKey("абракадабра") == nil)
        #expect(PartTagLocalizer.localizedKey("") == nil)
        #expect(PartTagLocalizer.localizedKey(nil) == nil)
    }
}
