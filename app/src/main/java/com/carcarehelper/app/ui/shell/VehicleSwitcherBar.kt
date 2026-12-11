package com.carcarehelper.app.ui.shell

import android.content.res.Configuration
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.carcarehelper.app.R
import com.carcarehelper.app.data.db.entity.VehicleEntity
import com.carcarehelper.app.ui.theme.CarCareHelperTheme

/**
 * Shared top bar of the app shell: the vehicle switcher dropdown on the left
 * (all vehicles, a checkmark on the selected one, plus "+ Add vehicle") and
 * the pencil opening the profile screen of the selected vehicle on the right.
 * Rendered above every tab; switching here re-targets every per-vehicle screen.
 * A null [vehicles] means the garage has not loaded yet — the app name stands
 * in so the bar never flashes the "no car" fallback during startup.
 */
@Composable
internal fun VehicleSwitcherBar(
    vehicles: List<VehicleEntity>?,
    selected: VehicleEntity?,
    actions: VehicleSwitcherActions,
    modifier: Modifier = Modifier,
) {
    val onSelect = actions.onSelect
    val onOpenStats = actions.onOpenStats
    val onEditProfile = actions.onEditProfile
    val onAddVehicle = actions.onAddVehicle
    var menuExpanded by rememberSaveable { mutableStateOf(false) }
    val garage = vehicles.orEmpty()

    Surface(
        color = MaterialTheme.colorScheme.surface,
        modifier = modifier.fillMaxWidth(),
    ) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .heightIn(min = SWITCHER_BAR_HEIGHT)
                    .padding(start = 16.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box {
                OutlinedButton(
                    onClick = { menuExpanded = true },
                    modifier = Modifier.heightIn(min = 48.dp),
                    contentPadding = PaddingValues(horizontal = 16.dp),
                ) {
                    Text(
                        // displayName is the custom name, else "make model".
                        // app_name only covers a legacy row with nothing set;
                        // the "no car" fallback is the empty garage.
                        text =
                            when {
                                vehicles == null -> stringResource(R.string.app_name)
                                selected != null ->
                                    selected.displayName.ifBlank { stringResource(R.string.app_name) }
                                else -> stringResource(R.string.switcher_no_vehicle)
                            },
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    Icon(
                        imageVector = Icons.Filled.ArrowDropDown,
                        contentDescription = stringResource(R.string.switcher_open_cd),
                    )
                }
                DropdownMenu(
                    expanded = menuExpanded,
                    onDismissRequest = { menuExpanded = false },
                ) {
                    garage.forEach { vehicle ->
                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = vehicle.displayName.ifBlank { stringResource(R.string.app_name) },
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                            leadingIcon =
                                if (vehicle.id == selected?.id) {
                                    {
                                        Icon(
                                            imageVector = Icons.Filled.Check,
                                            contentDescription = null,
                                        )
                                    }
                                } else {
                                    null
                                },
                            onClick = {
                                menuExpanded = false
                                onSelect(vehicle.id)
                            },
                        )
                    }
                    if (garage.isNotEmpty()) {
                        HorizontalDivider()
                    }
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.switcher_add_vehicle)) },
                        leadingIcon = {
                            Icon(imageVector = Icons.Filled.Add, contentDescription = null)
                        },
                        onClick = {
                            menuExpanded = false
                            onAddVehicle()
                        },
                    )
                }
            }
            Spacer(Modifier.weight(1f))
            IconButton(
                onClick = onOpenStats,
                enabled = selected != null,
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_statistics),
                    contentDescription = stringResource(R.string.switcher_open_stats_cd),
                )
            }
            IconButton(
                onClick = onEditProfile,
                enabled = selected != null,
            ) {
                Icon(
                    imageVector = Icons.Filled.Edit,
                    contentDescription = stringResource(R.string.switcher_edit_profile_cd),
                )
            }
        }
    }
}

private val SWITCHER_BAR_HEIGHT = 64.dp

private val PREVIEW_VEHICLES =
    listOf(
        VehicleEntity(id = 1L, name = "Daily", make = "Toyota", model = "Corolla", createdAtEpochDay = 20_000),
        // No custom name: listed and shown as "make model".
        VehicleEntity(id = 2L, name = "", make = "Volga", model = "Sigma", createdAtEpochDay = 20_050),
    )

@Preview(showBackground = true)
@Composable
private fun VehicleSwitcherBarPreview() {
    CarCareHelperTheme {
        VehicleSwitcherBar(
            vehicles = PREVIEW_VEHICLES,
            selected = PREVIEW_VEHICLES.first(),
            actions =
                VehicleSwitcherActions(
                    onSelect = {},
                    onOpenStats = {},
                    onEditProfile = {},
                    onAddVehicle = {},
                ),
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun VehicleSwitcherBarEmptyPreview() {
    CarCareHelperTheme {
        VehicleSwitcherBar(
            vehicles = emptyList(),
            selected = null,
            actions =
                VehicleSwitcherActions(
                    onSelect = {},
                    onOpenStats = {},
                    onEditProfile = {},
                    onAddVehicle = {},
                ),
        )
    }
}

@Preview(showBackground = true, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun VehicleSwitcherBarDarkPreview() {
    CarCareHelperTheme {
        VehicleSwitcherBar(
            vehicles = PREVIEW_VEHICLES,
            selected = PREVIEW_VEHICLES.last(),
            actions =
                VehicleSwitcherActions(
                    onSelect = {},
                    onOpenStats = {},
                    onEditProfile = {},
                    onAddVehicle = {},
                ),
        )
    }
}

@Preview(showBackground = true, fontScale = 1.3f)
@Composable
private fun VehicleSwitcherBarLargeFontPreview() {
    CarCareHelperTheme {
        VehicleSwitcherBar(
            vehicles = PREVIEW_VEHICLES,
            selected = PREVIEW_VEHICLES.first(),
            actions =
                VehicleSwitcherActions(
                    onSelect = {},
                    onOpenStats = {},
                    onEditProfile = {},
                    onAddVehicle = {},
                ),
        )
    }
}

/** The bar's four callbacks, bundled to keep [VehicleSwitcherBar] within detekt's parameter budget. */
internal data class VehicleSwitcherActions(
    val onSelect: (vehicleId: Long) -> Unit = {},
    val onOpenStats: () -> Unit = {},
    val onEditProfile: () -> Unit = {},
    val onAddVehicle: () -> Unit = {},
)
