package com.mans.downloader

import java.net.URL

/**
 * فيسبوك بيرفض روابط /share/v/ و story.php للزوار وبيرجع "No video formats found"
 * أو "only available for registered users"، لكن نفس الفيديو بيشتغل من صيغة
 * watch/?v=<id> أو reel/<id>. الكلاس ده بيستخرج الـ id ويجهّز لينكات بديلة.
 */
object FbFix {

    fun isFacebook(url: String): Boolean {
        val h = runCatching { URL(url).host?.lowercase() }.getOrNull() ?: return false
        return h == "facebook.com" || h.endsWith(".facebook.com") || h == "fb.watch" || h == "fb.me"
    }

    /** بيجيب رقم الفيديو من اللينك نفسه أو من رسالة خطأ المحرك. */
    fun videoId(url: String, errorText: String = ""): String? {
        Regex("""[?&]v=(\d{6,})""").find(url)?.groupValues?.getOrNull(1)?.let { return it }
        Regex("""/reel/(\d{6,})""").find(url)?.groupValues?.getOrNull(1)?.let { return it }
        Regex("""/videos/(?:[^/]+/)?(\d{6,})""").find(url)?.groupValues?.getOrNull(1)?.let { return it }
        Regex("""\[facebook\]\s*(\d{6,})""").find(errorText)?.groupValues?.getOrNull(1)?.let { return it }
        return null
    }

    /** لينكات بديلة نجربها لو اللينك الأصلي فشل. */
    fun alternates(url: String, errorText: String = ""): List<String> {
        if (!isFacebook(url)) return emptyList()
        val id = videoId(url, errorText) ?: return emptyList()
        val list = mutableListOf<String>()
        if (!url.contains("watch/?v=$id")) list.add("https://www.facebook.com/watch/?v=$id")
        if (!url.contains("/reel/$id")) list.add("https://www.facebook.com/reel/$id")
        return list
    }

    /** رسالة عربية مفهومة بدل خطأ المحرك الإنجليزي. */
    fun arabicHint(errorText: String): String? {
        val low = errorText.lowercase()
        return when {
            low.contains("only available for registered users") || low.contains("no video formats found") ->
                "فيسبوك مش بيدّي صيغة الفيديو للزوار. زوّد كوكيز فيسبوك من الإعدادات (فيه شرح خطوة بخطوة) وجرّب تاني."
            low.contains("login") || low.contains("sign in") ->
                "فيسبوك حوّل اللينك لصفحة تسجيل دخول. افتح اللينك في المتصفح وانسخ لينك الفيديو من صفحته، أو زوّد كوكيز من الإعدادات."
            else -> null
        }
    }
}
