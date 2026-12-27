package com.mans.downloader

import android.content.Context
import java.io.File
import com.yausername.youtubedl_android.YoutubeDL

/** يجهّز محرك yt-dlp + FFmpeg مرة واحدة. لازم يتنادى من ثريد مش main. */
object Engine {
    /** إصدار yt-dlp المضمّن داخل youtubedl-android 0.18.1 مع QuickJS. */
    const val BUNDLED_YTDLP = "2025.11.12"

    @Volatile private var ready = false
    @Volatile var ffmpegReady = false
    @Volatile var lastError: String? = null
        private set

    const val UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"

    /** طلب yt-dlp بالإعدادات الأساسية اللي بتخلي المواقع تقبل (UA ثابت + geo). */
    /** ملف الكوكيز المشترك للمحرك (المعاينة وغيرها) بصيغة Netscape. */
    fun cookiesFile(context: Context, host: String = "facebook.com"): File? {
        val raw = AppSettings.cookiesText.trim()
        if (raw.isEmpty()) return null
        val norm = Cookies.normalize(raw, host)
        if (norm == null) { Diag.add("cookies: الشكل مش مفهوم — مش هبعت كوكيز"); return null }
        val dir = File(context.cacheDir, "engine")
        if (!dir.exists()) dir.mkdirs()
        val f = File(dir, "cookies.txt")
        return runCatching { f.writeText(norm); f }.getOrNull()?.takeIf { it.length() > 0 }
    }

    /** معاينة الفيديو مع الكوكيز (لو موجودة). */
    fun info(context: Context, url: String, useCookies: Boolean = true): com.yausername.youtubedl_android.mapper.VideoInfo {
        val req = request(context, url, false)
        if (useCookies) {
            val host = runCatching { java.net.URL(url).host }.getOrNull() ?: "facebook.com"
            cookiesFile(context, host)?.let { req.addOption("--cookies", it.absolutePath) }
        }
        return com.yausername.youtubedl_android.YoutubeDL.getInstance().getInfo(req)
    }

    fun request(context: Context, url: String, playlist: Boolean = false): com.yausername.youtubedl_android.YoutubeDLRequest {
        val req = com.yausername.youtubedl_android.YoutubeDLRequest(url)
        if (playlist) {
            req.addOption("--yes-playlist")
            req.addOption("--ignore-errors")
        } else {
            req.addOption("--no-playlist")
        }
        req.addOption("--geo-bypass")
        req.addOption("--user-agent", UA)
        // إعدادات اتصال موحدة للمعاينة والتنزيل؛ تمنع فشلًا عابرًا من طلب واحد.
        req.addOption("--socket-timeout", "20")
        req.addOption("--retries", "4")
        req.addOption("--fragment-retries", "4")
        req.addOption("--extractor-retries", "2")
        return req
    }

    fun isReady(): Boolean = ready

    /** ملف المحرك المخزّن داخل مساحة التطبيق. */
    private fun engineFile(context: Context): java.io.File {
        val root = java.io.File(context.noBackupFilesDir, "youtubedl-android")
        val nested = java.io.File(java.io.File(root, "yt-dlp"), "yt-dlp")
        return if (nested.exists()) nested else java.io.File(root, "yt-dlp")
    }

    /** إصدار yt-dlp الموجود فعلاً في الملف المخزّن (أو null لو تالف). */
    private fun cachedVersion(bin: java.io.File): String? = try {
        java.util.zip.ZipFile(bin).use { z ->
            val e = z.getEntry("yt_dlp/version.py")
            if (e == null) null else {
                val txt = z.getInputStream(e).bufferedReader().use { it.readText() }
                Regex("__version__\\s*=\\s*'([^']+)'").find(txt)?.groupValues?.get(1)
            }
        }
    } catch (t: Throwable) { null }

    /**
     * يحدّث المحرك المخزّن عند ترقية التطبيق إذا كان أقدم من نسخة المكتبة.
     * 0.18.1 تضم QuickJS؛ لذلك يجب ألا نظل على yt-dlp القديم الموروث من 0.17.2.
     * النسخ الأحدث التي حدّثها المستخدم لا يتم استبدالها.
     */
    /** مقارنة إصدارات رقمية (2026.9.1 < 2026.12.6) بدل مقارنة نصية. */
    fun compareVersions(a: String, b: String): Int {
        fun parts(v: String) = v.trim().removePrefix("v").split(".", "-", "_")
            .map { it.takeWhile(Char::isDigit).toIntOrNull() ?: 0 }
        val pa = parts(a); val pb = parts(b)
        for (i in 0 until maxOf(pa.size, pb.size)) {
            val x = pa.getOrElse(i) { 0 }; val y = pb.getOrElse(i) { 0 }
            if (x != y) return if (x > y) 1 else -1
        }
        return 0
    }

