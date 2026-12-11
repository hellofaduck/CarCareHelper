@file:Suppress("InvalidPackageDeclaration")

// `import` is a hard Kotlin keyword, so the package segment is `importing`
// while the directory keeps the mandated `data/import` name; the detekt
// package-to-folder rule is suppressed for that reason only.

package com.carcarehelper.app.data.importing

import com.carcarehelper.app.data.db.entity.OperationItemKind
import kotlinx.datetime.LocalDate
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlin.math.floor

/** Where a problem was found, as a JSON path (`CarsData[0].events[3]`). */
data class MyCarParseError(
    val path: String,
    val reason: String,
)

/** The raw `car` object of one CarsData element; insurance fields stay free text. */
data class MyCarCarInfo(
    val mark: String,
    val model: String,
    val year: Int?,
    val vin: String?,
    val sts: String?,
    val osago: String?,
    val kasko: String?,
)

/** One `tasks[]` entry → planned maintenance. */
data class MyCarTask(
    val name: String,
    val dueEpochDay: Long?,
    val dueKm: Int?,
    val done: Boolean,
    val notes: String?,
)

/** One `events[]` entry of kind `probeg` → an odometer reading. */
data class MyCarOdometerEvent(
    val epochDay: Long,
    val km: Int,
)

/** One priced line of a service event's `detailes` array. */
data class MyCarServiceItem(
    val kind: OperationItemKind,
    val name: String,
    val cost: Long?,
)

/** One `events[]` entry of kind `service` → a timeline operation. */
data class MyCarServiceEvent(
    val epochDay: Long,
    val odometerKm: Int?,
    val serviceType: String?,
    val name: String,
    val adress: String?,
    val totalCost: Long?,
    val items: List<MyCarServiceItem>,
)

/** One `events[]` entry of kind `other` → an OTHER-category operation. */
data class MyCarOtherEvent(
    val epochDay: Long,
    val odometerKm: Int?,
    val name: String,
    val totalCost: Long?,
)

/** One install/remove point of a `detail` event's history. */
data class MyCarDetailHistoryEntry(
    val epochDay: Long,
    val installed: Boolean,
    val km: Int?,
)

/**
 * One `events[]` entry of kind `detail` → a wear part or a tire set (the
 * mapper decides). `dateEnd` is an interval in YEARS in the source format.
 */
data class MyCarDetailEvent(
    val name: String,
    val type: String?,
    val season: String?,
    val archived: Boolean,
    val intervalYears: Double?,
    val intervalKm: Int?,
    val article: String?,
    val manufacturer: String?,
    val history: List<MyCarDetailHistoryEntry>,
)

/** One CarsData element: the car plus everything hanging off it. */
data class MyCarCarData(
    val car: MyCarCarInfo,
    val tasks: List<MyCarTask>,
    val odometerEvents: List<MyCarOdometerEvent>,
    val services: List<MyCarServiceEvent>,
    val otherEvents: List<MyCarOtherEvent>,
    val details: List<MyCarDetailEvent>,
    val fuelEvents: Int,
    val unknownEvents: Int,
)

/** Whole-file parse output; Stock/Notes are counted, never modeled. */
data class MyCarFileData(
    val cars: List<MyCarCarData>,
    val stockCount: Int,
    val notesCount: Int,
)

/** Tolerant parse outcome: good data in [data], problems in [errors]. */
data class MyCarParseResult(
    val data: MyCarFileData,
    val errors: List<MyCarParseError>,
)

/**
 * Tolerant parser for the MyCar app's JSON backup:
 * `{"CarsData":[{"car":{...},"tasks":[...],"events":[...]}],"Stock":[],"Notes":[]}`.
 *
 * Structural rows (a bad date, a missing name, a non-object element) land in
 * [MyCarParseResult.errors] and parsing continues. Optional numeric fields
 * (wallet, prices, km) degrade to null instead of failing their row. Fuel
 * events are dropped at parse time and only counted ([MyCarCarData.fuelEvents]
 * — refueling is out of scope for this app); Stock/Notes are counted only.
 * The input bytes are fully read into memory up front (the pre-KMP API took an
 * InputStream); the array is never mutated.
 *
 * Uses kotlinx-serialization JSON tree navigation (multiplatform — no
 * Android-framework org.json); the Android org.json tolerance semantics of
 * `optString`/`optBoolean`/`optXXX` are reproduced in the private helpers.
 */
object MyCarJsonParser {
    private const val BOM = "\uFEFF"

