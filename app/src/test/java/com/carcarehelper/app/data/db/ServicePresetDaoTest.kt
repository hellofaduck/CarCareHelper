package com.carcarehelper.app.data.db

import androidx.room.Room
import com.carcarehelper.app.data.db.dao.ServicePresetDao
import com.carcarehelper.app.data.db.entity.ServicePresetEntity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Service preset CRUD on an in-memory Room database, focused on the v7
 * addition: the optional `mapsUrl` column round-trips and stays NULL for rows
 * that never set it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ServicePresetDaoTest {
    private lateinit var db: CarCareDatabase
    private lateinit var dao: ServicePresetDao

    @Before
    fun setUp() {
        db =
            Room
                .inMemoryDatabaseBuilder(
                    RuntimeEnvironment.getApplication(),
                    CarCareDatabase::class.java,
                ).allowMainThreadQueries()
                .build()
        dao = db.servicePresetDao()
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun upsert_roundTripsMapsUrl_andOrderingByName() {
        runTest {
            dao.upsert(ServicePresetEntity(name = "Шиномонтаж", mapsUrl = "https://yandex.ru/maps/?pt=30.3,59.9"))
            dao.upsert(ServicePresetEntity(name = "Автосервис", contact = "+7 900 000-00-00"))

            val presets = dao.observeAll().first()

            // Name order, not insertion order; the row without a link keeps NULL.
            assertEquals(listOf("Автосервис", "Шиномонтаж"), presets.map { it.name })
            assertEquals("https://yandex.ru/maps/?pt=30.3,59.9", presets[1].mapsUrl)
            assertNull(presets[0].mapsUrl)
            assertEquals("+7 900 000-00-00", presets[0].contact)
        }
    }

    @Test
    fun upsert_updatesTheSameRow_andClearsMapsUrlBackToNull() {
        runTest {
            val id = dao.upsert(ServicePresetEntity(name = "Гараж на Садовой", mapsUrl = "https://yandex.ru/maps/"))

            dao.upsert(ServicePresetEntity(id = id, name = "Гараж на Садовой", typicalWork = "Замена масла"))

            val updated = dao.getById(id) ?: error("preset gone")
            assertEquals(id, updated.id)
            assertNull(updated.mapsUrl)
            assertEquals("Замена масла", updated.typicalWork)
            assertEquals(1, dao.getAll().size)
        }
    }

    @Test
    fun deleteById_removesTheRow() {
        runTest {
            val id = dao.upsert(ServicePresetEntity(name = "Гараж на Садовой"))

            dao.deleteById(id)

            assertEquals(emptyList<ServicePresetEntity>(), dao.getAll())
            assertNull(dao.getById(id))
        }
    }
}
