package com.carcarehelper.app.ui.plan

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.carcarehelper.app.data.db.entity.InsuranceEntity
import com.carcarehelper.app.data.db.entity.InsuranceTypeNames
import java.time.LocalDate

/**
 * Validation problems of the insurance form, in checking order. The old
 * text-parse trio (END_EMPTY/END_INVALID/START_INVALID) is gone with the
 * free-text date fields: the pickers cannot hold an unparsable or empty
 * value (the end picker is always armed — the end date is required).
 */
internal enum class InsuranceFormIssue {
    CUSTOM_LABEL_EMPTY,
    START_AFTER_END,
    COST_INVALID,
}

/**
 * The type picker's options: the two stock kinds persist their stable ASCII
 * ids (the display layer localizes them); the custom option persists the
 * user-typed name verbatim.
 */
internal enum class InsuranceTypeOption {
    OSAGO,
    KASKO,
    CUSTOM,
}

/** The persisted kind of a picker option, given the custom label text. */
internal fun InsuranceTypeOption.persistedTypeName(customLabel: String): String =
    when (this) {
        InsuranceTypeOption.OSAGO -> InsuranceTypeNames.OSAGO
        InsuranceTypeOption.KASKO -> InsuranceTypeNames.KASKO
        InsuranceTypeOption.CUSTOM -> customLabel.trim()
    }

/** The picker option an existing row opens with: stock by id, else custom. */
private fun typeNameToOption(typeName: String?): InsuranceTypeOption =
    when (typeName) {
        InsuranceTypeNames.OSAGO -> InsuranceTypeOption.OSAGO
        InsuranceTypeNames.KASKO -> InsuranceTypeOption.KASKO
        null -> InsuranceTypeOption.OSAGO
        else -> InsuranceTypeOption.CUSTOM
    }

/**
 * Mutable form state of the insurance form dialog: field values plus the
 * current validation issue (null while clean). [buildInput] validates and
 * returns the persisted input, or null when an issue was found. The start
 * date is optional the platform way: a checkbox arms the picker, an unarmed
 * date saves nothing; the end date is required — its picker is always armed.
 */
internal class InsuranceFormState(
    initial: InsuranceEntity?,
) {
    /** The option the edited row (or the default) opens with. */
    private val initialOption = typeNameToOption(initial?.typeName)

    var typeOption by mutableStateOf(initialOption)
    var customLabel by mutableStateOf(
        if (initialOption == InsuranceTypeOption.CUSTOM) initial?.typeName.orEmpty() else "",
    )
    var insurer by mutableStateOf(initial?.insurer.orEmpty())
    var policyNumber by mutableStateOf(initial?.policyNumber.orEmpty())
    var hasStartDate by mutableStateOf(initial?.startEpochDay != null)

    /** The armed start (defaults to today when the checkbox arms it). */
    var startDate by mutableStateOf(initial?.startEpochDay?.let(LocalDate::ofEpochDay) ?: LocalDate.now())

    /** The REQUIRED end — always armed (today until the user picks). */
    var endDate by mutableStateOf(initial?.endEpochDay?.let(LocalDate::ofEpochDay) ?: LocalDate.now())
    var costText by mutableStateOf(initial?.cost?.toString().orEmpty())
    var notes by mutableStateOf(initial?.notes.orEmpty())
    var issue by mutableStateOf<InsuranceFormIssue?>(null)

    /** Validates the fields; on success clears the issue and returns the input. */
    fun buildInput(): InsuranceFormInput? {
        val found = detectIssue()
        issue = found
        return if (found == null) toInput() else null
    }

    private fun toInput(): InsuranceFormInput =
        InsuranceFormInput(
            typeName = typeOption.persistedTypeName(customLabel),
            insurer = insurer.trim().ifBlank { null },
            policyNumber = policyNumber.trim().ifBlank { null },
            startEpochDay = startDate.takeIf { hasStartDate }?.toEpochDay(),
            endEpochDay = endDate.toEpochDay(),
            cost = costText.trim().takeIf { it.isNotEmpty() }?.toLongOrNull(),
            notes = notes.trim().ifBlank { null },
        )

    private fun detectIssue(): InsuranceFormIssue? {
        val cost = costText.trim().takeIf { it.isNotEmpty() }?.toLongOrNull()
        return when {
            typeOption == InsuranceTypeOption.CUSTOM && customLabel.isBlank() ->
                InsuranceFormIssue.CUSTOM_LABEL_EMPTY
            hasStartDate && endDate < startDate -> InsuranceFormIssue.START_AFTER_END
            costText.isNotBlank() && cost == null -> InsuranceFormIssue.COST_INVALID
            else -> null
        }
    }
}
