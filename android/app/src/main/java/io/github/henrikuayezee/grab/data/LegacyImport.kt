package io.github.henrikuayezee.grab.data

import android.annotation.SuppressLint
import android.content.Context
import android.util.Base64
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import io.github.henrikuayezee.grab.core.Platform
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import java.io.File
import kotlin.coroutines.resume

/**
 * Brings history and the theme choice across from Grab 1.x.
 *
 * 1.x was a WebView page served from https://appassets.androidplatform.net and kept
 * both in that origin's localStorage. Updating the app keeps the WebView's data
 * directory, so a hidden WebView opened on the same origin can still read it. Runs
 * once; fresh installs (no WebView data at all) skip it without creating a WebView.
 */
object LegacyImport {

    private const val ORIGIN = "https://appassets.androidplatform.net/"

    suspend fun runOnce(context: Context, settings: Settings, db: GrabDatabase) {
        if (settings.legacyImported()) return
        if (!File(context.applicationInfo.dataDir, "app_webview").exists()) {
            settings.markLegacyImported()
            return
        }
        val raw = withTimeoutOrNull(10_000) { readLocalStorage(context) }
        if (raw != null) {
            val parsed = runCatching { Json.parseToJsonElement(raw) as? JsonObject }.getOrNull()
            (parsed?.get("t") as? JsonPrimitive)?.contentOrNull?.let {
                when (it) {
                    "dark" -> settings.setTheme(ThemeChoice.DARK)
                    "light" -> settings.setTheme(ThemeChoice.LIGHT)
                }
            }
            (parsed?.get("h") as? JsonPrimitive)?.contentOrNull?.let { history ->
                val entries = runCatching { parseHistory(history) }.getOrDefault(emptyList())
                if (entries.isNotEmpty()) db.history().putAll(entries)
            }
        }
        // A failed read isn't retried: it would only fail the same way on every launch.
        settings.markLegacyImported()
    }

    private fun parseHistory(json: String): List<HistoryEntry> {
        val list = Json.parseToJsonElement(json) as? JsonArray ?: return emptyList()
        return list.mapNotNull { e ->
            if (e !is JsonObject) return@mapNotNull null
            fun s(k: String) = (e[k] as? JsonPrimitive)?.contentOrNull
            val key = s("key") ?: return@mapNotNull null
            val platform = Platform.fromKey(s("platform")) ?: return@mapNotNull null
            HistoryEntry(
                key = key,
                url = s("url") ?: return@mapNotNull null,
                platform = platform.key,
                name = s("name") ?: platform.label,
                handle = s("handle").orEmpty(),
                savedAt = (e["at"] as? JsonPrimitive)?.longOrNull ?: 0L,
                mediaUri = null,
                sizeBytes = 0,
                thumb = s("thumb")?.let(::decodeThumb),
            )
        }
    }

    private fun decodeThumb(dataUrl: String): ByteArray? {
        val prefix = "data:image/jpeg;base64,"
        if (!dataUrl.startsWith(prefix)) return null
        return runCatching { Base64.decode(dataUrl.substring(prefix.length), Base64.DEFAULT) }.getOrNull()
    }

    @SuppressLint("SetJavaScriptEnabled")
    private suspend fun readLocalStorage(context: Context): String? = suspendCancellableCoroutine { cont ->
        val web = WebView(context)
        web.settings.javaScriptEnabled = true
        web.settings.domStorageEnabled = true
        web.webViewClient = object : WebViewClient() {
            // Answer every request locally: nothing leaves the phone, the page only needs the origin.
            override fun shouldInterceptRequest(view: WebView, req: WebResourceRequest): WebResourceResponse =
                WebResourceResponse("text/html", "utf-8", "<!doctype html><title>import</title>".byteInputStream())

            override fun onPageFinished(view: WebView, url: String) {
                view.evaluateJavascript(
                    "JSON.stringify({h:localStorage.getItem('history'),t:localStorage.getItem('theme')})"
                ) { result ->
                    web.destroy()
                    // evaluateJavascript hands back the value JSON-encoded, i.e. a quoted string.
                    val decoded = runCatching { (Json.parseToJsonElement(result) as? JsonPrimitive)?.contentOrNull }
                        .getOrNull()
                    if (cont.isActive) cont.resume(decoded)
                }
            }
        }
        cont.invokeOnCancellation { web.post { web.destroy() } }
        web.loadUrl(ORIGIN + "assets/www/import.html")
    }
}
