import Testing
@testable import CarCareHelper
import Shared

@Test("shell mirrors the Android five-tab structure")
func tabStructureMatchesAndroid() {
    #expect(Tab.allCases.count == 5)
    #expect(Tab.allCases.map(\.rawValue) == ["timeline", "parts", "plan", "services", "settings"])
}

@Test("wear math agrees with the Kotlin core directly")
func wearMathDirectFromFramework() {
    let fraction = Wear.shared.overallFraction(
        distanceDoneKm: 0,
        intervalKm: 10_000,
        daysElapsed: 365,
        intervalDays: 365
    )
    #expect(fraction == 1.0)
}