    /** Takes the raw file bytes; UTF-8 is the export's encoding. */
    fun parse(input: ByteArray): MyCarParseResult {
        val text = input.decodeToString().removePrefix(BOM)
        val root =
            try {
                jsonObjectRoot(text)
            } catch (e: SerializationException) {
                return MyCarParseResult(
                    data = MyCarFileData(emptyList(), stockCount = 0, notesCount = 0),
                    errors = listOf(MyCarParseError(path = "$", reason = "Not a JSON object: ${e.message}")),
                )
            }
        val errors = mutableListOf<MyCarParseError>()
        val cars = mutableListOf<MyCarCarData>()
        val carsData = root["CarsData"] as? JsonArray
        if (carsData == null) {
            errors += MyCarParseError(path = "$", reason = "Missing CarsData array")
        } else {
            for (i in carsData.indices) {
                val path = "CarsData[$i]"
                val element = carsData[i] as? JsonObject
                if (element == null) {
                    errors += MyCarParseError(path, "Not a JSON object")
                    continue
                }
                val sink = CarSink()
                sink.parse(element, path)
                if (sink.hasCar) cars += sink.carData()
                errors += sink.errors
            }
        }
        return MyCarParseResult(
            data =
                MyCarFileData(
                    cars = cars,
                    stockCount = (root["Stock"] as? JsonArray)?.size ?: 0,
                    notesCount = (root["Notes"] as? JsonArray)?.size ?: 0,
                ),
            errors = errors,
        )
    }

    /** Accumulates one CarsData element: the car, its tasks/events and errors. */
    private class CarSink {
        private lateinit var car: MyCarCarInfo
        private val tasks = mutableListOf<MyCarTask>()
        private val odometerEvents = mutableListOf<MyCarOdometerEvent>()
        private val services = mutableListOf<MyCarServiceEvent>()
        private val otherEvents = mutableListOf<MyCarOtherEvent>()
        private val details = mutableListOf<MyCarDetailEvent>()
        private var fuelEvents = 0
        private var unknownEvents = 0
        val errors = mutableListOf<MyCarParseError>()

        /** False when the element had no usable `car` object — nothing to import. */
        val hasCar: Boolean get() = ::car.isInitialized

        fun parse(
            element: JsonObject,
            path: String,
        ) {
            val carObject = element["car"] as? JsonObject
            if (carObject == null) {
                errors += MyCarParseError(path, "Missing car object")
                return
            }
            car =
                MyCarCarInfo(
                    mark = carObject.trimmed("mark"),
                    model = carObject.trimmed("model"),
                    year = carObject.flexibleInt("year"),
                    vin = carObject.trimmedOrNull("vin"),
                    sts = carObject.trimmedOrNull("sts"),
                    osago = carObject.trimmedOrNull("osago"),
                    kasko = carObject.trimmedOrNull("kasko"),
                )
            parseTasks(element["tasks"] as? JsonArray, path)
            parseEvents(element["events"] as? JsonArray, path)
        }

        fun carData(): MyCarCarData =
            MyCarCarData(
                car = car,
                tasks = tasks,
                odometerEvents = odometerEvents,
                services = services,
                otherEvents = otherEvents,
                details = details,
                fuelEvents = fuelEvents,
                unknownEvents = unknownEvents,
            )

        private fun parseTasks(
            tasksArray: JsonArray?,
            path: String,
        ) {
            if (tasksArray == null) return
            for (i in tasksArray.indices) {
                val taskPath = "$path.tasks[$i]"
                val task = tasksArray[i] as? JsonObject
                val name = task?.trimmedOrNull("name")
                // A task with a broken task_date cannot be placed on a
                // timeline — the whole row is dropped into errors. An absent
                // or null task_date simply means "no due date".
                val rawTaskDate = task?.trimmedOrNull("task_date")
                val lastRunEpochDay = rawTaskDate?.let(::epochDayOrNull)
                val brokenDate = rawTaskDate != null && lastRunEpochDay == null
                // A recurring task carries two dates: `date` is the NEXT due
                // date, `task_date` the previous run, and `task_probeg` is the
                // odometer at that run — not a due odometer. A task with a
                // single date has it as its due date.
                val nextDueEpochDay = task?.trimmedOrNull("date")?.let(::epochDayOrNull)
                val isRecurring = nextDueEpochDay != null
                if (task == null || name == null || brokenDate) {
                    errors += MyCarParseError(taskPath, "Task needs a name and a valid task_date")
                    continue
                }
                tasks +=
                    MyCarTask(
                        name = name,
                        dueEpochDay = nextDueEpochDay ?: lastRunEpochDay,
                        dueKm = if (isRecurring) null else task.flexibleInt("task_probeg"),
                        done = task.optBoolean("done", false),
                        notes = task.trimmedOrNull("adress"),
                    )
            }
        }

