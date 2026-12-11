package com.carcarehelper.app.data.importing

import com.carcarehelper.app.data.db.entity.InsuranceType
import com.carcarehelper.app.data.db.entity.OperationCategory
import com.carcarehelper.app.data.db.entity.OperationItemKind
import com.carcarehelper.app.data.db.entity.PartStatus
import com.carcarehelper.app.data.db.entity.PlannedMaintenanceStatus
import com.carcarehelper.app.data.db.entity.TireSeason
import com.carcarehelper.app.data.db.entity.TireSetStatus
import com.carcarehelper.app.data.repository.TireSetEventParams
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * Plain JVM tests of the MyCar → repository Params mapping, built from
 * hand-made intermediate models (no JSON, no Android). Mirrors the coverage
 * of LegacyMapperTest.
 */
class MyCarRepositoryMapperTest {
    private val vehicleId = 42L
    private val createdAt = 20_000L

    private fun carData(
        car: MyCarCarInfo = MyCarCarInfo("Volgoda", "Sigma 2.4", 2018, "VIN123", "STS456", osago = null, kasko = null),
        tasks: List<MyCarTask> = emptyList(),
        odometerEvents: List<MyCarOdometerEvent> = emptyList(),
        services: List<MyCarServiceEvent> = emptyList(),
        otherEvents: List<MyCarOtherEvent> = emptyList(),
        details: List<MyCarDetailEvent> = emptyList(),
    ): MyCarCarData =
        MyCarCarData(
            car = car,
            tasks = tasks,
            odometerEvents = odometerEvents,
            services = services,
            otherEvents = otherEvents,
            details = details,
            fuelEvents = 0,
            unknownEvents = 0,
        )

    private fun epochDay(date: String): Long = LocalDate.parse(date).toEpochDays()

    /** A detail with only name/type/archive set — no intervals, no history. */
    private fun noHistoryDetail(
        name: String,
        type: String,
        archived: Boolean,
    ): MyCarDetailEvent =
        MyCarDetailEvent(
            name = name,
            type = type,
            season = "false",
            archived = archived,
            intervalYears = null,
            intervalKm = null,
            article = null,
            manufacturer = null,
            history = emptyList(),
        )

    @Test
    fun vehicleParams_nameIsMarkAndModel_withAllCarFields() {
        val params = carData().toVehicleParams(createdAt)

        // Imported cars carry no user-given name; they display as "make model".
        assertEquals("", params.name)
        assertEquals("Volgoda Sigma 2.4", listOf(params.make, params.model).joinToString(" "))
        assertEquals("Volgoda", params.make)
        assertEquals("Sigma 2.4", params.model)
        assertEquals(2018, params.year)
        assertEquals("VIN123", params.vin)
        assertEquals("STS456", params.stsNumber)
        assertEquals(createdAt, params.createdAtEpochDay)
    }

    @Test
    fun vehicleParams_blankMarkAndModel_fallsBackToPlaceholder() {
        val params =
            carData(car = MyCarCarInfo("", "", null, null, null, null, null))
                .toVehicleParams(createdAt)

        assertEquals("Imported car", params.name)
    }

    @Test
    fun services_mapTypeToCategory_andAggregateCosts() {
        val service =
            MyCarServiceEvent(
                epochDay = epochDay("2026-06-08"),
                odometerKm = 38950,
                serviceType = "ТО",
                name = "Четвёртое ТО",
                adress = "Сервис",
                totalCost = 18400L,
                items =
                    listOf(
                        MyCarServiceItem(OperationItemKind.WORK, "Работа", 6000L),
                        MyCarServiceItem(OperationItemKind.PART, "Деталь", 1200L),
                        MyCarServiceItem(OperationItemKind.PART, "Без цены", null),
                    ),
            )

        val mapping = carData(services = listOf(service)).toRepositoryParams(vehicleId)
        val operation = mapping.operations.single()

        assertEquals(vehicleId, operation.vehicleId)
        assertEquals(epochDay("2026-06-08"), operation.epochDay)
        assertEquals(38950, operation.odometerKm)
        assertEquals(OperationCategory.MAINTENANCE, operation.category)
        assertEquals("Четвёртое ТО", operation.title)
        assertNull(operation.details)
        assertEquals(1200L, operation.partsCost)
        assertEquals(6000L, operation.laborCost)
        assertEquals(18400L, operation.totalCost)
        assertEquals("Сервис", operation.place)
        assertEquals(listOf(0, 1, 2), operation.items.map { it.sortOrder })
        assertEquals(listOf(6000L, 1200L, null), operation.items.map { it.cost })
    }

