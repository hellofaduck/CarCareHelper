@file:Suppress("InvalidPackageDeclaration")

// `import` is a hard Kotlin keyword, so the package segment is `importing`
// while the directory keeps the mandated `data/import` name; the detekt
// package-to-folder rule is suppressed for that reason only.

package com.carcarehelper.app.data.importing

import com.carcarehelper.app.data.db.entity.InsuranceTypeNames
import com.carcarehelper.app.data.db.entity.OperationCategory
import com.carcarehelper.app.data.db.entity.OperationItemKind
import com.carcarehelper.app.data.db.entity.PartStatus
import com.carcarehelper.app.data.db.entity.PlannedMaintenanceStatus
import com.carcarehelper.app.data.db.entity.TireSeason
import com.carcarehelper.app.data.db.entity.TireSetStatus
import com.carcarehelper.app.data.repository.InsuranceParams
import com.carcarehelper.app.data.repository.OdometerEntryParams
import com.carcarehelper.app.data.repository.OperationItemParams
import com.carcarehelper.app.data.repository.OperationParams
import com.carcarehelper.app.data.repository.PartParams
import com.carcarehelper.app.data.repository.PlannedMaintenanceParams
import com.carcarehelper.app.data.repository.TireSetEventParams
import com.carcarehelper.app.data.repository.TireSetParams
import com.carcarehelper.app.data.repository.VehicleParams
import kotlinx.datetime.LocalDate
import kotlinx.datetime.format.Padding
import kotlin.math.roundToInt

/** `type` value marking a detail as a tire set. */
private const val TIRE_TYPE = "Tires"

/** Fallback vehicle name when the source has neither mark nor model. */
private const val FALLBACK_VEHICLE_NAME = "Imported car"

/** Placeholder for a part's install date when the source has no history. */
private const val UNKNOWN_EPOCH_DAY = 0L

/** `dateEnd` in the source is years; the app stores months. */
private const val MONTHS_PER_YEAR = 12

private val serviceTypeToCategory =
    mapOf(
        "ТО" to OperationCategory.MAINTENANCE,
        "Ремонт" to OperationCategory.REPAIR,
        // MyCar `Замена` (part replacement jobs) is a repair-type operation
        // in this app's category set.
        "Замена" to OperationCategory.REPAIR,
        "Тюнинг" to OperationCategory.TUNING,
        "Шиномонтаж" to OperationCategory.TIRE_SERVICE,
        "Запчасть" to OperationCategory.PART,
        "Другое" to OperationCategory.OTHER,
    )

/** `с DD.MM.YYYY по DD.MM.YYYY` period inside a free-text insurance field. */
private val insurancePeriod =
    Regex("""с\s+(\d{1,2}\.\d{1,2}\.\d{4})\s+по\s+(\d{1,2}\.\d{1,2}\.\d{4})""")

// java.time's `d.M.yyyy` pattern, rebuilt with kotlinx-datetime format
// builders; Padding.NONE keeps the 1..2-digit java `d`/`M` semantics.
private val ruDate =
    LocalDate.Format {
        day(Padding.NONE)
        chars(".")
        monthNumber(Padding.NONE)
        chars(".")
        year()
    }

/** Output of [toRepositoryParams]: resolved Params for one car plus its skips. */
data class MyCarCarMapping(
    val operations: List<OperationParams>,
    val odometerEntries: List<OdometerEntryParams>,
    val parts: List<PartParams>,
    val tireSets: List<TireSetParams>,
    val insurances: List<InsuranceParams>,
    val plannedItems: List<PlannedMaintenanceParams>,
    val skippedFuel: Int,
    val skippedOther: Int,
)

/**
 * The vehicle row one CarsData element produces. `name` is "$mark $model";
 * [createdAtEpochDay] is passed by the caller (import time) so the mapping
 * stays deterministic in tests.
 */
fun MyCarCarData.toVehicleParams(createdAtEpochDay: Long): VehicleParams =
    VehicleParams(
        // Imported cars carry no user-given name: the app shows them as
        // "make model"; the placeholder only covers a car with neither.
        name =
            if (car.mark.isBlank() && car.model.isBlank()) {
                FALLBACK_VEHICLE_NAME
            } else {
                ""
            },
        make = car.mark,
        model = car.model,
        year = car.year,
        vin = car.vin,
        stsNumber = car.sts,
        createdAtEpochDay = createdAtEpochDay,
    )

/**
 * Maps one parsed car onto repository Params for [vehicleId]. Never throws:
 * rows that cannot be represented (an insurance without a parseable period)
 * are counted in [MyCarCarMapping.skippedOther] instead. Service events carry
 * their works/parts table as items — `details` stays null because the items
 * already hold the structure. Fuel events were already dropped (and counted)
 * by the parser; unknown event types parse into [MyCarCarData.unknownEvents].
 */
