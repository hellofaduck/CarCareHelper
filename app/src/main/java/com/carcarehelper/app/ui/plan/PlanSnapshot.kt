package com.carcarehelper.app.ui.plan

import com.carcarehelper.app.data.db.entity.InsuranceEntity
import com.carcarehelper.app.data.db.entity.OdometerEntryEntity
import com.carcarehelper.app.data.db.entity.PartEntity
import com.carcarehelper.app.data.db.entity.PlannedMaintenanceEntity
import com.carcarehelper.app.data.db.entity.ServicePresetEntity
import com.carcarehelper.app.data.db.entity.TodoItemEntity
import com.carcarehelper.app.data.db.entity.VehicleEntity

/** What one car carries, as the Plan tab needs it. */
internal data class PlanSnapshot(
    val vehicle: VehicleEntity,
    val parts: List<PartEntity>,
    val insurances: List<InsuranceEntity>,
    val plannedItems: List<PlannedMaintenanceEntity>,
    /** The plans cancel kept (CANCELLED status) — the hidden section's rows. */
    val cancelledItems: List<PlannedMaintenanceEntity> = emptyList(),
    /** The personal to-dos still on the checklist (issue #39). */
    val activeTodos: List<TodoItemEntity> = emptyList(),
    /** The completed to-dos — the collapsed archive section's rows. */
    val archivedTodos: List<TodoItemEntity> = emptyList(),
    val presets: List<ServicePresetEntity>,
    val odometerEntries: List<OdometerEntryEntity>,
)
