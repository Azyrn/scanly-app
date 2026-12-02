package com.skeler.scanely.core.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ReleaseNotesTest {

    // Shape of GET /repos/{owner}/{repo}/releases, trimmed to the fields read plus one that is not.
    private val releases = """
        [
          {"tag_name": "v3.7.0-beta1", "body": "beta", "draft": false, "prerelease": true, "id": 1},
          {"tag_name": "v3.6.6", "body": "  - Faster OCR\n- Fixes  ", "draft": false, "prerelease": false},
          {"tag_name": "v3.6.9", "body": "unpublished", "draft": true, "prerelease": false},
          {"tag_name": "3.6.10", "body": null, "draft": false, "prerelease": false},
          {"tag_name": "v3.6.4", "body": "installed", "draft": false, "prerelease": false},
          {"tag_name": "v3.6.5", "body": "PDF tools", "draft": false, "prerelease": false},
          {"tag_name": "nightly", "body": "not a version", "draft": false, "prerelease": false}
        ]
    """.trimIndent()

    @Test fun `only published releases newer than the installed version, newest first`() {
        assertEquals(
            listOf(
                ReleaseNote("3.6.10", ""),
                ReleaseNote("3.6.6", "- Faster OCR\n- Fixes"),
                ReleaseNote("3.6.5", "PDF tools")
            ),
            parseReleaseNotes(releases, installedVersion = "3.6.4")
        )
    }

    // Debug builds carry a suffix; it must not hide every release.
    @Test fun `a version suffix on the installed build is ignored`() {
        assertEquals(listOf("3.6.10", "3.6.6"), parseReleaseNotes(releases, "3.6.5-debug").map { it.version })
    }

    @Test fun `nothing newer means no notes`() {
        assertEquals(emptyList<ReleaseNote>(), parseReleaseNotes(releases, "3.6.10"))
        assertEquals(emptyList<ReleaseNote>(), parseReleaseNotes("[]", "3.6.4"))
    }

    @Test fun `versions compare numerically, not as text`() {
        assertEquals(true, compareVersions(parseVersion("3.6.10")!!, parseVersion("3.6.9")!!) > 0)
        assertEquals(0, compareVersions(parseVersion("3.6")!!, parseVersion("3.6.0")!!))
        assertNull(parseVersion("nightly"))
    }

    @Test fun `long bodies are capped`() {
        val long = "x".repeat(10_000)
        val json = """[{"tag_name": "v9.0.0", "body": "$long"}]"""
        assertEquals(4_000, parseReleaseNotes(json, "3.6.4").single().body.length)
    }
}
