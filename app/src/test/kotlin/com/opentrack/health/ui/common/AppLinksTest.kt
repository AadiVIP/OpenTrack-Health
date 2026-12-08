package com.opentrack.health.ui.common

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.io.File

/**
 * The About card's links are strings, and the failure mode of a wrong string is a dead row that
 * only a user on a device would discover. These assertions pin the parts that can be checked
 * cheaply: the URLs are well formed, they point at this repository, and the copyright line the
 * dialog shows is the same one the root `LICENSE` carries.
 *
 * The working-directory probe mirrors `MigrationSchemaTest`: the unit-test JVM can run from the
 * module directory or the repo root depending on the Gradle entry point, so the candidates are
 * tried in order rather than assuming one.
 */
class AppLinksTest {

    private fun repoFile(name: String): File {
        val candidates = listOf(
            File(name),
            File("app/../$name"),
            File("../$name"),
        )
        return candidates.firstOrNull { it.isFile }
            ?: error("$name not found. Looked in:\n${candidates.joinToString("\n") { it.absolutePath }}")
    }

    @Test
    fun repositoryUrlIsCanonicalHttps() {
        assertThat(AppLinks.REPO_URL).isEqualTo("https://github.com/AadiVIP/OpenTrack-Health")
        assertThat(AppLinks.REPO_URL.startsWith("https://")).isTrue()
        // No trailing slash: concatenating "/blob/..." must not produce a double slash.
        assertThat(AppLinks.REPO_URL.endsWith("/")).isFalse()
    }

    @Test
    fun licenseUrlPointsAtTheLicenseFile() {
        assertThat(AppLinks.LICENSE_URL).isEqualTo(
            "https://github.com/AadiVIP/OpenTrack-Health/blob/master/LICENSE",
        )
        assertThat(AppLinks.isRepositoryLink(AppLinks.LICENSE_URL)).isTrue()
        assertThat(AppLinks.LICENSE_URL.endsWith("/LICENSE")).isTrue()
    }

    @Test
    fun everyLinkIsHttpsOnTheRepositoryHost() {
        listOf(AppLinks.REPO_URL, AppLinks.LICENSE_URL).forEach { url ->
            assertThat(url).startsWith("https://github.com/AadiVIP/")
            // A display-only host (no scheme) would fail to open in a browser.
            assertThat(url).isNotEqualTo(AppLinks.REPO_DISPLAY)
        }
    }

    @Test
    fun displayFormStripsOnlyTheScheme() {
        assertThat(AppLinks.REPO_DISPLAY).isEqualTo("github.com/AadiVIP/OpenTrack-Health")
        assertThat(AppLinks.REPO_URL).isEqualTo("https://${AppLinks.REPO_DISPLAY}")
    }

    @Test
    fun repositoryLinkCheckRejectsForeignUrls() {
        // Guards against the link silently pointing somewhere else.
        assertThat(AppLinks.isRepositoryLink(AppLinks.REPO_URL)).isTrue()
        assertThat(AppLinks.isRepositoryLink(AppLinks.LICENSE_URL)).isTrue()
        assertThat(AppLinks.isRepositoryLink("https://github.com/someone-else/OpenTrack-Health")).isFalse()
        assertThat(AppLinks.isRepositoryLink("https://github.com/AadiVIP/OpenTrack-Health-old")).isFalse()
        assertThat(AppLinks.isRepositoryLink("http://github.com/AadiVIP/OpenTrack-Health")).isFalse()
        assertThat(AppLinks.isRepositoryLink("https://example.com")).isFalse()
        assertThat(AppLinks.isRepositoryLink("javascript:alert(1)")).isFalse()
        assertThat(AppLinks.isRepositoryLink("")).isFalse()
    }

    @Test
    fun licenseNameMatchesTheShippedLicense() {
        assertThat(AppLinks.LICENSE_NAME).isEqualTo("Apache License 2.0")
        assertThat(AppLinks.LICENSE_SUMMARY).isNotEmpty()

        val license = repoFile("LICENSE").readText()
        assertThat(license).contains("Apache License")
        assertThat(license).contains("Version 2.0, January 2004")
        // The canonical body must be present, not just a header, or GitHub will not detect it.
        assertThat(license).contains("TERMS AND CONDITIONS FOR USE, REPRODUCTION, AND DISTRIBUTION")
        assertThat(license).contains("http://www.apache.org/licenses/LICENSE-2.0")
    }

    @Test
    fun licenseCarriesTheCopyrightLineTheDialogShows() {
        val license = repoFile("LICENSE").readText()
        // A single source of truth: change one and this fails.
        assertThat(license).contains(AppLinks.COPYRIGHT)
        assertThat(AppLinks.COPYRIGHT).isEqualTo("Copyright 2026 Aadi Shekhar")
    }

    @Test
    fun licenseStillHasTheCanonicalStructure() {
        val license = repoFile("LICENSE").readText()
        // Nine numbered sections and the appendix: a truncated download would still contain the
        // header, so check the shape rather than a single string.
        (1..9).forEach { section ->
            assertThat(license).contains("$section. ")
        }
        assertThat(license).contains("END OF TERMS AND CONDITIONS")
        // The placeholder must have been substituted, or the licence names nobody.
        assertThat(license).doesNotContain("[yyyy]")
        assertThat(license).doesNotContain("[name of copyright owner]")
    }

    @Test
    fun licenseIsACompleteFile() {
        // The upstream canonical text is 202 lines; anything wildly shorter is a partial download.
        val lines = repoFile("LICENSE").readLines()
        assertThat(lines.size).isAtLeast(195)
        // Apache's canonical file starts with a blank line and centres the title in spaces, so
        // compare the first non-blank line, trimmed.
        assertThat(lines.first { it.isNotBlank() }.trim()).isEqualTo("Apache License")
        assertThat(lines.last().trim()).isNotEmpty()
    }
}
