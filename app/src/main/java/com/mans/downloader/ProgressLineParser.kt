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
}
