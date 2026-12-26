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

    // نطاقات اختصار/مشاركة فقط. لا نرسل روابط Instagram/X العادية إلى GET
    // يدويًا؛ yt-dlp يتعامل معها مباشرة، وطلب صفحة HTML قد يرجع صفحة دخول/حظر.
    private val shortHosts = listOf(
        "fb.watch", "fb.me", "instagr.am", "t.co",
        "vm.tiktok.com", "vt.tiktok.com",
        "youtu.be", "bit.ly", "tinyurl.com", "goo.gl", "is.gd", "cutt.ly", "shorturl.at"
    )

    fun hostOf(url: String): String? = runCatching { URL(url).host?.lowercase() }.getOrNull()

    fun needsResolve(url: String): Boolean {
        val host = hostOf(url) ?: return false
        // روابط فيسبوك الطويلة لا تحتاج تحويلًا إلا صيغ المشاركة المختصرة.
        if (host == "facebook.com" || host.endsWith(".facebook.com")) {
            return url.contains("/share/") || url.contains("share.php")
        }
        // الروابط القصيرة فقط. لا نلمس instagram.com / x.com / twitter.com العادية.
        return shortHosts.any { host == it || host.endsWith(".$it") }
    }

    /** نتأكد إن اللينك http/https ومش عنوان محلي أو شبكة داخلية قبل ما نعمل GET عليه. */
    private fun isSafeTarget(u: String): Boolean {
        val url = runCatching { URL(u) }.getOrNull() ?: return false
        if (url.protocol != "http" && url.protocol != "https") return false
        val h = url.host?.lowercase() ?: return false
        if (h == "localhost" || h.endsWith(".local") || h.startsWith("[")) return false
        if (h.matches(Regex("^(0|10|127|169\\.254)\\..*"))) return false
        if (h.matches(Regex("^192\\.168\\..*"))) return false
        if (h.matches(Regex("^172\\.(1[6-9]|2[0-9]|3[01])\\..*"))) return false
        return true
    }

    /** يتبع الـredirect (لحد ٦ خطوات) ويرجع اللينك النهائي، أو الأصلي لو فشل. */
    fun resolve(url: String): String {
        if (!needsResolve(url)) return url
        var current = url
        var hops = 0
        if (!isSafeTarget(url)) {
            Diag.add("resolve: اللينك مش http/https أو بيشاور على عنوان محلي — هستخدمه زي ما هو")
            return url
        }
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
                    // فيسبوك بيحوّل روابط /share/ لصفحة تسجيل دخول للزوار؛ ساعتها نرجّع اللينك الأصلي للمحرك
                    if (next.contains("/login/") && hostOf(current)?.contains("facebook") == true) {
                        FbFix.videoId(next)?.let { id ->
                            val canon = "https://www.facebook.com/watch/?v=$id"
                            Diag.add("resolve: رقم الفيديو $id من صفحة اللوجن — هستخدم $canon")
                            return canon
                        }
                        Diag.add("resolve: فيسبوك طلب تسجيل دخول — هرجع اللينك الأصلي للمحرك")
                        return url
                    }
                    if (!isSafeTarget(next)) {
                        Diag.add("resolve: التحويل راح لعنوان غير مسموح — هستخدم اللينك الأصلي")
                        return url
                    }
                    Diag.add("resolve: $code → $next")
                    current = next
                    hops++
                    continue
                }
                // فيسبوك ممكن يرجّع 200 صفحة عادية فيها og:url؛ بنقرا جزء منها ونستخرج رقم الفيديو
                if (code in 200..299 && FbFix.isFacebook(current)) {
                    val snippet = runCatching {
                        val buf = StringBuilder()
                        conn.inputStream.bufferedReader().use { r ->
                            val c = CharArray(8192)
                            while (buf.length < 65536) {
                                val n = r.read(c)
                                if (n <= 0) break
                                buf.appendRange(c, 0, n)
                            }
                        }
                        buf.toString()
                    }.getOrDefault("")
                    FbFix.videoIdFromHtml(snippet)?.let { id ->
                        val canon = "https://www.facebook.com/watch/?v=$id"
                        Diag.add("resolve: لقيت رقم الفيديو $id في الصفحة — هستخدم $canon")
                        return canon
                    }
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