    @Test
    fun services_withoutItems_haveNoAggregateCosts() {
        val service =
            MyCarServiceEvent(
                epochDay = epochDay("2026-06-08"),
                odometerKm = null,
                serviceType = "НЛО",
                name = "Непонятный тип",
                adress = null,
                totalCost = 100L,
                items = emptyList(),
            )

        val operation = carData(services = listOf(service)).toRepositoryParams(vehicleId).operations.single()

        // Unknown source type degrades to OTHER, not to an error.
        assertEquals(OperationCategory.OTHER, operation.category)
        assertNull(operation.partsCost)
        assertNull(operation.laborCost)
        assertEquals(100L, operation.totalCost)
        assertNull(operation.odometerKm)
    }

    @Test
    fun serviceTypes_mapToKnownCategories() {
        val expected =
            mapOf(
                "ТО" to OperationCategory.MAINTENANCE,
                "Ремонт" to OperationCategory.REPAIR,
                "Замена" to OperationCategory.REPAIR,
                "Тюнинг" to OperationCategory.TUNING,
                "Шиномонтаж" to OperationCategory.TIRE_SERVICE,
                "Запчасть" to OperationCategory.PART,
                "Другое" to OperationCategory.OTHER,
            )
        val services =
            expected.keys.mapIndexed { index, type ->
                MyCarServiceEvent(
                    epochDay = index.toLong(),
                    odometerKm = null,
                    serviceType = type,
                    name = "S",
                    adress = null,
                    totalCost = null,
                    items = emptyList(),
                )
            }

        val operations = carData(services = services).toRepositoryParams(vehicleId).operations

        assertEquals(expected.values.toList(), operations.sortedBy { it.epochDay }.map { it.category })
    }

    @Test
    fun otherEvents_becomeOtherOperations() {
        val other =
            MyCarOtherEvent(epochDay = epochDay("2025-09-12"), odometerKm = 33000, name = "Мойка", totalCost = 1500L)

        val operation = carData(otherEvents = listOf(other)).toRepositoryParams(vehicleId).operations.single()

        assertEquals(OperationCategory.OTHER, operation.category)
        assertEquals("Мойка", operation.title)
        assertEquals(1500L, operation.totalCost)
        assertEquals(33000, operation.odometerKm)
    }

    @Test
    fun insurances_kaskoPeriodParsed_osagoWithoutDatesSkipped() {
        val car =
            MyCarCarInfo(
                mark = "Volgoda",
                model = "Sigma",
                year = null,
                vin = null,
                sts = null,
                osago = "Страховая Фикция+ (без дат)",
                kasko = "Финт Страхование с 15.03.2026 по 14.03.2027",
            )

        val mapping = carData(car = car).toRepositoryParams(vehicleId)

        val insurance = mapping.insurances.single()
        assertEquals(vehicleId, insurance.vehicleId)
        assertEquals(InsuranceType.KASKO, insurance.type)
        assertEquals("Финт Страхование", insurance.insurer)
        assertEquals(epochDay("2026-03-15"), insurance.startEpochDay)
        assertEquals(epochDay("2027-03-14"), insurance.endEpochDay)
        assertNull(insurance.cost)
        // The undated osago field is skipped, visibly counted.
        assertEquals(1, mapping.skippedOther)
    }

    @Test
    fun insurances_blankFieldsAreNotSkipped() {
        val mapping = carData().toRepositoryParams(vehicleId)

        assertEquals(0, mapping.skippedOther)
    }

    @Test
    fun part_activeWithIntervals_dateEndYearsBecomeMonths() {
        val detail =
            MyCarDetailEvent(
                name = "Аккумулятор",
                type = "Запчасть",
                season = "false",
                archived = false,
                intervalYears = 3.0,
                intervalKm = 60000,
                article = "AB-60",
                manufacturer = "ФикцияПартс",
                history = listOf(MyCarDetailHistoryEntry(epochDay("2025-05-10"), installed = true, km = 30000)),
            )

        val part = carData(details = listOf(detail)).toRepositoryParams(vehicleId).parts.single()

        assertEquals(PartStatus.ACTIVE, part.status)
        assertEquals(epochDay("2025-05-10"), part.installedEpochDay)
        assertEquals(30000, part.installedKm)
        assertEquals(60000, part.intervalKm)
        assertEquals(36, part.intervalMonths)
        assertEquals("Запчасть", part.tag)
        assertEquals("a: AB-60; m: ФикцияПартс", part.notes)
    }

