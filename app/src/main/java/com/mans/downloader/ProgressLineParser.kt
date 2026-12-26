package com.mans.downloader

import java.util.Locale
import kotlin.math.roundToLong

/** يقرأ سطر تقدّم yt-dlp ويطلّع منه الحجم الكلي والسرعة. */
object ProgressLineParser {
    private val lineRegex = Regex("""\[download]\s+([\d.]+)%\s+of\s+~?\s*([\d.]+\s*[KMGTkmgt]?i?B)(?:\s+at\s+([^\s]+))?""")
    private val sizeRegex = Regex("""([\d.]+)\s*([KMGTkmgt]?i?B)""")

    fun parseSizeToBytes(raw: String?): Long {
        if (raw.isNullOrBlank()) return -1L
        val m = sizeRegex.find(raw.trim()) ?: return -1L
        val value = m.groupValues[1].toDoubleOrNull() ?: return -1L
        val mult = when (m.groupValues[2].lowercase(Locale.US)) {
            "b" -> 1.0
            "kb" -> 1_000.0
            "kib" -> 1_024.0
            "mb" -> 1_000_000.0
            "mib" -> 1_024.0 * 1_024.0
            "gb" -> 1_000_000_000.0
            "gib" -> 1_024.0 * 1_024.0 * 1_024.0
            "tb" -> 1_000_000_000_000.0
            "tib" -> 1_024.0 * 1_024.0 * 1_024.0 * 1_024.0
            else -> return -1L
        }
        return (value * mult).roundToLong()
    }

    fun applyToTask(task: DownloadTask, progress: Float, eta: Long, line: String) {
        if (progress >= 0f) task.progress = progress.toInt().coerceIn(0, 100)
        task.eta = eta
        val match = lineRegex.find(line) ?: return
        val pct = match.groupValues[1].toDoubleOrNull()
        val total = parseSizeToBytes(match.groupValues[2])
        val speed = match.groupValues.getOrNull(3)?.trim().orEmpty()
        if (total > 0L) {
            task.totalBytes = total
            if (pct != null) {
                task.downloadedBytes = ((pct / 100.0) * total).roundToLong().coerceIn(0L, total)
            }
        }
        if (speed.isNotEmpty() && !speed.equals("Unknown", true)) task.speedText = speed
    }

    /** سرعة التحميل بالبايت/ثانية من نص زي "2.1MiB/s". */
    fun speedBytesPerSec(task: DownloadTask): Long {
        val raw = task.speedText.trim()
        if (raw.isEmpty() || raw.equals("Unknown", true)) return -1
        return parseSizeToBytes(raw.removeSuffix("/s").removeSuffix("/"))
    }

    /** الوقت المتبقي بالثواني محسوب من (المتبقي ÷ السرعة) — أدق من رقم المحرك. */
    fun etaSeconds(task: DownloadTask): Long {
        val speed = speedBytesPerSec(task)
        if (speed <= 0) return task.eta
        val total = task.totalBytes
        if (total <= 0) return task.eta
        val done = if (task.downloadedBytes >= 0) task.downloadedBytes
                   else (task.progress / 100.0 * total).roundToLong()
        val left = total - done
        if (left <= 0) return 0
        return (left / speed).coerceAtLeast(1)
    }

    fun formatBytes(bytes: Long): String {
        if (bytes < 0L) return "--"
        if (bytes < 1024L) return "$bytes B"
        val kib = 1024.0
        val mib = kib * 1024.0
        val gib = mib * 1024.0
        return when {
            bytes >= gib -> String.format(Locale.US, "%.2f جيجا", bytes / gib)
            bytes >= mib -> String.format(Locale.US, "%.1f ميجا", bytes / mib)
            else -> String.format(Locale.US, "%.0f ك.ب", bytes / kib)
        }
    }

    fun ratio(task: DownloadTask): String? {
        if (task.totalBytes <= 0L) return null
        val dl = if (task.downloadedBytes >= 0L) task.downloadedBytes
        else ((task.progress / 100.0) * task.totalBytes).roundToLong()
        return formatBytes(dl) + " من " + formatBytes(task.totalBytes)
    }

    @Volatile var rescueProgress: Int = 0
        private set
    @Volatile var rescueBytesText: String = ""
        private set

    /** تقدّم تقريبي لمحاولة الإنقاذ (نسبة + حجم). */
    fun updateRescueProgress(done: Long, total: Long) {
        rescueProgress = if (total > 0) ((done * 100) / total).toInt().coerceIn(0, 100) else 0
        rescueBytesText = Util.humanSize(done) + " / " + Util.humanSize(total)
    }
}