    fun refreshBundled(context: Context) {
        try {
            val bin = engineFile(context)
            if (!bin.exists()) return
            val installed = cachedVersion(bin)
            // نسيب المحرك لو سليم ونسخته >= المضمّنة (مقارنة رقمية)
            if (installed != null && compareVersions(installed, BUNDLED_YTDLP) >= 0) return
            // لو مقدرناش نقرا النسخة، منمسحش المحرك — ممكن يكون محدّث ومسحه بيرجّع نسخة قديمة
            if (installed == null) {
                Diag.add("engine: نسخة المحرك غير مقروءة — سايبها زي ما هي")
                return
            }
            val gone = bin.delete()
            Diag.add("engine: رجّعت المحرك المضمّن $BUNDLED_YTDLP (كان ${installed ?: "تالف"}) delete=$gone")
        } catch (t: Throwable) { Diag.addError(t) }
    }

    @Volatile private var updating = false

    /** تحديث يدوي واحد في نفس الوقت، بعد التأكد إن المحرك مهيّأ. */
    private val updateLock = Any()
    @Volatile private var runningTasks = 0

    /** الخدمة بتقول للمحرك إن فيه تحميل بدأ/خلص — عشان ما نحدّثش المحرك وسط التحميل. */
    fun taskStarted() { synchronized(updateLock) { runningTasks++ } }
    fun taskFinished() { synchronized(updateLock) { if (runningTasks > 0) runningTasks-- } }

    /** تحديث تلقائي كل ٢٤ ساعة: ممنوع أثناء تحميل، وبنعمل نسخة احتياطية ونرجّعها لو الاختبار فشل. */
    fun autoUpdateIfDue(context: Context): String {
        if (!AppSettings.autoUpdateEngine) return "disabled"
        synchronized(updateLock) {
            if (updating) return "busy"
            if (runningTasks > 0) {
                Diag.add("engine: تحديث تلقائي مؤجل — فيه تحميل شغال")
                return "busy-download"
            }
            val last = AppSettings.lastEngineUpdateAt
            if (System.currentTimeMillis() - last < 24L * 60 * 60 * 1000) return "not-due"
            updating = true
        }
        var backup: File? = null
        val bin = engineFile(context)
        try {
            if (!bin.exists() || bin.length() == 0L) {
                Diag.add("engine: مفيش محرك حالي صالح — التحديث التلقائي اتلغى")
                return "no-engine"
            }
            backup = File(bin.parentFile, "yt-dlp.backup")
            runCatching { if (backup.exists()) backup.delete() }
            bin.copyTo(backup, overwrite = true)
            if (!backup.exists() || backup.length() == 0L) {
                Diag.add("engine: فشل عمل نسخة احتياطية — التحديث اتلغى")
                return "no-backup"
            }
            val before = version(context)
            val st = YoutubeDL.getInstance().updateYoutubeDL(context.applicationContext)
            val after = version(context)
            if (!smokeTest(context)) {
                restoreEngine(bin, backup)
                Diag.add("engine: التحديث فشل اختبار السلامة — رجعنا للنسخة $before")
                return "rolled-back"
            }
            AppSettings.lastEngineUpdateAt = System.currentTimeMillis()
            Diag.add("engine: تحديث تلقائي نجح $before -> $after ($st)")
            return "ok"
        } catch (t: Throwable) {
            backup?.let { restoreEngine(bin, it) }
            Diag.add("engine: التحديث التلقائي فشل — ${t.javaClass.simpleName}: ${t.message}")
            return "failed"
        } finally {
            synchronized(updateLock) { updating = false }
        }
    }

    private fun restoreEngine(bin: File, backup: File) {
        runCatching {
            if (bin.exists()) bin.delete()
            backup.copyTo(bin, overwrite = true)
        }
    }

    /**
     * اختبار سلامة حقيقي: رقم نسخة صحيح **وكمان** استخراج فعلي على فيديو مرجعي.
     * --version لوحده مش كفاية لأن محرك نصّه مكسور بيعديه.
     */
    fun smokeTest(context: Context): Boolean {
        val v = runCatching { version(context) }.getOrDefault("")
        if (v.isBlank() || !Regex("""\d{4}\.\d{2}\.\d{2}""").containsMatchIn(v)) {
            Diag.add("engine: smoke — رقم النسخة غير صالح ($v)")
            return false
        }
        val probe = runCatching {
            val req = request(context, "https://www.youtube.com/watch?v=BaW_jenozKc", false)
            req.addOption("--skip-download")
            req.addOption("--socket-timeout", "20")
            YoutubeDL.getInstance().getInfo(req)
        }
        val ok = probe.isSuccess && probe.getOrNull()?.title?.isNotBlank() == true
        Diag.add("engine: smoke استخراج حقيقي = $ok" + (probe.exceptionOrNull()?.message?.let { " (${it.take(80)})" } ?: ""))
        return ok
    }

