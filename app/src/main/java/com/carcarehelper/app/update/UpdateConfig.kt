package com.carcarehelper.app.update

import android.content.Context
import android.os.Build
import com.carcarehelper.app.CarCareApp
import kotlinx.coroutines.launch

/**
 * The self-updater's single configuration seam — the only place the release
 * repository is named. There is no flavor polymorphism: one build ships this
 * object, and the automatic startup check stays inert until BOTH the slug is
 * real and the user opted in (see [launchStartupCheckIfDue]).
 */
internal object UpdateConfig {
    /**
     * GitHub `owner/repo` whose Releases host the APKs — the published
     * repository. The startup check remains gated by user opt-in and the
     * Robolectric guard (see [launchStartupCheckIfDue]); the placeholder
     * marker stays in as a tripwire so a placeholder slug regressing in
     * would still silence the automatic check. The slug value does NOT
     * disable the manual «Проверить обновления» button or the Settings
     * card — only the automatic check ever cared.
     */
    const val REPO_SLUG = "hellofaduck/CarCareHelper"

    /** `releases/latest` of [REPO_SLUG]. */
    val releasesEndpoint: String = "https://api.github.com/repos/$REPO_SLUG/releases/latest"

    /**
     * Silent on-start check, at most once per 24 h ([UpdatePolicy]) and ONLY
     * while the user has enabled automatic updates
     * ([UpdateSettingsStore.autoUpdateEnabled]): a found newer release is
     * persisted to the update store so the Settings card can show «available»
     * later. Errors are logged, never surfaced to the user. No-ops under
     * Robolectric, when the user has not opted in, and when the cadence gate
     * says "not due yet"; the [REPO_SLUG] placeholder-marker tripwire would
     * additionally silence it if a placeholder slug ever regressed in.
     */
    fun launchStartupCheckIfDue(context: Context) {
        // The Robolectric guard is defense in depth beside the call-site guard
        // in CarCareApp.onCreate: unit tests must never reach the network from
        // Application.onCreate.
        val slugIsRealAndNotATest =
            !REPO_SLUG.contains(PLACEHOLDER_MARKER) && Build.FINGERPRINT != "robolectric"
        if (!slugIsRealAndNotATest) return
        val container = (context.applicationContext as CarCareApp).container
        val store = container.updateSettingsStore
        val due =
            UpdatePolicy.isStartupCheckDue(
                autoUpdateEnabled = store.autoUpdateEnabled(),
                lastCheckEpochMillis = store.lastCheckEpochMillis(),
                nowEpochMillis = System.currentTimeMillis(),
            )
        if (!due) return
        container.applicationScope.launch { container.updateController().runStartupCheck() }
    }

    private const val PLACEHOLDER_MARKER = "PLACEHOLDER"
}