    @Test
    fun part_lastEntryRemove_isReplaced_atLatestInstallPoint() {
        val detail =
            MyCarDetailEvent(
                name = "Колодки",
                type = "Запчасть",
                season = "false",
                archived = false,
                intervalYears = null,
                intervalKm = null,
                article = null,
                manufacturer = null,
                history =
                    listOf(
                        MyCarDetailHistoryEntry(epochDay("2024-03-01"), installed = true, km = 18000),
                        MyCarDetailHistoryEntry(epochDay("2025-08-20"), installed = false, km = 32400),
                    ),
            )

        val part = carData(details = listOf(detail)).toRepositoryParams(vehicleId).parts.single()

        assertEquals(PartStatus.REPLACED, part.status)
        assertEquals(epochDay("2024-03-01"), part.installedEpochDay)
        assertEquals(18000, part.installedKm)
        // When it came off stays with the part, next to when it went on.
        assertEquals(epochDay("2025-08-20"), part.removedEpochDay)
        assertEquals(32400, part.removedKm)
    }

    @Test
    fun part_noHistory_statusFromArchive_installPointsUnknown() {
        val archived = noHistoryDetail("Архивная", "Запчасть", archived = true)
        val active = noHistoryDetail("Новая", "Запчасть", archived = false)

        val parts = carData(details = listOf(archived, active)).toRepositoryParams(vehicleId).parts

        assertEquals(listOf(PartStatus.REPLACED, PartStatus.ACTIVE), parts.map { it.status })
        assertEquals(listOf(0L, 0L), parts.map { it.installedEpochDay })
        assertEquals(listOf(null, null), parts.map { it.installedKm })
    }

    @Test
    fun detail_seasonFalse_isPart_evenWhenTypedTires() {
        val detail =
            MyCarDetailEvent(
                name = "Странный диск",
                type = "Tires",
                season = "false",
                archived = false,
                intervalYears = null,
                intervalKm = null,
                article = null,
                manufacturer = null,
                history = listOf(MyCarDetailHistoryEntry(epochDay("2025-05-10"), installed = true, km = 30000)),
            )

        val mapping = carData(details = listOf(detail)).toRepositoryParams(vehicleId)

        assertEquals(1, mapping.parts.size)
        assertEquals(0, mapping.tireSets.size)
    }

    @Test
    fun tire_lastEntryRemove_isAwaiting_withRemovalAndLatestInstall() {
        val detail =
            MyCarDetailEvent(
                name = "Летние",
                type = "Tires",
                season = "summer",
                archived = false,
                intervalYears = null,
                intervalKm = null,
                article = null,
                manufacturer = null,
                history =
                    listOf(
                        MyCarDetailHistoryEntry(epochDay("2025-04-15"), installed = true, km = 30500),
                        MyCarDetailHistoryEntry(epochDay("2025-10-10"), installed = false, km = 36200),
                    ),
            )

        val tireSet = carData(details = listOf(detail)).toRepositoryParams(vehicleId).tireSets.single()

        assertEquals(TireSetStatus.AWAITING, tireSet.status)
        assertEquals(TireSeason.SUMMER, tireSet.season)
        assertEquals("Летние", tireSet.brand)
        assertNull(tireSet.model)
        assertNull(tireSet.size)
        assertEquals(epochDay("2025-04-15"), tireSet.installedEpochDay)
        assertEquals(30500, tireSet.installedKm)
        assertEquals(epochDay("2025-10-10"), tireSet.removedEpochDay)
        assertEquals(36200, tireSet.removedKm)
    }

    @Test
    fun tire_lastEntryInstall_isInstalled_winterSeason() {
        val detail =
            MyCarDetailEvent(
                name = "Зимние",
                type = "Tires",
                season = "winter",
                archived = false,
                intervalYears = null,
                intervalKm = null,
                article = null,
                manufacturer = null,
                history = listOf(MyCarDetailHistoryEntry(epochDay("2025-10-10"), installed = true, km = 36200)),
            )

        val tireSet = carData(details = listOf(detail)).toRepositoryParams(vehicleId).tireSets.single()

        assertEquals(TireSetStatus.INSTALLED, tireSet.status)
        assertEquals(TireSeason.WINTER, tireSet.season)
        assertEquals(epochDay("2025-10-10"), tireSet.installedEpochDay)
        assertNull(tireSet.removedEpochDay)
        assertNull(tireSet.removedKm)
    }

