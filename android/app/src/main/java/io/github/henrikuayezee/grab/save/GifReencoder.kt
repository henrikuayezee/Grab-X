package io.github.henrikuayezee.grab.save

import android.content.Context
import android.media.MediaCodecInfo.CodecProfileLevel
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.Clock
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.mediacodec.MediaCodecUtil
import androidx.media3.transformer.Codec
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultAssetLoaderFactory
import androidx.media3.transformer.DefaultDecoderFactory
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.VideoEncoderSettings
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.File
import kotlin.coroutines.resume

/**
 * Re-encodes Twitter's GIF-to-MP4 conversions.
 *
 * Those files are byte-valid but built for looping in a browser <video> tag, and
 * some Android players and gallery indexers reject them (see CLAUDE.md, "GIF
 * re-encoding"). The website does this with a 32 MB ffmpeg.wasm download; here the
 * phone's own hardware encoder does it: H.264 baseline, no audio track.
 *
 * Returns false on any failure, and the caller saves the original file instead.
 */
@OptIn(UnstableApi::class)
object GifReencoder {

    /**
     * Left to itself the encoder picks a bitrate from resolution alone (about 2 Mbps on the
     * emulator), which turned a 20 KB, 1.9 s GIF loop into 491 KB. Instead aim at three times the
     * source's own rate (baseline H.264 is less efficient than what Twitter encoded with), with a
     * floor so a very low-rate source doesn't come out smeared. Null (encoder default) when the
     * duration can't be read.
     */
    private fun targetBitrate(input: File): Int? = try {
        val ms = android.media.MediaMetadataRetriever().run {
            try {
                setDataSource(input.absolutePath)
                extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
            } finally {
                release()
            }
        }
        val rate = if (ms == null || ms <= 0) null
        else (input.length() * 8 * 1000 / ms * 3).coerceIn(300_000L, 4_000_000L).toInt()
        android.util.Log.i("GifReencoder", "source ${input.length()} B over $ms ms -> target $rate bps")
        rate
    } catch (e: Exception) {
        android.util.Log.w("GifReencoder", "couldn't read duration", e)
        null
    }

    suspend fun reencode(context: Context, input: File, output: File, onProgress: (Float) -> Unit): Boolean {
        output.delete()
        val main = Handler(Looper.getMainLooper())
        return suspendCancellableCoroutine { cont ->
            // Transformer must be built and driven on a thread with a Looper.
            main.post {
                val encoders = object : Codec.EncoderFactory by DefaultEncoderFactory.Builder(context)
                    .setRequestedVideoEncoderSettings(
                        VideoEncoderSettings.Builder()
                            .setEncodingProfileLevel(CodecProfileLevel.AVCProfileBaseline, CodecProfileLevel.AVCLevel4)
                            .apply { targetBitrate(input)?.let { setBitrate(it) } }
                            .build()
                    )
                    .build() {
                    // The source is already H.264, so without this Transformer would just copy the
                    // stream across untouched, which is exactly what doesn't work on those players.
                    override fun videoNeedsEncoding(): Boolean = true
                }
                lateinit var transformer: Transformer
                val progress = ProgressHolder()
                val poll = object : Runnable {
                    override fun run() {
                        if (!cont.isActive) return
                        if (transformer.getProgress(progress) == Transformer.PROGRESS_STATE_AVAILABLE) {
                            onProgress(progress.progress / 100f)
                        }
                        main.postDelayed(this, 250)
                    }
                }
                // Software decoders first. Twitter's GIF loops are tiny (a few hundred pixels, a few
                // seconds), so software decoding costs nothing noticeable, and it sidesteps vendor
                // hardware decoders that choke on them. Seen on the API 37 emulator:
                // c2.goldfish.h264.decoder failed its first input buffer (memfd SELinux denial) and the
                // save fell back to the unconverted file. Hardware stays available as the fallback.
                val softwareFirst = MediaCodecSelector { mime, secure, tunneling ->
                    MediaCodecUtil.getDecoderInfos(mime, secure, tunneling).sortedBy { !it.softwareOnly }
                }
                val decoders = DefaultDecoderFactory.Builder(context)
                    .setMediaCodecSelector(softwareFirst)
                    .setEnableDecoderFallback(true)
                    .build()
                transformer = Transformer.Builder(context)
                    .setAssetLoaderFactory(DefaultAssetLoaderFactory(context, decoders, Clock.DEFAULT, null))
                    .setVideoMimeType(MimeTypes.VIDEO_H264)
                    .setEncoderFactory(encoders)
                    .addListener(object : Transformer.Listener {
                        override fun onCompleted(composition: Composition, result: ExportResult) {
                            main.removeCallbacks(poll)
                            if (cont.isActive) cont.resume(output.length() > 0)
                        }

                        override fun onError(composition: Composition, result: ExportResult, e: ExportException) {
                            main.removeCallbacks(poll)
                            android.util.Log.w("GifReencoder", "conversion failed, saving the original", e)
                            output.delete()
                            if (cont.isActive) cont.resume(false)
                        }
                    })
                    .build()
                val item = EditedMediaItem.Builder(MediaItem.fromUri(Uri.fromFile(input)))
                    .setRemoveAudio(true)
                    .build()
                try {
                    transformer.start(item, output.absolutePath)
                    main.post(poll)
                } catch (e: Exception) {
                    if (cont.isActive) cont.resume(false)
                }
                cont.invokeOnCancellation {
                    main.post {
                        main.removeCallbacks(poll)
                        transformer.cancel()
                        output.delete()
                    }
                }
            }
        }
    }
}
