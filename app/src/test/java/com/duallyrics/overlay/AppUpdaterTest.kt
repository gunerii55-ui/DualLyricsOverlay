package com.duallyrics.overlay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppUpdaterTest {

    @Test
    fun isNewer_handlesStandardSemver() {
        assertTrue(VersionComparator.isNewer("2.0.1", "2.0.0"))
        assertTrue(VersionComparator.isNewer("2.1.0", "2.0.9"))
        assertTrue(VersionComparator.isNewer("3.0.0", "2.9.9"))
    }

    @Test
    fun isNewer_stripsLeadingVPrefix() {
        assertTrue(VersionComparator.isNewer("v2.0.1", "2.0.0"))
        assertTrue(VersionComparator.isNewer("V2.2.0", "v2.1.0"))
        assertFalse(VersionComparator.isNewer("v2.0.0", "2.0.0"))
    }

    @Test
    fun isNewer_comparesMultiDigitNumerically() {
        assertTrue(VersionComparator.isNewer("2.10", "2.2"))
        assertTrue(VersionComparator.isNewer("v2.10.0", "2.9.9"))
        assertFalse(VersionComparator.isNewer("2.2", "2.10"))
    }

    @Test
    fun isNewer_equalAndOlderReturnFalse() {
        assertFalse(VersionComparator.isNewer("2.0.0", "2.0.0"))
        assertFalse(VersionComparator.isNewer("2.0", "2.0.0"))
        assertFalse(VersionComparator.isNewer("2.0.0", "2.0"))
        assertFalse(VersionComparator.isNewer("1.9.9", "2.0.0"))
        assertFalse(VersionComparator.isNewer("2.0.0", "2.0.1"))
    }

    @Test
    fun isNewer_ignoresPreReleaseAndBuildSuffixesSafely() {
        assertTrue(VersionComparator.isNewer("v2.1.0-beta.1", "2.0.0"))
        assertFalse(VersionComparator.isNewer("v2.0.0-rc1", "2.0.0"))
        assertTrue(VersionComparator.isNewer("2.0.1+build.42", "2.0.0"))
    }

    @Test
    fun isNewer_invalidOrBlankReturnsFalse() {
        assertFalse(VersionComparator.isNewer("", "2.0.0"))
        assertFalse(VersionComparator.isNewer("2.1.0", ""))
        assertFalse(VersionComparator.isNewer("latest", "2.0.0"))
        assertFalse(VersionComparator.isNewer("2.x.1", "2.0.0"))
    }

    @Test
    fun parseReleaseJson_returnsUpdateInfoWhenNewerWithApkAsset() {
        val json = """
            {
              "tag_name": "v2.1.0",
              "draft": false,
              "body": "Daha hızlı söz algılama\nKüçük düzeltmeler",
              "assets": [
                {
                  "name": "checksums.txt",
                  "size": 128,
                  "browser_download_url": "https://github.com/gunerii55-ui/DualLyricsOverlay/releases/download/v2.1.0/checksums.txt"
                },
                {
                  "name": "DualLyrics.apk",
                  "size": 4567890,
                  "browser_download_url": "https://github.com/gunerii55-ui/DualLyricsOverlay/releases/download/v2.1.0/DualLyrics.apk"
                }
              ]
            }
        """.trimIndent()

        val info = VersionComparator.parseReleaseJson(json, "2.0.0")
        assertNotNull(info)
        assertEquals("2.1.0", info?.versionName)
        assertEquals(
            "https://github.com/gunerii55-ui/DualLyricsOverlay/releases/download/v2.1.0/DualLyrics.apk",
            info?.downloadUrl
        )
        assertEquals("Daha hızlı söz algılama\nKüçük düzeltmeler", info?.releaseNotes)
        assertEquals(4567890L, info?.sizeBytes)
    }

    @Test
    fun parseReleaseJson_returnsNullForEqualOrOlder() {
        val jsonEqual = """
            {
              "tag_name": "v2.0.0",
              "assets": [
                {
                  "name": "DualLyrics.apk",
                  "size": 1000,
                  "browser_download_url": "https://example.com/DualLyrics.apk"
                }
              ]
            }
        """.trimIndent()
        val jsonOlder = jsonEqual.replace("v2.0.0", "v1.9.5")

        assertNull(VersionComparator.parseReleaseJson(jsonEqual, "2.0.0"))
        assertNull(VersionComparator.parseReleaseJson(jsonOlder, "2.0.0"))
    }

    @Test
    fun parseReleaseJson_returnsNullWhenApkAssetMissingOrInvalid() {
        val missingAsset = """
            {
              "tag_name": "v2.5.0",
              "assets": [
                {
                  "name": "other.apk",
                  "size": 1000,
                  "browser_download_url": "https://example.com/other.apk"
                }
              ]
            }
        """.trimIndent()

        val insecureUrl = """
            {
              "tag_name": "v2.5.0",
              "assets": [
                {
                  "name": "DualLyrics.apk",
                  "size": 1000,
                  "browser_download_url": "http://example.com/DualLyrics.apk"
                }
              ]
            }
        """.trimIndent()

        assertNull(VersionComparator.parseReleaseJson(missingAsset, "2.0.0"))
        assertNull(VersionComparator.parseReleaseJson(insecureUrl, "2.0.0"))
    }

    @Test
    fun parseReleaseJson_returnsNullForDraftOrMalformedJson() {
        val draft = """
            {
              "tag_name": "v3.0.0",
              "draft": true,
              "assets": [
                {
                  "name": "DualLyrics.apk",
                  "size": 1000,
                  "browser_download_url": "https://example.com/DualLyrics.apk"
                }
              ]
            }
        """.trimIndent()

        assertNull(VersionComparator.parseReleaseJson(draft, "2.0.0"))
        assertNull(VersionComparator.parseReleaseJson("{not valid json", "2.0.0"))
        assertNull(VersionComparator.parseReleaseJson("", "2.0.0"))
    }
}
