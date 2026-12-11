package com.carcarehelper.app.data.export

import com.carcarehelper.app.data.db.entity.OperationCategory
import com.carcarehelper.app.data.db.entity.OperationItemKind
import com.carcarehelper.app.data.db.entity.PlannedMaintenanceStatus
import com.carcarehelper.app.data.db.entity.TireSeason
import com.carcarehelper.app.data.db.entity.TireSetStatus
import com.carcarehelper.app.data.importing.CsvLexer
import com.carcarehelper.app.data.importing.CsvRecord
import com.carcarehelper.app.data.importing.LEGACY_ANONYMIZED_CSV
import com.carcarehelper.app.data.importing.LegacyCsvParser
import com.carcarehelper.app.data.importing.toRepositoryParams
import com.carcarehelper.app.data.repository.OperationParams
import com.carcarehelper.app.data.repository.PartParams
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals

class RoundtripTest {
    private val vehicleId = 7L

    private fun mappedFixtureOperations(): List<OperationRow> {
        val parsed = LegacyCsvParser.parse(LEGACY_ANONYMIZED_CSV.encodeToByteArray())
        val operations = parsed.data.toRepositoryParams(vehicleId).operations
        return operations.map { it.toExportRow() }
    }

    private fun mappedFixtureParts(): List<PartRow> {
        val parsed = LegacyCsvParser.parse(LEGACY_ANONYMIZED_CSV.encodeToByteArray())
        val parts = parsed.data.toRepositoryParams(vehicleId).parts
        return parts.map { it.toExportRow() }
    }

    /** Minimal independent re-read of the exported operations.csv dialect. */
    private fun readBackOperations(csv: String): List<OperationRow> {
        val records = CsvLexer.tokenize(csv)
        val header = records.first().fields

        fun field(
            row: CsvRecord,
            name: String,
        ): String = row.fields[header.indexOf(name)]

        return records.drop(1).map { row ->
            OperationRow(
                id = field(row, "id").toLong(),
                vehicleId = field(row, "vehicleId").toLong(),
                epochDay = LocalDate.parse(field(row, "date")).toEpochDays(),
                odometerKm = field(row, "odometerKm").ifBlank { null }?.toInt(),
                category = field(row, "category"),
                title = field(row, "title"),
                details = field(row, "details").ifBlank { null },
                partsCost = field(row, "partsCost").ifBlank { null }?.toLong(),
                laborCost = field(row, "laborCost").ifBlank { null }?.toLong(),
                totalCost = field(row, "totalCost").ifBlank { null }?.toLong(),
                place = field(row, "place").ifBlank { null },
                comment = field(row, "comment").ifBlank { null },
            )
        }
    }

    private fun readBackOperationItems(csv: String): List<OperationItemRow> {
        val records = CsvLexer.tokenize(csv)
        val header = records.first().fields

        fun field(
            row: CsvRecord,
            name: String,
        ): String = row.fields[header.indexOf(name)]

        return records.drop(1).map { row ->
            OperationItemRow(
                id = field(row, "id").toLong(),
                operationId = field(row, "operationId").toLong(),
                kind = field(row, "kind"),
                name = field(row, "name"),
                cost = field(row, "cost").ifBlank { null }?.toLong(),
                sortOrder = field(row, "sortOrder").toInt(),
            )
        }
    }

    private fun readBackParts(csv: String): List<PartRow> {
        val records = CsvLexer.tokenize(csv)
        val header = records.first().fields

        fun field(
            row: CsvRecord,
            name: String,
        ): String = row.fields[header.indexOf(name)]

        return records.drop(1).map { row ->
            PartRow(
                id = field(row, "id").toLong(),
                vehicleId = field(row, "vehicleId").toLong(),
                name = field(row, "name"),
                tag = field(row, "tag").ifBlank { null },
                installedEpochDay = LocalDate.parse(field(row, "installedDate")).toEpochDays(),
                installedKm = field(row, "installedKm").ifBlank { null }?.toInt(),
                intervalKm = field(row, "intervalKm").ifBlank { null }?.toInt(),
                intervalMonths = field(row, "intervalMonths").ifBlank { null }?.toInt(),
                status = field(row, "status"),
                operationId = field(row, "operationId").ifBlank { null }?.toLong(),
                notes = field(row, "notes").ifBlank { null },
                removedEpochDay =
                    field(row, "removedDate")
                        .ifBlank { null }
                        ?.let { LocalDate.parse(it) }
                        ?.toEpochDays(),
                removedKm = field(row, "removedKm").ifBlank { null }?.toInt(),
            )
        }
    }

