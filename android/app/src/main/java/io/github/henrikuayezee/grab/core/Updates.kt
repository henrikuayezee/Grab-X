package io.github.henrikuayezee.grab.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull

/** A published Grab X release that carries an APK. */
data class Release(
    /** "2.0.3", without the tag's leading "v". */
    val version: String,
    val apkUrl: String,
    /** Bytes, or 0 when GitHub doesn't say. */
    val size: Long,
    /** The release page, for "what's new". */
    val page: String,
)

/**
 * Finds out whether a newer Grab X is on GitHub. The app is sideloaded, so there's no store to
 * do this: it reads the repo's latest release and offers its APK. Only an APK attached to a
 * release of this repo is accepted, and Android's installer then refuses anything that isn't
 * signed with the same key as the installed app, so a release can't swap in someone else's build.
 */
object Updates {

    const val LATEST = "https://api.github.com/repos/henrikuayezee/Grab-X/releases/latest"
    private const val DOWNLOADS = "https://github.com/henrikuayezee/grab-x/releases/download/"

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    /** Reads GitHub's "latest release" answer. Null for a draft, a pre-release, or one with no APK. */
    fun parse(body: String): Release? {
        val r = json.parseToJsonElement(body.ifBlank { "null" }) as? JsonObject ?: return null
        if (r.bool("draft") == true || r.bool("prerelease") == true) return null
        val version = r.str("tag_name")?.trim()?.removePrefix("v")?.takeIf { parts(it) != null } ?: return null
        val apk = (r["assets"] as? JsonArray)
            ?.mapNotNull { it as? JsonObject }
            ?.firstOrNull { a ->
                a.str("name")?.endsWith(".apk", ignoreCase = true) == true &&
                    a.str("browser_download_url")?.lowercase()?.startsWith(DOWNLOADS) == true
            } ?: return null
        return Release(
            version = version,
            apkUrl = apk.str("browser_download_url")!!,
            size = (apk["size"] as? JsonPrimitive)?.longOrNull ?: 0,
            page = r.str("html_url") ?: "https://github.com/henrikuayezee/Grab-X/releases",
        )
    }

    /** True when [remote] is a higher version than [current] ("2.0.10" beats "2.0.9"; "2.1" beats "2.0.9"). */
    fun isNewer(remote: String, current: String): Boolean {
        val a = parts(remote) ?: return false
        val b = parts(current) ?: return true
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrElse(i) { 0 }
            val y = b.getOrElse(i) { 0 }
            if (x != y) return x > y
        }
        return false
    }

    /** "2.0.3" → [2, 0, 3]. Anything after a "-" or "+" (like "-debug") is ignored. Null if it isn't a version. */
    private fun parts(v: String): List<Int>? {
        val core = v.trim().removePrefix("v").substringBefore('-').substringBefore('+')
        if (core.isEmpty()) return null
        return core.split('.').map { it.toIntOrNull() ?: return null }
    }

    private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
    private fun JsonObject.bool(key: String): Boolean? = (this[key] as? JsonPrimitive)?.booleanOrNull
}
