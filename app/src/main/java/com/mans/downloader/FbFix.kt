package com.mans.downloader

import java.net.URL
import java.net.URLDecoder
import java.nio.charset.StandardCharsets

/**
 * فيسبوك بيرفض روابط /share/v/ و story.php للزوار وبيرجع "No video formats found"
 * أو "only available for registered users"، لكن نفس الفيديو بيشتغل من صيغة
 * watch/?v=<id> أو reel/<id>. الكلاس ده بيستخرج الـ id من اللينك أو من الخطأ
 * أو من صفحة HTML، ويجهّز لينكات بديلة ورسايل عربية مفهومة.
 */
object FbFix {

    // ملاحظة مهمة: story_fbid مش رقم فيديو (بيدي Cannot parse data)، فمش بنستخدمه كـ id.
    // رقم الفيديو الحقيقي بيظهر في رسالة خطأ المحرك على شكل: [facebook] 1234567890: ...
    private val ID_PATTERNS = listOf(
        Regex("""\[facebook\]\s*(\d{6,})"""),
        Regex("""[?&]v=(\d{6,})"""),
        Regex("""/reel/(\d{6,})"""),
        Regex("""/videos/(?:[^/]+/)?(\d{6,})"""),
        Regex("""/stories/(\d{6,})""")
    )

    fun isFacebook(url: String): Boolean {
        val h = runCatching { URL(url).host?.lowercase() }.getOrNull() ?: return false
        return h == "facebook.com" || h.endsWith(".facebook.com") ||
            h == "fb.watch" || h.endsWith(".fb.watch") ||
            h == "fb.me" || h.endsWith(".fb.me")
    }

    /** بيجيب رقم الفيديو من اللينك نفسه، أو من بارامتر next= (صفحة لوجن)، أو من رسالة الخطأ. */
    fun videoId(url: String, errorText: String = ""): String? {
        val decoded = runCatching { URLDecoder.decode(url, StandardCharsets.UTF_8.name()) }.getOrDefault(url)
        val nested = Regex("""[?&]next=([^&]+)""").find(url)?.groupValues?.getOrNull(1)
        val decodedNext = nested?.let { raw ->
            runCatching {
                val once = URLDecoder.decode(raw, StandardCharsets.UTF_8.name())
                URLDecoder.decode(once, StandardCharsets.UTF_8.name())
            }.getOrDefault(raw)
        }.orEmpty()
        for (text in listOf(decodedNext, decoded, url, errorText)) {
            if (text.isBlank()) continue
            for (p in ID_PATTERNS) p.find(text)?.groupValues?.getOrNull(1)?.let { return it }
        }
        return null
    }

    /** استخراج رقم الفيديو من HTML الصفحة (og:url أو canonical أو video_id). */
    fun videoIdFromHtml(html: String): String? {
        if (html.isBlank()) return null
        val patterns = listOf(
            Regex("""property=["']og:url["']\s+content=["']([^"']+)["']""", RegexOption.IGNORE_CASE),
            Regex("""content=["']([^"']+)["']\s+property=["']og:url["']""", RegexOption.IGNORE_CASE),
            Regex("""rel=["']canonical["']\s+href=["']([^"']+)["']""", RegexOption.IGNORE_CASE),
            Regex("""href=["']([^"']+)["']\s+rel=["']canonical["']""", RegexOption.IGNORE_CASE),
            Regex(""""video_id"\s*:\s*"(\d{6,})""""),
            Regex(""""story_fbid"\s*:\s*"(\d{6,})"""")
        )
        for (p in patterns) {
            val m = p.find(html)?.groupValues?.getOrNull(1) ?: continue
            videoId(m)?.let { return it }
            if (m.matches(Regex("""\d{6,}"""))) return m
        }
        return null
    }

    /** لينكات بديلة بترتيب الأولوية. */
    fun alternates(url: String, errorText: String = ""): List<String> {
        if (!isFacebook(url) && !errorText.lowercase().contains("facebook")) return emptyList()
        val id = videoId(url, errorText)
        if (id == null) {
            if (url.contains("/share/")) {
                val alt = url.replace("://www.facebook.com", "://m.facebook.com")
                    .replace("://facebook.com", "://m.facebook.com")
                if (alt != url) return listOf(alt)
            }
            return emptyList()
        }
        val list = linkedSetOf(
            "https://www.facebook.com/watch/?v=$id",
            "https://www.facebook.com/reel/$id",
            "https://web.facebook.com/watch/?v=$id"
        )
        list.remove(url)
        return list.toList()
    }

    /** هل الخطأ معناه إن الفيديو محتاج تسجيل دخول/كوكيز؟ */
    fun requiresCookies(errorText: String): Boolean {
        val low = errorText.lowercase()
        return low.contains("only available for registered users") ||
            low.contains("you must log in") || low.contains("login_required") ||
            low.contains("log in to continue") || low.contains("this content isn't available right now") ||
            low.contains("private video") || low.contains("this video is private") ||
            low.contains("cookies are required") || low.contains("please sign in") ||
            (low.contains("no video formats found") && low.contains("facebook")) ||
            (low.contains("cannot parse data") && low.contains("facebook"))
    }

    /** رسالة عربية مفهومة بدل خطأ المحرك الإنجليزي. */
    fun arabicHint(errorText: String, sourceUrl: String = ""): String? {
        val low = errorText.lowercase()
        val isFb = isFacebook(sourceUrl) || low.contains("facebook") || low.contains("[fb]")
        if (!isFb) return null
        return when {
            low.contains("cannot parse data") ->
                "فيسبوك رجّع صفحة مش قابلة للقراءة. جرّب تحديث المحرك أو افتح الفيديو في المتصفح وانسخ رابط watch?v= مباشرة."
            low.contains("this content isn't available right now") || low.contains("private") ->
                "الفيديو خاص أو جوه جروب/أكونت مقفول. لازم تضيف «كوكيز فيسبوك» من الإعدادات عشان يقدر يحمّله."
            requiresCookies(errorText) ->
                "فيسبوك طالب تسجيل دخول للفيديو ده. زوّد «كوكيز فيسبوك» من الإعدادات (فيه شرح خطوة بخطوة) وجرّب تاني."
            low.contains("unsupported url") || low.contains("_fb_noscript") ->
                "فيسبوك مش بيدّي اللينك ده للزوار — غالبًا الفيديو خاص أو جوه جروب/بروفايل مقفول. جرّب تفتحه في المتصفح؛ لو اتفتح، انسخ لينك الفيديو من صفحته. ولو مش بيتفتح غير وانت مسجّل، محتاج تضيف كوكيز فيسبوك من الإعدادات."
            low.contains("login") || low.contains("sign in") ->
                "فيسبوك حوّل اللينك لصفحة تسجيل دخول. افتح اللينك في المتصفح وانسخ لينك الفيديو المباشر، أو زوّد كوكيز من الإعدادات."
            else -> null
        }
    }
}
