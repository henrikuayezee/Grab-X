package io.github.henrikuayezee.grab.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull

/** One downloadable rendition of a post's video. */
data class Variant(
    val src: String,
    val width: Int = 0,
    val height: Int = 0,
    val bitrate: Long = 0,
    /** Twitter's GIF-to-MP4 conversion: re-encoded on save so every player accepts it. */
    val isGif: Boolean = false,
    /** Set for Instagram/Facebook/Snapchat, which only ever expose one rendition. */
    val label: String? = null,
    /** Request headers the media host insists on (TikTok: the page's cookies and a Referer). */
    val headers: Map<String, String> = emptyMap(),
)

/** A looked-up post, the same shape whichever platform it came from. */
data class Post(
    val platform: Platform,
    val id: String,
    /** The link as pasted; history stores it so an entry can be looked up again. */
    val link: String,
    val variants: List<Variant>,
    val poster: String,
    val caption: String,
    val name: String,
    val handle: String,
    val avatar: String = "",
    /** Video length when the platform says, else 0. */
    val durationMs: Long = 0,
)

/** Twitter's embed endpoint can see the post ID but not the post (protected, deleted, age-restricted). */
class TombstoneException : Exception("tombstone")

/**
 * Two-tier extraction, as described in CLAUDE.md: Twitter's public syndication
 * JSON (several qualities), or the og: tags in an Instagram/Facebook/Snapchat
 * post page (one quality). Both produce a [Post].
 */
object Extract {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    /**
     * Debug-build hook for measuring pages: receives counts only (sizes, how often known keys
     * occur), never page content or cookies. Set by GrabApp in debug builds.
     */
    var probe: (String) -> Unit = {}

    private val PROBE_KEYS = listOf("video_versions", "video_url", "videoDeliveryLegacyFields", "browser_native_hd_url",
        "playAddr", "og:video", "xdt_api__v1__media__shortcode__web_info", "__UNIVERSAL_DATA_FOR_REHYDRATION__")

    private fun probePage(platform: Platform, signedIn: Boolean, id: String, html: String) {
        val counts = PROBE_KEYS.map { k -> "$k=${html.split(k).size - 1}" }
        probe("${platform.key} signedIn=$signedIn len=${html.length} idHits=${html.split(id).size - 1} ${counts.joinToString(" ")}")
    }

    /** A signed-in request is a browser visiting with its own session, so it says it's a browser. */
    private fun sessionHeaders(cookie: String) = mapOf("Cookie" to cookie, "User-Agent" to Net.BROWSER_UA)

    /**
     * Looks [link] up. Returns null when the post exists but has no video Grab can reach.
     *
     * [session] gives the Cookie header for a platform the user has signed in to (see
     * data/Accounts), or null. Instagram only works signed in. Facebook and TikTok try signed
     * out first, since that already works for public posts, and use the session only when that
     * finds nothing (friends-only or private posts), so the account is used as little as possible.
     */
    fun lookup(link: String, platform: Platform, id: String, session: (Platform) -> String? = { null }): Post? {
        val url = withScheme(link)
        return when (platform) {
            Platform.TWITTER -> {
                val api = "https://cdn.syndication.twimg.com/tweet-result?id=$id&token=${Links.twitterToken(id)}&lang=en"
                parseTwitter(Net.text(api), id, link)
            }
            Platform.FACEBOOK -> {
                val html = Net.text(url)
                probePage(platform, false, id, html)
                parseFacebook(html, id, link) ?: session(platform)?.let { cookie ->
                    val signedIn = Net.text(url, sessionHeaders(cookie))
                    probePage(platform, true, id, signedIn)
                    parseFacebook(signedIn, id, link)
                }
            }
            Platform.TIKTOK -> {
                val canonical = if (id.startsWith(Links.SHORT)) Net.resolveRedirect(url) ?: throw GoneException() else url
                // A dead short link redirects to the TikTok home page, not to a video.
                val realId = Links.tiktokId(canonical)?.takeUnless { it.startsWith(Links.SHORT) } ?: throw GoneException()
                val page = Net.page(canonical)
                probePage(platform, false, realId, page.html)
                parseTikTok(page.html, realId, link, page.cookies) ?: session(platform)?.let { cookie ->
                    val signedIn = Net.page(canonical, sessionHeaders(cookie))
                    probePage(platform, true, realId, signedIn.html)
                    // The media host wants this session's cookies too, not just the page's new ones.
                    val all = listOf(cookie, signedIn.cookies).filter { it.isNotEmpty() }.joinToString("; ")
                    parseTikTok(signedIn.html, realId, link, all)
                }
            }
            Platform.INSTAGRAM -> {
                val cookie = session(platform)
                if (cookie == null) {
                    parseMeta(Net.text(url), platform, id, link)
                } else {
                    val html = Net.text(url, sessionHeaders(cookie))
                    probePage(platform, true, id, html)
                    parseInstagram(html, id, link) ?: parseMeta(html, platform, id, link)
                }
            }
            Platform.SNAPCHAT -> parseMeta(Net.text(url), platform, id, link)
        }
    }

