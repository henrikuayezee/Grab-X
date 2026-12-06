package io.github.henrikuayezee.grab.data

import android.webkit.CookieManager
import io.github.henrikuayezee.grab.core.Platform

/**
 * Optional sign-in to the user's own Instagram / Facebook / TikTok account.
 *
 * The user signs in on the platform's own login page in [io.github.henrikuayezee.grab.ui.LoginActivity],
 * a plain WebView with no JavaScript bridge, so Grab never sees the password. What it keeps is
 * the session cookie that page sets, which lives in the WebView's own cookie store inside the
 * app's private storage. It's sent only on direct requests to that platform's post pages, never
 * through the Cloudflare worker.
 *
 * [Disconnect][disconnect] deletes every cookie for the platform's domain.
 */
object Accounts {

    class Site(val platform: Platform, val home: String, val loginUrl: String, val sessionCookie: String, val domains: List<String>)

    val sites = listOf(
        Site(Platform.INSTAGRAM, "https://www.instagram.com/", "https://www.instagram.com/accounts/login/", "sessionid",
            listOf("instagram.com")),
        Site(Platform.FACEBOOK, "https://www.facebook.com/", "https://www.facebook.com/login/", "c_user",
            listOf("facebook.com")),
        Site(Platform.TIKTOK, "https://www.tiktok.com/", "https://www.tiktok.com/login", "sessionid",
            listOf("tiktok.com")),
    )

    fun site(p: Platform): Site? = sites.firstOrNull { it.platform == p }

    private fun cookies(url: String): List<Pair<String, String>> =
        runCatching { CookieManager.getInstance().getCookie(url) }.getOrNull().orEmpty()
            .split(";").map { it.trim() }.filter { "=" in it }
            .map { it.substringBefore("=") to it.substringAfter("=") }

    fun isConnected(p: Platform): Boolean {
        val s = site(p) ?: return false
        return cookies(s.home).any { (k, v) -> k == s.sessionCookie && v.isNotEmpty() }
    }

    /** The Cookie header for that platform's pages, or null when not signed in. */
    fun cookieHeader(p: Platform): String? {
        if (!isConnected(p)) return null
        val s = site(p) ?: return null
        return cookies(s.home).joinToString("; ") { (k, v) -> "$k=$v" }
    }

    /** Expires every cookie the platform's domains set (CookieManager has no per-domain delete). */
    fun disconnect(p: Platform) {
        val s = site(p) ?: return
        val cm = CookieManager.getInstance()
        for (domain in s.domains) {
            for (url in listOf("https://$domain/", "https://www.$domain/", "https://m.$domain/")) {
                for ((name, _) in cookies(url)) {
                    for (d in listOf(".$domain", domain, "www.$domain", "m.$domain")) {
                        cm.setCookie(url, "$name=; Max-Age=0; Path=/; Domain=$d")
                    }
                    cm.setCookie(url, "$name=; Max-Age=0; Path=/")
                }
            }
        }
        cm.flush()
    }
}
