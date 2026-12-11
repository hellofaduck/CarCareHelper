package com.carcarehelper.app.data.importing

import com.carcarehelper.app.data.db.entity.OperationItemKind
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Common tests of the MyCar JSON parser (kotlinx-serialization tree
 * navigation, no Android runtime needed — the Robolectric runner from the
 * :app era was dropped when the parser moved to commonMain). The embedded
 * fixture mirrors the shape of real MyCar exports; edge cases use minimal
 * inline JSON.
 */
class MyCarJsonParserTest {
    private fun parse(text: String): MyCarParseResult = MyCarJsonParser.parse(text.encodeToByteArray())

    // ---- Regressions found on real exports (2026-11-26) ---------------------
    // The owner's MyCar writes money as decimal STRINGS ("6750.00"); a plain
    // toLongOrNull() rejected them and 18 real operations imported without a
    // total. Values below are invented.

    @Test
    fun decimalMoneyStrings_areRoundedNotDropped() {
        val result =
            parse(
                """
                {"CarsData":[{"car":{"mark":"Volgoda","model":"Sigma"},
                "events":[
                  {"date":"2026-04-08T14:00","name":"Swap","type":"Шиномонтаж","event":"service","probeg":"36900","wallet":"6750.00",
                   "detailes":[{"e":"work","n":"Mount","p":6750}]},
                  {"date":"2026-12-02T14:34","name":"Detailing","type":"Тюнинг","event":"service","probeg":"32000","wallet":"33900.00",
                   "detailes":[]},
                  {"date":"2026-05-04T10:42","event":"probeg","probeg":"21500"},
                  {"date":"2024-06-10T11:10","name":"Big job","type":"ТО","event":"service","probeg":"16411","wallet":"153800.00",
                   "detailes":[{"n":"Fluid","p":"1900.50","q":2}]}
                ]}],"Stock":[],"Notes":[]}
                """.trimIndent(),
            )

        assertTrue(result.errors.isEmpty(), "expected no errors, got ${result.errors}")
        val car = result.data.cars.single()
        assertEquals(6750L, car.services.first { it.name == "Swap" }.totalCost)
        assertEquals(33900L, car.services.first { it.name == "Detailing" }.totalCost)
        assertEquals(153800L, car.services.first { it.name == "Big job" }.totalCost)
        // Fractional item price rounds half-up instead of vanishing.
        assertEquals(
            1901L,
            car.services
                .first { it.name == "Big job" }
                .items
                .single()
                .cost,
        )
        assertEquals(21500, car.odometerEvents.single().km)
    }

    @Test
    fun serviceWithoutName_fallsBackToItsTypeLabel() {
        val result =
            parse(
                """
                {"CarsData":[{"car":{"mark":"Volgoda","model":"Sigma"},
                "events":[
                  {"date":"2022-11-23T21:06","type":"Другое","event":"service","probeg":"68723","wallet":"6724.00",
                   "detailes":[{"n":"Jump starter","p":6724,"q":1}]},
                  {"date":"2022-11-13T11:30","type":"Шиномонтаж","event":"service","probeg":"68610","wallet":"2080.00",
                   "detailes":[{"e":"work","n":"Mount","p":2080}]}
                ]}],"Stock":[],"Notes":[]}
                """.trimIndent(),
            )

        assertTrue(result.errors.isEmpty(), "expected no errors, got ${result.errors}")
        val names =
            result.data.cars
                .single()
                .services
                .map { it.name }
        assertEquals(listOf("Другое", "Шиномонтаж"), names)
    }

    @Test
    fun recurringTask_nextDueDateIsTheDeadline_previousRunIsNot() {
        // Shape of a real recurring task: `date` is the next due date, two
        // years after the previous run in `task_date`; `task_probeg` is the
        // odometer at that previous run. Figures below are invented.
        val result =
            parse(
                """
                {"CarsData":[{"car":{"mark":"Volgoda","model":"Sigma"},
                "tasks":[{"name":"Radiator flush","type":"ТО","date":"2028-05-04T00:00","done":false,
                          "task_date":"2026-05-04","task_probeg":"21500","adress":"Service"}],
                "events":[]}],"Stock":[],"Notes":[]}
                """.trimIndent(),
            )

        assertTrue(result.errors.isEmpty(), "expected no errors, got ${result.errors}")
        val task =
            result.data.cars
                .single()
                .tasks
                .single()
        assertEquals(LocalDate.parse("2028-05-04").toEpochDays(), task.dueEpochDay)
        // The odometer of the previous run is not a due odometer.
        assertEquals(null, task.dueKm)
    }