    private fun readBackVehicles(csv: String): List<VehicleRow> {
        val records = CsvLexer.tokenize(csv)
        val header = records.first().fields

        fun field(
            row: CsvRecord,
            name: String,
        ): String = row.fields[header.indexOf(name)]

        return records.drop(1).map { row ->
            VehicleRow(
                id = field(row, "id").toLong(),
                name = field(row, "name"),
                make = field(row, "make"),
                model = field(row, "model"),
                year = field(row, "year").ifBlank { null }?.toInt(),
                vin = field(row, "vin").ifBlank { null },
                stsNumber = field(row, "stsNumber").ifBlank { null },
                createdAtEpochDay = LocalDate.parse(field(row, "createdAt")).toEpochDays(),
            )
        }
    }

    private fun readBackTireSets(csv: String): List<TireSetRow> {
        val records = CsvLexer.tokenize(csv)
        val header = records.first().fields

        fun field(
            row: CsvRecord,
            name: String,
        ): String = row.fields[header.indexOf(name)]

        return records.drop(1).map { row ->
            TireSetRow(
                id = field(row, "id").toLong(),
                vehicleId = field(row, "vehicleId").toLong(),
                brand = field(row, "brand"),
                model = field(row, "model").ifBlank { null },
                size = field(row, "size").ifBlank { null },
                season = field(row, "season"),
                status = field(row, "status"),
                installedEpochDay =
                    field(row, "installedDate")
                        .ifBlank { null }
                        ?.let { LocalDate.parse(it) }
                        ?.toEpochDays(),
                installedKm = field(row, "installedKm").ifBlank { null }?.toInt(),
                removedEpochDay =
                    field(row, "removedDate")
                        .ifBlank { null }
                        ?.let { LocalDate.parse(it) }
                        ?.toEpochDays(),
                removedKm = field(row, "removedKm").ifBlank { null }?.toInt(),
                notes = field(row, "notes").ifBlank { null },
            )
        }
    }

    private fun readBackPlannedMaintenance(csv: String): List<PlannedMaintenanceRow> {
        val records = CsvLexer.tokenize(csv)
        val header = records.first().fields

        fun field(
            row: CsvRecord,
            name: String,
        ): String = row.fields[header.indexOf(name)]

        return records.drop(1).map { row ->
            PlannedMaintenanceRow(
                id = field(row, "id").toLong(),
                vehicleId = field(row, "vehicleId").toLong(),
                presetId = field(row, "presetId").ifBlank { null }?.toLong(),
                title = field(row, "title"),
                dueEpochDay = field(row, "dueDate").ifBlank { null }?.let { LocalDate.parse(it) }?.toEpochDays(),
                dueKm = field(row, "dueKm").ifBlank { null }?.toInt(),
                status = field(row, "status"),
                notes = field(row, "notes").ifBlank { null },
            )
        }
    }

    private fun readBackServicePresets(csv: String): List<ServicePresetRow> {
        val records = CsvLexer.tokenize(csv)
        val header = records.first().fields

        fun field(
            row: CsvRecord,
            name: String,
        ): String = row.fields[header.indexOf(name)]

        return records.drop(1).map { row ->
            ServicePresetRow(
                id = field(row, "id").toLong(),
                name = field(row, "name"),
                contact = field(row, "contact").ifBlank { null },
                address = field(row, "address").ifBlank { null },
                typicalWork = field(row, "typicalWork").ifBlank { null },
                mapsUrl = field(row, "mapsUrl").ifBlank { null },
            )
        }
    }

