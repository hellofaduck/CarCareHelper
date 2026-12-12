package com.carcarehelper.app.update

/**
 * User-facing rendering of a release body: what the update card and the
 * «What's new» dialog show. The `sha256:` line is machine-readable — it stays
 * in the release body only for checksum verification
 * ([ReleaseInfoParser.sha256FromBody]) and is stripped from every display.
 */
object ReleaseNotes {
    // A stripped checksum line leaves a gap behind; when it was flanked by
    // blank lines (the canonical release-body shape) the gap collapses back
    // to a single blank line so the text does not show a double break.
    private val BLANK_LINE_RUN = Regex("\n{3,}")

    /** Release body without `sha256:` line(s), trimmed; null when nothing displayable remains. */
    fun forDisplay(notes: String?): String? {
        val raw = notes ?: return null
        val displayable =
            raw
                .lines()
                .filterNot(ReleaseInfoParser.SHA256_LINE_REGEX::containsMatchIn)
                .joinToString("\n")
                .replace(BLANK_LINE_RUN, "\n\n")
                .trim()
        return displayable.ifBlank { null }
    }
}
