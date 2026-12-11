package com.carcarehelper.app.ui.services

import com.carcarehelper.app.data.db.entity.OperationEntity

/** One work of a given service, as shown in its history list. */
data class ServiceWork(
    /** Date of the operation as epoch day. */
    val epochDay: Long,
    val title: String,
    val odometerKm: Int?,
)

/**
 * The works recorded at [serviceName]: timeline operations whose free-text
 * `place` matches the service's name. Operations have no hard link to a
 * preset (place is free text the user typed), so the match is a trimmed
 * case-insensitive equality — the operation form's service picker inserts the
 * exact preset name, while hand-typed variants of a different case still
 * match without pulling unrelated workshops in.
 *
 * Returns the works newest first (epoch day), matching the timeline order.
 */
internal fun worksForService(
    operations: List<OperationEntity>,
    serviceName: String,
): List<ServiceWork> {
    val normalizedName = serviceName.trim()
    if (normalizedName.isEmpty()) return emptyList()
    return operations
        .filter { operation -> operation.place?.trim()?.equals(normalizedName, ignoreCase = true) == true }
        .sortedByDescending { operation -> operation.epochDay }
        .map { operation ->
            ServiceWork(
                epochDay = operation.epochDay,
                title = operation.title,
                odometerKm = operation.odometerKm,
            )
        }
}
