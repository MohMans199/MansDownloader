package com.mans.downloader

import android.content.Context
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/** سجل تشخيص دوّار: آخر أسطر yt-dlp والأخطاء الحقيقية. */
object Diag {
    private const val MAX = 400
    private val lines = ArrayDeque<String>()
    private val fmt = SimpleDateFormat("HH:mm:ss", Locale.US)
    private val io = Executors.newSingleThreadExecutor()
    @Volatile private var logFile: File? = null

    /** يخلّي السجل يتحفظ على الجهاز (يعيش بعد قتل التطبيق). */
    fun attach(ctx: Context) {
        if (logFile == null) logFile = File(ctx.filesDir, "diag.log")
    }

    private fun persist(line: String) {
        val f = logFile ?: return
        io.execute {
            try {
                f.appendText(line + "\n")
                if (f.length() > 200_000) {
                    val keep = f.readLines().takeLast(600)
                    f.writeText(keep.joinToString("\n") + "\n")
                }
            } catch (_: Throwable) { }
        }
    }

    @Synchronized
    fun add(line: String) {
        if (line.isBlank()) return
        val full = fmt.format(Date()) + "  " + if (line.length > 400) "..." + line.takeLast(400) else line
        lines.addLast(full)
        while (lines.size > MAX) lines.removeFirst()
        persist(full)
    }

    @Synchronized
    fun addError(t: Throwable) {
        add("!! " + (t.message ?: t.toString()).lines().lastOrNull { it.isNotBlank() }.orEmpty())
        t.stackTrace.take(6).forEach { add("   at " + it.toString().take(180)) }
    }

    @Synchronized
    fun tail(n: Int = 50): String {
        if (lines.isEmpty()) {
            val f = logFile
            if (f != null && f.exists() && f.length() > 0) {
                return f.readLines().takeLast(n).joinToString("\n")
            }
            return "(مفيش سجل لسه)"
        }
        return lines.toList().takeLast(n).joinToString("\n")
    }

    @Synchronized
    fun all(): String = lines.toList().joinToString("\n")

    @Synchronized
    fun clear() {
        lines.clear()
        try { logFile?.writeText("") } catch (_: Throwable) { }
    }
}
