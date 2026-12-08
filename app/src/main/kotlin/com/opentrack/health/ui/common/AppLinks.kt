package com.opentrack.health.ui.common

/**
 * One source of truth for the links the About card opens.
 *
 * Kept pure (no `Intent`, no `Uri`) so the URLs can be asserted in a JVM test, and so a typo is
 * caught at build time rather than by a user tapping a row that opens a 404. The UI layer is the
 * only place that turns these into an `Intent`.
 */
object AppLinks {

    /** Canonical repository. Trailing slashes are avoided so string concatenation stays obvious. */
    const val REPO_URL = "https://github.com/AadiVIP/OpenTrack-Health"

    /** Direct link to the licence text, on the default branch GitHub serves for this repo. */
    const val LICENSE_URL = "$REPO_URL/blob/master/LICENSE"

    /** Bare host and path for the row subtitle: no scheme, so it reads like an address. */
    const val REPO_DISPLAY = "github.com/AadiVIP/OpenTrack-Health"

    /** Human-readable licence name, used for the subtitle and the dialog title. */
    const val LICENSE_NAME = "Apache License 2.0"

    /**
     * The copyright line, mirroring `LICENSE` exactly.
     *
     * The dialog shows it so a user can see who the code belongs to without leaving the app, and
     * `AppLinksTest` checks the repository's `LICENSE` contains the same string — that is what
     * stops the two drifting apart.
     */
    const val COPYRIGHT = "Copyright 2026 Aadi Shekhar"

    /** Concise, faithful summary of the licence. Not legal advice; the link is authoritative. */
    val LICENSE_SUMMARY: List<String> = listOf(
        "You may use, modify and distribute this software, including commercially.",
        "You must keep the copyright and licence notices, and state what you changed.",
        "The software is provided as is, without warranty, and the authors are not liable for damages.",
        "The licence also grants a patent licence from contributors, and terminates if you sue over patents.",
    )

    /**
     * True when [url] is an absolute HTTPS link into this repository.
     *
     * Compared against the repository URL plus a path separator, not a bare prefix: a prefix check
     * would also accept `…/OpenTrack-Health-old` or a lookalike host, which is precisely the kind
     * of link a copy-paste mistake produces.
     */
    fun isRepositoryLink(url: String): Boolean =
        url == REPO_URL || url.startsWith("$REPO_URL/")
}