fun MyCarCarData.toRepositoryParams(
    vehicleId: Long,
    tireSwapTitleTemplate: String = DEFAULT_TIRE_SWAP_TITLE,
): MyCarCarMapping {
    val odometerEntries =
        odometerEvents.map { event ->
            OdometerEntryParams(vehicleId = vehicleId, epochDay = event.epochDay, km = event.km)
        }
    val operations = mutableListOf<OperationParams>()
    operations += services.map { it.toOperationParams(vehicleId) }
    operations += otherEvents.map { it.toOperationParams(vehicleId) }
    val parts = mutableListOf<PartParams>()
    val tireSets = mutableListOf<TireSetParams>()
    // Every install of a tire set is a swap the owner paid for — surface it in
    // the timeline even when MyCar kept it only inside the set's history.
    val synthesizedSwaps = mutableListOf<OperationParams>()
    for (detail in details) {
        if (detail.isTireSet()) {
            tireSets += detail.toTireSetParams(vehicleId)
            synthesizedSwaps += detail.toSwapOperations(vehicleId, tireSwapTitleTemplate)
        } else {
            parts += detail.toPartParams(vehicleId)
        }
    }
    operations += synthesizedSwaps.filterNot { swap -> operations.any { it.duplicatesTireSwap(swap) } }
    val (insurances, skippedInsurances) = mapInsurances(vehicleId)
    val plannedItems =
        tasks.map { task ->
            PlannedMaintenanceParams(
                vehicleId = vehicleId,
                title = task.name,
                dueEpochDay = task.dueEpochDay,
                dueKm = task.dueKm,
                status = if (task.done) PlannedMaintenanceStatus.DONE else PlannedMaintenanceStatus.PLANNED,
                notes = task.notes,
            )
        }
    return MyCarCarMapping(
        operations = operations,
        odometerEntries = odometerEntries,
        parts = parts,
        tireSets = tireSets,
        insurances = insurances,
        plannedItems = plannedItems,
        skippedFuel = fuelEvents,
        skippedOther = skippedInsurances + unknownEvents,
    )
}

/** A tire set needs `type == "Tires"` AND an explicit summer/winter season. */
private fun MyCarDetailEvent.isTireSet(): Boolean = type == TIRE_TYPE && (season == "summer" || season == "winter")

private fun MyCarServiceEvent.toOperationParams(vehicleId: Long): OperationParams =
    OperationParams(
        vehicleId = vehicleId,
        epochDay = epochDay,
        odometerKm = odometerKm,
        category = serviceTypeToCategory[serviceType] ?: OperationCategory.OTHER,
        title = name,
        details = null,
        // Aggregate costs only exist when the operation has a table; missing
        // item prices count as 0 in the sums.
        partsCost =
            if (items.isEmpty()) {
                null
            } else {
                items.filter { it.kind == OperationItemKind.PART }.sumOf { it.cost ?: 0L }
            },
        laborCost =
            if (items.isEmpty()) {
                null
            } else {
                items.filter { it.kind == OperationItemKind.WORK }.sumOf { it.cost ?: 0L }
            },
        totalCost = totalCost,
        place = adress,
        items =
            items.mapIndexed { index, item ->
                OperationItemParams(kind = item.kind, name = item.name, cost = item.cost, sortOrder = index)
            },
    )

private fun MyCarOtherEvent.toOperationParams(vehicleId: Long): OperationParams =
    OperationParams(
        vehicleId = vehicleId,
        epochDay = epochDay,
        odometerKm = odometerKm,
        category = OperationCategory.OTHER,
        title = name,
        totalCost = totalCost,
    )

/**
 * Kasko/osago free text → insurance rows. A field without a parseable
 * `с DD.MM.YYYY по DD.MM.YYYY` period is skipped (counted); blank fields mean
 * "no policy" and are not counted. The insurer is the text before the period.
 */
private fun MyCarCarData.mapInsurances(vehicleId: Long): Pair<List<InsuranceParams>, Int> {
    val mapped = mutableListOf<InsuranceParams>()
    var skipped = 0
    for ((text, name) in listOf(car.kasko to InsuranceTypeNames.KASKO, car.osago to InsuranceTypeNames.OSAGO)) {
        if (text.isNullOrBlank()) continue
        val match = insurancePeriod.find(text)
        val start = match?.let { it.groupValues[1].toEpochDayOrNull() }
        val end = match?.let { it.groupValues[2].toEpochDayOrNull() }
        if (match == null || start == null || end == null) {
            skipped++
        } else {
            mapped +=
                InsuranceParams(
                    vehicleId = vehicleId,
                    typeName = name,
                    insurer = text.substring(0, match.range.first).trim().ifBlank { null },
                    startEpochDay = start,
                    endEpochDay = end,
                )
        }
    }
    return mapped to skipped
}

