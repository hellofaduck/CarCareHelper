package com.carcarehelper.app.data.db

import com.carcarehelper.app.data.db.entity.VehicleEntity
import org.junit.Assert.assertEquals
import org.junit.Test

/** The naming rule: the name wins; without one the car is "make model". */
class VehicleDisplayNameTest {
    private fun vehicle(
        name: String,
        make: String = "Toyota",
        model: String = "Corolla",
    ) = VehicleEntity(name = name, make = make, model = model, createdAtEpochDay = 1L)

    @Test
    fun customNameWins() {
        assertEquals("Daily", vehicle(name = "Daily").displayName)
    }

    @Test
    fun blankName_fallsBackToMakeAndModel() {
        assertEquals("Toyota Corolla", vehicle(name = "").displayName)
    }

    @Test
    fun whitespaceOnlyName_countsAsNoName_andRealNamesAreTrimmed() {
        assertEquals("Toyota Corolla", vehicle(name = "   ").displayName)
        assertEquals("Daily", vehicle(name = "  Daily  ").displayName)
    }

    @Test
    fun missingMakeOrModel_isSkipped() {
        assertEquals("Corolla", vehicle(name = "", make = "").displayName)
        assertEquals("Toyota", vehicle(name = "", model = "").displayName)
    }

    @Test
    fun nothingSet_isEmpty() {
        assertEquals("", vehicle(name = "", make = "", model = "").displayName)
    }
}
