package io.github.henrikuayezee.grab.core

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async

/**
 * Lookups shared across the app, one per post at a time.
 *
 * A lookup can take 15 seconds or more, and several places may want the same one: the share
 * sheet, the background save it's minimized into, and the main app opened from the sheet. They
 * all join the request already in flight instead of starting it again. A caller that stops
 * waiting doesn't stop the request, and an answer is kept for a few minutes. Failures and
 * "no video" aren't kept, so trying again really does try again.
 */
class Lookups(
    private val scope: CoroutineScope,
    private val now: () -> Long = System::currentTimeMillis,
    private val fetch: (link: String, id: String) -> Post?,
) {
    private class Entry(val startedAt: Long, val post: Deferred<Post?>)

    private val entries = HashMap<String, Entry>()

    suspend fun get(link: String, id: String): Post? =
        // The link is the caller's own: history stores it, and two shares of one post can differ.
        join(link, id).await()?.copy(link = link)

    private fun join(link: String, id: String): Deferred<Post?> = synchronized(entries) {
        entries.values.removeAll { !usable(it) }
        entries.getOrPut(id) { Entry(now(), scope.async { fetch(link, id) }) }.post
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun usable(e: Entry): Boolean = when {
        !e.post.isCompleted -> true
        e.post.getCompletionExceptionOrNull() != null -> false
        else -> e.post.getCompleted() != null && now() - e.startedAt < KEEP_MS
    }

    companion object {
        const val KEEP_MS = 10 * 60_000L

        val shared = Lookups(CoroutineScope(SupervisorJob() + Dispatchers.IO), fetch = Extract::lookup)
    }
}