    @Test
    fun vehiclesSurviveExportAndReparse() {
        val expected =
            listOf(
                VehicleRow(
                    id = 1L,
                    name = "Daily",
                    make = "Toyota",
                    model = "Corolla",
                    year = 2019,
                    vin = "XW8ZZZ\" kaz;17\"\nVIN",
                    stsNumber = "1234 567890",
                    createdAtEpochDay = LocalDate(2024, 5, 1).toEpochDays(),
                ),
                VehicleRow(
                    id = 2L,
                    name = " Гаражная ",
                    make = "Lada",
                    model = "Granta;\"X\"",
                    year = null,
                    vin = null,
                    stsNumber = null,
                    createdAtEpochDay = LocalDate(2026, 1, 2).toEpochDays(),
                ),
            )
        val out = StringBuilder()
        CsvExporter.writeVehicles(expected, CsvWriter { out.append(it) })
        assertEquals(expected, readBackVehicles(out.toString()))
    }

    @Test
    fun tireSetsCarryRemovalColumnsThroughRoundtrip() {
        val expected =
            listOf(
                TireSetRow(
                    id = 3L,
                    vehicleId = vehicleId,
                    brand = "Nokian",
                    model = null,
                    size = null,
                    season = TireSeason.WINTER.name,
                    status = TireSetStatus.RETIRED.name,
                    installedEpochDay = LocalDate(2025, 10, 1).toEpochDays(),
                    installedKm = 95_000,
                    removedEpochDay = LocalDate(2026, 4, 1).toEpochDays(),
                    removedKm = 112_345,
                    notes = "сняты;на \"лето\"",
                ),
                TireSetRow(
                    id = 4L,
                    vehicleId = vehicleId,
                    brand = "Continental",
                    model = null,
                    size = null,
                    season = TireSeason.ALL_SEASON.name,
                    status = TireSetStatus.AWAITING.name,
                    installedEpochDay = null,
                    installedKm = null,
                    removedEpochDay = null,
                    removedKm = null,
                    notes = null,
                ),
            )
        val out = StringBuilder()
        CsvExporter.writeTireSets(expected, CsvWriter { out.append(it) })
        assertEquals(expected, readBackTireSets(out.toString()))
    }

    @Test
    fun plannedMaintenanceSurvivesExportAndReparse() {
        val expected =
            listOf(
                PlannedMaintenanceRow(
                    id = 5L,
                    vehicleId = vehicleId,
                    presetId = 9L,
                    title = "ТО;у \"Официалов\"",
                    dueEpochDay = LocalDate(2026, 12, 1).toEpochDays(),
                    dueKm = 120_000,
                    status = PlannedMaintenanceStatus.PLANNED.name,
                    notes = "свечи\nи масло",
                ),
                PlannedMaintenanceRow(
                    id = 6L,
                    vehicleId = vehicleId,
                    presetId = null,
                    title = "Прошлое ТО",
                    dueEpochDay = null,
                    dueKm = null,
                    status = PlannedMaintenanceStatus.DONE.name,
                    notes = null,
                ),
            )
        val out = StringBuilder()
        CsvExporter.writePlannedMaintenance(expected, CsvWriter { out.append(it) })
        assertEquals(expected, readBackPlannedMaintenance(out.toString()))
    }

    @Test
    fun servicePresetsSurviveExportAndReparse() {
        val expected =
            listOf(
                ServicePresetRow(
                    id = 9L,
                    name = "Гараж \"У Петровича\"",
                    contact = "+7 900;000-00-00",
                    address = "ул. Садовая, 1\nофис 2",
                    typicalWork = "масло;колодки",
                    mapsUrl = "https://yandex.ru/maps/?pt=30.3,59.9&z=16",
                ),
                ServicePresetRow(
                    id = 10L,
                    name = "Шиномонтаж напротив",
                    contact = null,
                    address = null,
                    typicalWork = null,
                    mapsUrl = null,
                ),
            )
        val out = StringBuilder()
        CsvExporter.writeServicePresets(expected, CsvWriter { out.append(it) })
        assertEquals(expected, readBackServicePresets(out.toString()))
    }

    @Test
    fun operationsSurviveExportAndReparse() {
        // Items live in their own CSV (operation-items.csv), so the
        // operations roundtrip compares everything BUT the item rows.
        val expected = mappedFixtureOperations()
        val out = StringBuilder()
        CsvExporter.writeOperations(expected, CsvWriter { out.append(it) })
        assertEquals(expected, readBackOperations(out.toString()))
    }

