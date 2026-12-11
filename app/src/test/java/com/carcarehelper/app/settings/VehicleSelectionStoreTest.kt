package com.carcarehelper.app.settings

import com.carcarehelper.app.data.db.entity.VehicleEntity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Unit tests of the selection resolution rule (the contract every
 * per-vehicle consumer relies on) and of the SharedPreferences-backed store.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class VehicleSelectionStoreTest {
    @Test
    fun resolveSelection_matchingId_wins() {
        val resolved = resolveSelection(selectedId = SECOND.id, vehicles = listOf(FIRST, SECOND))

        assertEquals(SECOND, resolved)
    }

    @Test
    fun resolveSelection_staleId_fallsBackToFirstVehicle() {
        val resolved = resolveSelection(selectedId = 999L, vehicles = listOf(FIRST, SECOND))

        assertEquals(FIRST, resolved)
    }

    @Test
    fun resolveSelection_unsetId_fallsBackToFirstVehicle() {
        val resolved = resolveSelection(selectedId = null, vehicles = listOf(FIRST, SECOND))

        assertEquals(FIRST, resolved)
    }

    @Test
    fun resolveSelection_emptyGarage_resolvesToNull() {
        val resolved = resolveSelection(selectedId = null, vehicles = emptyList())

        assertNull(resolved)
    }

    @Test
    fun resolveSelection_staleIdEmptyGarage_resolvesToNull() {
        val resolved = resolveSelection(selectedId = FIRST.id, vehicles = emptyList())

        assertNull(resolved)
    }

    @Test
    fun store_setUpdatesFlow_andPersists() =
        runTest {
            val store = SharedPrefsVehicleSelectionStore(RuntimeEnvironment.getApplication())

            assertNull(store.selection.first())

            store.setSelectedVehicleId(FIRST.id)
            assertEquals(FIRST.id, store.selection.first())

            // A second instance over the same SharedPreferences reads the value.
            val reopened = SharedPrefsVehicleSelectionStore(RuntimeEnvironment.getApplication())
            assertEquals(FIRST.id, reopened.selection.first())

            store.setSelectedVehicleId(null)
            assertNull(store.selection.first())
        }

    private companion object {
        val FIRST = VehicleEntity(id = 1L, name = "Daily", make = "", model = "", createdAtEpochDay = 20_000)

        val SECOND = VehicleEntity(id = 2L, name = "Winter", make = "", model = "", createdAtEpochDay = 20_050)
    }
}
