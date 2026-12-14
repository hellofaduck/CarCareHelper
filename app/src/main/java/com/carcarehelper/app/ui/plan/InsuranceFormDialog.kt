package com.carcarehelper.app.ui.plan

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.carcarehelper.app.R
import com.carcarehelper.app.data.db.entity.AttachmentEntity
import com.carcarehelper.app.data.db.entity.AttachmentOwnerType
import com.carcarehelper.app.data.db.entity.InsuranceEntity
import com.carcarehelper.app.data.db.entity.InsuranceTypeNames
import com.carcarehelper.app.ui.parts.DeleteConfirmDialog
import com.carcarehelper.app.ui.profile.AttachmentThumb
import com.carcarehelper.app.ui.profile.AttachmentViewerDialog
import com.carcarehelper.app.ui.shell.LocalCurrencySymbol
import com.carcarehelper.app.ui.theme.CarCareHelperTheme

/**
 * Creates or edits an insurance policy. The end date is required and must not
 * precede the start date. Documents (photo/PDF) can be attached once the row
 * exists — for a new policy, save first, then reopen the form. Editing an
 * existing policy also offers a destructive delete action next to Cancel
 * (confirmed separately; removes the row together with its attachments).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun InsuranceFormDialog(
    insurance: InsuranceEntity?,
    attachments: List<AttachmentEntity>,
    actions: InsuranceFormActions,
    modifier: Modifier = Modifier,
) {
    val form = remember(insurance) { InsuranceFormState(insurance) }
    var showDeleteConfirm by remember { mutableStateOf(false) }
    val onDismiss = actions.onDismiss
    val onSave = actions.onSave
    val onAttachFile = actions.onAttachFile
    val onDelete = actions.onDelete

    val photoPicker =
        rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
            uri?.let(onAttachFile)
        }
    val pdfPicker =
        rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
            uri?.let(onAttachFile)
        }

    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = modifier,
        title = {
            val titleRes =
                if (insurance == null) {
                    R.string.insurance_form_title_new
                } else {
                    R.string.insurance_form_title_edit
                }
            Text(stringResource(titleRes))
        },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.imePadding().verticalScroll(rememberScrollState()),
            ) {
                InsuranceTypeField(form = form)
                LabeledTextField(
                    value = form.insurer,
                    onValueChange = { form.insurer = it },
                    labelRes = R.string.insurance_field_insurer,
                )
                LabeledTextField(
                    value = form.policyNumber,
                    onValueChange = { form.policyNumber = it },
                    labelRes = R.string.insurance_field_policy_number,
                )
                InsuranceDatesFields(form = form)
                OutlinedTextField(
                    value = form.costText,
                    onValueChange = {
                        form.costText = it
                        form.issue = null
                    },
                    label = { Text(stringResource(R.string.insurance_field_cost, LocalCurrencySymbol.current)) },
                    isError = form.issue == InsuranceFormIssue.COST_INVALID,
                    supportingText =
                        if (form.issue == InsuranceFormIssue.COST_INVALID) {
                            { Text(stringResource(R.string.plan_field_number_invalid)) }
                        } else {
                            null
                        },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                LabeledTextField(
                    value = form.notes,
                    onValueChange = { form.notes = it },
                    labelRes = R.string.plan_field_notes,
                )
                InsuranceDocumentsSection(
                    insurance = insurance,
                    attachments = attachments,
                    onAttachPhoto = {
                        photoPicker.launch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                        )
                    },
                    onAttachPdf = { pdfPicker.launch("application/pdf") },
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { form.buildInput()?.let(onSave) }) {
                Text(stringResource(R.string.action_save))
            }
        },
        dismissButton = {
            Row {
                if (insurance != null) {
                    TextButton(
                        onClick = { showDeleteConfirm = true },
                        colors =
                            ButtonDefaults.textButtonColors(
                                contentColor = MaterialTheme.colorScheme.error,
                            ),
                    ) {
                        Text(stringResource(R.string.action_delete))
                    }
                }
                TextButton(onClick = onDismiss) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        },
    )

    if (showDeleteConfirm) {
        DeleteConfirmDialog(
            text = stringResource(R.string.delete_confirm_text_insurance),
            onDismiss = { showDeleteConfirm = false },
            onConfirm = {
                showDeleteConfirm = false
                onDelete()
            },
        )
    }
}

/** Plain single-line text field with a string-resource label. */
@Composable
private fun LabeledTextField(
    value: String,
    onValueChange: (String) -> Unit,
    labelRes: Int,
    modifier: Modifier = Modifier,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(stringResource(labelRes)) },
        singleLine = true,
        modifier = modifier.fillMaxWidth(),
    )
}

