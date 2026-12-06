package io.github.henrikuayezee.grab.core

import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URI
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
 * an app doesn't, so requests go straight to the platform, with the same
 * headers worker.js would add. If the direct request can't connect or is
 * refused (403/429/5xx), it's retried once through the worker, which reaches
 * the platform from a different network.
 */
object Net {

    const val PROXY = "https://all-downloader.henrikuaye.workers.dev"

    /**
     * Post pages get a link-preview crawler's User-Agent, because og: tags exist for
     * crawlers and Instagram serves them to almost nobody else. Sent bare: the usual
     * "(+http://www.facebook.com/externalhit_uatext.php)" suffix gets a 301 to nowhere.
     * Same list as POST_PAGE_HOSTS in worker.js.
     */
    private val POST_PAGE_HOSTS = setOf(
        "instagram.com", "www.instagram.com",
        "facebook.com", "www.facebook.com", "m.facebook.com", "fb.watch",
        "snapchat.com", "www.snapchat.com",
    )

    /**
     * TikTok is the opposite: its crawler/mobile responses carry no video data, and only a
     * desktop browser gets the page JSON (measured Dec 2026: facebookexternalhit got a 5 KB
     * stub, a mobile UA a "reflow" page without the video detail).
     */
    private val DESKTOP_PAGE_HOSTS = setOf("tiktok.com", "www.tiktok.com", "m.tiktok.com", "vm.tiktok.com", "vt.tiktok.com")
    const val BROWSER_UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/140.0 Safari/537.36"
    private const val DESKTOP_UA = BROWSER_UA

    /** A fetched page plus the cookies its response set, as a ready-to-send Cookie header value. */
    class Page(val html: String, val cookies: String)

    private const val CONNECT_TIMEOUT = 15_000
    private const val READ_TIMEOUT = 30_000

    /** An open response body plus what's known about its length. */
    class Body(private val conn: HttpURLConnection, val stream: InputStream) : AutoCloseable {
        val length: Long = conn.contentLengthLong
        /** name=value pairs from Set-Cookie, attributes dropped. */
        val cookies: List<String> = conn.headerFields.entries
            .filter { it.key.equals("Set-Cookie", ignoreCase = true) }
            .flatMap { it.value }
            .map { it.substringBefore(";").trim() }
            .filter { it.contains("=") }
        override fun close() {
            try { stream.close() } catch (_: IOException) {}
            conn.disconnect()
        }
    }

    fun text(url: String, headers: Map<String, String> = emptyMap()): String =
        open(url, headers).use { it.stream.readBytes().toString(Charsets.UTF_8) }

    /** Fetches a post page directly (no worker fallback: cookies must come from the same session). */
    fun page(url: String, headers: Map<String, String> = emptyMap()): Page {
        val body = connect(url, viaProxy = false, headers = headers)
        return body.use {
            val cookies = it.cookies.joinToString("; ")
            Page(it.stream.readBytes().toString(Charsets.UTF_8), cookies)
        }
    }

    /**
     * Where a share short link points: follows its redirects by hand and returns the first
     * Location that isn't on the short-link host itself, or null when there isn't one.
     */
    fun resolveRedirect(url: String): String? {
        var current = url
        repeat(5) {
            val conn = URL(current).openConnection() as HttpURLConnection
            try {
                conn.instanceFollowRedirects = false
                conn.connectTimeout = CONNECT_TIMEOUT
                conn.readTimeout = READ_TIMEOUT
                conn.setRequestProperty("User-Agent", DESKTOP_UA)
                val code = conn.responseCode
                if (code == 404) throw GoneException()
                if (code !in 300..399) return current.takeIf { it != url }
                val next = conn.getHeaderField("Location") ?: return null
                current = URL(URL(current), next).toString()
            } finally {
                conn.disconnect()
            }
        }
        return current
    }

    fun bytes(url: String): ByteArray = open(url).use { it.stream.readBytes() }

    /** Opens [url], falling back to the worker as described above. Throws [GoneException] on 404. */
    fun open(url: String, headers: Map<String, String> = emptyMap()): Body {
        // The worker can't carry per-session headers such as cookies, so those requests are direct only.
        if (headers.isNotEmpty()) return connect(url, viaProxy = false, headers)
        val direct = try {
            connect(url, viaProxy = false, headers)
        } catch (e: GoneException) {
            throw e
        } catch (e: HttpException) {
            if (e.code != 403 && e.code != 429 && e.code < 500) throw e
            null
        } catch (e: IOException) {
            null
        }
        return direct ?: connect(url, viaProxy = true, headers)
    }

    private fun connect(target: String, viaProxy: Boolean, headers: Map<String, String>): Body {
        val host = URI(target).host?.lowercase().orEmpty()
        val url = if (viaProxy) "$PROXY/?url=" + URLEncoder.encode(target, "UTF-8") else target
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = CONNECT_TIMEOUT
        conn.readTimeout = READ_TIMEOUT
        conn.instanceFollowRedirects = true
        conn.setRequestProperty("Accept", "*/*")
        if (host in POST_PAGE_HOSTS) {
            conn.setRequestProperty("User-Agent", "facebookexternalhit/1.1")
            conn.setRequestProperty("Accept-Language", "en-US,en;q=0.9")
            // Facebook only includes the video JSON for an HTML Accept header; */* gets a page without it.
            conn.setRequestProperty("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
        } else if (host in DESKTOP_PAGE_HOSTS) {
            conn.setRequestProperty("User-Agent", DESKTOP_UA)
            conn.setRequestProperty("Accept-Language", "en-US,en;q=0.9")
            conn.setRequestProperty("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
        } else {
            conn.setRequestProperty("User-Agent", "Mozilla/5.0")
        }
        headers.forEach { (k, v) -> conn.setRequestProperty(k, v) }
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
