package com.mans.downloader

import java.net.HttpURLConnection
import java.net.URL

/**
 * بيحوّل لينكات المشاركة المختصرة (فيسبوك share/ و fb.watch و غيرها) للينك النهائي
 * قبل ما تروح للمحرك، لأن yt-dlp بيرفض اللينك المختصر بـ "No video formats found".
 */
object UrlResolver {

    private const val USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"

    private val shortHosts = listOf(
        "fb.watch", "fb.me", "facebook.com", "m.facebook.com", "web.facebook.com",
        "instagram.com", "instagr.am",
        "t.co", "twitter.com", "x.com",
        "vm.tiktok.com", "vt.tiktok.com",
        "bit.ly", "tinyurl.com", "goo.gl", "is.gd", "cutt.ly", "shorturl.at"
    )

    fun hostOf(url: String): String? = runCatching { URL(url).host?.lowercase() }.getOrNull()

    fun needsResolve(url: String): Boolean {
        val host = hostOf(url) ?: return false
        val known = shortHosts.any { host == it || host.endsWith(".$it") }
        if (!known) return false
        // فيسبوك: أي لينك share/ أو fb.watch محتاج تحويل؛ لينك reel/watch المباشر مش محتاج
        if (host.startsWith("fb.") || host.contains("facebook")) {
            return url.contains("/share/") || url.contains("share.php") || url.contains("fb.watch")
        }
        return true
    }

    /** يتبع الـredirect (لحد ٦ خطوات) ويرجع اللينك النهائي، أو الأصلي لو فشل. */
    fun resolve(url: String): String {
        if (!needsResolve(url)) return url
        var current = url
        var hops = 0
        while (hops < 6) {
            var conn: HttpURLConnection? = null
            try {
                conn = (URL(current).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 12000
                    readTimeout = 12000
                    instanceFollowRedirects = false
                    requestMethod = "GET"
                    setRequestProperty("User-Agent", USER_AGENT)
                    setRequestProperty("Accept-Language", "en-US,en;q=0.9")
                }
                val code = conn.responseCode
                val location = conn.getHeaderField("Location")
                if (code in 300..399 && !location.isNullOrBlank()) {
                    val next = if (location.startsWith("http")) location else URL(URL(current), location).toString()
                    Diag.add("resolve: $code → $next")
                    current = next
                    hops++
                    continue
                }
                Diag.add("resolve: استقر على $current (HTTP $code)")
                return current
            } catch (t: Throwable) {
                Diag.add("resolve: فشل التحويل (${t.javaClass.simpleName}: ${t.message}) — هستخدم اللينك الأصلي")
                return url
            } finally {
                runCatching { conn?.disconnect() }
            }
        }
        return current
    }
}
