package com.carcarehelper.app.data.export

import kotlinx.datetime.LocalDate

/**
 * One "other expense" row for export. The repository has no expense entity
 * yet, so callers map whatever they store into this plain row.
 */
data class ExpenseRow(
    val epochDay: Long,
    val odometerKm: Int?,
    val title: String,
    val amount: Long?,
    val place: String?,
    val comment: String?,
)

/**
 * One `vehicles.csv` row. The export schema is commonMain-owned: platform
 * callers map their storage models onto it before writing, enum-typed
 * app-side columns arrive as their enum names.
 */
data class VehicleRow(
    val id: Long,
    val name: String,
    val make: String,
    val model: String,
    val year: Int?,
    val vin: String?,
    val stsNumber: String?,
    val createdAtEpochDay: Long,
)

/** One `operations.csv` row; [category] carries the app-side enum name. */
data class OperationRow(
    val id: Long,
    val vehicleId: Long,
    val epochDay: Long,
    val odometerKm: Int?,
    val category: String,
    val title: String,
    val details: String?,
    val partsCost: Long?,
    val laborCost: Long?,
    val totalCost: Long?,
    val place: String?,
    val comment: String?,
)

/** One `operation-items.csv` row; [kind] carries the app-side enum name. */
data class OperationItemRow(
    val id: Long,
    val operationId: Long,
    val kind: String,
    val name: String,
    val cost: Long?,
    val sortOrder: Int,
)

/** One `parts.csv` row; [status] carries the app-side enum name. */
data class PartRow(
    val id: Long,
    val vehicleId: Long,
    val name: String,
    val tag: String?,
    val installedEpochDay: Long,
    val installedKm: Int?,
    val intervalKm: Int?,
    val intervalMonths: Int?,
    val status: String,
    val operationId: Long?,
    val notes: String?,
    val removedEpochDay: Long?,
    val removedKm: Int?,
)

/** One `tiresets.csv` row; [season]/[status] carry the app-side enum names. */
data class TireSetRow(
    val id: Long,
    val vehicleId: Long,
    val brand: String,
    val model: String?,
    val size: String?,
    val season: String,
    val status: String,
    val installedEpochDay: Long?,
    val installedKm: Int?,
    val removedEpochDay: Long?,
    val removedKm: Int?,
    val notes: String?,
)

/** One `planned-maintenance.csv` row; [status] carries the app-side enum name. */
data class PlannedMaintenanceRow(
    val id: Long,
    val vehicleId: Long,
    val presetId: Long?,
    val title: String,
    val dueEpochDay: Long?,
    val dueKm: Int?,
    val status: String,
    val notes: String?,
)

/** One `service-presets.csv` row. */
data class ServicePresetRow(
    val id: Long,
    val name: String,
    val contact: String?,
    val address: String?,
    val typicalWork: String?,
    val mapsUrl: String?,
)

/** One `insurances.csv` row; [type] carries the app-side enum name. */
data class InsuranceRow(
    val id: Long,
    val vehicleId: Long,
    val type: String,
    val customTypeLabel: String?,
    val insurer: String?,
    val policyNumber: String?,
    val startEpochDay: Long?,
    val endEpochDay: Long,
    val cost: Long?,
    val notes: String?,
)

/** One `odometer.csv` row. */
data class OdometerEntryRow(
    val vehicleId: Long,
    val epochDay: Long,
    val km: Int,
    val note: String?,
)

/**
 * Writes export rows as `;`-delimited CSV tables (one header row per table).
 * Dates are ISO `yyyy-MM-dd`; null cells export as empty. A field is quoted
 * iff it contains `;`, `"`, a line break or leading/trailing whitespace, with
 * `"` escaped as `""` — a round-trip-safe dialect for the legacy CSV lexer on
 * the import side. No DB access: callers pass plain rows and own the
 * [CsvWriter].
 */
object CsvExporter {
    fun writeOperations(
        operations: List<OperationRow>,
        out: CsvWriter,
    ) = CsvTable.write(
        out,
        listOf(
            "id",
            "vehicleId",
            "date",
            "odometerKm",
            "category",
            "title",
            "details",
            "partsCost",
            "laborCost",
            "totalCost",
            "place",
            "comment",
        ),
        operations.map { operation ->
            listOf(
                operation.id.toString(),
                operation.vehicleId.toString(),
                CsvTable.date(operation.epochDay),
                CsvTable.num(operation.odometerKm),
                operation.category,
                operation.title,
                CsvTable.txt(operation.details),
                CsvTable.num(operation.partsCost),
                CsvTable.num(operation.laborCost),
                CsvTable.num(operation.totalCost),
                CsvTable.txt(operation.place),
                CsvTable.txt(operation.comment),
            )
        },
    )

    fun writeOperationItems(
        items: List<OperationItemRow>,
        out: CsvWriter,
    ) = CsvTable.write(
        out,
        listOf("id", "operationId", "kind", "name", "cost", "sortOrder"),
        items.map { item ->
            listOf(
                item.id.toString(),
                item.operationId.toString(),
                item.kind,
                item.name,
                CsvTable.num(item.cost),
                item.sortOrder.toString(),
            )
        },
    )

    fun writeExpenses(
        expenses: List<ExpenseRow>,
        out: CsvWriter,
    ) = CsvTable.write(
        out,
        listOf("date", "odometerKm", "title", "amount", "place", "comment"),
        expenses.map { expense ->
            listOf(
                CsvTable.date(expense.epochDay),
                CsvTable.num(expense.odometerKm),
                expense.title,
                CsvTable.num(expense.amount),
                CsvTable.txt(expense.place),
                CsvTable.txt(expense.comment),
            )
        },
    )

