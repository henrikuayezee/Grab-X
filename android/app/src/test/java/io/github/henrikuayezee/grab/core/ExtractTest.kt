package io.github.henrikuayezee.grab.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ExtractTest {

    private val tweet = """
        {"__typename":"Tweet","text":"hi","user":{"name":"Some One","screen_name":"someone"},
         "mediaDetails":[{"type":"video","media_url_https":"https://pbs.twimg.com/p.jpg",
           "video_info":{"duration_millis":12345,"variants":[
             {"content_type":"application/x-mpegURL","url":"https://video.twimg.com/a.m3u8"},
             {"bitrate":632000,"content_type":"video/mp4","url":"https://video.twimg.com/vid/320x568/a.mp4"},
             {"bitrate":2176000,"content_type":"video/mp4","url":"https://video.twimg.com/vid/720x1280/b.mp4"},
             {"bitrate":2176000,"content_type":"video/mp4","url":"https://video.twimg.com/vid/720x1280/b.mp4"}
           ]}}]}
    """.trimIndent()

    @Test
    fun twitterVariantsRankedMp4OnlyDeduped() {
        val post = Extract.parseTwitter(tweet, "1", "link")!!
        assertEquals(2, post.variants.size)
        assertEquals(720, post.variants[0].width)
        assertEquals(1280, post.variants[0].height)
        assertEquals(320, post.variants[1].width)
        assertTrue(post.variants.none { it.isGif })
        assertEquals("Some One", post.name)
        assertEquals("someone", post.handle)
        assertEquals("https://pbs.twimg.com/p.jpg", post.poster)
        assertEquals(12345L, post.durationMs)
    }

    @Test
    fun twitterGifIsTagged() {
        val body = """{"mediaDetails":[{"type":"animated_gif","video_info":{"variants":[
            {"bitrate":0,"content_type":"video/mp4","url":"https://video.twimg.com/tweet_video/x.mp4"}]}}]}"""
        val post = Extract.parseTwitter(body, "1", "link")!!
        assertTrue(post.variants.single().isGif)
    }

    @Test
    fun twitterFallsBackToDataVideo() {
        val body = """{"video":{"contentType":"gif","poster":"p","variants":[{"type":"video/mp4","src":"https://v/x.mp4"}]}}"""
        val post = Extract.parseTwitter(body, "1", "link")!!
        assertEquals("https://v/x.mp4", post.variants.single().src)
        assertTrue(post.variants.single().isGif)
        assertEquals("p", post.poster)
    }

    @Test
    fun twitterNoVideoIsNull() {
        assertNull(Extract.parseTwitter("""{"text":"just words"}""", "1", "link"))
    }

    @Test(expected = TombstoneException::class)
    fun twitterTombstoneThrows() {
        Extract.parseTwitter("""{"__typename":"TweetTombstone"}""", "1", "link")
    }

    @Test(expected = TombstoneException::class)
    fun twitterEmptyBodyThrows() {
        Extract.parseTwitter("", "1", "link")
    }

    @Test
    fun metaTagEitherAttributeOrder() {
        val html = """<meta property="og:title" content="A &amp; B">
            <meta content='https://x/v.mp4' property='og:video'>"""
        assertEquals("A & B", Extract.metaTag(html, "og:title"))
        assertEquals("https://x/v.mp4", Extract.metaTag(html, "og:video"))
        assertEquals("", Extract.metaTag(html, "og:image"))
    }

    @Test
    fun metaPrefersSecureUrl() {
        val html = """<meta property="og:video" content="http://a/1.mp4">
            <meta property="og:video:secure_url" content="https://a/1.mp4">"""
        val post = Extract.parseMeta(html, Platform.FACEBOOK, "1", "link")!!
        assertEquals("https://a/1.mp4", post.variants.single().src)
        assertEquals("Facebook", post.name)
    }

    @Test
    fun metaWithoutVideoIsNull() {
        val html = """<meta property="og:image" content="https://a/i.jpg">"""
        assertNull(Extract.parseMeta(html, Platform.INSTAGRAM, "1", "link"))
    }

    @Test
    fun snapchatTitleSplitsIntoNameAndHandle() {
        val html = """<meta property="og:video" content="https://bolt-gcdn.sc-cdn.net/v.mp4">
            <meta property="og:title" content="190.8K likes, 2K comments | Jane Doe (@jdoe_1) | Posted Oct 1 | Spotlight">"""
        val post = Extract.parseMeta(html, Platform.SNAPCHAT, "1", "link")!!
        assertEquals("Jane Doe", post.name)
        assertEquals("jdoe_1", post.handle)
    }

    // Shaped like the measured Dec 2026 page: the wanted video plus a recommended one listed first.
    private val facebookPage = """
        <meta property="og:title" content="1.2M views &#xb7; 11K reactions | Space shuttle returns | Highlight Reel" />
        <meta property="og:description" content="Space shuttle returns" /><meta property="og:image" content="https://scontent.xx.fbcdn.net/p.jpg" />
        <script>{"videoDeliveryLegacyFields":{"dash_manifest_xml_string":null,"dash_manifest_url":null,"browser_native_sd_url":"https:\/\/video.xx.fbcdn.net\/other.mp4?a=1&b=2","browser_native_hd_url":null,"id":"1201607267415320"},"x":1}
        {"videoDeliveryLegacyFields":{"dash_manifest_xml_string":null,"dash_manifest_url":null,"browser_native_sd_url":"https:\/\/video.xx.fbcdn.net\/sd.mp4?a=1","browser_native_hd_url":"https:\/\/video.xx.fbcdn.net\/hd.mp4?a=1","id":"9206778316002712"}}</script>
    """.trimIndent()

    @Test
    fun facebookPicksTheLinkedVideoNotARecommendation() {
        val post = Extract.parseFacebook(facebookPage, "9206778316002712", "link")!!
        assertEquals(listOf("https://video.xx.fbcdn.net/hd.mp4?a=1", "https://video.xx.fbcdn.net/sd.mp4?a=1"), post.variants.map { it.src })
        assertEquals("Highlight Reel", post.name)
        assertEquals("Space shuttle returns", post.caption)
        assertEquals("https://scontent.xx.fbcdn.net/p.jpg", post.poster)
    }

    @Test
    fun facebookUnknownIdIsNull() {
        assertNull(Extract.parseFacebook(facebookPage, "555", "link"))
    }

    @Test
    fun facebookFbWatchTakesFirst() {
        assertEquals("1201607267415320", Extract.parseFacebook(facebookPage, "AbC_1", "link")!!.id)
    }

    private fun tiktokPage(statusCode: Int = 0, id: String = "7676868860749827342") = """
        <html><script id="__UNIVERSAL_DATA_FOR_REHYDRATION__" type="application/json">{"__DEFAULT_SCOPE__":{
        "webapp.video-detail":{"statusCode":$statusCode,"itemInfo":{"itemStruct":{"id":"$id","desc":"The Moon understood the assignment",
        "author":{"uniqueId":"nasa","nickname":"NASA","avatarThumb":"https://p16/a.jpg"},
        "video":{"width":540,"height":960,"duration":28,"cover":"https://p16/c.jpg",
          "playAddr":"https://v16-webapp-prime.tiktok.com/play.mp4","downloadAddr":"https://v16-webapp-prime.tiktok.com/dl.mp4"}}}}}}</script></html>
    """.trimIndent()

    @Test
    fun tiktokReadsPageJsonAndCarriesCookies() {
        val post = Extract.parseTikTok(tiktokPage(), "7676868860749827342", "link", "tt_chain_token=abc; ttwid=1")!!
        val v = post.variants.single()
        assertEquals("https://v16-webapp-prime.tiktok.com/play.mp4", v.src) // not the watermarked downloadAddr
        assertEquals(540, v.width)
        assertEquals("tt_chain_token=abc; ttwid=1", v.headers["Cookie"])
        assertEquals("https://www.tiktok.com/", v.headers["Referer"])
        assertEquals("NASA", post.name)
        assertEquals("nasa", post.handle)
        assertEquals(28_000L, post.durationMs)
        assertEquals("https://p16/c.jpg", post.poster)
    }

    @Test(expected = GoneException::class)
    fun tiktokRemovedIsGone() {
        Extract.parseTikTok(tiktokPage(statusCode = 10204), "7676868860749827342", "link", "")
    }

    @Test
    fun tiktokOtherVideoOrNoJsonIsNull() {
        assertNull(Extract.parseTikTok(tiktokPage(id = "1"), "7676868860749827342", "link", ""))
        assertNull(Extract.parseTikTok("<html>login</html>", "7676868860749827342", "link", ""))
    }

    // Expected shape of a signed-in post page (not yet measured): another post first, then ours.
    private val instagramPage = """
        <script type="application/json" data-sjs>{"require":[["x",{"items":[
          {"code":"OTHER1","video_versions":[{"url":"https://scontent.cdninstagram.com/other.mp4","width":720,"height":1280}]},
          {"code":"C1aB2","video_duration":12.5,"caption":{"text":"hello"},
           "user":{"username":"someone","full_name":"Some One","profile_pic_url":"https://p/a.jpg"},
           "image_versions2":{"candidates":[{"url":"https://p/poster.jpg"}]},
           "video_versions":[{"url":"https://scontent.cdninstagram.com/low.mp4","width":480,"height":854},
                             {"url":"https://scontent.cdninstagram.com/high.mp4","width":720,"height":1280}]}]}]]}</script>
    """.trimIndent()

    @Test
    fun instagramFindsTheLinkedPostsVideo() {
        val post = Extract.parseInstagram(instagramPage, "C1aB2", "link")!!
        assertEquals(listOf("https://scontent.cdninstagram.com/high.mp4", "https://scontent.cdninstagram.com/low.mp4"), post.variants.map { it.src })
        assertEquals("Some One", post.name)
        assertEquals("someone", post.handle)
        assertEquals("hello", post.caption)
        assertEquals("https://p/poster.jpg", post.poster)
        assertEquals(12_500L, post.durationMs)
        assertNull(Extract.parseInstagram(instagramPage, "NOPE", "link"))
    }

    @Test
    fun unescapesEntities() {
        assertEquals("it's <b> \"x\" é 😀", Extract.unescapeHtml("it&#39;s &lt;b&gt; &quot;x&quot; &#233; &#x1F600;"))
    }

    @Test
    fun formats() {
        assertEquals("", formatBytes(0))
        assertEquals("20 KB", formatBytes(20_673))
        assertEquals("1 KB", formatBytes(100))
        assertEquals("3.4 MB", formatBytes((3.4 * 1_048_576).toLong()))
        assertEquals("120 MB", formatBytes(120L * 1_048_576))
        assertEquals("0:24", formatDuration(24_000))
        assertEquals("1:02:45", formatDuration(3_765_000))
    }
}
