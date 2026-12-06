package io.github.henrikuayezee.grab.core

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer

/**
 * Stamps the save time into an MP4's own headers.
 *
 * Gallery apps file a video under the creation time stored inside the MP4
 * (mvhd, plus tkhd/mdhd), not when it landed on disk, and platforms write
 * their own encode time there, so a Twitter video shows up under the day it
 * was posted. This overwrites those with now. Port of stampNow() in index.html,
 * except that here the file is patched in place: only the moov box is read and
 * written back (same size), the media itself is never touched.
 *
 * Anything unrecognised (not an MP4, truncated, odd sizes) leaves the file as it was.
 */
object Mp4Stamp {

    /** 1904-01-01T00:00:00Z, the MP4 epoch, in Unix milliseconds. */
    private const val MP4_EPOCH_MS = -2_082_844_800_000L

    /** Returns true if the file was stamped. */
    fun stampNow(file: File, nowMs: Long = System.currentTimeMillis()): Boolean = try {
        RandomAccessFile(file, "rw").use { raf ->
            val moov = findMoov(raf) ?: return false
            val len = (moov.second - moov.first).toInt()
            val buf = ByteArray(len)
            raf.seek(moov.first)
            raf.readFully(buf)
            val now = ((nowMs - MP4_EPOCH_MS) / 1000).toInt() // unsigned 32-bit until 2040
            patchTimes(ByteBuffer.wrap(buf), 0, len, now)
            raf.seek(moov.first)
            raf.write(buf)
            true
        }
    } catch (e: Exception) {
        false
    }

    /** Walks the top-level boxes for moov. Returns [start, end) or null. */
    private fun findMoov(raf: RandomAccessFile): Pair<Long, Long>? {
        val fileLen = raf.length()
        var pos = 0L
        val head = ByteArray(16)
        while (pos + 8 <= fileLen) {
            raf.seek(pos)
            val n = minOf(16L, fileLen - pos).toInt()
            raf.readFully(head, 0, n)
            val bb = ByteBuffer.wrap(head, 0, n)
            var size = bb.getInt(0).toLong() and 0xFFFFFFFFL
            var hdr = 8
            if (size == 1L) {
                if (n < 16) return null
                size = bb.getLong(8)
                hdr = 16
            } else if (size == 0L) {
                size = fileLen - pos
            }
            if (size < hdr) return null
            if (type(head, 4) == "moov") {
                if (pos + size > fileLen || size > Int.MAX_VALUE) return null
                return pos to pos + size
            }
            pos += size
        }
        return null
    }

    private fun patchTimes(b: ByteBuffer, start: Int, end: Int, now: Int) {
        var pos = start
        while (pos + 8 <= end) {
            var size = b.getInt(pos).toLong() and 0xFFFFFFFFL
            var hdr = 8
            if (size == 1L) {
                if (pos + 16 > end) return
                size = b.getLong(pos + 8)
                hdr = 16
            } else if (size == 0L) {
                size = (end - pos).toLong()
            }
            if (size < hdr || pos + size > end) return
            val boxEnd = pos + size.toInt()
            when (type(b.array(), pos + 4)) {
                "mvhd", "tkhd", "mdhd" -> {
                    val version = b.get(pos + hdr).toInt()
                    val t = pos + hdr + 4 // past version + flags
                    if (version == 1) {
                        if (t + 16 > boxEnd) return
                        b.putInt(t, 0); b.putInt(t + 4, now)        // creation_time (64-bit)
                        b.putInt(t + 8, 0); b.putInt(t + 12, now)   // modification_time (64-bit)
                    } else {
                        if (t + 8 > boxEnd) return
                        b.putInt(t, now); b.putInt(t + 4, now)
                    }
                }
                "moov", "trak", "mdia" -> patchTimes(b, pos + hdr, boxEnd, now)
            }
            pos = boxEnd
        }
    }

    private fun type(a: ByteArray, at: Int) = String(a, at, 4, Charsets.ISO_8859_1)
}
