package com.carcarehelper.app.data.export

/** One oil check row for export: the stored row id plus the car it belongs to. */
data class OilCheckRow(
    val id: Long,
    val vehicleId: Long,
    val epochDay: Long,
    val odometerKm: Int?,
    val levelPercent: Int,
)

/** One per-vehicle oil reminder config row; an absent row means the reminder is off. */
data class OilReminderRow(
    val vehicleId: Long,
    val intervalDays: Int,
    val intervalKm: Int?,
)

/**
 * `oil-checks.csv`: every recorded «проверить уровень масла» point of every
 * car, the eleventh table of the backup zip — the raw material oil
 * consumption between changes is read from.
 */
object CsvOilChecks {
    fun write(
        checks: List<OilCheckRow>,
        out: CsvWriter,
    ) = CsvTable.write(
        out,
        listOf("id", "vehicleId", "date", "odometerKm", "levelPercent"),
        checks.map { check ->
            listOf(
                check.id.toString(),
                check.vehicleId.toString(),
                CsvTable.date(check.epochDay),
                CsvTable.num(check.odometerKm),
                check.levelPercent.toString(),
            )
        },
    )
}

/**
 * `oil-reminders.csv`: the per-vehicle «проверить уровень масла» reminder
 * configs — one row per car WITH a reminder; an absent row means the
 * reminder is off, mirroring the table itself. The optional km interval
 * reads empty when the car is tracked on days only.
 */
object CsvOilReminders {
    fun write(
        reminders: List<OilReminderRow>,
        out: CsvWriter,
    ) = CsvTable.write(
        out,
        listOf("vehicleId", "intervalDays", "intervalKm"),
        reminders.map { reminder ->
            listOf(
                reminder.vehicleId.toString(),
                reminder.intervalDays.toString(),
                CsvTable.num(reminder.intervalKm),
            )
        },
    )
}
