package com.carcarehelper.app.core.tires

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TireMileageTest {
    @Test
    fun mileageKm_neverInstalled_isNull() {
        val lifecycle =
            TireLifecycle(installedKm = null, removedKm = null, currentKm = 120_000, status = TireStatus.AWAITING)
        assertNull(TireMileage.mileageKm(lifecycle))
    }

    @Test
    fun mileageKm_stillInstalled_usesCurrentKm() {
        val lifecycle =
            TireLifecycle(installedKm = 100_000, removedKm = null, currentKm = 135_000, status = TireStatus.INSTALLED)
        assertEquals(35_000, TireMileage.mileageKm(lifecycle))
    }

    @Test
    fun mileageKm_removed_usesRemovedKm() {
        val lifecycle =
            TireLifecycle(installedKm = 100_000, removedKm = 130_000, currentKm = 135_000, status = TireStatus.RETIRED)
        assertEquals(30_000, TireMileage.mileageKm(lifecycle))
    }

    @Test
    fun mileageKm_removedBelowInstalled_clampsToZero() {
        val lifecycle =
            TireLifecycle(installedKm = 100_000, removedKm = 99_950, currentKm = 135_000, status = TireStatus.AWAITING)
        assertEquals(0, TireMileage.mileageKm(lifecycle))
    }

    @Test
    fun mileageKm_awaitingSet_keepsAccumulatedMileage() {
        // Stored after rotation: removedKm from the earlier install is still
        // the mileage source, currentKm must not inflate it.
        val lifecycle =
            TireLifecycle(installedKm = 80_000, removedKm = 90_000, currentKm = 135_000, status = TireStatus.AWAITING)
        assertEquals(10_000, TireMileage.mileageKm(lifecycle))
    }

    @Test
    fun validateTransition_legalMoves() {
        assertTrue(TireMileage.validateTransition(TireStatus.INSTALLED, TireStatus.AWAITING))
        assertTrue(TireMileage.validateTransition(TireStatus.INSTALLED, TireStatus.RETIRED))
        assertTrue(TireMileage.validateTransition(TireStatus.AWAITING, TireStatus.INSTALLED))
        assertTrue(TireMileage.validateTransition(TireStatus.AWAITING, TireStatus.RETIRED))
    }

    @Test
    fun validateTransition_sameStatus_isIllegal() {
        TireStatus.entries.forEach { status ->
            assertFalse(TireMileage.validateTransition(status, status))
        }
    }

    @Test
    fun validateTransition_retiredIsFinal() {
        assertFalse(TireMileage.validateTransition(TireStatus.RETIRED, TireStatus.INSTALLED))
        assertFalse(TireMileage.validateTransition(TireStatus.RETIRED, TireStatus.AWAITING))
    }
}
