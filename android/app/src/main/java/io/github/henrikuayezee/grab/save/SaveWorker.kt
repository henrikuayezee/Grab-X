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
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import io.github.henrikuayezee.grab.GrabApp
import io.github.henrikuayezee.grab.MainActivity
import io.github.henrikuayezee.grab.core.formatBytes
import io.github.henrikuayezee.grab.R
import io.github.henrikuayezee.grab.core.Mp4Stamp
import io.github.henrikuayezee.grab.core.Net
import io.github.henrikuayezee.grab.data.GrabDatabase
import io.github.henrikuayezee.grab.data.HistoryEntry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
import kotlin.coroutines.cancellation.CancellationException

/**
 * Saves one video: download → (GIF loops) re-encode → stamp the save time → Movies/Grab
 * → history. Runs as WorkManager work, so leaving the app mid-download doesn't kill it.
 *
 * Progress is published as [PHASE] / [DONE] / [TOTAL]; the result as [SIZE] and [URI],
 * or [ERROR] on failure.
 */
class SaveWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    companion object {
        const val TAG = "grab-save"

        // input
        const val SRC = "src"
        const val IS_GIF = "isGif"
        const val FILENAME = "filename"
        const val KEY = "key"
        const val LINK = "link"
        const val PLATFORM = "platform"
        const val NAME = "name"
        const val HANDLE = "handle"
        const val POSTER = "poster"
        /** JSON object of extra request headers for the media URL (Variant.headers). */
        const val HEADERS = "headers"

        fun encodeHeaders(h: Map<String, String>): String =
            kotlinx.serialization.json.Json.encodeToString(kotlinx.serialization.json.JsonObject(h.mapValues { kotlinx.serialization.json.JsonPrimitive(it.value) }))

        fun decodeHeaders(s: String?): Map<String, String> = runCatching {
            (kotlinx.serialization.json.Json.parseToJsonElement(s ?: "{}") as kotlinx.serialization.json.JsonObject)
                .mapValues { (it.value as kotlinx.serialization.json.JsonPrimitive).content }
        }.getOrDefault(emptyMap())

        // progress / output
        const val PHASE = "phase"
        const val DONE = "done"
        const val TOTAL = "total"
        const val CONVERT = "convert"
        const val SIZE = "size"
        const val URI = "uri"
        const val ERROR = "error"

        const val PHASE_DOWNLOAD = "download"
        const val PHASE_CONVERT = "convert"
        const val PHASE_SAVE = "save"
    }

    private val notes = context.getSystemService(NotificationManager::class.java)
    private val noteId = id.hashCode()
    private var lastPublish = 0L

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val src = inputData.getString(SRC) ?: return@withContext Result.failure()
        val filename = inputData.getString(FILENAME) ?: "grab.mp4"
        val work = File(applicationContext.cacheDir, "save-${UUID.randomUUID()}")
        work.mkdirs()
        try {
            var file = File(work, "download.mp4")
            download(src, file)

            if (inputData.getBoolean(IS_GIF, false)) {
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
            notes.cancel(noteId)
            Result.failure(workDataOf(ERROR to (e.message ?: e.javaClass.simpleName)))
        } finally {
            work.deleteRecursively()
        }
    }

    override suspend fun getForegroundInfo(): ForegroundInfo =
        ForegroundInfo(noteId, progressNote(applicationContext.getString(R.string.note_saving), null), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)

    private suspend fun download(src: String, into: File) {
        Net.open(src, decodeHeaders(inputData.getString(HEADERS))).use { body ->
            val total = body.length.coerceAtLeast(0)
            var got = 0L
            publish(PHASE_DOWNLOAD, 0, total, force = true)
            into.outputStream().use { out ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    if (isStopped) throw CancellationException()
                    val n = body.stream.read(buf)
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
        val poster = inputData.getString(POSTER).orEmpty()
        val thumb = (if (poster.isNotEmpty()) runCatching { Gallery.thumbFromImage(Net.bytes(poster)) }.getOrNull() else null)
            ?: Gallery.thumbFromVideo(file)
        GrabDatabase.get(applicationContext).history().put(
            HistoryEntry(
                key = inputData.getString(KEY).orEmpty(),
                url = inputData.getString(LINK).orEmpty(),
                platform = inputData.getString(PLATFORM).orEmpty(),
                name = inputData.getString(NAME).orEmpty(),
                handle = inputData.getString(HANDLE).orEmpty(),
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
        val ctx = applicationContext
        val (text, fraction) = when (phase) {
            PHASE_DOWNLOAD -> ctx.getString(R.string.note_downloading) to (if (total > 0) done.toFloat() / total else null)
            PHASE_CONVERT -> ctx.getString(R.string.note_converting) to convert
            else -> ctx.getString(R.string.note_saving) to null
        }
        notes.notify(noteId, progressNote(text, fraction))
    }

    private fun progressNote(text: String, fraction: Float?): Notification =
        NotificationCompat.Builder(applicationContext, GrabApp.CHANNEL_SAVES)
            .setSmallIcon(R.drawable.ic_note)
            .setContentTitle(inputData.getString(FILENAME) ?: applicationContext.getString(R.string.app_name))
            .setContentText(text)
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
}
