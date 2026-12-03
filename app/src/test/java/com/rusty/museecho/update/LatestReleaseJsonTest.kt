package com.rusty.museecho.update

import java.io.ByteArrayInputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

/**
 * The streaming latest-release parser (round-12 lightweighting,
 * see [LatestReleaseJson]): only the tag and the wanted asset's
 * URL are read out of a GitHub-shaped fixture — everything else
 * (nested author/uploader objects, the release-notes body with
 * its escapes and brackets, other assets) is skipped.
 */
class LatestReleaseJsonTest {
    private fun parse(json: String, asset: String = "MuseEcho-JA.apk"): LatestReleaseJson.Result =
        LatestReleaseJson.parse(ByteArrayInputStream(json.toByteArray(Charsets.UTF_8)), asset)

    // A GitHub "latest release" shape: tag_name before assets, a
    // nested author object, a body full of characters that break
    // naive scanners, and two assets (the wanted one second).
    private val fixture = """
        {
          "url": "https://api.github.com/repos/yyoossk/muse-echo-ja/releases/1",
          "assets_url": "https://api.github.com/repos/yyoossk/muse-echo-ja/releases/1/assets",
          "html_url": "https://github.com/yyoossk/muse-echo-ja/releases/tag/20261204-1200",
          "id": 123456,
          "author": {"login": "yyoossk", "id": 42, "site_admin": false, "extra": {"deep": [1, 2.5, null, true]}},
          "tag_name": "20261204-1200",
          "name": "Build 20261204-1200",
          "draft": false,
          "prerelease": false,
          "body": "Notes with \"quotes\", [brackets], {braces} and a é escape plus a \\ backslash",
          "assets": [
            {
              "browser_download_url": "https://example.invalid/other.zip",
              "id": 7,
              "name": "other.zip",
              "size": 100,
              "uploader": {"login": "yyoossk", "id": 42}
            },
            {
              "id": 8,
              "name": "MuseEcho-JA.apk",
              "size": 999,
              "browser_download_url": "https://example.invalid/MuseEcho-JA.apk"
            }
          ]
        }
    """.trimIndent()

    @Test
    fun extractsTagAndWantedAssetUrl() {
        val r = parse(fixture)
        assertEquals("20261204-1200", r.tag)
        assertEquals("https://example.invalid/MuseEcho-JA.apk", r.apkUrl)
    }

    @Test
    fun fieldOrderDoesNotMatter() {
        // tag_name AFTER the assets array, and the wanted asset's
        // URL before its name: both orders must still resolve.
        val json = """{"assets": [{"browser_download_url": "https://example.invalid/a.apk", "name": "MuseEcho-JA.apk"}], "tag_name": "20261205-0001", "body": "x"}"""
        val r = parse(json)
        assertEquals("20261205-0001", r.tag)
        assertEquals("https://example.invalid/a.apk", r.apkUrl)
    }

    @Test
    fun missingAssetGivesNullUrlButKeepsTag() {
        val r = parse("""{"tag_name": "20261204-1200", "assets": [{"name": "nope.zip", "browser_download_url": "https://example.invalid/n.zip"}]}""")
        assertEquals("20261204-1200", r.tag)
        assertNull(r.apkUrl)
    }

    @Test
    fun missingTagGivesNullTag() {
        val r = parse("""{"assets": [], "name": "untagged"}""")
        assertNull(r.tag)
        assertNull(r.apkUrl)
    }

    @Test
    fun escapedAndUnicodeStringsSurvive() {
        val r = parse("""{"tag_name": "20261204-1200", "assets": [{"name": "MuseEcho-JA.apk", "browser_download_url": "https://example.invalid/a?x=1&y=\u00e9\"q\""}]}""")
        assertEquals("https://example.invalid/a?x=1&y=é\"q\"", r.apkUrl)
    }

    @Test
    fun malformedInputThrows() {
        assertThrows(LatestReleaseJson.ParseException::class.java) { parse("""{"tag_name": """) }
        assertThrows(LatestReleaseJson.ParseException::class.java) { parse("""not json""") }
    }
}