    private fun withScheme(link: String): String {
        val s = link.trim()
        return if (Regex("^https?://", RegexOption.IGNORE_CASE).containsMatchIn(s)) s else "https://$s"
    }

    // --------------------------------------------------------------- Instagram

    /**
     * A signed-in Instagram post page embeds the post as JSON in `<script type="application/json">`
     * blocks. Rather than rely on one key path, this walks every such block for the object whose
     * `code` is the post's shortcode and that has `video_versions` (other posts can appear on the
     * page too, so the shortcode match matters).
     */
    fun parseInstagram(html: String, code: String, link: String): Post? {
        val blocks = Regex("""<script type="application/json"[^>]*>(.*?)</script>""", RegexOption.DOT_MATCHES_ALL)
            .findAll(html).map { it.groupValues[1] }.filter { it.contains("video_versions") }
        for (block in blocks) {
            val root = runCatching { json.parseToJsonElement(block) }.getOrNull() ?: continue
            val item = findMedia(root, code) ?: continue
            val versions = (item["video_versions"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
            val variants = versions.mapNotNull { v ->
                val src = v.str("url") ?: return@mapNotNull null
                Variant(
                    src = src,
                    width = (v["width"] as? JsonPrimitive)?.longOrNull?.toInt() ?: 0,
                    height = (v["height"] as? JsonPrimitive)?.longOrNull?.toInt() ?: 0,
                )
            }.sortedByDescending { it.width.toLong() * it.height }.distinctBy { it.src }
            if (variants.isEmpty()) continue
            val user = item.obj("user") ?: item.obj("owner")
            val poster = (item.obj("image_versions2")?.arr("candidates")?.firstOrNull() as? JsonObject)?.str("url") ?: ""
            val duration = (item["video_duration"] as? JsonPrimitive)?.content?.toDoubleOrNull() ?: 0.0
            return Post(
                platform = Platform.INSTAGRAM,
                id = code,
                link = link,
                variants = variants,
                poster = poster,
                caption = item.obj("caption")?.str("text") ?: "",
                name = user?.str("full_name")?.takeIf { it.isNotEmpty() } ?: user?.str("username") ?: Platform.INSTAGRAM.label,
                handle = user?.str("username") ?: "",
                avatar = user?.str("profile_pic_url") ?: "",
                durationMs = (duration * 1000).toLong(),
            )
        }
        return null
    }

    private fun findMedia(e: kotlinx.serialization.json.JsonElement, code: String): JsonObject? = when (e) {
        is JsonObject -> if (e.str("code") == code && e["video_versions"] is JsonArray) e
            else e.values.firstNotNullOfOrNull { findMedia(it, code) }
        is JsonArray -> e.firstNotNullOfOrNull { findMedia(it, code) }
        else -> null
    }

    // ---------------------------------------------------------------- Twitter

    fun parseTwitter(body: String, id: String, link: String): Post? {
        val data = json.parseToJsonElement(body.ifBlank { "null" })
        if (data !is JsonObject || data.str("__typename") == "TweetTombstone" ||
            (data["tombstone"] != null && data["tombstone"] !is JsonNull)
        ) throw TombstoneException()

        val variants = pickVariants(data)
        if (variants.isEmpty()) return null
        val user = data.obj("user")
        val firstMedia = data.arr("mediaDetails")?.firstOrNull() as? JsonObject
        val poster = firstMedia?.str("media_url_https") ?: data.obj("video")?.str("poster") ?: ""
        return Post(
            platform = Platform.TWITTER,
            id = id,
            link = link,
            variants = variants,
            poster = poster,
            caption = data.str("text") ?: "",
            name = user?.str("name") ?: "Unknown",
            handle = user?.str("screen_name") ?: "video",
            avatar = user?.str("profile_image_url_https") ?: "",
            durationMs = (firstMedia?.obj("video_info")?.get("duration_millis") as? JsonPrimitive)?.longOrNull ?: 0,
        )
    }

    /** MP4 variants from mediaDetails (falling back to data.video), best first, de-duplicated. */
    fun pickVariants(data: JsonObject): List<Variant> {
        val raw = mutableListOf<Pair<JsonObject, Boolean>>()
        data.arr("mediaDetails")?.forEach { m ->
            if (m !is JsonObject) return@forEach
            val type = m.str("type")
            val info = m.obj("video_info")
            if ((type == "video" || type == "animated_gif") && info != null) {
                info.arr("variants")?.forEach { v -> (v as? JsonObject)?.let { raw += it to (type == "animated_gif") } }
            }
        }
        if (raw.isEmpty()) {
            val video = data.obj("video")
            val gif = video?.str("contentType") == "gif"
            video?.arr("variants")?.forEach { v -> (v as? JsonObject)?.let { raw += it to gif } }
        }

        val dims = Regex("""/(\d+)x(\d+)/""")
        val out = raw.mapNotNull { (v, isGif) ->
            val src = v.str("url") ?: v.str("src") ?: return@mapNotNull null
            val kind = v.str("content_type") ?: v.str("type") ?: ""
            if (!kind.contains("mp4")) return@mapNotNull null
            val d = dims.find(src)
            Variant(
                src = src,
                width = d?.groupValues?.get(1)?.toInt() ?: 0,
                height = d?.groupValues?.get(2)?.toInt() ?: 0,
                bitrate = (v["bitrate"] as? JsonPrimitive)?.longOrNull ?: 0,
                isGif = isGif,
            )
        }.sortedByDescending { if (it.bitrate != 0L) it.bitrate else it.height.toLong() }

        return out.distinctBy { it.src }
    }

    // ---------------------------------------------------------------- Facebook

    /**
     * Facebook stopped publishing og:video (measured Dec 2026, every User-Agent). The video URLs
     * are in the page's JSON instead, one `videoDeliveryLegacyFields` object per video:
     * `{…"browser_native_sd_url":…,"browser_native_hd_url":…,"id":"<video id>"}`. A page also
     * carries recommended *other* videos the same way, so only the object whose id matches the
     * link counts. fb.watch links have no numeric id, so for those the first object is used.
     */
    fun parseFacebook(html: String, id: String, link: String): Post? {
        val objects = Regex(""""videoDeliveryLegacyFields":\{([^{}]*)\}""").findAll(html).mapNotNull { m ->
            runCatching { json.parseToJsonElement("{" + m.groupValues[1] + "}") as? JsonObject }.getOrNull()
        }.toList()
        val numeric = id.all { it.isDigit() }
        val mine = (if (numeric) objects.firstOrNull { it.str("id") == id } else objects.firstOrNull()) ?: return null
        val variants = listOfNotNull(
            mine.str("browser_native_hd_url")?.let { Variant(src = it, label = "HD") },
            mine.str("browser_native_sd_url")?.let { Variant(src = it, label = "SD") },
        )
        if (variants.isEmpty()) return null
        // og:title reads "1.2M views · 11K reactions | caption | Page Name".
        val title = metaTag(html, "og:title")
        val name = title.split(" | ").last().trim().takeIf { title.contains(" | ") && it.isNotEmpty() } ?: Platform.FACEBOOK.label
        return Post(
            platform = Platform.FACEBOOK,
            id = mine.str("id") ?: id,
            link = link,
            variants = variants,
            poster = metaTag(html, "og:image"),
            caption = metaTag(html, "og:description"),
            name = name,
            handle = "",
        )
    }

    // ------------------------------------------------------------------ TikTok

    /**
     * TikTok's page embeds its data as JSON in `<script id="__UNIVERSAL_DATA_FOR_REHYDRATION__">`,
     * under `__DEFAULT_SCOPE__["webapp.video-detail"].itemInfo.itemStruct`. The MP4 host
     * answers 403 unless the request carries the cookies that page response set (tt_chain_token
     * among them) and a tiktok.com Referer (measured Dec 2026), so those travel with the variant.
     * `playAddr` is used rather than `downloadAddr`, which is TikTok's watermarked copy.
     */
    fun parseTikTok(html: String, id: String, link: String, cookies: String): Post? {
        val raw = Regex("""<script[^>]*id="__UNIVERSAL_DATA_FOR_REHYDRATION__"[^>]*>(.*?)</script>""", RegexOption.DOT_MATCHES_ALL)
            .find(html)?.groupValues?.get(1) ?: return null
        val root = json.parseToJsonElement(raw) as? JsonObject ?: return null
        val detail = root.obj("__DEFAULT_SCOPE__")?.obj("webapp.video-detail") ?: return null
        val status = (detail["statusCode"] as? JsonPrimitive)?.longOrNull ?: 0
        if (status == 10204L || status == 10216L) throw GoneException() // not found / removed
        val item = detail.obj("itemInfo")?.obj("itemStruct") ?: return null
        if (item.str("id") != null && item.str("id") != id) return null
        val video = item.obj("video") ?: return null
        val src = video.str("playAddr")?.takeIf { it.isNotEmpty() } ?: video.str("downloadAddr")?.takeIf { it.isNotEmpty() } ?: return null
        val author = item.obj("author")
        val headers = buildMap {
            put("Referer", "https://www.tiktok.com/")
            if (cookies.isNotEmpty()) put("Cookie", cookies)
        }
        val width = (video["width"] as? JsonPrimitive)?.longOrNull?.toInt() ?: 0
        val height = (video["height"] as? JsonPrimitive)?.longOrNull?.toInt() ?: 0
        return Post(
            platform = Platform.TIKTOK,
            id = id,
            link = link,
            variants = listOf(Variant(src = src, width = width, height = height, label = "Best available quality", headers = headers)),
            poster = video.str("cover") ?: video.str("originCover") ?: "",
            caption = item.str("desc") ?: "",
            name = author?.str("nickname")?.takeIf { it.isNotEmpty() } ?: Platform.TIKTOK.label,
            handle = author?.str("uniqueId") ?: "",
            avatar = author?.str("avatarThumb") ?: "",
            durationMs = ((video["duration"] as? JsonPrimitive)?.longOrNull ?: 0) * 1000,
        )
    }

    // ---------------------------------------------------- og: tag platforms

    fun parseMeta(html: String, platform: Platform, id: String, link: String): Post? {
        val video = metaTag(html, "og:video:secure_url").ifEmpty { metaTag(html, "og:video") }
        if (video.isEmpty()) return null
        var name = metaTag(html, "og:title").ifEmpty { platform.label }
        var handle = ""
        if (platform == Platform.SNAPCHAT) {
            // Snapchat's og:title reads "190.8K likes, … | Display Name (@handle) | Posted … | Spotlight".
            Regex("""\|\s*([^|]+?)\s*\(@([^)\s]+)\)\s*\|""").find(name)?.let {
                name = it.groupValues[1]
                handle = it.groupValues[2]
            }
        }
        return Post(
            platform = platform,
            id = id,
            link = link,
            variants = listOf(Variant(src = video, label = "Best available quality")),
            poster = metaTag(html, "og:image"),
            caption = metaTag(html, "og:description"),
            name = name,
            handle = handle,
        )
    }

    /** Reads `<meta property="prop" content="…">` in either attribute order. */
    fun metaTag(html: String, prop: String): String {
        val p = Regex.escape(prop)
        val re1 = Regex("""<meta[^>]*\bproperty=["']$p["'][^>]*\bcontent=["']([^"']*)["']""", RegexOption.IGNORE_CASE)
        val re2 = Regex("""<meta[^>]*\bcontent=["']([^"']*)["'][^>]*\bproperty=["']$p["']""", RegexOption.IGNORE_CASE)
        val m = re1.find(html) ?: re2.find(html) ?: return ""
        return unescapeHtml(m.groupValues[1])
    }

    fun unescapeHtml(s: String): String = s
        .replace(Regex("&#(\\d+);")) { m -> m.groupValues[1].toIntOrNull()?.let { String(Character.toChars(it)) } ?: m.value }
        .replace(Regex("&#x([0-9a-fA-F]+);")) { m -> m.groupValues[1].toIntOrNull(16)?.let { String(Character.toChars(it)) } ?: m.value }
        .replace("&amp;", "&")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&quot;", "\"")
        .replace(Regex("&#0?39;|&apos;"), "'")

    // ------------------------------------------------------------ JSON bits

    private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
    private fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject
    private fun JsonObject.arr(key: String): JsonArray? = this[key] as? JsonArray
}
