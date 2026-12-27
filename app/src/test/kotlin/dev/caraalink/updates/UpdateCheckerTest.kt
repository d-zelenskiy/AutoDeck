package dev.caraalink.updates

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateCheckerTest {
    @Test fun versionKeyOrdersDateVersions() {
        assertEquals(20261227, UpdateChecker.versionKey("27.12.26"))
        assertEquals(20261227, UpdateChecker.versionKey("v27.12.26"))
        assertEquals(20270101, UpdateChecker.versionKey("1.1.27"))
        assertTrue(UpdateChecker.isNewer("28.12.26", "27.12.26"))
        assertFalse(UpdateChecker.isNewer("27.12.26", "27.12.26"))
        assertFalse(UpdateChecker.isNewer("26.12.26", "27.12.26"))
        assertNull(UpdateChecker.versionKey("nightly"))
    }

    @Test fun parsesReleaseAndPicksApkAsset() {
        val json = """
            {
              "tag_name": "v28.12.26",
              "name": "AutoDeck 28.12.26",
              "body": "Fixes and things",
              "html_url": "https://github.com/d-zelenskiy/AutoDeck/releases/tag/v28.12.26",
              "assets": [
                {"name": "notes.txt", "browser_download_url": "https://example.com/notes.txt"},
                {"name": "AutoDeck.apk", "browser_download_url": "https://example.com/AutoDeck.apk"}
              ]
            }
        """.trimIndent()
        val release = UpdateChecker.parseRelease(json)
        assertNotNull(release)
        assertEquals("v28.12.26", release!!.tag)
        assertEquals("28.12.26", release.version)
        assertEquals("Fixes and things", release.notes)
        assertEquals("https://example.com/AutoDeck.apk", release.apkUrl)
        assertTrue(UpdateChecker.isNewer(release.version, "27.12.26"))
    }
}
