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
    fun detectsX() {
        assertEquals(Platform.TWITTER, Links.detect("https://x.com/a/status/1"))
        assertEquals(Platform.TWITTER, Links.detect("mobile.twitter.com/a/status/1"))
        assertEquals(Platform.TWITTER, Links.detect("https://www.twitter.com/a/status/1"))
        // Other sites aren't supported.
        assertNull(Links.detect("https://www.instagram.com/p/abc/"))
        assertNull(Links.detect("https://www.tiktok.com/@nasa/video/7676868860749827342"))
        assertNull(Links.detect("https://youtube.com/watch?v=1"))
        assertNull(Links.detect(""))
    }

    @Test
    fun identifiesPosts() {
        assertEquals(Identified(Platform.TWITTER, "1846987139428634858"),
            Links.identify("https://x.com/someone/status/1846987139428634858?s=20"))
        assertEquals(Identified(Platform.TWITTER, "1846987139428634858"),
            Links.identify("https://twitter.com/someone/statuses/1846987139428634858"))
        assertEquals(Identified(Platform.TWITTER, "1846987139428634858"), Links.identify("  1846987139428634858 "))
        assertEquals(Identified(Platform.TWITTER, null), Links.identify("https://x.com/someone"))
        assertEquals(Identified(null, null), Links.identify("https://www.facebook.com/reel/9206778316002712/"))
        assertEquals(Identified(null, null), Links.identify("hello"))
    }

    @Test
    fun pullsLinkOutOfSharedText() {
        assertEquals("https://x.com/a/status/123", Links.sharedLink("look at this https://x.com/a/status/123 lol"))
        assertEquals("1234567890123", Links.sharedLink(" 1234567890123 "))
        assertNull(Links.sharedLink("   "))
        assertNull(Links.sharedLink(null))
    }
}
