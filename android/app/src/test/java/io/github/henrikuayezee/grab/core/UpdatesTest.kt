package io.github.henrikuayezee.grab.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdatesTest {

    private fun release(tag: String, assetUrl: String, name: String = "Grab-X-2.0.3.apk", extra: String = "") = """
        {"tag_name":"$tag","html_url":"https://github.com/henrikuayezee/Grab-X/releases/tag/$tag",$extra
         "assets":[
           {"name":"notes.txt","browser_download_url":"https://github.com/henrikuayezee/Grab-X/releases/download/$tag/notes.txt","size":10},
           {"name":"$name","browser_download_url":"$assetUrl","size":8038657}
         ]}
    """.trimIndent()

    @Test
    fun readsTheApkOfTheLatestRelease() {
        val r = Updates.parse(release("v2.0.3", "https://github.com/henrikuayezee/Grab-X/releases/download/v2.0.3/Grab-X-2.0.3.apk"))!!
        assertEquals("2.0.3", r.version)
        assertEquals("https://github.com/henrikuayezee/Grab-X/releases/download/v2.0.3/Grab-X-2.0.3.apk", r.apkUrl)
        assertEquals(8038657L, r.size)
        assertEquals("https://github.com/henrikuayezee/Grab-X/releases/tag/v2.0.3", r.page)
    }

    @Test
    fun ignoresAnApkHostedAnywhereElse() {
        assertNull(Updates.parse(release("v2.0.3", "https://example.com/Grab-X-2.0.3.apk")))
        assertNull(Updates.parse(release("v2.0.3", "https://github.com/someone-else/Grab-X/releases/download/v2.0.3/Grab-X-2.0.3.apk")))
    }

    @Test
    fun ignoresDraftsPrereleasesAndReleasesWithoutAnApk() {
        val url = "https://github.com/henrikuayezee/Grab-X/releases/download/v2.0.3/Grab-X-2.0.3.apk"
        assertNull(Updates.parse(release("v2.0.3", url, extra = "\"prerelease\":true,")))
        assertNull(Updates.parse(release("v2.0.3", url, extra = "\"draft\":true,")))
        assertNull(Updates.parse(release("v2.0.3", url, name = "Grab-X-2.0.3.aab")))
        assertNull(Updates.parse(release("nightly", url)))
        assertNull(Updates.parse(""))
        assertNull(Updates.parse("""{"message":"Not Found"}"""))
    }

    @Test
    fun comparesVersionsByNumberNotText() {
        assertTrue(Updates.isNewer("2.0.3", "2.0.2"))
        assertTrue(Updates.isNewer("2.0.10", "2.0.9"))
        assertTrue(Updates.isNewer("2.1", "2.0.9"))
        assertTrue(Updates.isNewer("3.0.0", "2.9.9"))
        assertFalse(Updates.isNewer("2.0.2", "2.0.2"))
        assertFalse(Updates.isNewer("2.0", "2.0.0"))
        assertFalse(Updates.isNewer("2.0.1", "2.0.2"))
        assertFalse(Updates.isNewer("2.0.2", "2.0.2-debug"))
        assertFalse(Updates.isNewer("garbage", "2.0.2"))
    }
}
