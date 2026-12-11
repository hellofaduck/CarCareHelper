package com.carcarehelper.app.ui.timeline

import com.carcarehelper.app.data.db.entity.OperationEntity
import com.carcarehelper.app.data.db.entity.ServicePresetEntity

/** The dialog's record inputs, bundled to keep the parameter list within the detekt budget. */
internal data class OperationFormContext(
    val vehicleId: Long,
    val editing: OperationEntity?,
    val presets: List<ServicePresetEntity> = emptyList(),
)