    @Test
    fun fixture_parsesCar_tasks_andEvents() {
        val result = MyCarJsonParser.parse(MYCAR_ANONYMIZED_JSON.encodeToByteArray())

        assertTrue(result.errors.isEmpty(), "expected no errors, got ${result.errors}")
        assertEquals(0, result.data.stockCount)
        assertEquals(1, result.data.notesCount)
        assertEquals(1, result.data.cars.size)

        val car = result.data.cars[0]
        assertEquals("Volgoda", car.car.mark)
        assertEquals("Sigma 2.4", car.car.model)
        assertEquals(2018, car.car.year)
        assertEquals("X0S1GM4A2018F1CT10", car.car.vin)
        assertEquals("77АБ123456", car.car.sts)
        assertEquals("Финт Страхование с 15.03.2026 по 14.03.2027", car.car.kasko)
        assertEquals("Страховая Фикция+ (номер полиса не сохранён)", car.car.osago)

        assertEquals(1, car.tasks.size)
        assertEquals(2, car.odometerEvents.size)
        assertEquals(1, car.services.size)
        assertEquals(1, car.otherEvents.size)
        assertEquals(4, car.details.size)
        // The fuel event is dropped on purpose and only counted.
        assertEquals(1, car.fuelEvents)
        assertEquals(0, car.unknownEvents)

        assertEquals(LocalDate.parse("2026-11-05").toEpochDays(), car.odometerEvents[0].epochDay)
        assertEquals(43730, car.odometerEvents[0].km)
        assertEquals(LocalDate.parse("2026-06-10").toEpochDays(), car.odometerEvents[1].epochDay)
        assertEquals(39100, car.odometerEvents[1].km)

        val service = car.services[0]
        assertEquals(LocalDate.parse("2026-06-08").toEpochDays(), service.epochDay)
        assertEquals("Четвёртое ТО", service.name)
        assertEquals("ТО", service.serviceType)
        assertEquals(38950, service.odometerKm)
        assertEquals(18400L, service.totalCost)
        assertEquals("Сервис Фикция, г. Волжск", service.adress)
        assertEquals(
            listOf(OperationItemKind.WORK, OperationItemKind.WORK, OperationItemKind.PART),
            service.items.map { it.kind },
        )
        assertEquals(listOf(6000L, 2400L, 1200L), service.items.map { it.cost })

        val other = car.otherEvents[0]
        assertEquals("Мойка и химчистка", other.name)
        assertEquals(33000, other.odometerKm)
        assertEquals(1500L, other.totalCost)

        val task = car.tasks[0]
        assertEquals("Замена масла ДВС", task.name)
        assertEquals(LocalDate.parse("2026-12-01").toEpochDays(), task.dueEpochDay)
        assertEquals(45000, task.dueKm)
        assertFalse(task.done)
        assertEquals("Сервис Фикция, г. Волжск", task.notes)

        val summer = car.details.first { it.season == "summer" }
        assertEquals("Tires", summer.type)
        assertFalse(summer.archived)
        assertEquals(5.0, summer.intervalYears!!, 0.0)
        assertEquals(50000, summer.intervalKm)
        assertEquals(2, summer.history.size)
        assertTrue(summer.history[0].installed)
        assertFalse(summer.history[1].installed)
        assertEquals(LocalDate.parse("2025-10-10").toEpochDays(), summer.history[1].epochDay)
        assertEquals(36200, summer.history[1].km)
    }

    @Test
    fun malformedEvent_reportsError_andKeepsGoing() {
        val result =
            parse(
                """
                {"CarsData":[{"car":{"mark":"A","model":"B"},"events":[
                  {"event":"probeg","date":"не-дата","probeg":"100"},
                  {"event":"probeg","date":"2026-01-02T08:00","probeg":"200"}
                ]}],"Stock":[],"Notes":[]}
                """.trimIndent(),
            )

        assertEquals(1, result.errors.size)
        assertTrue(result.errors[0].path.endsWith("events[0]"))
        val car = result.data.cars.single()
        assertEquals(1, car.odometerEvents.size)
        assertEquals(200, car.odometerEvents[0].km)
    }

