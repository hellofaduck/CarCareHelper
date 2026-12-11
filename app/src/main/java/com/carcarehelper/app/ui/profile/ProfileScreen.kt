package com.carcarehelper.app.ui.profile

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.carcarehelper.app.R
import com.carcarehelper.app.data.db.entity.AttachmentEntity
import com.carcarehelper.app.data.db.entity.AttachmentOwnerType
import com.carcarehelper.app.ui.parts.DeleteConfirmDialog

/**
 * Full-screen dialog with the vehicle's card, opened by the pencil in the
 * top switcher: the edit form, the СТС documents section and the danger zone.
 * Save lives in the top bar; back gesture or Cancel closes the dialog without
 * writing. The oil level checks and statistics live in [VehicleStatsScreen],
 * opened by the bar-chart button beside the pencil.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ProfileScreen(
    dependencies: ProfileDependencies,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val profileViewModel: ProfileViewModel =
        viewModel(
            factory =
                remember(dependencies) {
                    viewModelFactory {
                        initializer {
                            ProfileViewModel(dependencies)
                        }
                    }
                },
        )
    val state = profileViewModel.uiState.collectAsStateWithLifecycle().value
    val context = LocalContext.current

    LaunchedEffect(profileViewModel) {
        profileViewModel.attachmentFailures.collect {
            Toast.makeText(context, R.string.attachment_save_failed, Toast.LENGTH_SHORT).show()
        }
    }

    // Which СТС side the picker was opened for — remembered across the pick.
    var pendingStsSide by remember { mutableStateOf(AttachmentOwnerType.STS_FRONT) }
    var confirmingDelete by remember { mutableStateOf(false) }

    val stsPhotoPicker =
        rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
            val vehicleId = state.vehicle?.id
            if (uri != null && vehicleId != null) {
                profileViewModel.attachStsPhoto(vehicleId, uri, pendingStsSide)
            }
        }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        ProfileContent(
            state = state,
            actions =
                ProfileVehicleActions(
                    onCancel = onDismiss,
                    onSaveProfile = { existing, input ->
                        profileViewModel.saveProfile(existing, input)
                        onDismiss()
                    },
                    onAttachSts = { side ->
                        pendingStsSide = side
                        stsPhotoPicker.launch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                        )
                    },
                    onDeleteVehicle = { confirmingDelete = true },
                ),
            modifier = modifier,
        )
    }

    val vehicle = state.vehicle
    if (confirmingDelete && vehicle != null) {
        DeleteConfirmDialog(
            text =
                stringResource(
                    R.string.vehicle_delete_confirm_text,
                    vehicle.displayName,
                    state.operationsCount,
                ),
            onDismiss = { confirmingDelete = false },
            onConfirm = {
                confirmingDelete = false
                profileViewModel.deleteVehicle(vehicle)
                onDismiss()
            },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ProfileContent(
    state: ProfileUiState,
    actions: ProfileVehicleActions = ProfileVehicleActions(),
    modifier: Modifier = Modifier,
) {
    val vehicle = state.vehicle

    // The form state is keyed by the vehicle id: switching the selection while
    // the dialog is open resets the fields to the newly selected vehicle.
    val formState =
        remember(vehicle?.id) {
            vehicle?.let { ProfileFormState(it) }
        }

    fun trySave() {
        val input = formState?.validate() ?: return
        vehicle?.let { actions.onSaveProfile(it, input) }
    }

    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.profile_screen_title)) },
                navigationIcon = {
                    TextButton(onClick = actions.onCancel) {
                        Text(stringResource(R.string.action_cancel))
                    }
                },
                actions = {
                    TextButton(
                        onClick = ::trySave,
                        enabled = formState != null,
                    ) {
                        Text(stringResource(R.string.action_save))
                    }
                },
            )
        },
    ) { innerPadding ->
        if (vehicle == null || formState == null) {
            Box(
                modifier = Modifier.fillMaxSize().padding(innerPadding),
                contentAlignment = Alignment.Center,
            ) {
                CircularProgressIndicator()
            }
            return@Scaffold
        }
        Column(
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    // Keep the scrollable area above the IME so lower fields
                    // stay reachable (focused fields scroll into view).
                    .imePadding()
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            VehicleProfileForm(state = formState)
            DocumentsSection(
                stsFront = state.stsFront,
                stsBack = state.stsBack,
                otherAttachments = state.otherAttachments,
                onAttachSts = actions.onAttachSts,
            )
            TextButton(
                onClick = actions.onDeleteVehicle,
                colors =
                    ButtonDefaults.textButtonColors(
                        contentColor = MaterialTheme.colorScheme.error,
                    ),
                modifier = Modifier.align(Alignment.CenterHorizontally),
            ) {
                Text(stringResource(R.string.vehicle_delete_action))
            }
        }
    }
}

/**
 * Documents card of the profile: the СТС certificate has two sides, each with
 * its own photo slot (attach or replace); pre-two-sided generic vehicle
 * attachments remain visible below. Tapping a thumbnail opens the in-app
 * full-screen viewer for that attachment.
 */
@Composable
private fun DocumentsSection(
    stsFront: AttachmentEntity?,
    stsBack: AttachmentEntity?,
    otherAttachments: List<AttachmentEntity>,
    onAttachSts: (AttachmentOwnerType) -> Unit,
    modifier: Modifier = Modifier,
) {
    var viewing by remember { mutableStateOf<AttachmentEntity?>(null) }
    Card(modifier = modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = stringResource(R.string.vehicle_section_documents),
                style = MaterialTheme.typography.titleSmall,
            )
            StsSideRow(
                label = stringResource(R.string.profile_sts_front),
                photo = stsFront,
                onAttach = { onAttachSts(AttachmentOwnerType.STS_FRONT) },
                onView = { stsFront?.let { viewing = it } },
            )
            StsSideRow(
                label = stringResource(R.string.profile_sts_back),
                photo = stsBack,
                onAttach = { onAttachSts(AttachmentOwnerType.STS_BACK) },
                onView = { stsBack?.let { viewing = it } },
            )
            if (otherAttachments.isNotEmpty()) {
                Text(
                    text = stringResource(R.string.profile_sts_other),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    otherAttachments.take(MAX_THUMBS).forEach { attachment ->
                        AttachmentThumb(
                            attachment = attachment,
                            modifier = Modifier.size(72.dp),
                            onClick = { viewing = attachment },
                        )
                    }
                }
            }
        }
    }
    viewing?.let { attachment ->
        AttachmentViewerDialog(
            attachment = attachment,
            onDismiss = { viewing = null },
        )
    }
}

/** One СТС side: label + latest photo thumbnail + attach/replace action. */
@Composable
private fun StsSideRow(
    label: String,
    photo: AttachmentEntity?,
    onAttach: () -> Unit,
    onView: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (photo != null) {
            AttachmentThumb(
                attachment = photo,
                modifier = Modifier.size(72.dp),
                onClick = onView,
            )
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(text = label, style = MaterialTheme.typography.bodyMedium)
        }
        FilledTonalButton(onClick = onAttach) {
            Text(
                text =
                    stringResource(
                        if (photo != null) R.string.profile_sts_replace else R.string.profile_sts_attach,
                    ),
            )
        }
    }
}

private const val MAX_THUMBS = 4
