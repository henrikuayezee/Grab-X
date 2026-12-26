package io.github.henrikuayezee.grab.core

import java.io.IOException
import java.util.concurrent.ExecutionException
import java.util.concurrent.FutureTask
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.add
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/** One downloadable rendition of a post's video. */
data class Variant(
    val src: String,
    val width: Int = 0,
    val height: Int = 0,
    val bitrate: Long = 0,
    /** Twitter's GIF-to-MP4 conversion: re-encoded on save so every player accepts it. */
    val isGif: Boolean = false,
    /** Which of the post's videos this is, from 0: a post can hold up to four. */
    val clip: Int = 0,
)

/** The post's videos in order, best quality first within each. */
private fun ranked(variants: List<Variant>): List<Variant> = variants
    .sortedWith(compareBy<Variant> { it.clip }.thenByDescending { if (it.bitrate != 0L) it.bitrate else it.height.toLong() })
    .distinctBy { it.src }

/** A looked-up post. */
data class Post(
    val platform: Platform,
    val id: String,
    /** The link as pasted; history stores it so an entry can be looked up again. */
    val link: String,
    /** Every quality of every video, first video first and best quality first within it. */
    val variants: List<Variant>,
    val poster: String,
    val caption: String,
    val name: String,
    val handle: String,
    val avatar: String = "",
    /** Video length when the platform says, else 0. */
    val durationMs: Long = 0,
) {
    /** The best quality of each of the post's videos. */
    val best: List<Variant> get() = variants.distinctBy { it.clip }
}

/** Twitter's embed endpoint can see the post ID but not the post (protected, deleted, age-restricted). */
class TombstoneException : Exception("tombstone")

/**
 * Looks an X post up through Twitter's public syndication endpoint (the one behind
 * embedded tweets), which returns every MP4 rendition it encoded.
 */
object Extract {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    /**
     * Looks [link] up. Returns null when the post exists but has no video.
     *
     * Twitter's syndication endpoint is tried first. Since mid-December 2026 it answers
     * `403 {"error":"Forbidden."}` to requests that don't come from an embed in a browser,
     * from the phone and the worker alike, so on a refusal (403/429/5xx) or a connection
     * failure the lookup falls back to FxTwitter's public API, which returns the same MP4
     * renditions. If both fail, the syndication error is the one reported.
     *
     * Both requests start together. Measured on 2026-12-21: syndication's 403 takes ~0.8s
     * direct and ~1.3s more through the worker (which X refuses too, so a 403 isn't retried
     * there), while FxTwitter takes anywhere from 1.5s to 16s for a post it hasn't fetched
     * recently (well under 1s once cached). Asking in turn put the syndication attempts in
     * front of that wait for nothing.
     */
    fun lookup(link: String, id: String): Post? {
        val fx = FutureTask { Net.text("$FX_API/2/status/$id") }
        Thread(fx, "fxtwitter-lookup").apply { isDaemon = true }.start()

        val api = "https://cdn.syndication.twimg.com/tweet-result?id=$id&token=${Links.twitterToken(id)}&lang=en"
        val body = try {
            Net.text(api, retry403 = false)
        } catch (e: GoneException) {
            fx.cancel(true)
            throw e
        } catch (e: HttpException) {
            if (e.code != 403 && e.code != 429 && e.code < 500) {
                fx.cancel(true)
                throw e
            }
            return fromFx(fx, link, id, e)
        } catch (e: IOException) {
            return fromFx(fx, link, id, e)
        }
        fx.cancel(true)
        return parseTwitter(body, id, link)
    }

    private fun fromFx(fx: FutureTask<String>, link: String, id: String, original: IOException): Post? {
        val body = try {
            try {
                fx.get()
            } catch (e: ExecutionException) {
                throw e.cause ?: e
            }
        } catch (e: GoneException) {
            throw e
        } catch (e: HttpException) {
            // FxTwitter answers 401 for a protected account's post.
            if (e.code == 401) throw TombstoneException()
            throw original
        } catch (e: IOException) {
            throw original
        }
        return parseFx(body, id, link)
    }

    // -------------------------------------------------------------- FxTwitter

    /** FxTwitter's public API (docs.fxembed.com), used when syndication refuses. */
    const val FX_API = "https://api.fxtwitter.com"

