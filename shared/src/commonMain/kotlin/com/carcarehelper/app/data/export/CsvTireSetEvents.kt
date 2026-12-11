package com.carcarehelper.app.data.export

/**
 * One tire set history row for export: the stored row id plus the set it
 * belongs to.
 */
data class TireSetEventRow(
    val id: Long,
    val tireSetId: Long,
    val epochDay: Long,
    val installed: Boolean,
    val km: Int?,
)

/**
 * `tire-set-events.csv`: every install/remove point of every set, the tenth
 * table of the backup zip. A set swapped every season is several rows here —
 * the whole history its lifetime mileage is summed from.
 */
object CsvTireSetEvents {
    /** `installed` is written as `true`/`false`. */
    fun write(
        events: List<TireSetEventRow>,
        out: CsvWriter,
    ) = CsvTable.write(
        out,
        listOf("id", "tireSetId", "date", "installed", "km"),
        events.map { event ->
            listOf(
                event.id.toString(),
                event.tireSetId.toString(),
                CsvTable.date(event.epochDay),
                event.installed.toString(),
                CsvTable.num(event.km),
            )
        },
    )
}
