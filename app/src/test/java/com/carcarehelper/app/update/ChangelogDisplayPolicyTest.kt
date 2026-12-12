package com.carcarehelper.app.update

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pure tests of the once-per-version «What's new» gate. */
class ChangelogDisplayPolicyTest {
    private val cached = CachedChangelog(versionName = "0.2.0", notes = "Tire set history.")

    @Test
    fun cachedMatchesInstalledVersion_andNeverShown_shows() {
        assertTrue(ChangelogDisplayPolicy.shouldShow(cached, "0.2.0", null))
    }

    @Test
    fun alreadyShownForThatVersion_doesNotShowAgain() {
        assertFalse(ChangelogDisplayPolicy.shouldShow(cached, "0.2.0", "0.2.0"))
    }

    @Test
    fun versionMismatch_doesNotShow() {
        assertFalse(ChangelogDisplayPolicy.shouldShow(cached, "0.3.0", null))
    }

    @Test
    fun blankNotes_doNotShow() {
        val empty = CachedChangelog(versionName = "0.2.0", notes = "   ")

        assertFalse(ChangelogDisplayPolicy.shouldShow(empty, "0.2.0", null))
    }

    @Test
    fun noCachedChangelog_doesNotShow() {
        assertFalse(ChangelogDisplayPolicy.shouldShow(null, "0.2.0", null))
    }
}
