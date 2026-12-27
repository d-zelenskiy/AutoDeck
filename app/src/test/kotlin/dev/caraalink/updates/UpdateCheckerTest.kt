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

    @Test fun comparesSemanticVersions() {
        assertTrue(UpdateChecker.isNewer("0.1.3", "0.1.2"))
        assertFalse(UpdateChecker.isNewer("0.1.2", "0.1.2"))
        assertFalse(UpdateChecker.isNewer("0.1.1", "0.1.2"))
        assertTrue(UpdateChecker.isNewer("0.2.0", "0.1.9"))
        assertTrue(UpdateChecker.isNewer("v0.1.10", "0.1.9"))
    }

    @Test fun parsesAtomFeedAndBuildsApkUrl() {
        val xml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <feed xmlns="http://www.w3.org/2005/Atom">
              <entry>
                <id>tag:github.com,2008:Repository/1/v0.1.3</id>
                <link rel="alternate" type="text/html" href="https://github.com/d-zelenskiy/AutoDeck/releases/tag/v0.1.3"/>
                <title>AutoDeck 0.1.3</title>
                <content type="html">&lt;p&gt;Fix &amp;amp; updates&lt;br&gt;Line two&lt;/p&gt;</content>
              </entry>
              <entry>
                <link rel="alternate" type="text/html" href="https://github.com/d-zelenskiy/AutoDeck/releases/tag/v0.1.2"/>
                <title>AutoDeck 0.1.2</title>
              </entry>
            </feed>
        """.trimIndent()
        val release = UpdateChecker.parseFeed(xml)
        assertNotNull(release)
        assertEquals("v0.1.3", release!!.tag)
        assertEquals("0.1.3", release.version)
        assertEquals("Fix & updates", release.notes.lines().first())
        assertEquals("https://github.com/d-zelenskiy/AutoDeck/releases/download/v0.1.3/AutoDeck.apk", release.apkUrl)
        assertEquals("https://github.com/d-zelenskiy/AutoDeck/releases/tag/v0.1.3", release.pageUrl)
        assertTrue(UpdateChecker.isNewer(release.version, "0.1.2"))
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