    fun writeParts(
        parts: List<PartRow>,
        out: CsvWriter,
    ) = CsvTable.write(
        out,
        listOf(
            "id",
            "vehicleId",
            "name",
            "tag",
            "installedDate",
            "installedKm",
            "intervalKm",
            "intervalMonths",
            "status",
            "operationId",
            "notes",
            "removedDate",
            "removedKm",
        ),
        parts.map { part ->
            listOf(
                part.id.toString(),
                part.vehicleId.toString(),
                part.name,
                CsvTable.txt(part.tag),
                CsvTable.date(part.installedEpochDay),
                CsvTable.num(part.installedKm),
                CsvTable.num(part.intervalKm),
                CsvTable.num(part.intervalMonths),
                part.status,
                CsvTable.num(part.operationId),
                CsvTable.txt(part.notes),
                CsvTable.date(part.removedEpochDay),
                CsvTable.num(part.removedKm),
            )
        },
    )

    fun writeVehicles(
        vehicles: List<VehicleRow>,
        out: CsvWriter,
    ) = CsvTable.write(
        out,
        listOf(
            "id",
            "name",
            "make",
            "model",
            "year",
            "vin",
            "stsNumber",
            "createdAt",
        ),
        vehicles.map { vehicle ->
            listOf(
                vehicle.id.toString(),
                vehicle.name,
                vehicle.make,
                vehicle.model,
                CsvTable.num(vehicle.year),
                CsvTable.txt(vehicle.vin),
                CsvTable.txt(vehicle.stsNumber),
                CsvTable.date(vehicle.createdAtEpochDay),
            )
        },
    )

    fun writeTireSets(
        tireSets: List<TireSetRow>,
        out: CsvWriter,
    ) = CsvTable.write(
        out,
        listOf(
            "id",
            "vehicleId",
            "brand",
            "model",
            "size",
            "season",
            "status",
            "installedDate",
            "installedKm",
            "removedDate",
            "removedKm",
            "notes",
        ),
        tireSets.map { set ->
            listOf(
                set.id.toString(),
                set.vehicleId.toString(),
                set.brand,
                CsvTable.txt(set.model),
                CsvTable.txt(set.size),
                set.season,
                set.status,
                CsvTable.date(set.installedEpochDay),
                CsvTable.num(set.installedKm),
                CsvTable.date(set.removedEpochDay),
                CsvTable.num(set.removedKm),
                CsvTable.txt(set.notes),
            )
        },
    )

    fun writePlannedMaintenance(
        items: List<PlannedMaintenanceRow>,
        out: CsvWriter,
    ) = CsvTable.write(
        out,
        listOf(
            "id",
            "vehicleId",
            "presetId",
            "title",
            "dueDate",
            "dueKm",
            "status",
            "notes",
        ),
        items.map { item ->
            listOf(
                item.id.toString(),
                item.vehicleId.toString(),
                CsvTable.num(item.presetId),
                item.title,
                CsvTable.date(item.dueEpochDay),
                CsvTable.num(item.dueKm),
                item.status,
                CsvTable.txt(item.notes),
            )
        },
    )

    fun writeServicePresets(
        presets: List<ServicePresetRow>,
        out: CsvWriter,
    ) = CsvTable.write(
        out,
        listOf(
            "id",
            "name",
            "contact",
            "address",
            "typicalWork",
            "mapsUrl",
        ),
        presets.map { preset ->
            listOf(
                preset.id.toString(),
                preset.name,
                CsvTable.txt(preset.contact),
                CsvTable.txt(preset.address),
                CsvTable.txt(preset.typicalWork),
                CsvTable.txt(preset.mapsUrl),
            )
        },
    )

    fun writeInsurances(
        insurances: List<InsuranceRow>,
        out: CsvWriter,
    ) = CsvTable.write(
        out,
        listOf(
            "id",
            "vehicleId",
            "type",
            "customTypeLabel",
            "insurer",
            "policyNumber",
            "startDate",
            "endDate",
            "cost",
            "notes",
        ),
        insurances.map { insurance ->
            listOf(
                insurance.id.toString(),
                insurance.vehicleId.toString(),
                insurance.type,
                CsvTable.txt(insurance.customTypeLabel),
                CsvTable.txt(insurance.insurer),
                CsvTable.txt(insurance.policyNumber),
                CsvTable.date(insurance.startEpochDay),
                CsvTable.date(insurance.endEpochDay),
                CsvTable.num(insurance.cost),
                CsvTable.txt(insurance.notes),
            )
        },
    )

    fun writeOdometerEntries(
        entries: List<OdometerEntryRow>,
        out: CsvWriter,
    ) = CsvTable.write(
        out,
        listOf("vehicleId", "date", "km", "note"),
        entries.map { entry ->
            listOf(
                entry.vehicleId.toString(),
                CsvTable.date(entry.epochDay),
                entry.km.toString(),
                CsvTable.txt(entry.note),
            )
        },
    )
}

/** Cell formatting and quoting shared by all export tables. */
internal object CsvTable {
    private val charsNeedingQuotes = charArrayOf(';', '"', '\n', '\r')

    fun write(
        out: CsvWriter,
        header: List<String>,
        rows: List<List<String>>,
    ) {
        out.write(row(header))
        for (cells in rows) out.write(row(cells))
    }

    private fun row(cells: List<String>): String = cells.joinToString(";") { quote(it) } + "\n"

    fun quote(value: String): String =
        if (value != value.trim() || value.any { it in charsNeedingQuotes }) {
            "\"" + value.replace("\"", "\"\"") + "\""
        } else {
            value
        }

    fun txt(value: String?): String = value.orEmpty()

    fun num(value: Any?): String = value?.toString().orEmpty()

    fun date(epochDay: Long?): String = epochDay?.let { LocalDate.fromEpochDays(it.toInt()) }?.toString().orEmpty()
}
