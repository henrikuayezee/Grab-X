package io.github.henrikuayezee.grab.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LinksTest {

    @Test
    fun tokenMatchesJavaScript() {
        // Generated with Node from the exact expression in index.html's token():
        // ((Number(id) / 1e15) * Math.PI).toString(36).replace(/(0+|\.)/g, "")
        val lines = javaClass.classLoader!!.getResourceAsStream("twitter_tokens.txt")!!
            .bufferedReader().readLines().filter { it.isNotBlank() }
        val fixed = listOf(
            "20 6dq1a2xwd93",
            "1234567890 6iio5bzbwyw",
            "1866789012345678901 4iwov2tqafk",
            "1500000000000000000 3mwe49oefy",
            "1846987139428634858 4h6hbo73epi",
        )
        val mismatches = (fixed + lines).mapNotNull { line ->
            val (id, want) = line.trim().split(" ")
            val got = Links.twitterToken(id)
            if (got != want) "$id: want $want got $got" else null
        }
        assertEquals(mismatches.joinToString("\n"), 0, mismatches.size)
    }

    @Test
    fun detectsPlatforms() {
        assertEquals(Platform.TWITTER, Links.detect("https://x.com/a/status/1"))
        assertEquals(Platform.TWITTER, Links.detect("mobile.twitter.com/a/status/1"))
        assertEquals(Platform.INSTAGRAM, Links.detect("https://www.instagram.com/p/abc/"))
        assertEquals(Platform.FACEBOOK, Links.detect("https://m.facebook.com/watch/?v=123"))
        assertEquals(Platform.FACEBOOK, Links.detect("https://fb.watch/xYz_1/"))
        assertEquals(Platform.SNAPCHAT, Links.detect("https://www.snapchat.com/spotlight/W7_abc"))
        assertNull(Links.detect("https://youtube.com/watch?v=1"))
        assertNull(Links.detect(""))
    }

    @Test
    fun identifiesPosts() {
        assertEquals(Identified(Platform.TWITTER, "1846987139428634858"),
            Links.identify("https://x.com/someone/status/1846987139428634858?s=20"))
        assertEquals(Identified(Platform.TWITTER, "1846987139428634858"), Links.identify("  1846987139428634858 "))
        assertEquals(Identified(Platform.TWITTER, null), Links.identify("https://x.com/someone"))
        assertEquals(Identified(Platform.INSTAGRAM, "C1a-B_2"), Links.identify("https://instagram.com/user/reel/C1a-B_2/"))
        assertEquals(Identified(Platform.FACEBOOK, "98765"), Links.identify("https://www.facebook.com/page/videos/98765/"))
        assertEquals(Identified(Platform.FACEBOOK, "4321"), Links.identify("https://www.facebook.com/watch/?ref=x&v=4321"))
        assertEquals(Identified(Platform.FACEBOOK, "2948042888853925"), Links.identify(
            "https://www.facebook.com/NASA/videos/nasas-perseverance-rover-lands-successfully-on-mars-highlight-reel/2948042888853925/"))
        assertEquals(Identified(Platform.FACEBOOK, "9206778316002712"), Links.identify("https://www.facebook.com/reel/9206778316002712/"))
        assertEquals(Identified(Platform.SNAPCHAT, "W7_abc-1"),
            Links.identify("https://www.snapchat.com/@someone/spotlight/W7_abc-1?share_id=z"))
        // Short links aren't recognised at all, same as the website (out of scope until measured).
        assertEquals(Identified(null, null), Links.identify("https://t.snapchat.com/abc"))
        assertEquals(Identified(Platform.SNAPCHAT, null), Links.identify("https://www.snapchat.com/t/abc"))
        assertEquals(Identified(null, null), Links.identify("hello"))
    }

    @Test
    fun tiktokLinks() {
        assertEquals(Identified(Platform.TIKTOK, "7676868860749827342"),
            Links.identify("https://www.tiktok.com/@nasa/video/7676868860749827342?is_from_webapp=1"))
        assertEquals(Identified(Platform.TIKTOK, "7676868860749827342"), Links.identify("m.tiktok.com/v/7676868860749827342.html"))
        assertEquals(Identified(Platform.TIKTOK, "~ZMYPL19Tg"), Links.identify("https://vm.tiktok.com/ZMYPL19Tg/"))
        assertEquals(Identified(Platform.TIKTOK, "~ZT8abc"), Links.identify("https://www.tiktok.com/t/ZT8abc/"))
        assertEquals(Identified(Platform.TIKTOK, null), Links.identify("https://www.tiktok.com/@nasa"))
        assertEquals("https://vm.tiktok.com/ZMYPL19Tg/", Links.sharedLink("Check this out! https://vm.tiktok.com/ZMYPL19Tg/"))
    }

    @Test
    fun pullsLinkOutOfSharedText() {
        assertEquals("https://x.com/a/status/123", Links.sharedLink("look at this https://x.com/a/status/123 lol"))
        assertEquals("1234567890123", Links.sharedLink(" 1234567890123 "))
        assertNull(Links.sharedLink("   "))
        assertNull(Links.sharedLink(null))
    }
}
