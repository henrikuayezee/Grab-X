package io.github.henrikuayezee.grab.core

import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** The platform answered 404: the post (or file) isn't there any more. */
class GoneException : IOException("gone")

/** The platform answered, but with an error status other than 404. */
class HttpException(val code: Int) : IOException("http $code")

/**
 * Plain HTTP for lookups and media.
 *
 * The browser version has to go through the Cloudflare worker because of CORS;
 * an app doesn't, so requests go straight to X. If the direct request can't connect or is
 * refused (403/429/5xx), it's retried once through the worker, which reaches
 * X from a different network.
 */
object Net {

    const val PROXY = "https://all-downloader.henrikuaye.workers.dev"

    private const val CONNECT_TIMEOUT = 15_000
    private const val READ_TIMEOUT = 30_000

    /** An open response body plus what's known about its length. */
    class Body(private val conn: HttpURLConnection, val stream: InputStream) : AutoCloseable {
        val length: Long = conn.contentLengthLong
        override fun close() {
            try { stream.close() } catch (_: IOException) {}
            conn.disconnect()
        }
    }

    /**
     * [retry403] off skips the worker retry when the host answers 403: for a host that refuses
     * the worker too, that retry only adds a round trip.
     */
    fun text(url: String, retry403: Boolean = true): String =
        open(url, retry403).use { it.stream.readBytes().toString(Charsets.UTF_8) }

    fun bytes(url: String): ByteArray = open(url).use { it.stream.readBytes() }

    /** Opens [url], falling back to the worker as described above. Throws [GoneException] on 404. */
    fun open(url: String, retry403: Boolean = true): Body {
        val direct = try {
            connect(url, viaProxy = false)
        } catch (e: GoneException) {
            throw e
        } catch (e: HttpException) {
            if (e.code == 403 && !retry403) throw e
            if (e.code != 403 && e.code != 429 && e.code < 500) throw e
            null
        } catch (e: IOException) {
            null
        }
        return direct ?: connect(url, viaProxy = true)
    }

    private fun connect(target: String, viaProxy: Boolean): Body {
        val url = if (viaProxy) "$PROXY/?url=" + URLEncoder.encode(target, "UTF-8") else target
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = CONNECT_TIMEOUT
        conn.readTimeout = READ_TIMEOUT
        conn.instanceFollowRedirects = true
        conn.setRequestProperty("Accept", "*/*")
        conn.setRequestProperty("User-Agent", "Mozilla/5.0")
        val code = try {
            conn.responseCode
        } catch (e: IOException) {
            conn.disconnect()
            throw e
        }
        if (code == 404) {
            conn.disconnect()
            throw GoneException()
        }
        if (code !in 200..299) {
            conn.disconnect()
            throw HttpException(code)
        }
        return Body(conn, conn.inputStream)
    }
}
