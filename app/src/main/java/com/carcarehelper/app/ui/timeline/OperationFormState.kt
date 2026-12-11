package com.carcarehelper.app.ui.timeline

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.carcarehelper.app.data.db.entity.OperationCategory
import com.carcarehelper.app.data.db.entity.OperationEntity
import com.carcarehelper.app.data.db.entity.OperationItemEntity
import com.carcarehelper.app.data.db.entity.OperationItemKind
import com.carcarehelper.app.data.repository.OperationItemParams
import com.carcarehelper.app.data.repository.OperationParams
import java.time.LocalDate

/** Save/delete/load callbacks of the operation form bundled to keep its parameter list small. */
data class OperationFormActions(
    val onSave: (OperationParams) -> Unit,
    val onDelete: () -> Unit = {},
    /** Loads the stored item rows of an edited operation (table mode opens when any exist). */
    val onLoadItems: suspend (operationId: Long) -> List<OperationItemEntity> = { emptyList() },
)

/** One editable row of the optional works/parts table. */
internal class OperationItemRow(
    initialKind: OperationItemKind,
    initialName: String,
    initialCostText: String,
) {
    var kind by mutableStateOf(initialKind)
    var name by mutableStateOf(initialName)
    var costText by mutableStateOf(initialCostText)

    /** Cost of the row; blank (or unparseable overflow) cells count as null. */
    val cost: Long? get() = costText.toLongOrNull()
}

/** Editable state of the operation form, prefilled from [editing] when set. */
internal class OperationFormState(
    editing: OperationEntity?,
    defaults: OperationFormDefaults,
    initialItems: List<OperationItemEntity>,
) {
    var category by mutableStateOf(editing?.category ?: OperationCategory.MAINTENANCE)
    var title by mutableStateOf(editing?.title ?: "")
    var date by mutableStateOf(editing?.epochDay?.let(LocalDate::ofEpochDay) ?: defaults.today)
    var odometerText by mutableStateOf((editing?.odometerKm ?: defaults.currentOdometerKm)?.toString() ?: "")
    var details by mutableStateOf(editing?.details ?: "")

    /** «ТО»: a scheduled service event; saving it resets the routine parts' wear baselines. */
    var isMaintenance by mutableStateOf(editing?.isMaintenance ?: false)
    var partsCostText by mutableStateOf(editing?.partsCost?.toString() ?: "")
    var laborCostText by mutableStateOf(editing?.laborCost?.toString() ?: "")
    var totalCostText by mutableStateOf(editing?.totalCost?.toString() ?: "")
    var place by mutableStateOf(editing?.place ?: "")
    var comment by mutableStateOf(editing?.comment ?: "")
    var titleError by mutableStateOf(false)

    /**
     * The form always opens simple: common fields only, the works/parts table
     * behind its button. Loaded rows wait hidden in [itemRows] — and survive a
     * save as they are, because the table is detail, not the record's data
     * source.
     */
    var tableMode by mutableStateOf(false)

    /** Live row list of the table mode (snapshot-tracked, replaced wholesale). */
    var itemRows by mutableStateOf(
        initialItems.map { item -> OperationItemRow(item.kind, item.name, item.cost?.toString() ?: "") },
    )

    /**
     * Turns the table on. A record whose rows were loaded shows them as they
     * are; a fresh form seeds itself from the aggregate fields — one WORK row
     * with the labor number and one PART row with the parts number (when
     * non-blank), so nothing typed so far is lost.
     */
    fun enableTable() {
        if (tableMode) return
        if (itemRows.isEmpty()) {
            itemRows =
                buildList {
                    if (laborCostText.isNotBlank()) add(OperationItemRow(OperationItemKind.WORK, "", laborCostText))
                    if (partsCostText.isNotBlank()) add(OperationItemRow(OperationItemKind.PART, "", partsCostText))
                }
        }
        tableMode = true
    }

    /**
     * Turns the table off after an explicit confirm: the row sums flow back
     * into the aggregate fields as their new manual values (a missing sum
     * clears its field) and the rows are dropped.
     */
    fun disableTable() {
        partsCostText = itemsCost(OperationItemKind.PART)?.toString() ?: ""
        laborCostText = itemsCost(OperationItemKind.WORK)?.toString() ?: ""
        itemRows = emptyList()
        tableMode = false
    }

    fun addRow(kind: OperationItemKind) {
        itemRows = itemRows + OperationItemRow(kind, "", "")
    }

    fun removeRow(row: OperationItemRow) {
        itemRows = itemRows - row
    }

    val partsCost: Long?
        get() = if (tableMode) itemsCost(OperationItemKind.PART) else partsCostText.toLongOrNull()

    val laborCost: Long?
        get() = if (tableMode) itemsCost(OperationItemKind.WORK) else laborCostText.toLongOrNull()

    /**
     * Auto-total: parts + labor when both are set; the single filled component
     * when only one is (a record with money in it must never look free);
     * null when neither — then the total is entered manually.
     */
    val derivedTotal: Long?
        get() {
            val p = partsCost
            val l = laborCost
            return when {
                p != null && l != null -> p + l
                p != null -> p
                l != null -> l
                else -> null
            }
        }

    val odometerKm: Int? get() = odometerText.toIntOrNull()

    /**
     * Sum of the costs of the [kind] rows; null when none of them carries a
     * cost (blank cells add nothing, an overflow cell counts as 0).
     */
    private fun itemsCost(kind: OperationItemKind): Long? {
        var sum = 0L
        var hasCost = false
        for (row in itemRows) {
            if (row.kind != kind || row.costText.isBlank()) continue
            hasCost = true
            sum += row.cost ?: 0L
        }
        return if (hasCost) sum else null
    }

    /**
     * Item params behind the record. Rows only exist in table mode or as the
     * loaded-but-hidden rows of an edited record (unchanged, since nothing can
     * touch them while hidden) — both pass through; fully empty rows are
     * dropped, the rest keep table order.
     */
    private fun tableItems(): List<OperationItemParams> =
        itemRows.mapIndexedNotNull { index, row ->
            val name = row.name.trim()
            if (name.isEmpty() && row.costText.isBlank()) return@mapIndexedNotNull null
            OperationItemParams(
                kind = row.kind,
                name = name,
                cost = row.cost,
                sortOrder = index,
            )
        }

    fun toParams(
        vehicleId: Long,
        operationId: Long,
    ): OperationParams =
        OperationParams(
            id = operationId,
            vehicleId = vehicleId,
            epochDay = date.toEpochDay(),
            odometerKm = odometerKm,
            category = category,
            title = title.trim(),
            details = details.trim().ifBlank { null },
            isMaintenance = isMaintenance,
            partsCost = partsCost,
            laborCost = laborCost,
            totalCost = derivedTotal ?: totalCostText.toLongOrNull(),
            place = place.trim().ifBlank { null },
            comment = comment.trim().ifBlank { null },
            items = tableItems(),
        )
}