    @Test
    fun tire_multiCycleHistory_usesLatestCycle() {
        val detail =
            MyCarDetailEvent(
                name = "Всесезонные",
                type = "Tires",
                season = "summer",
                archived = false,
                intervalYears = null,
                intervalKm = null,
                article = null,
                manufacturer = null,
                history =
                    listOf(
                        MyCarDetailHistoryEntry(epochDay("2023-11-01"), installed = true, km = 10000),
                        MyCarDetailHistoryEntry(epochDay("2024-04-10"), installed = false, km = 15000),
                        MyCarDetailHistoryEntry(epochDay("2024-11-02"), installed = true, km = 20000),
                        MyCarDetailHistoryEntry(epochDay("2025-04-08"), installed = false, km = 25000),
                    ),
            )

        val tireSet = carData(details = listOf(detail)).toRepositoryParams(vehicleId).tireSets.single()

        // The second (latest) cycle wins: its install and its removal.
        assertEquals(TireSetStatus.AWAITING, tireSet.status)
        assertEquals(epochDay("2024-11-02"), tireSet.installedEpochDay)
        assertEquals(20000, tireSet.installedKm)
        assertEquals(epochDay("2025-04-08"), tireSet.removedEpochDay)
        assertEquals(25000, tireSet.removedKm)
        // ...while the history keeps every season, so the mileage sums them all.
        assertEquals(
            listOf(
                TireSetEventParams(epochDay("2023-11-01"), installed = true, km = 10000),
                TireSetEventParams(epochDay("2024-04-10"), installed = false, km = 15000),
                TireSetEventParams(epochDay("2024-11-02"), installed = true, km = 20000),
                TireSetEventParams(epochDay("2025-04-08"), installed = false, km = 25000),
            ),
            tireSet.history,
        )
    }

    @Test
    fun tire_multiCycle_reinstalledAfterRemoval_isInstalledAtLatestInstall() {
        val detail =
            MyCarDetailEvent(
                name = "Летние",
                type = "Tires",
                season = "summer",
                archived = false,
                intervalYears = null,
                intervalKm = null,
                article = null,
                manufacturer = null,
                history =
                    listOf(
                        MyCarDetailHistoryEntry(epochDay("2024-04-10"), installed = true, km = 15000),
                        MyCarDetailHistoryEntry(epochDay("2024-11-01"), installed = false, km = 20000),
                        // Scrambled order: the mapper must decide by date.
                        MyCarDetailHistoryEntry(epochDay("2025-04-08"), installed = true, km = 25000),
                    ),
            )

        val tireSet = carData(details = listOf(detail)).toRepositoryParams(vehicleId).tireSets.single()

        assertEquals(TireSetStatus.INSTALLED, tireSet.status)
        assertEquals(epochDay("2025-04-08"), tireSet.installedEpochDay)
        assertEquals(25000, tireSet.installedKm)
    }

    @Test
    fun tire_lastRemove_archivedIsRetired() {
        val detail =
            MyCarDetailEvent(
                name = "Старые",
                type = "Tires",
                season = "winter",
                archived = true,
                intervalYears = null,
                intervalKm = null,
                article = null,
                manufacturer = null,
                history =
                    listOf(
                        MyCarDetailHistoryEntry(epochDay("2024-04-10"), installed = true, km = 15000),
                        MyCarDetailHistoryEntry(epochDay("2025-04-08"), installed = false, km = 25000),
                    ),
            )

        val tireSet = carData(details = listOf(detail)).toRepositoryParams(vehicleId).tireSets.single()

        assertEquals(TireSetStatus.RETIRED, tireSet.status)
        assertEquals(epochDay("2025-04-08"), tireSet.removedEpochDay)
    }

    @Test
    fun tire_noHistory_statusFromArchive() {
        val archived = noHistoryDetail("Старые", "Tires", archived = true).copy(season = "winter")
        val stored = noHistoryDetail("Новые", "Tires", archived = false).copy(season = "summer")

        val tireSets = carData(details = listOf(archived, stored)).toRepositoryParams(vehicleId).tireSets

        assertEquals(listOf(TireSetStatus.RETIRED, TireSetStatus.AWAITING), tireSets.map { it.status })
        assertEquals(listOf(null, null), tireSets.map { it.installedEpochDay })
    }

    @Test
    fun tasks_becomePlannedItems_withDoneStatus() {
        val planned =
            MyCarTask(
                name = "Замена масла",
                dueEpochDay = epochDay("2026-12-01"),
                dueKm = 45000,
                done = false,
                notes = "Сервис",
            )
        val done = MyCarTask("Пройдено", null, null, done = true, notes = null)

        val items = carData(tasks = listOf(planned, done)).toRepositoryParams(vehicleId).plannedItems

        assertEquals(listOf(PlannedMaintenanceStatus.PLANNED, PlannedMaintenanceStatus.DONE), items.map { it.status })
        assertEquals("Замена масла", items[0].title)
        assertEquals(epochDay("2026-12-01"), items[0].dueEpochDay)
        assertEquals(45000, items[0].dueKm)
        assertEquals("Сервис", items[0].notes)
        assertNull(items[1].dueEpochDay)
        assertNull(items[1].dueKm)
    }

