package com.carcarehelper.app.ui.plan

import com.carcarehelper.app.core.wear.WearThreshold
import com.carcarehelper.app.data.db.entity.InsuranceEntity
import com.carcarehelper.app.data.db.entity.InsuranceType
import com.carcarehelper.app.data.db.entity.OdometerEntryEntity
import com.carcarehelper.app.data.db.entity.PartEntity
import com.carcarehelper.app.data.db.entity.PartStatus
import com.carcarehelper.app.data.db.entity.PlannedMaintenanceEntity
import com.carcarehelper.app.data.db.entity.PlannedMaintenanceStatus
import com.carcarehelper.app.data.db.entity.VehicleEntity
import com.carcarehelper.app.notifications.ReminderDecision
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

/**
 * The Plan tab state: what the reminder engine finds is split by the user's
 * decisions into the reminders shown and the hidden ones, and a plan's
 * standing (overdue, soon) follows its date and its odometer.
 */
class PlanStateBuilderTest {
    private val today: LocalDate = LocalDate.of(2026, 6, 15)
    private val vehicle =
        VehicleEntity(id = 1L, name = "Daily", make = "Toyota", model = "Corolla", createdAtEpochDay = 20_000)

    private fun wornPart(id: Long = 1L): PartEntity =
        PartEntity(
            id = id,
            vehicleId = 1L,
            name = "Engine oil",
            installedEpochDay = today.toEpochDay() - 300,
            installedKm = 100_000,
            intervalKm = 10_000,
            status = PartStatus.ACTIVE,
        )

    private fun expiringPolicy(id: Long = 1L): InsuranceEntity =
        InsuranceEntity(id = id, vehicleId = 1L, type = InsuranceType.OSAGO, endEpochDay = today.toEpochDay() + 10)

    private fun build(decisions: Map<String, ReminderDecision> = emptyMap()): PlanUiState =
        buildPlanUiState(
            snapshot =
                PlanSnapshot(
                    vehicle = vehicle,
                    parts = listOf(wornPart()),
                    insurances = listOf(expiringPolicy()),
                    plannedItems = emptyList(),
                    presets = emptyList(),
                    odometerEntries =
                        listOf(
                            OdometerEntryEntity(vehicleId = 1L, epochDay = today.toEpochDay(), km = 108_500),
                        ),
                ),
            decisions = decisions,
            today = today,
        )

    @Test
    fun withoutDecisions_everythingTheEngineFindsIsShown() {
        val state = build()

        assertEquals(listOf("part:1:APPROACHING", "insurance:1:14"), state.reminders.map { it.key })
        assertEquals(emptyList<ReminderDecision>(), state.hiddenReminders)
        assertEquals(108_500, state.currentOdometerKm)
        // The cards a part reminder opens are at hand.
        assertEquals(listOf(1L), state.parts.map { it.id })
    }

    @Test
    fun aDecisionSplitsShownFromHidden() {
        val state =
            build(
                mapOf(
                    "part:1" to
                        ReminderDecision(
                            "part:1",
                            dismissed = true,
                            untilEpochDay = null,
                            basis = "${today.toEpochDay() - 300}|100000|10000|null",
                        ),
                    "insurance:1" to
                        ReminderDecision(
                            "insurance:1",
                            dismissed = false,
                            untilEpochDay = today.toEpochDay() + 3,
                            basis =
                                (
                                    today.toEpochDay() +
                                        10
                                ).toString(),
                        ),
                ),
            )

        assertEquals(emptyList<String>(), state.reminders.map { it.key })
        assertEquals(listOf("part:1:APPROACHING", "insurance:1:14"), state.hiddenReminders.map { it.key })
    }

    @Test
    fun aDecisionAboutAnotherBasis_hidesNothing() {
        val state =
            build(
                mapOf(
                    "part:1" to
                        ReminderDecision("part:1", dismissed = true, untilEpochDay = null, basis = "something else"),
                ),
            )

        assertEquals(listOf("part:1:APPROACHING", "insurance:1:14"), state.reminders.map { it.key })
        assertEquals(emptyList<String>(), state.hiddenReminders.map { it.key })
    }

    @Test
    fun cancelledItems_passThroughToTheState() {
        val cancelled =
            PlannedMaintenanceEntity(
                id = 7L,
                vehicleId = 1L,
                title = "Отменённое ТО",
                dueEpochDay = today.toEpochDay() + 20,
                status = PlannedMaintenanceStatus.CANCELLED,
            )
        val state =
            buildPlanUiState(
                snapshot =
                    PlanSnapshot(
                        vehicle = vehicle,
                        parts = emptyList(),
                        insurances = emptyList(),
                        plannedItems = emptyList(),
                        cancelledItems = listOf(cancelled),
                        presets = emptyList(),
                        odometerEntries = emptyList(),
                    ),
                decisions = emptyMap(),
                today = today,
            )

        // The cancelled rows stay out of the open list and reach the state
        // verbatim, in repository (id) order.
        assertEquals(emptyList<PlannedMaintenanceEntity>(), state.plannedItems)
        assertEquals(listOf(7L), state.cancelledItems.map { it.id })
    }

    @Test
    fun planStatus_followsDateAndOdometer() {
        val day = today.toEpochDay()

        assertNull(planStatus(dueEpochDay = day + 15, dueKm = null, currentOdometerKm = null, today = today))
        assertEquals(
            WearThreshold.APPROACHING,
            planStatus(dueEpochDay = day + 14, dueKm = null, currentOdometerKm = null, today = today),
        )
        assertEquals(
            WearThreshold.OVERDUE,
            planStatus(dueEpochDay = day - 1, dueKm = null, currentOdometerKm = null, today = today),
        )
        // Due today is not overdue yet.
        assertEquals(
            WearThreshold.APPROACHING,
            planStatus(dueEpochDay = day, dueKm = null, currentOdometerKm = null, today = today),
        )
        // A plan without a date is overdue once its odometer is reached.
        assertEquals(
            WearThreshold.OVERDUE,
            planStatus(dueEpochDay = null, dueKm = 108_500, currentOdometerKm = 108_500, today = today),
        )
        assertNull(planStatus(dueEpochDay = null, dueKm = 110_000, currentOdometerKm = 108_500, today = today))
        assertNull(planStatus(dueEpochDay = null, dueKm = null, currentOdometerKm = 108_500, today = today))
    }
}
