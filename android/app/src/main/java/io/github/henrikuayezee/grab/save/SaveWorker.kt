package io.github.henrikuayezee.grab.save

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import io.github.henrikuayezee.grab.GrabApp
import io.github.henrikuayezee.grab.MainActivity
import io.github.henrikuayezee.grab.core.formatBytes
import io.github.henrikuayezee.grab.R
import io.github.henrikuayezee.grab.core.Lookups
import io.github.henrikuayezee.grab.core.Mp4Stamp
import io.github.henrikuayezee.grab.core.lookupProblem
import io.github.henrikuayezee.grab.core.Net
import io.github.henrikuayezee.grab.data.GrabDatabase
import io.github.henrikuayezee.grab.data.HistoryEntry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
import kotlin.coroutines.cancellation.CancellationException

/**
 * Saves one video: (no [SRC] given) look the post up → download → (GIF loops) re-encode → stamp
 * the save time → Movies/Grab → history. Runs as WorkManager work, so leaving the app mid-download doesn't kill it.
 *
 * Progress is published as [PHASE] / [DONE] / [TOTAL]; the result as [SIZE] and [URI],
 * or [ERROR], a sentence to show, on failure. Whoever started the save may be long gone (the
 * share sheet says so itself), so both outcomes also get a notification.
 */
class SaveWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    companion object {
        const val TAG = "grab-save"

        // input
        /** The media URL. Without it, [LINK] and [ID] are looked up and the best quality is saved. */
        const val SRC = "src"
        const val ID = "id"
        const val IS_GIF = "isGif"
        const val FILENAME = "filename"
        const val KEY = "key"
        const val LINK = "link"
        const val PLATFORM = "platform"
        const val NAME = "name"
        const val HANDLE = "handle"
        const val POSTER = "poster"

        // progress / output
        const val PHASE = "phase"
        const val DONE = "done"
        const val TOTAL = "total"
        const val CONVERT = "convert"
        const val SIZE = "size"
        const val URI = "uri"
        const val ERROR = "error"

