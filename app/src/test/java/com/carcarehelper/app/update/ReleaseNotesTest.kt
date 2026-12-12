package com.carcarehelper.app.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Pure tests of the user-facing release-body rendering: the machine-readable
 * `sha256:` line is stripped everywhere it would show, a checksum-only body
 * renders as nothing, and ordinary notes pass through untouched.
 */
class ReleaseNotesTest {
    private val sha256 = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"

    @Test
    fun nullNotes_renderAsNull() {
        assertNull(ReleaseNotes.forDisplay(null))
    }

    @Test
    fun blankNotes_renderAsNull() {
        assertNull(ReleaseNotes.forDisplay(""))
        assertNull(ReleaseNotes.forDisplay("   "))
        assertNull(ReleaseNotes.forDisplay("\n\n"))
    }

    @Test
    fun checksumOnlyBody_rendersAsNull() {
        assertNull(ReleaseNotes.forDisplay("sha256: $sha256"))
        assertNull(ReleaseNotes.forDisplay("SHA256:   $sha256   "))
    }

    @Test
    fun bodyWithOneChecksumLine_stripsIt_andKeepsTheHumanLines() {
        val body = "What's new:\n- tire set history\n\nsha256: $sha256\n\nInstall: open the APK."

        assertEquals(
            "What's new:\n- tire set history\n\nInstall: open the APK.",
            ReleaseNotes.forDisplay(body),
        )
    }

    @Test
    fun bodyWithTwoChecksumLines_stripsBoth() {
        val body = "sha256: $sha256\nTire set history.\nSHA256: $sha256\nFaster import."

        assertEquals("Tire set history.\nFaster import.", ReleaseNotes.forDisplay(body))
    }

    @Test
    fun bodyWithoutChecksum_isTrimmedOnly() {
        assertEquals("Plain release notes.", ReleaseNotes.forDisplay("  Plain release notes.  "))
    }

    @Test
    fun checksumMention_insideALine_isNotStripped() {
        // Only whole `sha256:` lines go — inline mentions are prose, and the
        // parser rejects them for verification for the same reason.
        val body = "hash is sha256: $sha256 indeed"

        assertEquals(body, ReleaseNotes.forDisplay(body))
    }
}
