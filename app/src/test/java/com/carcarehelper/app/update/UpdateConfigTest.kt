package com.carcarehelper.app.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The single-build update seam: the committed slug is the published
 * repository, the endpoint derives from it, and the manual check path stays
 * configured regardless of the slug value.
 */
class UpdateConfigTest {
    @Test
    fun committedSlug_isThePublishedRepository() {
        // Pins the release repository: the self-updater must poll
        // hellofaduck/CarCareHelper, and the committed slug must never
        // regress to a placeholder (which would silently disable the
        // automatic startup check — see UpdateConfig.REPO_SLUG KDoc).
        assertEquals("hellofaduck/CarCareHelper", UpdateConfig.REPO_SLUG)
    }

    @Test
    fun releasesEndpoint_isDerivedFromTheSlug() {
        assertEquals(
            "https://api.github.com/repos/${UpdateConfig.REPO_SLUG}/releases/latest",
            UpdateConfig.releasesEndpoint,
        )
    }

    @Test
    fun manualCheckPath_staysConfigured() {
        // The slug value (placeholder or real) never gates the manual path:
        // the always-rendered Settings card and its manual
        // «Проверить обновления» button must stay configured regardless.
        assertTrue(GitHubReleaseClient(UpdateConfig.releasesEndpoint).configured)
    }
}