        private fun parseEvents(
            events: JsonArray?,
            path: String,
        ) {
            if (events == null) return
            for (i in events.indices) {
                val eventPath = "$path.events[$i]"
                val event = events[i] as? JsonObject
                if (event == null) {
                    errors += MyCarParseError(eventPath, "Not a JSON object")
                    continue
                }
                when (val type = event.trimmedOrNull("event")) {
                    "probeg" -> parseProbeg(event, eventPath)
                    "service" -> parseService(event, eventPath)
                    "other" -> parseOther(event, eventPath)
                    "detail" -> parseDetail(event, eventPath)
                    "fuel" -> fuelEvents++
                    else -> {
                        unknownEvents++
                        errors += MyCarParseError(eventPath, "Unknown event type '${type ?: ""}'")
                    }
                }
            }
        }

        private fun parseProbeg(
            event: JsonObject,
            path: String,
        ) {
            val epochDay = epochDayOrNull(event.trimmedOrNull("date"))
            val km = event.flexibleInt("probeg")
            if (epochDay == null || km == null) {
                errors += MyCarParseError(path, "Odometer event needs a valid date and probeg")
                return
            }
            odometerEvents += MyCarOdometerEvent(epochDay, km)
        }

        private fun parseService(
            event: JsonObject,
            path: String,
        ) {
            val epochDay = epochDayOrNull(event.trimmedOrNull("date"))
            if (epochDay == null) {
                errors += MyCarParseError(path, "Service event needs a valid date")
                return
            }
            // Real exports contain unnamed service events (the record was kept
            // only for its item rows, e.g. a jump starter or a bare tire swap);
            // fall back to the localized type label instead of dropping them.
            val name = event.trimmedOrNull("name") ?: event.trimmedOrNull("type") ?: "Service"
            services +=
                MyCarServiceEvent(
                    epochDay = epochDay,
                    odometerKm = event.flexibleInt("probeg"),
                    serviceType = event.trimmedOrNull("type"),
                    name = name,
                    adress = event.trimmedOrNull("adress"),
                    totalCost = event.flexibleLong("wallet"),
                    items = parseServiceItems(event["detailes"] as? JsonArray, path),
                )
        }

        /** `{"e":"work","n":…,"p":…}` rows are WORK items, everything else a PART item. */
        private fun parseServiceItems(
            detailes: JsonArray?,
            path: String,
        ): List<MyCarServiceItem> {
            if (detailes == null) return emptyList()
            val items = mutableListOf<MyCarServiceItem>()
            for (i in detailes.indices) {
                val itemPath = "$path.detailes[$i]"
                val item = detailes[i] as? JsonObject
                val name = item?.trimmedOrNull("n")
                if (item == null || name == null) {
                    errors += MyCarParseError(itemPath, "Service item needs a name")
                    continue
                }
                // `{"e":"work",…}` rows are WORK items, everything else a PART item.
                val kind =
                    if (item.trimmedOrNull("e") == "work") OperationItemKind.WORK else OperationItemKind.PART
                items +=
                    MyCarServiceItem(
                        kind = kind,
                        name = name,
                        // An explicit 0 stays 0; only a missing value becomes null.
                        cost = item.flexibleLong("p"),
                    )
            }
            return items
        }

        private fun parseOther(
            event: JsonObject,
            path: String,
        ) {
            val epochDay = epochDayOrNull(event.trimmedOrNull("date"))
            val name = event.trimmedOrNull("name")
            if (epochDay == null || name == null) {
                errors += MyCarParseError(path, "Other event needs a valid date and name")
                return
            }
            // name is mandatory for "other" (it IS the record's whole title)
            otherEvents +=
                MyCarOtherEvent(
                    epochDay = epochDay,
                    odometerKm = event.flexibleInt("probeg"),
                    name = name,
                    totalCost = event.flexibleLong("wallet"),
                )
        }

        private fun parseDetail(
            event: JsonObject,
            path: String,
        ) {
            val name = event.trimmedOrNull("name")
            if (name == null) {
                errors += MyCarParseError(path, "Detail event needs a name")
                return
            }
            details +=
                MyCarDetailEvent(
                    name = name,
                    type = event.trimmedOrNull("type"),
                    season = event.trimmedOrNull("season"),
                    archived = event.optBoolean("archive", false),
                    intervalYears = event.flexibleDouble("dateEnd"),
                    intervalKm = event.flexibleInt("probegEnd"),
                    article = event.trimmedOrNull("a"),
                    manufacturer = event.trimmedOrNull("m"),
                    history = parseHistory(event["history"] as? JsonArray, path),
                )
        }