        const val PHASE_LOOKUP = "lookup"
        const val PHASE_DOWNLOAD = "download"
        const val PHASE_CONVERT = "convert"
        const val PHASE_SAVE = "save"
    }

    private val notes = context.getSystemService(NotificationManager::class.java)
    private val noteId = id.hashCode()
    private var lastPublish = 0L
    /** What to save: the request's own input, or what the lookup found. */
    private var job: Data = inputData

    override suspend fun doWork(): Result = coroutineScope {
        // A cancelled save can sit in a blocked network read for up to 30s before it notices.
        // Take its notification away at once, so Cancel visibly works.
        val watch = launch { try { awaitCancellation() } finally { notes.cancel(noteId) } }
        try { save() } finally { watch.cancel() }
    }

    private suspend fun save(): Result = withContext(Dispatchers.IO) {
        if (job.getString(SRC) == null) {
            try {
                val problem = findVideo()
                if (problem != null) return@withContext failed(problem)
            } catch (e: CancellationException) {
                notes.cancel(noteId)
                throw e
            } catch (e: Exception) {
                return@withContext failed(lookupProblem(applicationContext, e).text)
            }
        }
        val src = job.getString(SRC) ?: return@withContext Result.failure()
        val filename = job.getString(FILENAME) ?: "grab.mp4"
        val work = File(applicationContext.cacheDir, "save-${UUID.randomUUID()}")
        work.mkdirs()
        try {
            var file = File(work, "download.mp4")
            download(src, file)

            if (job.getBoolean(IS_GIF, false)) {
                publish(PHASE_CONVERT, convert = 0f, force = true)
                val out = File(work, "converted.mp4")
                val ok = GifReencoder.reencode(applicationContext, file, out) { p -> publishSync(PHASE_CONVERT, convert = p) }
                if (ok) file = out // otherwise save the original GIF-loop file rather than nothing
            }

            publish(PHASE_SAVE, force = true)
            Mp4Stamp.stampNow(file)
            val uri = Gallery.save(applicationContext, file, filename)
            record(uri, file)
            notifyDone(uri, file.length())
            Result.success(workDataOf(SIZE to file.length(), URI to uri.toString()))
        } catch (e: CancellationException) {
            notes.cancel(noteId)
            throw e
        } catch (e: Exception) {
            failed(applicationContext.getString(R.string.err_save, e.message ?: e.javaClass.simpleName))
        } finally {
            work.deleteRecursively()
        }
    }

    /** Looks the post up and points [job] at its best quality. Returns what to say if there's no video. */
    private suspend fun findVideo(): String? {
        publish(PHASE_LOOKUP, force = true)
        val link = inputData.getString(LINK).orEmpty()
        val post = Lookups.shared.get(link, inputData.getString(ID).orEmpty())
        val best = post?.best.orEmpty()
        if (post == null || best.isEmpty()) return applicationContext.getString(R.string.err_no_video_twitter)
        job = Saves.input(post, best.first())
        // A post can hold several videos; nobody is watching to pick one, so save them all.
        // Unique, so a restarted worker doesn't queue them twice.
        val work = WorkManager.getInstance(applicationContext)
        best.drop(1).forEach { work.enqueueUniqueWork(it.src, ExistingWorkPolicy.KEEP, Saves.of(post, it)) }
        return null
    }

    private fun failed(text: String): Result {
        notifyFailed(text)
        return Result.failure(workDataOf(ERROR to text))
    }

    override suspend fun getForegroundInfo(): ForegroundInfo =
        ForegroundInfo(noteId, progressNote(applicationContext.getString(R.string.note_starting), null), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)

    private suspend fun download(src: String, into: File) {
        Net.open(src).use { body ->
            val total = body.length.coerceAtLeast(0)
            var got = 0L
            publish(PHASE_DOWNLOAD, 0, total, force = true)
            into.outputStream().use { out ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val n = body.stream.read(buf)
                    if (isStopped) throw CancellationException()
                    if (n < 0) break
                    out.write(buf, 0, n)
                    got += n
                    publish(PHASE_DOWNLOAD, got, total)
                }
            }
            if (total > 0 && got < total) throw java.io.IOException("download cut off")
        }
    }

    private suspend fun record(uri: Uri, file: File) {
        val poster = job.getString(POSTER).orEmpty()
        val thumb = (if (poster.isNotEmpty()) runCatching { Gallery.thumbFromImage(Net.bytes(poster)) }.getOrNull() else null)
            ?: Gallery.thumbFromVideo(file)
        GrabDatabase.get(applicationContext).history().put(
            HistoryEntry(
                key = job.getString(KEY).orEmpty(),
                url = job.getString(LINK).orEmpty(),
                platform = job.getString(PLATFORM).orEmpty(),
                name = job.getString(NAME).orEmpty(),
                handle = job.getString(HANDLE).orEmpty(),
                savedAt = System.currentTimeMillis(),
                mediaUri = uri.toString(),
                sizeBytes = file.length(),
                thumb = thumb,
            )
        )
    }

    // --------------------------------------------------------------- progress

    private suspend fun publish(phase: String, done: Long = 0, total: Long = 0, convert: Float = 0f, force: Boolean = false) {
        if (!force && !due()) return
        setProgress(progressData(phase, done, total, convert))
        notifyProgress(phase, done, total, convert)
    }

    /** For callbacks that aren't suspending (the converter polls on the main thread). */
    private fun publishSync(phase: String, convert: Float) {
        if (!due()) return
        setProgressAsync(progressData(phase, 0, 0, convert))
        notifyProgress(phase, 0, 0, convert)
    }

    private fun due(): Boolean {
        val now = System.currentTimeMillis()
        if (now - lastPublish < 200) return false
        lastPublish = now
        return true
    }

    private fun progressData(phase: String, done: Long, total: Long, convert: Float): Data =
        workDataOf(PHASE to phase, DONE to done, TOTAL to total, CONVERT to convert)

    private fun notifyProgress(phase: String, done: Long, total: Long, convert: Float) {
        if (isStopped) return
        val ctx = applicationContext
        val (text, fraction) = when (phase) {
            PHASE_LOOKUP -> ctx.getString(R.string.note_looking_up) to null
            PHASE_DOWNLOAD -> ctx.getString(R.string.note_downloading) to (if (total > 0) done.toFloat() / total else null)
            PHASE_CONVERT -> ctx.getString(R.string.note_converting) to convert
            else -> ctx.getString(R.string.note_saving) to null
        }
        notes.notify(noteId, progressNote(text, fraction))
    }

    private fun progressNote(text: String, fraction: Float?): Notification =
        NotificationCompat.Builder(applicationContext, GrabApp.CHANNEL_SAVES)
            .setSmallIcon(R.drawable.ic_note)
            // What's happening first: a collapsed notification with a progress bar shows only the title.
            .setContentTitle(text)
            .setContentText(job.getString(FILENAME))
            .addAction(0, applicationContext.getString(R.string.cancel), WorkManager.getInstance(applicationContext).createCancelPendingIntent(id))
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setSilent(true)
            .setProgress(100, ((fraction ?: 0f) * 100).toInt(), fraction == null)
            .build()

    private fun notifyDone(uri: Uri, size: Long) {
        val ctx = applicationContext
        val play = PendingIntent.getActivity(
            ctx, noteId,
            Intent(ctx, MainActivity::class.java).setAction(MainActivity.ACTION_PLAY).setData(uri),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val note = NotificationCompat.Builder(ctx, GrabApp.CHANNEL_SAVES)
            .setSmallIcon(R.drawable.ic_note)
            .setContentTitle(ctx.getString(R.string.note_saved_title))
            .setContentText(ctx.getString(R.string.note_saved_text, formatBytes(size)))
            .setContentIntent(play)
            .setAutoCancel(true)
            .build()
        notes.cancel(noteId)
        // A separate id: on Android 10–11 the progress one belongs to the foreground service, which WorkManager clears when the work ends.
        notes.notify(noteId + 1, note)
    }

    /** Tapping it opens Grab X on the same link, which looks it up again. */
    private fun notifyFailed(text: String) {
        val ctx = applicationContext
        val retry = PendingIntent.getActivity(
            ctx, noteId,
            Intent(ctx, MainActivity::class.java).setAction(Intent.ACTION_SEND).setType("text/plain")
                .putExtra(Intent.EXTRA_TEXT, inputData.getString(LINK).orEmpty()),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val note = NotificationCompat.Builder(ctx, GrabApp.CHANNEL_PROBLEMS)
            .setSmallIcon(R.drawable.ic_note)
            .setContentTitle(ctx.getString(R.string.note_failed_title))
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(retry)
            .setAutoCancel(true)
            .build()
        notes.cancel(noteId)
        notes.notify(noteId + 1, note)
    }
}
