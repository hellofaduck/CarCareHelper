package com.carcarehelper.app.data.importing

import com.carcarehelper.app.data.db.dao.OperationDao
import com.carcarehelper.app.data.db.dao.PartDao
import com.carcarehelper.app.data.db.dao.TireSetDao
import com.carcarehelper.app.data.db.dao.TireSetEventDao
import com.carcarehelper.app.data.db.entity.OperationEntity
import com.carcarehelper.app.data.db.entity.OperationItemEntity
import com.carcarehelper.app.data.db.entity.PartEntity
import com.carcarehelper.app.data.db.entity.PartStatus
import com.carcarehelper.app.data.db.entity.TireSetEntity
import com.carcarehelper.app.data.db.entity.TireSetEventEntity
import com.carcarehelper.app.data.db.entity.TireSetStatus
import com.carcarehelper.app.data.repository.OperationRepository
import com.carcarehelper.app.data.repository.PartRepository
import com.carcarehelper.app.data.repository.TireSetRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Common tests of the import pipeline end to end: real parser + mapper +
 * repositories over in-memory fake DAOs (no Room, no Android).
 */
class LegacyImporterTest {
    private val vehicleId = 42L

    private val operationDao = FakeOperationDao()
    private val partDao = FakePartDao()
    private val tireSetDao = FakeTireSetDao()
    private val tireSetEventDao = FakeTireSetEventDao()

    private val importer =
        LegacyImporter(
            operationRepository = OperationRepository(operationDao),
            partRepository = PartRepository(partDao),
            tireSetRepository = TireSetRepository(tireSetDao, tireSetEventDao),
        )

    @Test
    fun fixture_importsAllRows_withExpectedCounts() =
        runTest {
            val summary = importer.import(LEGACY_ANONYMIZED_CSV.encodeToByteArray(), vehicleId)

            // 10 service rows (incl. 2 `Замена` mapped to REPAIR) + 1 expense.
            assertEquals(11, summary.operations)
            assertEquals(4, summary.parts)
            assertEquals(2, summary.tireSets)
            assertTrue(summary.errors.isEmpty(), "expected no errors, got ${summary.errors}")

            assertEquals(11, operationDao.rows.size)
            assertEquals(4, partDao.rows.size)
            assertEquals(2, tireSetDao.rows.size)
            assertTrue(operationDao.rows.all { it.vehicleId == vehicleId })
            assertTrue(partDao.rows.all { it.vehicleId == vehicleId })
            assertTrue(tireSetDao.rows.all { it.vehicleId == vehicleId })

            // Parsed `Работы:`/`Детали:` lines land as item rows tied to the
            // inserted operation ids (4 works + 6 parts in the fixture).
            assertEquals(10, operationDao.itemRows.size)
            assertTrue(operationDao.itemRows.all { it.operationId != 0L })
            val oilChange =
                operationDao.rows.first { it.title == "\"Первое\" ТО" }
            assertEquals(
                listOf(
                    "Замена масла и фильтра ДВС",
                    "Фильтр маслянный (1 шт.)",
                    "Масло моторное Синтетик [БрендX, 5w30] (5 л.)",
                ),
                operationDao.itemRows
                    .filter { it.operationId == oilChange.id }
                    .sortedBy { it.sortOrder }
                    .map { it.name },
            )
        }

    @Test
    fun malformedStream_reportsErrors_andDoesNotCrash() =
        runTest {
            val csv =
                """
                Сервис
                Дата;Пробег;Вид сервиса;Название;Виды работ и детали;Стоимость деталей;Стоимость работ;Сумма;Место;Комментарий
                05.04.2026 14:00;36900;ТО;Хорошая строка;;;;;;
                не-дата;;ТО;Плохая дата;;;;;;
                05.04.2026 15:00;36900;НЛО;Неизвестный вид;;;;;;
                """.trimIndent()
            val summary = importer.import(csv.encodeToByteArray(), vehicleId)

            // Only the clean row landed in the DB; the bad date (parse error)
            // and the unknown service type (mapping error) are reported, not thrown.
            assertEquals(1, summary.operations)
            assertEquals(0, summary.parts)
            assertEquals(0, summary.tireSets)
            assertEquals(2, summary.errors.size)
            assertTrue(summary.errors.any { it.reason.contains("не-дата") })
            assertTrue(summary.errors.any { it.reason.contains("НЛО") })
            assertEquals(listOf("Хорошая строка"), operationDao.rows.map { it.title })
        }
}

/** In-memory [OperationDao]: inserts get fresh ids, no Room involved. */
private class FakeOperationDao : OperationDao {
    val rows = mutableListOf<OperationEntity>()
    val itemRows = mutableListOf<OperationItemEntity>()
    private var nextId = 1L
    private var nextItemId = 1L

    override suspend fun upsert(operation: OperationEntity): Long {
        val id = operation.id.ifZero { nextId++ }
        rows.removeAll { it.id == id }
        rows += operation.copy(id = id)
        return id
    }

    override fun observeAllForVehicle(vehicleId: Long): Flow<List<OperationEntity>> =
        flowOf(
            rows.filter { it.vehicleId == vehicleId },
        )

    override fun observeAll(): Flow<List<OperationEntity>> = flowOf(rows.toList())

    override suspend fun getAll(): List<OperationEntity> = rows.toList()

    override suspend fun getById(id: Long): OperationEntity? = rows.firstOrNull { it.id == id }

    override suspend fun deleteById(id: Long) {
        rows.removeAll { it.id == id }
    }

    override suspend fun insertItems(items: List<OperationItemEntity>): List<Long> =
        items.map { item ->
            val id = nextItemId++
            itemRows += item.copy(id = id)
            id
        }

