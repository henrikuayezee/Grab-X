package io.github.henrikuayezee.grab.update

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import androidx.core.content.FileProvider
import io.github.henrikuayezee.grab.core.Net
import io.github.henrikuayezee.grab.core.Release
import java.io.File
import java.io.IOException

/** Downloads a [Release]'s APK into the app's cache and hands it to Android's installer. */
object Updater {

    /** Matches the FileProvider authority in the manifest. */
    private fun authority(ctx: Context) = "${ctx.packageName}.updates"

    private fun dir(ctx: Context) = File(ctx.cacheDir, "updates").apply { mkdirs() }

    fun installed(ctx: Context): PackageInfo = ctx.packageManager.getPackageInfo(ctx.packageName, 0)

    /**
     * Downloads [release] to the cache, reporting 0..1 (or null when the size is unknown).
     * Throws [IOException] if the download fails or the file isn't a newer Grab X.
     */
    fun download(ctx: Context, release: Release, onProgress: (Float?) -> Unit): File {
        val folder = dir(ctx)
        // Only one update is ever kept.
        folder.listFiles()?.forEach { it.delete() }
        val part = File(folder, "Grab-X-${release.version}.apk.part")
        val done = File(folder, "Grab-X-${release.version}.apk")
        Net.open(release.apkUrl).use { body ->
            val total = if (body.length > 0) body.length else release.size
            var read = 0L
            var lastStep = -1
            part.outputStream().use { out ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val n = body.stream.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    read += n
                    if (total > 0) {
                        val step = (read * 100 / total).toInt()
                        if (step != lastStep) { lastStep = step; onProgress(read.toFloat() / total) }
                    } else onProgress(null)
                }
            }
        }
        if (!part.renameTo(done)) throw IOException("couldn't store the update")
        check(ctx, done)
        return done
    }

    /** The APK must be this app, and newer than what's installed. Android checks the signature itself. */
    private fun check(ctx: Context, apk: File) {
        val info = ctx.packageManager.getPackageArchiveInfo(apk.path, 0)
        if (info == null || info.packageName != ctx.packageName) {
            apk.delete()
            throw IOException("the download isn't a Grab X app")
        }
        if (info.longVersionCode <= installed(ctx).longVersionCode) {
            apk.delete()
            throw IOException("the download isn't newer than this version")
        }
    }

    /** Android asks the user once to let this app install apps ("Install unknown apps"). */
    fun canInstall(ctx: Context): Boolean = ctx.packageManager.canRequestPackageInstalls()

    fun installIntent(ctx: Context, apk: File): Intent =
        Intent(Intent.ACTION_VIEW)
            .setDataAndType(FileProvider.getUriForFile(ctx, authority(ctx), apk), "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
}
