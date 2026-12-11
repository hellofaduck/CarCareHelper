package com.carcarehelper.app.ui.shell

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Settings
import androidx.compose.ui.graphics.vector.ImageVector
import com.carcarehelper.app.R

/** Top-level tabs of the app shell; the data objects double as Nav3 back stack keys. */
internal sealed interface TopLevelRoute {
    val labelRes: Int
    val icon: ImageVector

    data object Timeline : TopLevelRoute {
        override val labelRes: Int = R.string.tab_timeline
        override val icon: ImageVector = Icons.AutoMirrored.Filled.List
    }

    data object Parts : TopLevelRoute {
        override val labelRes: Int = R.string.tab_parts
        override val icon: ImageVector = Icons.Filled.Build
    }

    data object Plan : TopLevelRoute {
        override val labelRes: Int = R.string.tab_plan
        override val icon: ImageVector = Icons.Filled.Notifications
    }

    data object Services : TopLevelRoute {
        override val labelRes: Int = R.string.tab_services
        override val icon: ImageVector = Icons.Filled.Place
    }

    data object Settings : TopLevelRoute {
        override val labelRes: Int = R.string.tab_settings
        override val icon: ImageVector = Icons.Filled.Settings
    }
}

internal val TOP_LEVEL_ROUTES: List<TopLevelRoute> =
    listOf(
        TopLevelRoute.Timeline,
        TopLevelRoute.Parts,
        TopLevelRoute.Plan,
        TopLevelRoute.Services,
        TopLevelRoute.Settings,
    )