    @Test
    fun operationItemsSurviveExportAndReparse() {
        val expected =
            listOf(
                OperationItemRow(
                    id = 21L,
                    operationId = 11L,
                    kind = OperationItemKind.WORK.name,
                    name = "Замена масла",
                    cost = 4_000,
                    sortOrder = 0,
                ),
                OperationItemRow(
                    id = 22L,
                    operationId = 11L,
                    kind = OperationItemKind.PART.name,
                    name = "Масло моторное [БрендX, 5w30] (5 л.)",
                    cost = null,
                    sortOrder = 1,
                ),
                OperationItemRow(
                    id = 23L,
                    operationId = 12L,
                    kind = OperationItemKind.PART.name,
                    name = "деталь;с \"кавычками\"\nи переносом",
                    cost = 999,
                    sortOrder = 5,
                ),
            )
        val out = StringBuilder()
        CsvExporter.writeOperationItems(expected, CsvWriter { out.append(it) })
        assertEquals(expected, readBackOperationItems(out.toString()))
    }

    @Test
    fun operationsWithQuotesDelimitersAndNewlinesSurviveRoundtrip() {
        val expected =
            listOf(
                OperationRow(
                    id = 0L,
                    vehicleId = 1L,
                    epochDay = LocalDate(2024, 2, 3).toEpochDays(),
                    odometerKm = null,
                    category = OperationCategory.OTHER.name,
                    title = "ти;тул \"с кавычками\"\nи новой строкой",
                    details = "a;;b\n\"\"\n;c",
                    partsCost = null,
                    laborCost = null,
                    totalCost = null,
                    place = " ведущий пробел",
                    comment = "конечный пробел ",
                ),
            )
        val out = StringBuilder()
        CsvExporter.writeOperations(expected, CsvWriter { out.append(it) })
        assertEquals(expected, readBackOperations(out.toString()))
    }

    @Test
    fun partsSurviveExportAndReparse() {
        val expected = mappedFixtureParts()
        val out = StringBuilder()
        CsvExporter.writeParts(expected, CsvWriter { out.append(it) })
        assertEquals(expected, readBackParts(out.toString()))
    }

    @Test
    fun expensesSurviveExportAndManualReparse() {
        val expected =
            listOf(
                ExpenseRow(
                    epochDay = LocalDate(2025, 9, 29).toEpochDays(),
                    odometerKm = 17980,
                    title = "Стра;ховка \"ОСАГО\"\nдоп",
                    amount = 30000L,
                    place = "Сервис;А",
                    comment = null,
                ),
                ExpenseRow(
                    epochDay = LocalDate(2026, 1, 2).toEpochDays(),
                    odometerKm = null,
                    title = "Мойка",
                    amount = null,
                    place = null,
                    comment = "после;дняя",
                ),
            )
        val out = StringBuilder()
        CsvExporter.writeExpenses(expected, CsvWriter { out.append(it) })
        val records = CsvLexer.tokenize(out.toString())
        val header = records.first().fields
        val actual =
            records.drop(1).map { row ->
                val cells = header.indices.map { row.fields[it] }
                ExpenseRow(
                    epochDay = LocalDate.parse(cells[0]).toEpochDays(),
                    odometerKm = cells[1].ifBlank { null }?.toInt(),
                    title = cells[2],
                    amount = cells[3].ifBlank { null }?.toLong(),
                    place = cells[4].ifBlank { null },
                    comment = cells[5].ifBlank { null },
                )
            }
        assertEquals(expected, actual)
    }

    /** Repository params -> export row (enum columns carry their names). */
    private fun OperationParams.toExportRow() =
        OperationRow(
            id = id,
            vehicleId = vehicleId,
            epochDay = epochDay,
            odometerKm = odometerKm,
            category = category.name,
            title = title,
            details = details,
            partsCost = partsCost,
            laborCost = laborCost,
            totalCost = totalCost,
            place = place,
            comment = comment,
        )

    /** Repository params -> export row (the items list is a separate CSV). */
    private fun PartParams.toExportRow() =
        PartRow(
            id = id,
            vehicleId = vehicleId,
            name = name,
            tag = tag,
            installedEpochDay = installedEpochDay,
            installedKm = installedKm,
            intervalKm = intervalKm,
            intervalMonths = intervalMonths,
            status = status.name,
            operationId = operationId,
            notes = notes,
            removedEpochDay = removedEpochDay,
            removedKm = removedKm,
        )
}