    @Test
    fun odometerEvents_becomeEntries_andSkipsAreCounted() {
        val mapping =
            carData(odometerEvents = listOf(MyCarOdometerEvent(epochDay("2026-11-05"), 43730)))
                .copy(fuelEvents = 7, unknownEvents = 2)
                .toRepositoryParams(vehicleId)

        val entry = mapping.odometerEntries.single()
        assertEquals(vehicleId, entry.vehicleId)
        assertEquals(epochDay("2026-11-05"), entry.epochDay)
        assertEquals(43730, entry.km)
        assertEquals(7, mapping.skippedFuel)
        assertEquals(2, mapping.skippedOther)
    }

    // ---- Regressions found on real exports (2026-11-26) ---------------------
    // Values below are invented; the SHAPES mirror the owner's real backups.

    private fun tireDetail(
        name: String,
        season: String,
        history: List<MyCarDetailHistoryEntry>,
    ): MyCarDetailEvent =
        MyCarDetailEvent(
            name = name,
            type = "Tires",
            season = season,
            archived = false,
            intervalYears = 5.0,
            intervalKm = null,
            article = null,
            manufacturer = null,
            history = history,
        )

    @Test
    fun tireInstallHistory_synthesizesOneSwapOperationPerInstall() {
        val mapping =
            carData(
                details =
                    listOf(
                        tireDetail(
                            name = "Winterfrost",
                            season = "winter",
                            history =
                                listOf(
                                    MyCarDetailHistoryEntry(epochDay("2025-11-19"), installed = true, km = 18500),
                                    MyCarDetailHistoryEntry(epochDay("2026-04-09"), installed = false, km = 20000),
                                    MyCarDetailHistoryEntry(epochDay("2026-11-05"), installed = true, km = 43730),
                                ),
                        ),
                    ),
            ).toRepositoryParams(vehicleId, "Swap: %s")

        val swaps = mapping.operations.filter { it.category == OperationCategory.TIRE_SERVICE }
        assertEquals(listOf(epochDay("2025-11-19"), epochDay("2026-11-05")), swaps.map { it.epochDay })
        assertEquals(listOf(18500, 43730), swaps.map { it.odometerKm })
        assertEquals("Swap: Winterfrost", swaps.last().title)
        // The payment lives on the owner's own service event, never on the synthesized one.
        assertEquals(null, swaps.last().totalCost)
    }

    @Test
    fun tireInstallHistory_sameDayServiceEventWins_noDuplicateRow() {
        val swapDay = epochDay("2026-04-08")
        val mapping =
            carData(
                services =
                    listOf(
                        MyCarServiceEvent(
                            epochDay = swapDay,
                            odometerKm = 36900,
                            serviceType = "Шиномонтаж",
                            name = "Переобувка",
                            adress = null,
                            totalCost = 6750L,
                            items = emptyList(),
                        ),
                    ),
                details =
                    listOf(
                        tireDetail(
                            name = "Summerun",
                            season = "summer",
                            history = listOf(MyCarDetailHistoryEntry(swapDay, installed = true, km = 36900)),
                        ),
                    ),
            ).toRepositoryParams(vehicleId, "Swap: %s")

        val swapsOnThatDay = mapping.operations.filter { it.epochDay == swapDay }
        // The paid service row stays; the synthesized one is suppressed.
        assertEquals(1, swapsOnThatDay.size)
        assertEquals("Переобувка", swapsOnThatDay.single().title)
        assertEquals(6750L, swapsOnThatDay.single().totalCost)
    }

    @Test
    fun swapTitleTemplate_isAppliedAndTrimsTheSetName() {
        val mapping =
            carData(
                details =
                    listOf(
                        tireDetail(
                            name = "  Allroad  ",
                            season = "summer",
                            history =
                                listOf(
                                    MyCarDetailHistoryEntry(epochDay("2026-06-01"), installed = true, km = 30000),
                                ),
                        ),
                    ),
            ).toRepositoryParams(vehicleId, "Шиномонтаж: %s")

        assertEquals("Шиномонтаж: Allroad", mapping.operations.single().title)
    }
}
