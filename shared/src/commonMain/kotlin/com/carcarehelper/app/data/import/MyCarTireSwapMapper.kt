@file:Suppress("InvalidPackageDeclaration")

package com.carcarehelper.app.data.importing

import com.carcarehelper.app.data.db.entity.OperationCategory
import com.carcarehelper.app.data.repository.OperationParams

/**
 * Timeline operations synthesized from a tire set's install history: one
 * TIRE_SERVICE operation per install point, titled with the set's name so the
 * timeline shows which set went on. Costs stay null — the source keeps the
 * payment on its own (separate) service event, when it has one.
 */
internal fun MyCarDetailEvent.toSwapOperations(
    vehicleId: Long,
    titleTemplate: String,
): List<OperationParams> =
    history
        .filter { it.installed }
        .map { entry ->
            OperationParams(
                vehicleId = vehicleId,
                epochDay = entry.epochDay,
                odometerKm = entry.km,
                category = OperationCategory.TIRE_SERVICE,
                // String.format is JVM-only in the Kotlin stdlib; the template
                // carries exactly one `%s` placeholder (it comes from the
                // localized `tire_service_title`), so literal substitution is
                // the multiplatform equivalent.
                title = titleTemplate.replace("%s", name.trim()),
            )
        }

/** True when [this] already records the same tire swap on the same day. */
internal fun OperationParams.duplicatesTireSwap(other: OperationParams): Boolean =
    category == OperationCategory.TIRE_SERVICE &&
        other.category == OperationCategory.TIRE_SERVICE &&
        epochDay == other.epochDay

/** Neutral fallback; the app passes the localized `tire_service_title` resource. */
internal const val DEFAULT_TIRE_SWAP_TITLE = "Tire swap: %s"