    /** مسار النسخة الاحتياطية (لو موجودة). */
    fun backupFile(context: Context): File = File(engineFile(context).parentFile, "yt-dlp.backup")

    fun hasBackup(context: Context): Boolean = backupFile(context).let { it.exists() && it.length() > 0 }

    /** رجوع يدوي للمحرك القديم من شاشة التشخيص. */
    fun restoreFromBackup(context: Context): Boolean {
        val bin = engineFile(context)
        val backup = backupFile(context)
        if (!backup.exists() || backup.length() == 0L) return false
        return runCatching {
            if (bin.exists()) bin.delete()
            backup.copyTo(bin, overwrite = true)
            Diag.add("engine: رجوع يدوي للمحرك القديم (${backup.length()} بايت)")
            true
        }.getOrDefault(false)
    }

    fun updateEngine(context: Context): String {
        synchronized(updateLock) {
            if (updating) return "في تحديث شغال بالفعل، استنى شوية"
            if (runningTasks > 0) return "في تحميل شغال — استنى يخلص الأول وبعدين حدّث المحرك"
            updating = true
        }
        return try {
            ensure(context)
            val st = YoutubeDL.getInstance().updateYoutubeDL(context.applicationContext)
            val v = version(context)
            val msg = when (st) {
                YoutubeDL.UpdateStatus.DONE -> "المحرك اتحدّث لـ $v"
                YoutubeDL.UpdateStatus.ALREADY_UP_TO_DATE -> "المحرك محدّث بالفعل ($v)"
                else -> "حالة التحديث: $st"
            }
            Diag.add("engine: تحديث يدوي -> $msg")
            msg
        } catch (t: Throwable) {
            Diag.addError(t)
            "فشل التحديث: " + (t.message ?: t.javaClass.simpleName)
        } finally { updating = false }
    }

    /** نسخة المكتبة اللي بنتوقع إن المحرك المخزّن متوافق معاها. */
    private const val LIB_TAG = "0.18.1"

    /**
     * مكتبة youtubedl-android بتضيف خيارات للمحرك من عندها (زي --js-runtimes في 0.18.1).
     * لو المحرك المخزّن من نسخة مكتبة أقدم، كل تحميل بيفشل بـ "no such option".
     */
    private fun syncEngineWithLibrary(context: Context) {
        if (AppSettings.engineLibTag == LIB_TAG) return
        val f = engineFile(context)
        val gone = runCatching { if (f.exists()) f.delete() else true }.getOrDefault(false)
        Diag.add("engine: نسخة المكتبة $LIB_TAG — مسح المحرك القديم=$gone عشان يتحدّث للمضمّن")
        AppSettings.engineLibTag = LIB_TAG
        ready = false
    }

    /** إعادة تصفير المحرك (بيمسح الملف المخزّن) — بيستخدمها الإصلاح الذاتي. */
    @Synchronized
    fun forceReset(context: Context) {
        runCatching { engineFile(context).delete() }
        ready = false
        AppSettings.engineLibTag = ""
        Diag.add("engine: تصفير المحرك — هيتنزّل المضمّن من جديد")
    }

    @Synchronized
    fun ensure(context: Context) {
        if (ready) return
        try {
            syncEngineWithLibrary(context)
            refreshBundled(context)
            YoutubeDL.getInstance().init(context.applicationContext)
            Diag.add("engine: init ok، الإصدار " + version(context) +
                " | مكتبة youtubedl-android=0.18.1 | QuickJS متاح من المكتبة")
            try {
                val cls = Class.forName("com.yausername.ffmpeg.FFmpeg")
                val inst = try {
                    cls.getMethod("getInstance").invoke(null)
                } catch (e: Throwable) {
                    cls.getField("INSTANCE").get(null)   // نسخة المكتبة الجديدة object
                }
                cls.getMethod("init", android.content.Context::class.java).invoke(inst, context.applicationContext)
                ffmpegReady = true
            } catch (t: Throwable) { ffmpegReady = false; Diag.add("engine: ffmpeg مش متاح: " + (t.message ?: t.javaClass.simpleName)) }
            Diag.add("engine: ffmpeg=" + ffmpegReady)
            ready = true
            lastError = null
        } catch (t: Throwable) {
            lastError = t.message ?: t.toString()
            throw t
        }
    }

    fun version(context: Context): String = try { YoutubeDL.getInstance().version(context) ?: "?" } catch (t: Throwable) { "?" }
}