    @Test
    fun bomPrefix_isTolerated() {
        val result =
            parse(
                "\uFEFF{\"CarsData\":[{\"car\":{\"mark\":\"A\",\"model\":\"B\"}}],\"Stock\":[],\"Notes\":[]}",
            )

        assertTrue(result.errors.isEmpty(), result.errors.toString())
        assertEquals(1, result.data.cars.size)
    }

    @Test
    fun notJson_atAll_yieldsSingleError_andNoCars() {
        val result = parse("Сервис\nДата;Пробег;Вид сервиса")

        assertTrue(result.data.cars.isEmpty())
        assertEquals(1, result.errors.size)
        assertEquals("$", result.errors[0].path)
    }

    @Test
    fun missingCarsData_yieldsError() {
        val result = parse("{}")

        assertTrue(result.data.cars.isEmpty())
        assertEquals(1, result.errors.size)
    }

    @Test
    fun unknownEventType_isCounted_andErrored() {
        val result =
            parse(
                """
                {"CarsData":[{"car":{"mark":"A","model":"B"},"events":[
                  {"event":"wash","date":"2026-01-02T08:00"}
                ]}],"Stock":[],"Notes":[]}
                """.trimIndent(),
            )

        val car = result.data.cars.single()
        assertEquals(1, car.unknownEvents)
        assertEquals(1, result.errors.size)
        assertTrue(result.errors[0].reason.contains("wash"))
    }

    @Test
    fun missingCarObject_skipsElement_withError() {
        val result = parse("""{"CarsData":[{"tasks":[]}],"Stock":[],"Notes":[]}""")

        assertTrue(result.data.cars.isEmpty())
        assertEquals(1, result.errors.size)
        assertTrue(result.errors[0].reason.contains("car"))
    }

    @Test
    fun multiCarFile_parsesEveryElement() {
        val result =
            parse(
                """
                {"CarsData":[
                  {"car":{"mark":"A","model":"1"},
                   "events":[{"event":"probeg","date":"2026-01-01T00:00","probeg":"10"}]},
                  {"car":{"mark":"B","model":"2"},"events":[{"event":"fuel"}]}
                ],"Stock":[],"Notes":[]}
                """.trimIndent(),
            )

        assertTrue(result.errors.isEmpty(), result.errors.toString())
        assertEquals(2, result.data.cars.size)
        assertEquals(
            1,
            result.data.cars[0]
                .odometerEvents.size,
        )
        assertEquals(1, result.data.cars[1].fuelEvents)
    }

    @Test
    fun serviceItem_withoutPrice_keepsNull_andZeroStaysZero() {
        val result =
            parse(
                """
                {"CarsData":[{"car":{"mark":"A","model":"B"},"events":[
                  {"event":"service","date":"2026-01-02T08:00","name":"S","detailes":[
                    {"n":"Без цены"},
                    {"n":"Нулевая цена","p":0},
                    {"e":"work","n":"Работа без цены"},
                    {"e":"work","n":"Работа с ценой","p":500}
                  ]}
                ]}],"Stock":[],"Notes":[]}
                """.trimIndent(),
            )

        val items =
            result.data.cars
                .single()
                .services
                .single()
                .items
        assertEquals(
            listOf(
                MyCarServiceItem(OperationItemKind.PART, "Без цены", null),
                MyCarServiceItem(OperationItemKind.PART, "Нулевая цена", 0L),
                MyCarServiceItem(OperationItemKind.WORK, "Работа без цены", null),
                MyCarServiceItem(OperationItemKind.WORK, "Работа с ценой", 500L),
            ),
            items,
        )
    }

    @Test
    fun badHistoryEntry_reportsError_butGoodEntriesSurvive() {
        val result =
            parse(
                """
                {"CarsData":[{"car":{"mark":"A","model":"B"},"events":[
                  {"event":"detail","name":"D","type":"Запчасть","season":"false","history":[
                    {"date":"2024-01-01","event":"install","probeg":10},
                    {"date":"не-дата","event":"install","probeg":20},
                    {"date":"2025-01-01","event":"remove","probeg":30}
                  ]}
                ]}],"Stock":[],"Notes":[]}
                """.trimIndent(),
            )

        assertEquals(1, result.errors.size)
        assertTrue(result.errors[0].path.endsWith("history[1]"))
        val history =
            result.data.cars
                .single()
                .details
                .single()
                .history
        assertEquals(2, history.size)
        assertEquals(30, history[1].km)
    }
}
