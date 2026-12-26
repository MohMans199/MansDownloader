package com.mans.downloader

/**
 * كوكيز yt-dlp لازم تكون بصيغة Netscape (ملف cookies.txt).
 * المستخدم ممكن يلصق الملف زي ما هو، أو يلصق هيدر المتصفح (name=value; name2=value2)،
 * أو JSON من إضافة. بنحوّل أي شكل لصيغة Netscape صحيحة عشان الطلب يشتغل.
 */
object Cookies {

    private const val HEADER = "# Netscape HTTP Cookie File"

    fun normalize(raw: String, host: String = "facebook.com"): String? {
        val text = raw.trim()
        if (text.isEmpty()) return null
        if (text.contains("Netscape HTTP Cookie File") || looksLikeNetscape(text)) return ensureHeader(text)
        headerStyle(text, host)?.let { return it }
        jsonStyle(text, host)?.let { return it }
        return null
    }

    private fun ensureHeader(text: String): String =
        if (text.startsWith("#")) text else HEADER + "\n" + text

    private fun looksLikeNetscape(text: String): Boolean {
        val first = text.lineSequence().firstOrNull { it.isNotBlank() && !it.startsWith("#") } ?: return false
        return first.split('\t').size >= 7
    }

    private fun headerStyle(text: String, host: String): String? {
        if (!text.contains('=')) return null
        if (text.startsWith("{") || text.startsWith("[")) return null
        val pairs = text.split(';', '\n').map { it.trim() }.filter { it.contains('=') && !it.startsWith("#") }
        if (pairs.isEmpty()) return null
        val domain = "." + baseDomain(host)
        val exp = System.currentTimeMillis() / 1000 + 60L * 60 * 24 * 30
        val sb = StringBuilder(HEADER).append('\n')
        for (p in pairs) {
            val name = p.substringBefore('=').trim()
            val value = p.substringAfter('=').trim()
            if (name.isEmpty() || value.isEmpty()) continue
            sb.append(domain).append('\t').append("TRUE").append('\t').append('/').append('\t')
                .append("FALSE").append('\t').append(exp).append('\t').append(name).append('\t').append(value).append('\n')
        }
        return sb.toString()
    }

    private fun jsonStyle(text: String, host: String): String? {
        if (!text.startsWith("{") && !text.startsWith("[")) return null
        val domain = "." + baseDomain(host)
        val exp = System.currentTimeMillis() / 1000 + 60L * 60 * 24 * 30
        val sb = StringBuilder(HEADER).append('\n')
        val pairs = Regex(""""name"\s*:\s*"([^"]+)"\s*,\s*"value"\s*:\s*"([^"]*)"""").findAll(text)
            .map { it.groupValues[1] to it.groupValues[2] }.toList()
            .ifEmpty {
                Regex(""""([A-Za-z0-9_\-]+)"\s*:\s*"([^"]*)"""").findAll(text)
                    .map { it.groupValues[1] to it.groupValues[2] }
                    .filter { it.first !in setOf("domain", "path", "expirationDate", "hostOnly", "httpOnly", "secure", "sameSite", "storeId", "id") }
                    .toList()
            }
        if (pairs.isEmpty()) return null
        for ((n, v) in pairs) {
            sb.append(domain).append('\t').append("TRUE").append('\t').append('/').append('\t')
                .append("FALSE").append('\t').append(exp).append('\t').append(n).append('\t').append(v).append('\n')
        }
        return sb.toString()
    }

    private fun baseDomain(host: String): String {
        val parts = host.lowercase().removePrefix("www.").removePrefix("m.").split('.')
        return if (parts.size >= 2) parts.takeLast(2).joinToString(".") else host.lowercase()
    }

    fun looksValid(raw: String): Boolean = normalize(raw) != null

    /** هيدر Cookie جاهز للمشغل: "name=value; name2=value2" من أي شكل كوكيز محفوظ. */
    fun headerForHost(raw: String, host: String): String? {
        val norm = normalize(raw, host) ?: return null
        val base = baseDomain(host)
        val pairs = norm.lineSequence()
            .filter { it.isNotBlank() && !it.startsWith("#") }
            .map { it.split('\t') }
            .filter { it.size >= 7 }
            .filter { it[0].removePrefix(".").endsWith(base, ignoreCase = true) }
            .map { it[5] + "=" + it[6] }
            .toList()
        return if (pairs.isEmpty()) null else pairs.joinToString("; ")
    }
}
