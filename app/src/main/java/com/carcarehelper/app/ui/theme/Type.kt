package com.carcarehelper.app.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle

// Defaults are fine for now; the ui-design pass will tune the type scale.
// Numeric styles get tabular figures ("tnum") so odometer readings, costs and
// stats columns align digit-to-digit — proportional digits make jittery lists.
private fun TextStyle.withTabularFigures(): TextStyle = copy(fontFeatureSettings = "tnum")

val Typography =
    Typography().let { t ->
        t.copy(
            displaySmall = t.displaySmall.withTabularFigures(),
            headlineLarge = t.headlineLarge.withTabularFigures(),
            headlineMedium = t.headlineMedium.withTabularFigures(),
            headlineSmall = t.headlineSmall.withTabularFigures(),
            titleLarge = t.titleLarge.withTabularFigures(),
            titleMedium = t.titleMedium.withTabularFigures(),
            titleSmall = t.titleSmall.withTabularFigures(),
            bodyLarge = t.bodyLarge.withTabularFigures(),
            bodyMedium = t.bodyMedium.withTabularFigures(),
        )
    }