    override suspend fun getItemsForOperation(operationId: Long): List<OperationItemEntity> =
        itemRows.filter { it.operationId == operationId }

    override suspend fun getAllItems(): List<OperationItemEntity> = itemRows.toList()

    override suspend fun deleteItemsForOperation(operationId: Long) {
        itemRows.removeAll { it.operationId == operationId }
    }
}

/** In-memory [PartDao]; status mutations behave like the SQL updates. */
private class FakePartDao : PartDao {
    val rows = mutableListOf<PartEntity>()
    private var nextId = 1L

    override suspend fun upsert(part: PartEntity): Long {
        val id = part.id.ifZero { nextId++ }
        rows.removeAll { it.id == id }
        rows += part.copy(id = id)
        return id
    }

    override fun observeActiveForVehicle(vehicleId: Long): Flow<List<PartEntity>> =
        flowOf(
            rows.filter { it.vehicleId == vehicleId && it.status == PartStatus.ACTIVE },
        )

    override fun observeAllForVehicle(vehicleId: Long): Flow<List<PartEntity>> =
        flowOf(
            rows.filter { it.vehicleId == vehicleId },
        )

    override suspend fun getAll(): List<PartEntity> = rows.toList()

    override suspend fun markStatus(
        id: Long,
        status: PartStatus,
    ) {
        // MutableList.replaceAll from the :app days is a JVM-only extension;
        // a plain index loop is the common equivalent.
        for (index in rows.indices) {
            if (rows[index].id == id) rows[index] = rows[index].copy(status = status)
        }
    }

    override suspend fun markStatusAndRemoval(
        id: Long,
        status: PartStatus,
        removedEpochDay: Long,
        removedKm: Int?,
    ) {
        for (index in rows.indices) {
            if (rows[index].id == id) {
                rows[index] =
                    rows[index].copy(
                        status = status,
                        removedEpochDay = removedEpochDay,
                        removedKm = removedKm,
                    )
            }
        }
    }

    override suspend fun getById(id: Long): PartEntity? = rows.firstOrNull { it.id == id }

    override suspend fun markServiced(
        id: Long,
        installedEpochDay: Long,
        installedKm: Int?,
    ) {
        for (index in rows.indices) {
            if (rows[index].id == id) {
                rows[index] = rows[index].copy(installedEpochDay = installedEpochDay, installedKm = installedKm)
            }
        }
    }

    override suspend fun deleteById(id: Long) {
        rows.removeAll { it.id == id }
    }
}

/** In-memory [TireSetDao]; status mutations behave like the SQL updates. */
private class FakeTireSetDao : TireSetDao {
    val rows = mutableListOf<TireSetEntity>()
    private var nextId = 1L

    override suspend fun upsert(tireSet: TireSetEntity): Long {
        val id = tireSet.id.ifZero { nextId++ }
        rows.removeAll { it.id == id }
        rows += tireSet.copy(id = id)
        return id
    }

    override fun observeForVehicle(vehicleId: Long): Flow<List<TireSetEntity>> =
        flowOf(
            rows.filter { it.vehicleId == vehicleId },
        )

    override suspend fun getAll(): List<TireSetEntity> = rows.toList()

    override suspend fun setStatus(
        id: Long,
        status: TireSetStatus,
    ) {
        for (index in rows.indices) {
            if (rows[index].id == id) rows[index] = rows[index].copy(status = status)
        }
    }

    override suspend fun setStatusAndRemoval(
        id: Long,
        status: TireSetStatus,
        removedEpochDay: Long?,
        removedKm: Int?,
    ) {
        for (index in rows.indices) {
            if (rows[index].id == id) {
                rows[index] =
                    rows[index].copy(status = status, removedEpochDay = removedEpochDay, removedKm = removedKm)
            }
        }
    }

    override suspend fun setInstallPoint(
        id: Long,
        epochDay: Long,
        km: Int?,
    ) {
        for (index in rows.indices) {
            if (rows[index].id == id) {
                rows[index] =
                    rows[index].copy(
                        installedEpochDay = epochDay,
                        installedKm = km,
                        removedEpochDay = null,
                        removedKm = null,
                    )
            }
        }
    }

    override suspend fun getInstalledForVehicle(vehicleId: Long): List<TireSetEntity> =
        rows.filter {
            it.vehicleId == vehicleId && it.status == TireSetStatus.INSTALLED
        }

    override suspend fun getById(id: Long): TireSetEntity? = rows.firstOrNull { it.id == id }
}

/** In-memory [TireSetEventDao]; ids grow with every insert like the auto-generated column. */
private class FakeTireSetEventDao : TireSetEventDao {
    val rows = mutableListOf<TireSetEventEntity>()
    private var nextId = 1L

    override suspend fun insert(event: TireSetEventEntity): Long {
        val id = nextId++
        rows += event.copy(id = id)
        return id
    }

    override suspend fun insertAll(events: List<TireSetEventEntity>) {
        events.forEach { insert(it) }
    }

    override suspend fun deleteForTireSet(tireSetId: Long) {
        rows.removeAll { it.tireSetId == tireSetId }
    }

    override suspend fun getForTireSet(tireSetId: Long): List<TireSetEventEntity> =
        rows.filter { it.tireSetId == tireSetId }.sortedWith(compareBy({ it.epochDay }, { it.id }))

    override fun observeForVehicle(vehicleId: Long): Flow<List<TireSetEventEntity>> = flowOf(rows.toList())

    override suspend fun getAll(): List<TireSetEventEntity> = rows.toList()
}

private inline fun Long.ifZero(fallback: () -> Long): Long = if (this == 0L) fallback() else this
