package com.carcarehelper.app.ui.plan

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.carcarehelper.app.data.db.entity.InsuranceEntity
import com.carcarehelper.app.data.db.entity.InsuranceTypeNames
import java.time.LocalDate
import java.time.format.DateTimeParseException

/** Validation problems of the insurance form, in checking order. */
internal enum class InsuranceFormIssue {
    CUSTOM_LABEL_EMPTY,
    END_EMPTY,
    END_INVALID,
    START_INVALID,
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
 * returns the persisted input, or null when an issue was found.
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
    var startDateText by mutableStateOf(initial?.startEpochDay?.let(::epochDayText).orEmpty())
    var endDateText by mutableStateOf(initial?.endEpochDay?.let(::epochDayText).orEmpty())
    var costText by mutableStateOf(initial?.cost?.toString().orEmpty())
    var notes by mutableStateOf(initial?.notes.orEmpty())
    var issue by mutableStateOf<InsuranceFormIssue?>(null)

    /** Validates the fields; on success clears the issue and returns the input. */
    fun buildInput(): InsuranceFormInput? {
        val found = detectIssue()
        issue = found
        return if (found == null) toInput() else null
    }

    /** Defensive re-parse; a clean [detectIssue] pass guarantees parseable dates. */
    private fun toInput(): InsuranceFormInput? {
        val startDay = parseEpochDayOrNull(startDateText)
        val endDay = parseEpochDayOrNull(endDateText)
        return when {
            endDay == null -> null
            startDateText.isNotBlank() && startDay == null -> null
            else ->
                InsuranceFormInput(
                    typeName = typeOption.persistedTypeName(customLabel),
                    insurer = insurer.trim().ifBlank { null },
                    policyNumber = policyNumber.trim().ifBlank { null },
                    startEpochDay = startDay,
                    endEpochDay = endDay,
                    cost = costText.trim().takeIf { it.isNotEmpty() }?.toLongOrNull(),
                    notes = notes.trim().ifBlank { null },
                )
        }
    }

    private fun detectIssue(): InsuranceFormIssue? {
        val startDay = parseEpochDayOrNull(startDateText)
        val endDay = parseEpochDayOrNull(endDateText)
        val cost = costText.trim().takeIf { it.isNotEmpty() }?.toLongOrNull()
        return when {
            typeOption == InsuranceTypeOption.CUSTOM && customLabel.isBlank() ->
                InsuranceFormIssue.CUSTOM_LABEL_EMPTY
            endDateText.isBlank() -> InsuranceFormIssue.END_EMPTY
            endDay == null -> InsuranceFormIssue.END_INVALID
            startDateText.isNotBlank() && startDay == null -> InsuranceFormIssue.START_INVALID
            startDay != null && endDay < startDay -> InsuranceFormIssue.START_AFTER_END
            costText.isNotBlank() && cost == null -> InsuranceFormIssue.COST_INVALID
            else -> null
        }
    }
}

internal fun epochDayText(epochDay: Long): String = LocalDate.ofEpochDay(epochDay).toString()

internal fun parseEpochDayOrNull(text: String): Long? =
    try {
        LocalDate.parse(text.trim()).toEpochDay()
    } catch (e: DateTimeParseException) {
        null
    }
