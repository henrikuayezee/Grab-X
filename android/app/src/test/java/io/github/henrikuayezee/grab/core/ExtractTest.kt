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
    fun severalVideosStayApartAndInOrder() {
        fun media(n: Int, rate: Int) = """{"type":"video","video_info":{"variants":[
            {"bitrate":1,"content_type":"video/mp4","url":"https://v/vid/10x10/$n-low.mp4"},
            {"bitrate":$rate,"content_type":"video/mp4","url":"https://v/vid/20x20/$n-high.mp4"}]}}"""
        fun fx(n: Int, rate: Int) = """{"type":"video","formats":[
            {"bitrate":1,"container":"mp4","codec":"h264","url":"https://v/vid/10x10/$n-low.mp4"},
            {"bitrate":$rate,"container":"mp4","codec":"h264","url":"https://v/vid/20x20/$n-high.mp4"}]}"""
        // The second video has the higher bitrate, which used to put it first.
        val posts = listOf(
            Extract.parseTwitter("""{"mediaDetails":[${media(1, 100)},${media(2, 900)}]}""", "1", "link")!!,
            Extract.parseFx("""{"code":200,"status":{"media":{"videos":[${fx(1, 100)},${fx(2, 900)}]}}}""", "1", "link")!!,
        )
        for (post in posts) {
            assertEquals(listOf("1-high", "1-low", "2-high", "2-low"), post.variants.map { it.src.substringAfterLast('/').removeSuffix(".mp4") })
            assertEquals(listOf(0, 1), post.best.map { it.clip })
            assertEquals(post, PostState.decode(PostState.encode(post)))
        }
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
    fun twitterCaptionIsUnescaped() {
        val body = tweet.replace("\"text\":\"hi\"", "\"text\":\"Q&amp;A &gt; you\"")
        assertEquals("Q&A > you", Extract.parseTwitter(body, "1", "link")!!.caption)
    }

    @Test
    fun postSurvivesSavedState() {
        val post = Extract.parseTwitter(tweet, "1", "https://x.com/someone/status/1")!!
            .let { it.copy(variants = it.variants + it.variants[0].copy(src = "https://video.twimg.com/g.mp4", isGif = true)) }
        assertEquals(post, PostState.decode(PostState.encode(post)))
        assertNull(PostState.decode("{not json"))
        assertNull(PostState.decode(null))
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
    // ------------------------------------------------------------ FxTwitter fallback

    private val fx = """
        {"code":200,"message":"OK","status":{"type":"status","id":"1","text":"a &amp; b",
         "author":{"type":"profile","name":"Some One","screen_name":"someone","avatar_url":"https://pbs.twimg.com/a.jpg"},
         "media":{"videos":[{"type":"video","url":"https://video.twimg.com/vid/720x1280/b.mp4",
           "thumbnail_url":"https://pbs.twimg.com/p.jpg","width":720,"height":1280,"duration":12.345,
           "formats":[
             {"container":"m3u8","url":"https://video.twimg.com/a.m3u8"},
             {"container":"mp4","codec":"hevc","bitrate":1500000,"url":"https://video.twimg.com/vid/720x1280/h.mp4","width":720,"height":1280},
             {"container":"mp4","codec":"h264","bitrate":632000,"url":"https://video.twimg.com/vid/320x568/a.mp4","width":320,"height":568},
             {"container":"mp4","codec":"h264","bitrate":2176000,"url":"https://video.twimg.com/vid/720x1280/b.mp4","width":720,"height":1280}
           ]}]}}}
    """.trimIndent()

    @Test
    fun fxVariantsRankedH264Mp4Only() {
        val post = Extract.parseFx(fx, "1", "link")!!
        assertEquals(2, post.variants.size)
        assertEquals(720, post.variants[0].width)
        assertEquals(2176000L, post.variants[0].bitrate)
        assertEquals(320, post.variants[1].width)
        assertTrue(post.variants.none { it.isGif })
        assertEquals("Some One", post.name)
        assertEquals("someone", post.handle)
        assertEquals("https://pbs.twimg.com/a.jpg", post.avatar)
        assertEquals("https://pbs.twimg.com/p.jpg", post.poster)
        assertEquals("a & b", post.caption)
        assertEquals(12345L, post.durationMs)
    }

    @Test
    fun fxGifWithoutFormatsUsesUrl() {
        val body = """{"code":200,"status":{"type":"status","media":{"videos":[
            {"type":"gif","url":"https://video.twimg.com/tweet_video/x.mp4","width":480,"height":270,"duration":0}]}}}"""
        val v = Extract.parseFx(body, "1", "link")!!.variants.single()
        assertTrue(v.isGif)
        assertEquals(480, v.width)
    }

    @Test
    fun fxNoVideoIsNull() {
        assertNull(Extract.parseFx("""{"code":200,"status":{"type":"status","media":{"photos":[{}]}}}""", "1", "l"))
    }

    @Test(expected = TombstoneException::class)
    fun fxTombstoneThrows() {
        Extract.parseFx("""{"code":200,"status":{"type":"tombstone","reason":"private"}}""", "1", "l")
    }

    @Test(expected = GoneException::class)
    fun fxNotFoundIsGone() {
        Extract.parseFx("""{"code":404,"message":"NOT_FOUND"}""", "1", "l")
    }
}
