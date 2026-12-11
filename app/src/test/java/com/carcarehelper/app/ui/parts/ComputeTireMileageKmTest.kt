package com.carcarehelper.app.ui.parts

import com.carcarehelper.app.core.tires.TireHistoryPoint
import com.carcarehelper.app.data.db.entity.TireSeason
import com.carcarehelper.app.data.db.entity.TireSetEntity
import com.carcarehelper.app.data.db.entity.TireSetStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * [computeTireMileageKm]: the stored removal point wins since schema v2;
 * the replacement-set derivation survives only as a fallback for legacy
 * rows without removedKm; an INSTALLED set always uses the live odometer.
 */
class ComputeTireMileageKmTest {
    private fun set(
        id: Long = 1L,
        status: TireSetStatus,
        installedKm: Int? = 20_000,
        removedKm: Int? = null,
    ): TireSetEntity =
        TireSetEntity(
            id = id,
            vehicleId = 1L,
            brand = "Nokian",
            season = TireSeason.WINTER,
            status = status,
            installedEpochDay = 20_000,
            installedKm = installedKm,
            removedKm = removedKm,
        )

    @Test
    fun storedRemovedKm_isExact_regardlessOfOtherSets() {
        val subject = set(status = TireSetStatus.AWAITING, removedKm = 31_000)
        // The derivation would pick the other set's 50,000 — it must not.
        val others = listOf(set(id = 2L, status = TireSetStatus.INSTALLED, installedKm = 50_000))

        assertEquals(11_000, computeTireMileageKm(subject, others, history = emptyList(), currentOdometerKm = 60_000))
    }

    @Test
    fun retiredFromInstalled_withRemovedKm_isFrozen() {
        val subject = set(status = TireSetStatus.RETIRED, removedKm = 31_000)

        assertEquals(
            11_000,
            computeTireMileageKm(subject, emptyList(), history = emptyList(), currentOdometerKm = 99_999),
        )
    }

    @Test
    fun legacyRowWithoutRemovedKm_stillDerivesFromReplacement() {
        val subject = set(status = TireSetStatus.AWAITING, removedKm = null)
        val others =
            listOf(
                set(id = 2L, status = TireSetStatus.INSTALLED, installedKm = 50_000),
                set(id = 3L, status = TireSetStatus.AWAITING, installedKm = 31_000),
            )

        assertEquals(11_000, computeTireMileageKm(subject, others, history = emptyList(), currentOdometerKm = 99_999))
    }

    @Test
    fun legacyRetiredRow_withoutRemovedKmOrReplacement_usesLiveOdometer() {
        val subject = set(status = TireSetStatus.RETIRED, removedKm = null)

        assertEquals(
            5_000,
            computeTireMileageKm(subject, emptyList(), history = emptyList(), currentOdometerKm = 25_000),
        )
    }

    @Test
    fun installedSet_ignoresStaleRemovedKm_andAccruesLive() {
        val subject = set(status = TireSetStatus.INSTALLED, removedKm = 25_000)

        assertEquals(
            10_000,
            computeTireMileageKm(subject, emptyList(), history = emptyList(), currentOdometerKm = 30_000),
        )
    }

    @Test
    fun neverInstalledSet_hasNoMileage() {
        val subject = set(status = TireSetStatus.AWAITING, installedKm = null)

        assertNull(computeTireMileageKm(subject, emptyList(), history = emptyList(), currentOdometerKm = 30_000))
    }

    @Test
    fun recordedHistory_winsOverTheRow_andSumsEverySeason() {
        // The row knows only the latest span (20,000 → 31,000); the history
        // adds an earlier season of 11,000 km before it.
        val subject = set(status = TireSetStatus.AWAITING, removedKm = 31_000)
        val history =
            listOf(
                TireHistoryPoint(epochDay = 19_000, installed = true, km = 5_000),
                TireHistoryPoint(epochDay = 19_180, installed = false, km = 16_000),
                TireHistoryPoint(epochDay = 19_900, installed = true, km = 20_000),
                TireHistoryPoint(epochDay = 20_100, installed = false, km = 31_000),
            )

        assertEquals(22_000, computeTireMileageKm(subject, emptyList(), history, currentOdometerKm = 99_999))
    }

    @Test
    fun recordedHistory_ofAnInstalledSet_keepsRunning() {
        val subject = set(status = TireSetStatus.INSTALLED, removedKm = 25_000)
        val history =
            listOf(
                TireHistoryPoint(epochDay = 19_000, installed = true, km = 5_000),
                TireHistoryPoint(epochDay = 19_180, installed = false, km = 12_000),
                TireHistoryPoint(epochDay = 19_900, installed = true, km = 20_000),
            )

        assertEquals(17_000, computeTireMileageKm(subject, emptyList(), history, currentOdometerKm = 30_000))
    }
}