    /**
     * Reads FxTwitter's `/2/status/{id}` response into the same [Post] shape as [parseTwitter].
     * A tombstone (deleted, suspended, private, blocked) throws [TombstoneException].
     */
    fun parseFx(body: String, id: String, link: String): Post? {
        val root = json.parseToJsonElement(body.ifBlank { "null" }) as? JsonObject
            ?: throw IOException("unreadable response")
        // `code` mirrors the upstream status even when the HTTP status is 200.
        val code = (root["code"] as? JsonPrimitive)?.intOrNull ?: 200
        val status = root.obj("status") ?: root.obj("tweet")
        if (code == 404) throw GoneException()
        if (code == 401 || status?.str("type") == "tombstone") throw TombstoneException()
        if (code != 200) throw HttpException(code)
        if (status == null) throw IOException("no status in response")

        val media = status.obj("media")
        val videos = (media?.arr("videos") ?: media?.arr("all"))
            ?.mapNotNull { it as? JsonObject }
            ?.filter { it.str("type") == "video" || it.str("type") == "gif" }
            .orEmpty()

        val dims = Regex("""/(\d+)x(\d+)/""")
        val variants = ranked(videos.flatMapIndexed { clip, v ->
            val isGif = v.str("type") == "gif"
            val formats = v.arr("formats")?.mapNotNull { it as? JsonObject }.orEmpty()
                // MP4 only, and H.264 only when the codec is named: HEVC/AV1 won't open in
                // every phone's player, and the GIF re-encoder expects H.264 input.
                .filter { f ->
                    val container = f.str("container")
                    val codec = f.str("codec")
                    (container == null || container == "mp4") && (codec == null || codec == "h264") &&
                        f.str("url")?.contains(".m3u8") != true
                }
            val fromFormats = formats.mapNotNull { f ->
                val src = f.str("url") ?: return@mapNotNull null
                val d = dims.find(src)
                Variant(
                    src = src,
                    width = f.intAt("width") ?: d?.groupValues?.get(1)?.toInt() ?: 0,
                    height = f.intAt("height") ?: d?.groupValues?.get(2)?.toInt() ?: 0,
                    bitrate = (f["bitrate"] as? JsonPrimitive)?.longOrNull ?: 0,
                    isGif = isGif,
                    clip = clip,
                )
            }
            if (fromFormats.isNotEmpty()) fromFormats else {
                // No usable formats list: the video's own url is FxTwitter's pick of the best MP4.
                val src = v.str("url")?.takeIf { it.contains(".mp4") } ?: return@flatMapIndexed emptyList()
                val d = dims.find(src)
                listOf(Variant(
                    src = src,
                    width = v.intAt("width") ?: d?.groupValues?.get(1)?.toInt() ?: 0,
                    height = v.intAt("height") ?: d?.groupValues?.get(2)?.toInt() ?: 0,
                    isGif = isGif,
                    clip = clip,
                ))
            }
        })
        if (variants.isEmpty()) return null

        val author = status.obj("author")
        val first = videos.firstOrNull()
        val seconds = (first?.get("duration") as? JsonPrimitive)?.doubleOrNull ?: 0.0
        return Post(
            platform = Platform.TWITTER,
            id = id,
            link = link,
            variants = variants,
            poster = first?.str("thumbnail_url") ?: "",
            caption = unescapeHtml(status.str("text") ?: ""),
            name = author?.str("name") ?: "Unknown",
            handle = author?.str("screen_name") ?: "video",
            avatar = author?.str("avatar_url") ?: "",
            durationMs = (seconds * 1000).toLong(),
        )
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
            // The syndication text is HTML-escaped ("&amp;", "&gt;").
            caption = unescapeHtml(data.str("text") ?: ""),
            name = user?.str("name") ?: "Unknown",
            handle = user?.str("screen_name") ?: "video",
            avatar = user?.str("profile_image_url_https") ?: "",
            durationMs = (firstMedia?.obj("video_info")?.get("duration_millis") as? JsonPrimitive)?.longOrNull ?: 0,
        )
    }

    /** MP4 variants from mediaDetails (falling back to data.video), ranked and de-duplicated. */
    fun pickVariants(data: JsonObject): List<Variant> {
        class Raw(val v: JsonObject, val isGif: Boolean, val clip: Int)
        val raw = mutableListOf<Raw>()
        var clips = 0
        data.arr("mediaDetails")?.forEach { m ->
            if (m !is JsonObject) return@forEach
            val type = m.str("type")
            val info = m.obj("video_info")
            if ((type == "video" || type == "animated_gif") && info != null) {
                val clip = clips++
                info.arr("variants")?.forEach { v -> (v as? JsonObject)?.let { raw += Raw(it, type == "animated_gif", clip) } }
            }
        }
        if (raw.isEmpty()) {
            val video = data.obj("video")
            val gif = video?.str("contentType") == "gif"
            video?.arr("variants")?.forEach { v -> (v as? JsonObject)?.let { raw += Raw(it, gif, 0) } }
        }

        val dims = Regex("""/(\d+)x(\d+)/""")
        return ranked(raw.mapNotNull { r ->
            val v = r.v
            val src = v.str("url") ?: v.str("src") ?: return@mapNotNull null
            val kind = v.str("content_type") ?: v.str("type") ?: ""
            if (!kind.contains("mp4")) return@mapNotNull null
            val d = dims.find(src)
            Variant(
                src = src,
                width = d?.groupValues?.get(1)?.toInt() ?: 0,
                height = d?.groupValues?.get(2)?.toInt() ?: 0,
                bitrate = (v["bitrate"] as? JsonPrimitive)?.longOrNull ?: 0,
                isGif = r.isGif,
                clip = r.clip,
            )
        })
    }

    fun unescapeHtml(s: String): String = s
        .replace(Regex("&#(\\d+);")) { m -> m.groupValues[1].toIntOrNull()?.let { String(Character.toChars(it)) } ?: m.value }
        .replace(Regex("&#x([0-9a-fA-F]+);")) { m -> m.groupValues[1].toIntOrNull(16)?.let { String(Character.toChars(it)) } ?: m.value }
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&quot;", "\"")
        .replace(Regex("&#0?39;|&apos;"), "'")
        .replace("&amp;", "&")

    // ------------------------------------------------------------ JSON bits

    private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
    private fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject
    private fun JsonObject.arr(key: String): JsonArray? = this[key] as? JsonArray
    private fun JsonObject.intAt(key: String): Int? = (this[key] as? JsonPrimitive)?.intOrNull?.takeIf { it > 0 }
}

