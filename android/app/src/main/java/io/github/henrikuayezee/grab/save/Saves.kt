package io.github.henrikuayezee.grab.save

import androidx.work.Constraints
import androidx.work.Data
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequest
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.workDataOf
import io.github.henrikuayezee.grab.core.Platform
import io.github.henrikuayezee.grab.core.Post
import io.github.henrikuayezee.grab.core.Variant

/** Builds the WorkManager requests [SaveWorker] runs. */
object Saves {

    /** Tag prefix carrying a save's media URL, so a restarted process can match work to a quality. */
    const val SRC_TAG = "src:"
    /** Tag prefix carrying the post, for background saves that don't know their media URL yet. */
    const val POST_TAG = "post:"

    fun key(platform: Platform, id: String) = "${platform.key}:$id"

    /** Saves [v], a quality the user picked. */
    fun of(post: Post, v: Variant): OneTimeWorkRequest =
        request(input(post, v)).addTag(SRC_TAG + v.src).build()

    /** Looks the post up, then saves its best quality: what minimizing a lookup turns it into. */
    fun whenFound(link: String, platform: Platform, id: String): OneTimeWorkRequest =
        request(workDataOf(SaveWorker.LINK to link, SaveWorker.ID to id))
            .addTag(POST_TAG + key(platform, id))
            .build()

    fun input(post: Post, v: Variant): Data = workDataOf(
        SaveWorker.SRC to v.src,
        SaveWorker.IS_GIF to v.isGif,
        SaveWorker.FILENAME to filename(post, v),
        SaveWorker.KEY to historyKey(post, v),
        SaveWorker.LINK to post.link,
        SaveWorker.PLATFORM to post.platform.key,
        SaveWorker.NAME to post.name.ifEmpty { post.platform.label },
        SaveWorker.HANDLE to post.handle,
        // The poster is the first video's; the others get a frame of their own instead.
        SaveWorker.POSTER to if (v.clip == 0) post.poster else "",
    )

    /** One library entry per video: a post's second video is "twitter:2045…:2". */
    fun historyKey(post: Post, v: Variant): String =
        key(post.platform, post.id) + (if (v.clip > 0) ":${v.clip + 1}" else "")

    /** "FoxNews-2045…-1080p.mp4"; a post's second video is "FoxNews-2045…-2-1080p.mp4". */
    fun filename(post: Post, v: Variant): String =
        post.handle.ifEmpty { post.platform.key } + "-" + post.id +
            (if (v.clip > 0) "-${v.clip + 1}" else "") +
            (if (v.height > 0) "-${v.height}p" else "") + ".mp4"

    private fun request(input: Data) = OneTimeWorkRequestBuilder<SaveWorker>()
        .setInputData(input)
        .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
        .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
        .addTag(SaveWorker.TAG)
}