/** Type dropdown (ОСАГО/КАСКО/own name) with the name field when needed. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun InsuranceTypeField(
    form: InsuranceFormState,
    modifier: Modifier = Modifier,
) {
    var typeMenuExpanded by remember { mutableStateOf(false) }
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ExposedDropdownMenuBox(
            expanded = typeMenuExpanded,
            onExpandedChange = { typeMenuExpanded = it },
        ) {
            OutlinedTextField(
                value = insuranceTypeOptionLabel(form.typeOption, form.customLabel),
                onValueChange = {},
                readOnly = true,
                label = { Text(stringResource(R.string.insurance_field_type)) },
                trailingIcon = {
                    ExposedDropdownMenuDefaults.TrailingIcon(expanded = typeMenuExpanded)
                },
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable),
            )
            DropdownMenu(
                expanded = typeMenuExpanded,
                onDismissRequest = { typeMenuExpanded = false },
            ) {
                InsuranceTypeOption.entries.forEach { option ->
                    DropdownMenuItem(
                        text = { Text(insuranceTypeOptionLabel(option, form.customLabel)) },
                        onClick = {
                            form.typeOption = option
                            typeMenuExpanded = false
                        },
                    )
                }
            }
        }
        if (form.typeOption == InsuranceTypeOption.CUSTOM) {
            OutlinedTextField(
                value = form.customLabel,
                onValueChange = {
                    form.customLabel = it
                    form.issue = null
                },
                label = { Text(stringResource(R.string.insurance_field_custom_label)) },
                isError = form.issue == InsuranceFormIssue.CUSTOM_LABEL_EMPTY,
                supportingText =
                    if (form.issue == InsuranceFormIssue.CUSTOM_LABEL_EMPTY) {
                        { Text(stringResource(R.string.insurance_field_custom_label_empty)) }
                    } else {
                        null
                    },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

/** Start/end date fields with their validation messages. */
@Composable
private fun InsuranceDatesFields(
    form: InsuranceFormState,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            value = form.startDateText,
            onValueChange = {
                form.startDateText = it
                form.issue = null
            },
            label = { Text(stringResource(R.string.insurance_field_start_date)) },
            isError =
                form.issue == InsuranceFormIssue.START_INVALID ||
                    form.issue == InsuranceFormIssue.START_AFTER_END,
            supportingText = dateSupportingText(form.issue, start = true),
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = form.endDateText,
            onValueChange = {
                form.endDateText = it
                form.issue = null
            },
            label = { Text(stringResource(R.string.insurance_field_end_date)) },
            isError =
                form.issue == InsuranceFormIssue.END_EMPTY ||
                    form.issue == InsuranceFormIssue.END_INVALID ||
                    form.issue == InsuranceFormIssue.START_AFTER_END,
            supportingText = dateSupportingText(form.issue, start = false),
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/** Maps the current issue to the supporting-text resource of a date field. */
@Composable
private fun dateSupportingText(
    issue: InsuranceFormIssue?,
    start: Boolean,
): (@Composable () -> Unit)? {
    val textRes =
        when (issue) {
            InsuranceFormIssue.END_EMPTY ->
                if (start) null else R.string.insurance_field_end_date_empty
            InsuranceFormIssue.END_INVALID ->
                if (start) null else R.string.plan_field_date_invalid
            InsuranceFormIssue.START_INVALID ->
                if (start) R.string.plan_field_date_invalid else null
            InsuranceFormIssue.START_AFTER_END -> R.string.insurance_field_dates_invalid
            else -> null
        }
    return if (textRes == null) {
        null
    } else {
        ({ Text(stringResource(textRes)) })
    }
}

/**
 * Attach photo/PDF buttons with previews, or a "save first" hint for new rows.
 * Tapping a thumbnail opens the in-app full-screen viewer for that attachment.
 */
@Composable
private fun InsuranceDocumentsSection(
    insurance: InsuranceEntity?,
    attachments: List<AttachmentEntity>,
    onAttachPhoto: () -> Unit,
    onAttachPdf: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var viewing by remember { mutableStateOf<AttachmentEntity?>(null) }
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (insurance != null) {
            Text(
                text = stringResource(R.string.insurance_documents),
                style = MaterialTheme.typography.labelLarge,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onAttachPhoto) {
                    Text(stringResource(R.string.insurance_attach_photo))
                }
                OutlinedButton(onClick = onAttachPdf) {
                    Text(stringResource(R.string.insurance_attach_pdf))
                }
            }
            if (attachments.isNotEmpty()) {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    attachments.take(MAX_THUMBS).forEach { attachment ->
                        AttachmentThumb(
                            attachment = attachment,
                            modifier = Modifier.size(72.dp),
                            onClick = { viewing = attachment },
                        )
                    }
                }
            }
        } else {
            Text(
                text = stringResource(R.string.insurance_save_first),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
    viewing?.let { attachment ->
        AttachmentViewerDialog(
            attachment = attachment,
            onDismiss = { viewing = null },
        )
    }
}

/**
 * Display text of a persisted policy kind: the stock ids localize, a
 * user-named kind shows its own name, blank falls back to the generic label.
 */
@Composable
internal fun insuranceTypeLabel(typeName: String): String =
    when (typeName) {
        InsuranceTypeNames.OSAGO -> stringResource(R.string.insurance_type_osago)
        InsuranceTypeNames.KASKO -> stringResource(R.string.insurance_type_kasko)
        else -> typeName.ifBlank { stringResource(R.string.insurance_type_custom) }
    }

/** The same display decision for the form's picker: option plus typed label. */
@Composable
private fun insuranceTypeOptionLabel(
    option: InsuranceTypeOption,
    customLabel: String,
): String =
    when (option) {
        InsuranceTypeOption.OSAGO -> stringResource(R.string.insurance_type_osago)
        InsuranceTypeOption.KASKO -> stringResource(R.string.insurance_type_kasko)
        InsuranceTypeOption.CUSTOM ->
            customLabel.trim().ifBlank { stringResource(R.string.insurance_type_custom) }
    }

private const val MAX_THUMBS = 4

@Preview(showBackground = true)
@Composable
private fun InsuranceFormDialogPreview() {
    CarCareHelperTheme {
        InsuranceFormDialog(
            insurance = null,
            attachments = emptyList(),
            actions =
                InsuranceFormActions(
                    onDismiss = {},
                    onSave = {},
                    onAttachFile = {},
                ),
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun InsuranceFormDialogEditPreview() {
    CarCareHelperTheme {
        InsuranceFormDialog(
            insurance =
                InsuranceEntity(
                    id = 1L,
                    vehicleId = 1L,
                    typeName = InsuranceTypeNames.OSAGO,
                    insurer = "Ингосстрах",
                    policyNumber = "ХХХ 0123456789",
                    startEpochDay = 20_600,
                    endEpochDay = 20_965,
                    cost = 9_500,
                ),
            attachments =
                listOf(
                    AttachmentEntity(
                        id = 1L,
                        ownerType = AttachmentOwnerType.INSURANCE,
                        ownerId = 1L,
                        fileName = "attachments/insurance-1-1.pdf",
                        mimeType = "application/pdf",
                        createdAtEpochDay = 20_600,
                    ),
                ),
            actions =
                InsuranceFormActions(
                    onDismiss = {},
                    onSave = {},
                    onAttachFile = {},
                ),
        )
    }
}

/** Callbacks of [InsuranceFormDialog] bundled to keep its parameter list small. */
data class InsuranceFormActions(
    val onDismiss: () -> Unit,
    val onSave: (InsuranceFormInput) -> Unit,
    val onAttachFile: (Uri) -> Unit,
    val onDelete: () -> Unit = {},
)