/**
 * A [Post] as a JSON string and back, so the result on screen survives Android killing the
 * process in the background (it goes into the activity's saved state). Null on anything malformed.
 */
object PostState {
    fun encode(p: Post): String = buildJsonObject {
        put("platform", p.platform.key)
        put("id", p.id)
        put("link", p.link)
        put("poster", p.poster)
        put("caption", p.caption)
        put("name", p.name)
        put("handle", p.handle)
        put("avatar", p.avatar)
        put("durationMs", p.durationMs)
        putJsonArray("variants") {
            p.variants.forEach { v ->
                add(buildJsonObject {
                    put("src", v.src)
                    put("width", v.width)
                    put("height", v.height)
                    put("bitrate", v.bitrate)
                    put("isGif", v.isGif)
                    put("clip", v.clip)
                })
            }
        }
    }.toString()

    fun decode(s: String?): Post? = runCatching {
        val o = Json.parseToJsonElement(s ?: return null).jsonObject
        fun str(k: String) = o.getValue(k).jsonPrimitive.content
        Post(
            platform = Platform.fromKey(str("platform")) ?: return null,
            id = str("id"),
            link = str("link"),
            variants = o.getValue("variants").jsonArray.map { e ->
                val v = e.jsonObject
                Variant(
                    src = v.getValue("src").jsonPrimitive.content,
                    width = v.getValue("width").jsonPrimitive.int,
                    height = v.getValue("height").jsonPrimitive.int,
                    bitrate = v.getValue("bitrate").jsonPrimitive.long,
                    isGif = v.getValue("isGif").jsonPrimitive.boolean,
                    // Absent in state saved by 2.0.4 and older.
                    clip = v["clip"]?.jsonPrimitive?.int ?: 0,
                )
            },
            poster = str("poster"),
            caption = str("caption"),
            name = str("name"),
            handle = str("handle"),
            avatar = str("avatar"),
            durationMs = o.getValue("durationMs").jsonPrimitive.long,
        )
    }.getOrNull()
}
