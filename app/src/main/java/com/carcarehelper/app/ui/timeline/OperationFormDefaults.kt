package com.carcarehelper.app.ui.timeline

import com.carcarehelper.app.core.odometer.OdometerPoint
import java.time.LocalDate

/**
 * Ambient values the operation form is seeded with: today's date, the current
 * odometer reading and the pace points used for the below-last-entry warning.
 */
data class OperationFormDefaults(
    val today: LocalDate,
    val currentOdometerKm: Int?,
    val odometerPoints: List<OdometerPoint>,
)
