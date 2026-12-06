package io.github.henrikuayezee.grab.core

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer

class Mp4StampTest {

    private val now = 1_790_000_000_000L // 2026-09-21
    private val nowMp4 = ((now + 2_082_844_800_000L) / 1000).toInt()

    private fun box(type: String, body: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(ByteBuffer.allocate(4).putInt(8 + body.size).array())
        out.write(type.toByteArray(Charsets.ISO_8859_1))
        out.write(body)
        return out.toByteArray()
    }

    /** Full box with version, flags and creation/modification times set to 7, then 8 bytes of other fields. */
    private fun timed(type: String, version: Int): ByteArray {
        val b = if (version == 1) ByteBuffer.allocate(4 + 16 + 8).apply {
            put(1); put(byteArrayOf(0, 0, 0)); putLong(7); putLong(7); putLong(0x1122334455667788)
        } else ByteBuffer.allocate(4 + 8 + 8).apply {
            put(0); put(byteArrayOf(0, 0, 0)); putInt(7); putInt(7); putLong(0x1122334455667788)
        }
        return box(type, b.array())
    }

    private fun mp4(version: Int, moovFirst: Boolean): ByteArray {
        val ftyp = box("ftyp", "isom0000".toByteArray())
        val mdat = box("mdat", ByteArray(1000) { (it % 251).toByte() })
        val moov = box("moov", timed("mvhd", version) +
            box("trak", timed("tkhd", version) + box("mdia", timed("mdhd", version) + box("hdlr", ByteArray(12)))))
        return if (moovFirst) ftyp + moov + mdat else ftyp + mdat + moov
    }

    private fun times(bytes: ByteArray, type: String): List<Long> {
        val at = String(bytes, Charsets.ISO_8859_1).indexOf(type) + 4
        val b = ByteBuffer.wrap(bytes)
        return if (bytes[at].toInt() == 1) listOf(b.getLong(at + 4), b.getLong(at + 12), b.getLong(at + 20))
        else listOf(b.getInt(at + 4).toLong(), b.getInt(at + 8).toLong(), b.getLong(at + 12))
    }

    private fun check(version: Int, moovFirst: Boolean) {
        val original = mp4(version, moovFirst)
        val f = File.createTempFile("stamp", ".mp4").apply { writeBytes(original); deleteOnExit() }
        assertTrue(Mp4Stamp.stampNow(f, now))
        val out = f.readBytes()
        assertEquals(original.size, out.size)
        for (t in listOf("mvhd", "tkhd", "mdhd")) {
            val (c, m, rest) = times(out, t)
            assertEquals(t, nowMp4.toLong() and 0xFFFFFFFFL, c and 0xFFFFFFFFL)
            assertEquals(t, nowMp4.toLong() and 0xFFFFFFFFL, m and 0xFFFFFFFFL)
            assertEquals("$t fields after the times untouched", 0x1122334455667788, rest)
        }
        // Only the timestamp bytes differ.
        val changed = original.indices.count { original[it] != out[it] }
        assertTrue("changed $changed bytes", changed in 1..(if (version == 1) 48 else 24))
        // mdat untouched.
        val mdatAt = String(original, Charsets.ISO_8859_1).indexOf("mdat") + 4
        assertArrayEquals(original.copyOfRange(mdatAt, mdatAt + 1000), out.copyOfRange(mdatAt, mdatAt + 1000))
    }

    @Test fun v0MoovFirst() = check(0, true)
    @Test fun v0MoovLast() = check(0, false)
    @Test fun v1MoovFirst() = check(1, true)
    @Test fun v1MoovLast() = check(1, false)

    @Test
    fun notAnMp4IsLeftAlone() {
        val junk = "this is not a video at all".toByteArray()
        val f = File.createTempFile("junk", ".mp4").apply { writeBytes(junk); deleteOnExit() }
        assertFalse(Mp4Stamp.stampNow(f, now))
        assertArrayEquals(junk, f.readBytes())
    }

    @Test
    fun truncatedMoovIsLeftAlone() {
        val whole = mp4(0, false)
        val cut = whole.copyOf(whole.size - 10)
        val f = File.createTempFile("cut", ".mp4").apply { writeBytes(cut); deleteOnExit() }
        assertFalse(Mp4Stamp.stampNow(f, now))
        assertArrayEquals(cut, f.readBytes())
    }
}
