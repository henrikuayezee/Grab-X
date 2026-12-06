package io.github.henrikuayezee.grab.core

import java.net.URI
import kotlin.math.floor

/** The four sources Grab knows. [key] is what history and filenames store. */
enum class Platform(val key: String, val label: String, val short: String) {
    TWITTER("twitter", "Twitter", "X"),
    INSTAGRAM("instagram", "Instagram", "IG"),
    FACEBOOK("facebook", "Facebook", "FB"),
    SNAPCHAT("snapchat", "Snapchat", "SC"),
    TIKTOK("tiktok", "TikTok", "TT");

    companion object {
        fun fromKey(key: String?): Platform? = entries.firstOrNull { it.key == key }
    }
}

/** What a pasted string points at. [id] is null when the domain is known but the path isn't a post. */
data class Identified(val platform: Platform?, val id: String?)

/** Ports of detectPlatform / idFrom / instagramId / facebookId / snapchatId / identify in index.html. */
object Links {

    private val TWITTER_ID = Regex("""(?:status(?:es)?/|^\s*)(\d{10,25})""")
    private val SNAPCHAT_ID = Regex("""snapchat\.com/(?:@[^/?#]+/)?spotlight/([A-Za-z0-9_-]+)""", RegexOption.IGNORE_CASE)
    private val INSTAGRAM_ID = Regex("""instagram\.com/(?:[^/?#]+/)?(?:p|reel|tv)/([A-Za-z0-9_-]+)""", RegexOption.IGNORE_CASE)
    private val FB_WATCH = Regex("""fb\.watch/([A-Za-z0-9_-]+)""", RegexOption.IGNORE_CASE)
    // Page videos are often /<page>/videos/<title-slug>/<id>/, with the slug before the id.
    private val FB_VIDEO = Regex("""facebook\.com/(?:[^/?#]+/)?(?:videos|reel)/(?:[^/?#]*[^/?#\d][^/?#]*/)?(\d+)""", RegexOption.IGNORE_CASE)
    private val FB_WATCH_QUERY = Regex("""facebook\.com/watch/?\?(?:[^#]*&)?v=(\d+)""", RegexOption.IGNORE_CASE)
    private val TIKTOK_ID = Regex("""tiktok\.com/(?:@[^/?#]*/video|v|embed(?:/v2)?|share/video)/(\d{10,25})""", RegexOption.IGNORE_CASE)
    private val TIKTOK_SHORT = Regex("""(?:(?:vm|vt)\.tiktok\.com|tiktok\.com/t)/([A-Za-z0-9]+)""", RegexOption.IGNORE_CASE)
    private val FIRST_URL = Regex("""https?://\S+""")
    private val SCHEME = Regex("^https?://", RegexOption.IGNORE_CASE)

    fun twitterId(text: String): String? = TWITTER_ID.find(text)?.groupValues?.get(1)
    fun snapchatId(text: String): String? = SNAPCHAT_ID.find(text)?.groupValues?.get(1)
    fun instagramId(text: String): String? = INSTAGRAM_ID.find(text)?.groupValues?.get(1)
    fun facebookId(text: String): String? =
        (FB_WATCH.find(text) ?: FB_VIDEO.find(text) ?: FB_WATCH_QUERY.find(text))?.groupValues?.get(1)

    /**
     * The numeric video ID, or for a share short link (vm.tiktok.com/ZM…, tiktok.com/t/…) the
     * short code prefixed with [SHORT]: those only say which video they mean by redirecting,
     * so the lookup resolves them.
     */
    fun tiktokId(text: String): String? =
        TIKTOK_ID.find(text)?.groupValues?.get(1) ?: TIKTOK_SHORT.find(text)?.groupValues?.get(1)?.let { SHORT + it }

    const val SHORT = "~"

    fun detect(text: String): Platform? {
        val s = text.trim()
        if (s.isEmpty()) return null
        val withScheme = if (SCHEME.containsMatchIn(s)) s else "https://$s"
        val host = try {
            URI(withScheme).host?.lowercase() ?: return null
        } catch (e: Exception) {
            return null
        }.replace(Regex("^(www|m|mobile)\\."), "")
        return when (host) {
            "twitter.com", "x.com" -> Platform.TWITTER
            "instagram.com" -> Platform.INSTAGRAM
            "facebook.com", "fb.watch" -> Platform.FACEBOOK
            "snapchat.com" -> Platform.SNAPCHAT
            "tiktok.com", "vm.tiktok.com", "vt.tiktok.com" -> Platform.TIKTOK
            else -> null
        }
    }

    fun identify(text: String): Identified {
        val s = text.trim()
        if (s.isEmpty()) return Identified(null, null)
        return when (val p = detect(s)) {
            // A bare numeric ID is a convenience for Twitter.
            null -> twitterId(s)?.let { Identified(Platform.TWITTER, it) } ?: Identified(null, null)
            Platform.TWITTER -> Identified(p, twitterId(s))
            Platform.INSTAGRAM -> Identified(p, instagramId(s))
            Platform.FACEBOOK -> Identified(p, facebookId(s))
            Platform.SNAPCHAT -> Identified(p, snapchatId(s))
            Platform.TIKTOK -> Identified(p, tiktokId(s))
        }
    }

    fun isActionable(text: String): Boolean = identify(text).id != null

    /**
     * Apps share "look at this https://…", not a bare URL. Pull out the first link,
     * since platform detection only recognises a URL on its own.
     */
    fun sharedLink(text: CharSequence?): String? {
        if (text == null) return null
        FIRST_URL.find(text)?.let { return it.value }
        return text.toString().trim().ifEmpty { null }
    }

    /**
     * The syndication token Twitter's own embed widget sends:
     * `((id / 1e15) * Math.PI).toString(36)` with zeros and dots removed.
     * Kotlin has no fractional base-36 formatting, so [jsToString36] reproduces
     * the JavaScript engine's digits exactly.
     */
    fun twitterToken(id: String): String =
        jsToString36(id.toDouble() / 1e15 * Math.PI).replace(Regex("(0+|\\.)"), "")

    /** V8's DoubleToRadixCString for radix 36 and a positive, finite value of modest size. */
    internal fun jsToString36(value: Double): String {
        val radix = 36
        val chars = "0123456789abcdefghijklmnopqrstuvwxyz"
        var integer = floor(value)
        var fraction = value - integer
        var delta = maxOf(0.5 * (Math.nextUp(value) - value), Math.nextUp(0.0))
        val frac = StringBuilder()
        if (fraction >= delta) {
            do {
                fraction *= radix
                delta *= radix
                val digit = fraction.toInt()
                frac.append(chars[digit])
                fraction -= digit
                if (fraction > 0.5 || (fraction == 0.5 && (digit and 1) == 1)) {
                    if (fraction + delta > 1) {
                        // Round up, carrying back through digits already written.
                        while (true) {
                            if (frac.isEmpty()) {
                                integer += 1
                                break
                            }
                            val last = chars.indexOf(frac[frac.length - 1])
                            frac.setLength(frac.length - 1)
                            if (last + 1 < radix) {
                                frac.append(chars[last + 1])
                                break
                            }
                        }
                        break
                    }
                }
            } while (fraction >= delta)
        }
        val intDigits = StringBuilder()
        var n = integer
        do {
            val rem = n % radix
            intDigits.insert(0, chars[rem.toInt()])
            n = (n - rem) / radix
        } while (n > 0)
        return if (frac.isEmpty()) intDigits.toString() else "$intDigits.$frac"
    }
}
