package io.github.henrikuayezee.grab.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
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
)

/** A looked-up post. */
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
 * Looks an X post up through Twitter's public syndication endpoint (the one behind
 * embedded tweets), which returns every MP4 rendition it encoded.
 */
object Extract {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    /** Looks [link] up. Returns null when the post exists but has no video. */
    fun lookup(link: String, id: String): Post? {
        val api = "https://cdn.syndication.twimg.com/tweet-result?id=$id&token=${Links.twitterToken(id)}&lang=en"
        return parseTwitter(Net.text(api), id, link)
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
