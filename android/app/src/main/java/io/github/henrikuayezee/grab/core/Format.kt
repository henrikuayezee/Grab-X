package io.github.henrikuayezee.grab.core

import java.util.Locale

/**
 * "20 KB", "3.4 MB", or "120 MB" once it's that big. Empty for 0. Like bytes() in
 * index.html, except under 1 MB, where that prints "0.0 MB" for a 20 KB GIF.
 */
fun formatBytes(n: Long): String {
    if (n <= 0) return ""
    if (n < 1_048_576) return "${maxOf(1, Math.round(n / 1024.0))} KB"
    val mb = n / 1_048_576.0
    return if (mb >= 100) "${Math.round(mb)} MB" else String.format(Locale.US, "%.1f MB", mb)
}

/** "0:24", "3:07", "1:02:45". Empty for 0. */
fun formatDuration(ms: Long): String {
    if (ms <= 0) return ""
    val s = (ms + 500) / 1000
    val h = s / 3600
    val m = (s % 3600) / 60
    val sec = s % 60
    return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, sec) else String.format(Locale.US, "%d:%02d", m, sec)
}
