package com.carcarehelper.app.update

/**
 * Pure decision of whether the «What's new» dialog should open on launch: the
 * offline changelog cache must belong to the INSTALLED version (written by
 * the check that found the release, shown after the update that installed
 * it) and its notes must not have been shown for that version yet. Blank
 * notes never open the dialog — a release without a body stays silent.
 */
object ChangelogDisplayPolicy {
    /** True when the cached changelog belongs to the installed version and was not shown for it yet. */
    fun shouldShow(
        cached: CachedChangelog?,
        installedVersionName: String,
        lastShownVersionName: String?,
    ): Boolean =
        cached != null &&
            cached.versionName == installedVersionName &&
            cached.versionName != lastShownVersionName &&
            cached.notes.isNotBlank()
}
