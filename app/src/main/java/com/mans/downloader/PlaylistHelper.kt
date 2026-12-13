package com.mans.downloader

import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest

/** يسحب عناصر قائمة تشغيل (اسم + رابط) عشان المستخدم يختار منها. */
object PlaylistHelper {

    data class Entry(val title: String, val url: String)

    fun hasPlaylistParam(url: String): Boolean =
        url.contains("list=") || url.contains("/playlist")

    /** لازم تتنادى من ثريد خلفي. */
    fun list(url: String): List<Entry> {
        val req = YoutubeDLRequest(url)
        req.addOption("--flat-playlist")
        req.addOption("--no-warnings")
        req.addOption("--ignore-errors")
        req.addOption("--print", "%(title)s\t%(webpage_url)s")
        val out = YoutubeDL.getInstance().execute(req).out ?: ""
        val entries = mutableListOf<Entry>()
        out.lines().forEach { line ->
            val t = line.trim()
            if (t.isEmpty()) return@forEach
            val parts = t.split("\t")
            if (parts.size >= 2) {
                val title = parts[0].trim().ifBlank { "فيديو" }
                val link = parts[1].trim()
                if (link.startsWith("http")) entries.add(Entry(title, link))
            }
        }
        Diag.add("playlist: ${entries.size} عنصر في $url")
        return entries
    }
}
