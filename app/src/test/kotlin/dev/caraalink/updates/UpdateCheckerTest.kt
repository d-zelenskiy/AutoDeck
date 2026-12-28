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
        // Date-like semver must not be mistaken for day.month.year.
        assertTrue(UpdateChecker.isNewer("2.1.10", "1.12.10"))
        // Stable release beats pre-release of the same core version.
        assertTrue(UpdateChecker.isNewer("0.1.2", "0.1.2-alpha.5"))
        assertFalse(UpdateChecker.isNewer("0.1.2-alpha.5", "0.1.2"))
        assertTrue(UpdateChecker.isNewer("0.1.2-alpha.10", "0.1.2-alpha.9"))
        assertFalse(UpdateChecker.isNewer("nightly", "0.1.2"))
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

    @Test fun skipsPrereleaseEntriesInFeed() {
        val xml = """
            <feed xmlns="http://www.w3.org/2005/Atom">
              <entry>
                <link rel="alternate" type="text/html" href="https://github.com/d-zelenskiy/AutoDeck/releases/tag/v0.1.3-alpha.7"/>
                <title>AutoDeck 0.1.3 alpha #7</title>
              </entry>
              <entry>
                <link rel="alternate" type="text/html" href="https://github.com/d-zelenskiy/AutoDeck/releases/tag/v0.1.2"/>
                <title>AutoDeck 0.1.2</title>
              </entry>
            </feed>
        """.trimIndent()
        val release = UpdateChecker.parseFeed(xml)
        assertNotNull(release)
        assertEquals("v0.1.2", release!!.tag)
    }

    @Test fun alphaBuildsSeePrereleaseUpdates() {
        val xml = """
            <feed xmlns="http://www.w3.org/2005/Atom">
              <entry>
                <link rel="alternate" href="https://github.com/d-zelenskiy/AutoDeck/releases/tag/v0.2.0-alpha.6"/>
              </entry>
              <entry>
                <link rel="alternate" href="https://github.com/d-zelenskiy/AutoDeck/releases/tag/v0.2.0-alpha.7"/>
              </entry>
              <entry>
                <link rel="alternate" href="https://github.com/d-zelenskiy/AutoDeck/releases/tag/v0.1.4"/>
              </entry>
            </feed>
        """.trimIndent()
        // Stable builds never get pre-releases.
        assertEquals("v0.1.4", UpdateChecker.parseFeed(xml)?.tag)
        // Alpha builds see the newest pre-release and download its alpha APK asset.
        val alpha = UpdateChecker.parseFeed(xml, includePrereleases = true)
        assertNotNull(alpha)
        assertEquals("v0.2.0-alpha.7", alpha!!.tag)
        assertEquals("https://github.com/d-zelenskiy/AutoDeck/releases/download/v0.2.0-alpha.7/AutoDeck-alpha.apk", alpha.apkUrl)
        assertTrue(UpdateChecker.isNewer(alpha.version, "0.2.0-alpha.6"))
        assertTrue(UpdateChecker.isPrereleaseBuild("0.2.0-alpha.9"))
        assertTrue(UpdateChecker.isPrereleaseBuild("0.2.0-alpha.9-dirty"))
        assertTrue(UpdateChecker.isNewer("0.2.0-alpha.10", "0.2.0-alpha.9-dirty"))
        assertTrue(UpdateChecker.isPrereleaseTag("v0.2.0-alpha.10"))
        assertFalse(UpdateChecker.isPrereleaseBuild("0.2.0"))
        assertFalse(UpdateChecker.isPrereleaseTag("v0.1.4"))
        assertTrue(UpdateChecker.RELEASES_URL.endsWith("/releases"))
    }

    @Test fun picksHighestStableVersionFromFeed() {
        val xml = """
            <feed xmlns="http://www.w3.org/2005/Atom">
              <entry>
                <link rel="alternate" href="https://github.com/d-zelenskiy/AutoDeck/releases/tag/v0.1.2"/>
              </entry>
              <entry>
                <link rel="alternate" href="https://github.com/d-zelenskiy/AutoDeck/releases/tag/v0.1.10"/>
              </entry>
            </feed>
        """.trimIndent()
        assertEquals("v0.1.10", UpdateChecker.parseFeed(xml)?.tag)
    }
}
