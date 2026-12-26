package com.mans.downloader

import com.yausername.youtubedl_android.mapper.VideoFormat

/**
 * يبني قوائم النوع/الجودة/الصيغة من الصيغ اللي المحرك رجّعها فعلًا لرابط معيّن.
 * مفيش أي قايمة ثابتة: كل اللي بيتعرض موجود فعلًا في الفيديو ده.
 */
class FormatPicker(formats: List<VideoFormat>, private val ffmpegReady: Boolean) {

    data class Quality(val key: String, val label: String)
    data class Choice(val formatId: String, val ext: String, val audioOnly: Boolean, val label: String)

    private val videos = formats.filter { (it.vcodec ?: "none") != "none" && !it.formatId.isNullOrBlank() }
        .filter { (it.acodec ?: "none") != "none" || ffmpegReady }
        .sortedWith(compareByDescending<VideoFormat> { it.height }.thenByDescending { it.fileSize })

    private val audios = formats.filter { (it.vcodec ?: "none") == "none" && it.abr > 0 && !it.formatId.isNullOrBlank() }
        .sortedBy { it.abr }

    private val videoQualities: List<Quality>
    private val audioQualities: List<Quality>
    private val videoMap = HashMap<Pair<String, String>, VideoFormat>()
    private val audioMap = HashMap<Pair<String, String>, VideoFormat>()

    init {
        val vq = LinkedHashMap<String, Quality>()
        vq[AUTO] = Quality(AUTO, "أفضل جودة متاحة")
        for (f in videos) {
            val key = videoKey(f)
            vq.putIfAbsent(key, Quality(key, videoLabel(f)))
            val ext = (f.ext ?: "mp4").lowercase()
            val pair = key to ext
            val old = videoMap[pair]
            if (old == null || f.fileSize > old.fileSize) videoMap[pair] = f
        }
        videoQualities = vq.values.toList()

        val aq = LinkedHashMap<String, Quality>()
        for (f in audios) {
            val key = "abr_" + f.abr
            aq.putIfAbsent(key, Quality(key, "صوت " + f.abr + "k"))
            val ext = (f.ext ?: "m4a").lowercase()
            val pair = key to ext
            val old = audioMap[pair]
            if (old == null || f.abr > old.abr) audioMap[pair] = f
        }
        if (ffmpegReady) {
            aq.putIfAbsent(MP3, Quality(MP3, "MP3 (بعد التحويل)"))
        }
        audioQualities = aq.values.toList()
    }

    private fun videoKey(f: VideoFormat): String =
        if (f.height > 0) "h" + f.height else "f" + (f.formatId ?: "x")

    private fun videoLabel(f: VideoFormat): String {
        val h = f.height
        val name = if (h > 0) h.toString() + "p" else (f.formatNote?.takeIf { it.isNotBlank() } ?: "جودة غير معروفة")
        val audio = if ((f.acodec ?: "none") == "none") " • بدون صوت" else ""
        val size = if (f.fileSize > 0) " • " + Util.humanSize(f.fileSize) else ""
        return name + audio + size
    }

    fun qualities(kindIndex: Int): List<Quality> = if (kindIndex == 0) videoQualities else audioQualities

    fun extensions(kindIndex: Int, qualityKey: String): List<String> {
        if (kindIndex == 0) {
            if (qualityKey == AUTO) {
                val set = LinkedHashSet<String>()
                videos.forEach { set.add((it.ext ?: "mp4").lowercase()) }
                if (set.isEmpty()) set.add("mp4")
                return set.toList()
            }
            val set = LinkedHashSet<String>()
            videos.filter { videoKey(it) == qualityKey }.forEach { set.add((it.ext ?: "mp4").lowercase()) }
            return if (set.isEmpty()) listOf("mp4") else set.toList()
        }
        if (qualityKey == MP3) return listOf("mp3")
        val set = LinkedHashSet<String>()
        audios.filter { "abr_" + it.abr == qualityKey }.forEach { set.add((it.ext ?: "m4a").lowercase()) }
        return if (set.isEmpty()) listOf("m4a") else set.toList()
    }

    fun resolve(kindIndex: Int, qualityKey: String, ext: String): Choice {
        val cleanExt = ext.lowercase()
        if (kindIndex == 1) {
            if (qualityKey == MP3) return Choice("bestaudio/best", "mp3", true, "MP3")
            val f = audioMap[qualityKey to cleanExt]
                ?: audioMap.entries.firstOrNull { it.key.first == qualityKey }?.value
            return if (f == null) Choice("bestaudio/best", "m4a", true, "أفضل صوت")
            else Choice(f.formatId ?: "bestaudio/best", cleanExt, true, "صوت " + f.abr + "k")
        }
        if (qualityKey == AUTO) {
            val sel = if (cleanExt == "mp4" && ffmpegReady)
                "bv*[ext=mp4][vcodec^=avc1]+ba[ext=m4a]/bv*[ext=mp4]+ba[ext=m4a]/b[ext=mp4]/b"
            else if (ffmpegReady) "bv*+ba/b" else "b"
            return Choice(sel, cleanExt, false, "أفضل جودة")
        }
        val f = videoMap[qualityKey to cleanExt]
            ?: videoMap.entries.firstOrNull { it.key.first == qualityKey }?.value
            ?: return Choice(if (ffmpegReady) "bv*+ba/b" else "b", cleanExt, false, "أفضل جودة")
        val hasAudio = (f.acodec ?: "none") != "none"
        val id = (f.formatId ?: "") + if (!hasAudio && ffmpegReady) "+bestaudio" else ""
        return Choice(id, cleanExt, false, videoLabel(f))
    }

    companion object {
        const val AUTO = "__auto__"
        const val MP3 = "__mp3__"
    }
}
