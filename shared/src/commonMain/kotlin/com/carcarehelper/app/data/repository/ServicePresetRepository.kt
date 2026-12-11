package com.carcarehelper.app.data.repository

import com.carcarehelper.app.data.db.dao.ServicePresetDao
import com.carcarehelper.app.data.db.entity.ServicePresetEntity
import kotlinx.coroutines.flow.Flow

/** Params for creating or updating a service preset; [id] == 0 inserts a new row. */
data class ServicePresetParams(
    val id: Long = 0L,
    val name: String,
    val contact: String? = null,
    val address: String? = null,
    val typicalWork: String? = null,
    val mapsUrl: String? = null,
)

/** Thin wrapper over [ServicePresetDao]; business rules live in the domain layer. */
class ServicePresetRepository(
    private val dao: ServicePresetDao,
) {
    suspend fun save(params: ServicePresetParams): Long = dao.upsert(params.toEntity())

    fun observeAll(): Flow<List<ServicePresetEntity>> = dao.observeAll()

    /** All rows (full-backup enumeration). */
    suspend fun getAll(): List<ServicePresetEntity> = dao.getAll()

    suspend fun getById(id: Long): ServicePresetEntity? = dao.getById(id)

    suspend fun deleteById(id: Long) = dao.deleteById(id)
}

private fun ServicePresetParams.toEntity() =
    ServicePresetEntity(
        id = id,
        name = name,
        contact = contact,
        address = address,
        typicalWork = typicalWork,
        mapsUrl = mapsUrl,
    )
