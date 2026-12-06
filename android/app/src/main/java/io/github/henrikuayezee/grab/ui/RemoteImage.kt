package io.github.henrikuayezee.grab.ui

import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import io.github.henrikuayezee.grab.core.Net
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Posters and avatars for the result card. A handful per lookup, so a small
 * in-memory cache and the same [Net] path as everything else is enough; no
 * image library needed.
 */
private val cache = LruCache<String, ImageBitmap>(24)

@Composable
fun rememberRemoteImage(url: String, maxPx: Int = 1080): ImageBitmap? {
    val image by produceState(cache.get(url), url) {
        if (value != null || url.isEmpty()) return@produceState
        value = withContext(Dispatchers.IO) {
            runCatching { decode(Net.bytes(url), maxPx) }.getOrNull()
        }?.also { cache.put(url, it) }
    }
    return image
}

@Composable
fun rememberBytesImage(bytes: ByteArray?): ImageBitmap? = remember(bytes) {
    bytes?.let { runCatching { BitmapFactory.decodeByteArray(it, 0, it.size)?.asImageBitmap() }.getOrNull() }
}

private fun decode(bytes: ByteArray, maxPx: Int): ImageBitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    if (bounds.outWidth <= 0) return null
    var sample = 1
    while (bounds.outWidth / (sample * 2) >= maxPx) sample *= 2
    return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
        ?.asImageBitmap()
}
