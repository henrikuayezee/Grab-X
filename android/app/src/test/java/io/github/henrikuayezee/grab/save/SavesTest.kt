package io.github.henrikuayezee.grab.save

import io.github.henrikuayezee.grab.core.Platform
import io.github.henrikuayezee.grab.core.Post
import io.github.henrikuayezee.grab.core.Variant
import org.junit.Assert.assertEquals
import org.junit.Test

class SavesTest {

    private val first = Variant("https://v/1.mp4", height = 1080)
    private val second = Variant("https://v/2.mp4", height = 720, clip = 1)
    private val post = Post(Platform.TWITTER, "20", "link", listOf(first, second), "", "", "", "jack")

    @Test
    fun aPostsVideosGetTheirOwnFileAndLibraryEntry() {
        assertEquals("jack-20-1080p.mp4", Saves.filename(post, first))
        assertEquals("jack-20-2-720p.mp4", Saves.filename(post, second))
        // The first keeps the key every earlier version used.
        assertEquals("twitter:20", Saves.historyKey(post, first))
        assertEquals("twitter:20:2", Saves.historyKey(post, second))
    }
}