/**
 * History decides the lifecycle: the LATEST entry (by date) is authoritative.
 * A last install → ACTIVE at that point; a last remove → REPLACED (the app
 * has no "removed" distinction that survives this mapping) installed at the
 * latest install of that cycle. No history at all → status from `archive`,
 * install points unknown ([PartParams.installedEpochDay] is not nullable, so
 * it falls back to epoch day 0 and the km stays null).
 */
private fun MyCarDetailEvent.toPartParams(vehicleId: Long): PartParams {
    val sorted = history.sortedBy { it.epochDay }
    val latest = sorted.lastOrNull()
    val status: PartStatus
    val installedEpochDay: Long
    val installedKm: Int?
    var removedEpochDay: Long? = null
    var removedKm: Int? = null
    when {
        latest == null -> {
            status = if (archived) PartStatus.REPLACED else PartStatus.ACTIVE
            installedEpochDay = UNKNOWN_EPOCH_DAY
            installedKm = null
        }
        latest.installed -> {
            status = PartStatus.ACTIVE
            installedEpochDay = latest.epochDay
            installedKm = latest.km
        }
        else -> {
            status = PartStatus.REPLACED
            // The last entry is a remove, so every install is before it; fall
            // back to the remove point when the part has no install at all.
            val install = sorted.lastOrNull { it.installed }
            installedEpochDay = install?.epochDay ?: latest.epochDay
            installedKm = install?.km ?: latest.km
            removedEpochDay = latest.epochDay
            removedKm = latest.km
        }
    }
    return PartParams(
        vehicleId = vehicleId,
        name = name,
        tag = type,
        installedEpochDay = installedEpochDay,
        installedKm = installedKm,
        intervalKm = intervalKm,
        intervalMonths = intervalYears?.let { (it * MONTHS_PER_YEAR).roundToInt() },
        status = status,
        notes = compactNotes(article, manufacturer),
        removedEpochDay = removedEpochDay,
        removedKm = removedKm,
    )
}

/**
 * History decides the lifecycle: the LATEST entry (by date) is authoritative.
 * A last install → INSTALLED at that point; a last remove → AWAITING (or
 * RETIRED when archived) with the removal recorded and the install points
 * taken from the latest install of that cycle. No history at all → RETIRED
 * when archived, otherwise AWAITING (never known to be on the car).
 */
private fun MyCarDetailEvent.toTireSetParams(vehicleId: Long): TireSetParams {
    val sorted = history.sortedBy { it.epochDay }
    val latest = sorted.lastOrNull()
    var installedEpochDay: Long? = null
    var installedKm: Int? = null
    var removedEpochDay: Long? = null
    var removedKm: Int? = null
    val status: TireSetStatus =
        when {
            latest == null -> if (archived) TireSetStatus.RETIRED else TireSetStatus.AWAITING
            latest.installed -> {
                installedEpochDay = latest.epochDay
                installedKm = latest.km
                TireSetStatus.INSTALLED
            }
            else -> {
                removedEpochDay = latest.epochDay
                removedKm = latest.km
                // The last entry is a remove, so every install is before it.
                val install = sorted.lastOrNull { it.installed }
                installedEpochDay = install?.epochDay
                installedKm = install?.km
                if (archived) TireSetStatus.RETIRED else TireSetStatus.AWAITING
            }
        }
    return TireSetParams(
        vehicleId = vehicleId,
        brand = name,
        model = null,
        size = null,
        season = if (season == "summer") TireSeason.SUMMER else TireSeason.WINTER,
        status = status,
        installedEpochDay = installedEpochDay,
        installedKm = installedKm,
        removedEpochDay = removedEpochDay,
        removedKm = removedKm,
        notes = compactNotes(article, manufacturer),
        // The row above only describes the latest span; every season the set
        // was driven goes into its history so the mileage sums them all.
        history =
            sorted.map { entry ->
                TireSetEventParams(epochDay = entry.epochDay, installed = entry.installed, km = entry.km)
            },
    )
}

/** `"a: <article>; m: <manufacturer>"`, dropping absent pieces. */
private fun compactNotes(
    article: String?,
    manufacturer: String?,
): String? =
    listOfNotNull(
        article?.let { "a: $it" },
        manufacturer?.let { "m: $it" },
    ).joinToString("; ").ifBlank { null }

private fun String.toEpochDayOrNull(): Long? =
    try {
        LocalDate.parse(this, ruDate).toEpochDays()
    } catch (expected: IllegalArgumentException) {
        // kotlinx-datetime signals parse failures with IllegalArgumentException
        // (DateTimeFormatException is internal); java.time threw DateTimeParseException.
        null
    }
