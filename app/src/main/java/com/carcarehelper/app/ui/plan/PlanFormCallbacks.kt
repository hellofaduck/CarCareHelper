package com.carcarehelper.app.ui.plan

import com.carcarehelper.app.data.db.entity.ServicePresetEntity

/** What [PlanFormDialog] can trigger beyond saving. */
internal data class PlanFormCallbacks(
    val onDismiss: () -> Unit,
    val onSave: (PlanFormInput) -> Unit,
    val onRequestNewPreset: () -> Unit = {},
    val onRequestEditPreset: (ServicePresetEntity) -> Unit = {},
)
