package io.github.henrikuayezee.grab.core

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger

class LookupsTest {

    private val calls = AtomicInteger()
    private var clock = 0L

    private fun post(link: String, id: String) =
        Post(Platform.TWITTER, id, link, listOf(Variant("https://v/$id.mp4")), "", "", "", "")

    private fun lookups(fetch: (String, String) -> Post?) =
        Lookups(CoroutineScope(SupervisorJob() + Dispatchers.IO), { clock }) { l, i -> calls.incrementAndGet(); fetch(l, i) }

    @Test
    fun joinsTheRequestInFlightEvenAfterTheFirstCallerLeaves() = runBlocking {
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val l = lookups { link, id -> started.countDown(); release.await(); post(link, id) }
        val sheet = launch(Dispatchers.Default) { l.get("link-a", "1") }
        started.await()
        sheet.cancelAndJoin()
        val worker = async(Dispatchers.Default) { l.get("link-b", "1") }
        release.countDown()
        assertEquals("link-b", worker.await()!!.link)
        assertEquals(1, calls.get())
    }

    @Test
    fun keepsAnswersForAWhile() = runBlocking {
        val l = lookups(::post)
        l.get("a", "1"); l.get("a", "1")
        assertEquals(1, calls.get())
        l.get("a", "2")
        assertEquals(2, calls.get())
        clock = Lookups.KEEP_MS
        l.get("a", "1")
        assertEquals(3, calls.get())
    }

    @Test
    fun failuresAndNoVideoAreAskedAgain() = runBlocking {
        val l = lookups { link, id ->
            when (calls.get()) { 1 -> throw HttpException(503); 2 -> null; else -> post(link, id) }
        }
        assertTrue(runCatching { l.get("a", "1") }.exceptionOrNull() is HttpException)
        assertNull(l.get("a", "1"))
        assertEquals("1", l.get("a", "1")!!.id)
    }
}
