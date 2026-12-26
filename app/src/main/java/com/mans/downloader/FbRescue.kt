package com.mans.downloader

import android.content.Context
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * محاولة الإنقاذ الأخيرة لفيسبوك: لو المحرك فشل في كل المحاولات، بنقرا كود الصفحة
 * نفسها ونستخرج رابط MP4 مباشر (browser_native_hd_url / playable_url) وننزّله.
 * الجودة ممكن تكون أقل من اللي كان متاح، وممكن الملف يطلع من غير صوت — بنقول للمستخدم.
 */
object FbRescue {

    private const val UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"

    fun extractPlayableUrl(html: String): String? {
        if (html.isBlank()) return null
        val keys = listOf("browser_native_hd_url", "browser_native_sd_url", "playable_url_hd", "playable_url")
        for (k in keys) {
            val re = Regex("\"" + Regex.escape(k) + "\"\\s*:\\s*\"([^\"]+)\"")
            val raw = re.find(html)?.groupValues?.getOrNull(1) ?: continue
            val url = unescape(raw)
            if (url.startsWith("http")) return url
        }
        return null
    }

    fun unescape(raw: String): String = raw
        .replace("\\/", "/")
        .replace("\\u0025", "%")
        .replace("\\u0026", "&")
        .replace("\\u003D", "=")
        .replace("\\u003d", "=")
        .replace("\\u002F", "/")
        .replace("&amp;", "&")

    fun fetchHtml(url: String, cookieHeader: String?): String? {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 15000
                readTimeout = 20000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", UA)
                setRequestProperty("Accept-Language", "en-US,en;q=0.9")
                if (!cookieHeader.isNullOrBlank()) setRequestProperty("Cookie", cookieHeader)
            }
            if (conn.responseCode !in 200..299) return null
            val sb = StringBuilder()
            conn.inputStream.bufferedReader().use { r ->
                val buf = CharArray(8192)
                while (sb.length < 2_000_000) {
                    val n = r.read(buf)
                    if (n <= 0) break
                    sb.appendRange(buf, 0, n)
                }
            }
            sb.toString()
        } catch (t: Throwable) {
            Diag.add("rescue: فشل قراءة الصفحة — ${t.javaClass.simpleName}")
            null
        } finally {
            runCatching { conn?.disconnect() }
        }
    }

    fun download(url: String, dest: File, cookieHeader: String?, referer: String): Boolean {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 15000
                readTimeout = 60000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", UA)
                setRequestProperty("Referer", referer)
                if (!cookieHeader.isNullOrBlank()) setRequestProperty("Cookie", cookieHeader)
            }
            if (conn.responseCode !in 200..299) return false
            val total = conn.contentLengthLong
            conn.inputStream.use { input ->
                dest.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    var done = 0L
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        out.write(buf, 0, n)
                        done += n
                        if (total > 0) {
                            // تقدّم تقريبي عشان المستخدم يشوف إن فيه حركة
                            ProgressLineParser.updateRescueProgress(done, total)
                        }
                    }
                }
            }
            dest.exists() && dest.length() > 50_000
        } catch (t: Throwable) {
            Diag.add("rescue: فشل تنزيل الستريم — ${t.javaClass.simpleName}")
            false
        } finally {
            runCatching { conn?.disconnect() }
        }
    }

    /** هل الملف فيه صوت؟ بنستخدم ميتاداتا أندرويد نفسها. */
    fun hasAudio(file: File): Boolean = runCatching {
        val r = android.media.MediaMetadataRetriever()
        r.setDataSource(file.absolutePath)
        val has = r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO)
        r.release()
        has == "yes"
    }.getOrDefault(false)

    /** المحاولة كاملة: صفحة → رابط → ملف. بترجع الملف أو null. */
    fun tryRescue(context: Context, pageUrl: String, dest: File): File? {
        val host = runCatching { URL(pageUrl).host }.getOrNull() ?: "www.facebook.com"
        val cookie = Cookies.headerForHost(AppSettings.cookiesText, host)
        val html = fetchHtml(pageUrl, cookie) ?: return null
        val stream = extractPlayableUrl(html) ?: run {
            Diag.add("rescue: مفيش رابط MP4 في الصفحة (غالبًا محتاج كوكيز)")
            return null
        }
        Diag.add("rescue: لقيت رابط مباشر — بجرّب أنزّله")
        if (!download(stream, dest, cookie, "https://$host/")) return null
        return dest
    }
}
