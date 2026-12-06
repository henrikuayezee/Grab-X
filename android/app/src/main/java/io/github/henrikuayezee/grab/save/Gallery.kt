package io.github.henrikuayezee.grab.save

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException

/** Movies/Grab in the shared gallery, plus the small history thumbnails. */
object Gallery {

    private const val THUMB_PX = 160

    /**
     * Copies [file] into Movies/Grab. The entry is marked pending until the copy is
     * complete, so the gallery never shows a half-written file, and dated now so it
     * files under today.
     */
    fun save(context: Context, file: File, filename: String): Uri {
        val cr = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, safeName(filename))
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(MediaStore.Video.Media.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/Grab")
            put(MediaStore.Video.Media.DATE_TAKEN, System.currentTimeMillis())
            put(MediaStore.Video.Media.IS_PENDING, 1)
        }
        val uri = cr.insert(MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), values)
            ?: throw IOException("phone storage refused the file")
        try {
            (cr.openOutputStream(uri) ?: throw IOException("no output stream")).use { out ->
                file.inputStream().use { it.copyTo(out, 64 * 1024) }
            }
            cr.update(uri, ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }, null, null)
            return uri
        } catch (e: Exception) {
            cr.delete(uri, null, null)
            throw e
        }
    }

    /** Whether a saved video is still there (the user may have deleted it from the gallery). */
    fun exists(context: Context, uri: Uri): Boolean = try {
        context.contentResolver.query(uri, arrayOf(MediaStore.Video.Media._ID), null, null, null)
            ?.use { it.moveToFirst() } == true
    } catch (e: Exception) {
        false
    }

    /**
     * Deletes a saved video. Files this install wrote go straight away; for others
     * (say, saved before a reinstall) Android asks the user, and this returns the
     * confirmation to launch. Already gone counts as deleted.
     */
    fun delete(context: Context, uri: Uri): android.content.IntentSender? {
        val cr = context.contentResolver
        return try {
            cr.delete(uri, null, null)
            null
        } catch (e: SecurityException) {
            when {
                android.os.Build.VERSION.SDK_INT >= 30 -> MediaStore.createDeleteRequest(cr, listOf(uri)).intentSender
                e is android.app.RecoverableSecurityException -> e.userAction.actionIntent.intentSender
                else -> throw e
            }
        }
    }

    /** Length of a saved video in milliseconds, or 0 if unknown. */
    fun durationMs(context: Context, uri: Uri): Long = try {
        context.contentResolver.query(uri, arrayOf(MediaStore.Video.Media.DURATION), null, null, null)
            ?.use { if (it.moveToFirst()) it.getLong(0) else 0L } ?: 0L
    } catch (e: Exception) {
        0L
    }

    /** The gallery's own thumbnail for a saved video: sharper than the history one. */
    fun thumbnail(context: Context, uri: Uri, px: Int): Bitmap? = try {
        context.contentResolver.loadThumbnail(uri, android.util.Size(px, px), null)
    } catch (e: Exception) {
        null
    }

    /** A square, centre-cropped JPEG from image bytes, or null if they don't decode. */
    fun thumbFromImage(bytes: ByteArray): ByteArray? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0) return null
        var sample = 1
        while (minOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= THUMB_PX) sample *= 2
        val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
            ?: return null
        return square(bmp)
    }

    /** Fallback when the post had no poster: a frame from the saved video itself. */
    fun thumbFromVideo(file: File): ByteArray? = try {
        val r = MediaMetadataRetriever()
        try {
            r.setDataSource(file.absolutePath)
            r.getFrameAtTime(0)?.let(::square)
        } finally {
            r.release()
        }
    } catch (e: Exception) {
        null
    }

    private fun square(src: Bitmap): ByteArray {
        val m = minOf(src.width, src.height)
        val cropped = Bitmap.createBitmap(src, (src.width - m) / 2, (src.height - m) / 2, m, m)
        val scaled = Bitmap.createScaledBitmap(cropped, THUMB_PX, THUMB_PX, true)
        return ByteArrayOutputStream().also { scaled.compress(Bitmap.CompressFormat.JPEG, 80, it) }.toByteArray()
    }

    fun safeName(name: String): String {
        var n = name.replace(Regex("""[\\/:*?"<>|\p{Cntrl}]"""), "_").trim()
        if (n.isEmpty()) n = "grab"
        if (n.length > 120) n = n.substring(0, 120)
        return if (n.lowercase().endsWith(".mp4")) n else "$n.mp4"
    }
}
