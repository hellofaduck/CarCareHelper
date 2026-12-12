package com.carcarehelper.app.update

import android.content.Context

/**
 * Installed versionName, shared by the update card's current-version line and
 * the post-update «What's new» dialog; blank on failure (version-dependent UI
 * simply stays hidden then — a lookup failure never crashes startup).
 */
internal fun Context.installedVersionName(): String =
    runCatching { packageManager.getPackageInfo(packageName, 0).versionName }.getOrNull().orEmpty()