        private fun parseHistory(
            history: JsonArray?,
            path: String,
        ): List<MyCarDetailHistoryEntry> {
            if (history == null) return emptyList()
            val entries = mutableListOf<MyCarDetailHistoryEntry>()
            for (i in history.indices) {
                val entryPath = "$path.history[$i]"
                val entry = history[i] as? JsonObject
                val epochDay = entry?.let { epochDayOrNull(it.trimmedOrNull("date")) }
                val kind = entry?.trimmedOrNull("event")
                val knownKind = kind == "install" || kind == "remove"
                if (entry == null || epochDay == null || !knownKind) {
                    errors += MyCarParseError(entryPath, "History entry needs a valid date and event install/remove")
                    continue
                }
                entries +=
                    MyCarDetailHistoryEntry(
                        epochDay = epochDay,
                        installed = kind == "install",
                        km = entry.flexibleInt("probeg"),
                    )
            }
            return entries
        }
    }
}

/**
 * Tree-navigation replacement for the `org.json.JSONObject(text)` constructor:
 * kotlinx hands back any JSON element, the parser needs the root object and an
 * exception otherwise — exactly what org.json threw for unparsable text and
 * non-object roots alike (caught as one `$` error in [MyCarJsonParser.parse]).
 */
private fun jsonObjectRoot(text: String): JsonObject =
    Json.parseToJsonElement(text) as? JsonObject
        ?: throw SerializationException("Value cannot be converted to JSONObject")

/** `"2026-11-05T12:08"` / `"2026-11-05"` → epoch day; null when unparsable. */
private fun epochDayOrNull(text: String?): Long? {
    if (text.isNullOrBlank()) return null
    val datePart = text.substringBefore('T').substringBefore(' ').trim()
    return try {
        LocalDate.parse(datePart).toEpochDays()
    } catch (expected: IllegalArgumentException) {
        // kotlinx-datetime signals parse failures with IllegalArgumentException
        // (DateTimeFormatException is internal); java.time threw DateTimeParseException.
        null
    }
}

/**
 * Android org.json `optString` semantics: the string content, coercing
 * numbers/booleans to their text and nested structures to their JSON text;
 * the empty string when the key is missing or JSON null.
 */
private fun JsonObject.optString(key: String): String =
    when (val value = this[key]) {
        null, is JsonNull -> ""
        is JsonPrimitive -> value.content
        else -> value.toString()
    }

private fun JsonObject.trimmed(key: String): String = optString(key).trim()

/** Trimmed non-blank value, or null when absent/null/blank. */
private fun JsonObject.trimmedOrNull(key: String): String? = optString(key).trim().ifBlank { null }

/**
 * Long from a JSON number or numeric string (`"21500"`), or null when absent
 * or unparsable. Real exports carry money as decimal strings ("6750.00",
 * "33900.00") and quantities as fractions (1.5 l): those round half-up instead
 * of being dropped by a plain integer parse.
 */
private fun JsonObject.flexibleLong(key: String): Long? {
    val text = (this[key] as? JsonPrimitive)?.contentOrNull?.trim() ?: return null
    // floor(x + 0.5).toLong() is the commonMain equivalent of java.lang.Math.round:
    // rounds ties towards positive infinity and saturates at the Long bounds
    // (NaN maps to 0), exactly like the JVM API it replaces.
    return text.toLongOrNull() ?: text.toDoubleOrNull()?.let { floor(it + 0.5).toLong() }
}

private fun JsonObject.flexibleInt(key: String): Int? =
    flexibleLong(key)?.takeIf { it in Int.MIN_VALUE..Int.MAX_VALUE }?.toInt()

private fun JsonObject.flexibleDouble(key: String): Double? =
    (this[key] as? JsonPrimitive)?.contentOrNull?.trim()?.toDoubleOrNull()

/**
 * Android org.json `optBoolean` semantics: JSON booleans and (case
 * insensitively) the strings "true"/"false" are accepted, everything else —
 * including numbers — falls back to [default]. kotlinx's `booleanOrNull` is
 * case sensitive, so the coercion is spelled out here.
 */
private fun JsonObject.optBoolean(
    key: String,
    default: Boolean,
): Boolean {
    val content = (this[key] as? JsonPrimitive)?.contentOrNull ?: return default
    return when (content.lowercase()) {
        "true" -> true
        "false" -> false
        else -> default
    }
}
