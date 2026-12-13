package com.mans.downloader

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.yausername.youtubedl_android.YoutubeDL
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File

/**
 * خدمة تحميل في المقدمة (Foreground Service):
 * - التحميل بيكمّل لو التطبيق راح للخلفية أو المستخدم قفله.
 * - طابور محفوظ على الديسك، وبيرجع يكمل بعد ما العملية تموت.
 * - بتشغّل لحد maxParallel تحميل في نفس الوقت (من الإعدادات).
 */
class DownloadService : Service() {

    companion object {
        const val ACTION_START = "com.mans.downloader.START"
        const val ACTION_PAUSE = "com.mans.downloader.PAUSE"
        const val ACTION_RESUME = "com.mans.downloader.RESUME"
        const val ACTION_CANCEL = "com.mans.downloader.CANCEL"
        const val EXTRA_ID = "id"
        private const val CHANNEL_ID = "mans_downloads"
        private const val NOTIF_ID = 101

        fun startTask(ctx: Context, id: String) = send(ctx, ACTION_START, id)
        fun command(ctx: Context, action: String, id: String) = send(ctx, action, id)

        private fun send(ctx: Context, action: String, id: String) {
            val i = Intent(ctx, DownloadService::class.java).apply {
                this.action = action
                putExtra(EXTRA_ID, id)
            }
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) ctx.startForegroundService(i)
                else ctx.startService(i)
            } catch (t: Throwable) {
                Diag.addError(t)
            }
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val queue = ArrayDeque<String>()
    private val active = java.util.Collections.synchronizedSet(mutableSetOf<String>())
    @Volatile private var lastNotifUpdate = 0L

    override fun onCreate() {
        super.onCreate()
        Diag.attach(applicationContext)
        AppSettings.init(applicationContext)
        DownloadStore.init(applicationContext)
        createChannel()
        startForegroundSafe(buildNotification(null))
        // أي تحميل كان شغال قبل ما العملية تموت يرجع للطابور ويكمّل (yt-dlp --continue)
        DownloadStore.all().forEach { t ->
            if (t.state == TaskState.DOWNLOADING || t.state == TaskState.QUEUED) {
                t.state = TaskState.QUEUED
                t.status = "في الانتظار..."
                t.eta = -1
                t.speedText = ""
                t.progress = 0
                t.downloadedBytes = -1
                DownloadStore.update(t)
                Diag.add("resume: ${t.title} رجع للطابور بعد إعادة تشغيل الخدمة")
            }
        }
        DownloadStore.all().filter { it.state == TaskState.QUEUED }.forEach {
            if (!queue.contains(it.id)) queue.addLast(it.id)
        }
        pump()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action
        val id = intent?.getStringExtra(EXTRA_ID)
        startForegroundSafe(buildNotification(id?.let { DownloadStore.get(it) }))
        if (action == null) {
            DownloadStore.all().filter { it.state == TaskState.QUEUED }.forEach {
                if (!queue.contains(it.id)) queue.addLast(it.id)
            }
            pump()
            return START_STICKY
        }
        when (action) {
            ACTION_START -> if (id != null) {
                if (!queue.contains(id)) queue.addLast(id)
                pump()
            }
            ACTION_PAUSE -> if (id != null) pause(id)
            ACTION_RESUME -> if (id != null) resume(id)
            ACTION_CANCEL -> if (id != null) cancel(id)
        }
        return START_STICKY
    }

    /** بيشغّل لحد maxParallel تحميل في نفس الوقت. */
    private fun pump() {
        val limit = AppSettings.maxParallel
        while (active.size < limit) {
            val nextId = queue.removeFirstOrNull() ?: break
            val task = DownloadStore.get(nextId) ?: continue
            if (task.state == TaskState.COMPLETED || task.state == TaskState.ERROR) continue
            active.add(task.id)
            scope.launch { runTask(task) }
        }
        if (active.isEmpty() && DownloadStore.activeCount() == 0) stopForegroundCompat()
    }

    private fun runTask(task: DownloadTask) {
        task.state = TaskState.DOWNLOADING
        task.error = null
        task.status = "جاري التجهيز..."
        DownloadStore.update(task)
        TaskBus.notifyChanged()
        updateNotification(task)

        val dir = File(cacheDir, "task_${task.id}")
        if (!dir.exists()) dir.mkdirs()
        task.dirPath = dir.absolutePath

        try {
            Engine.ensure(this)
            val finalUrl = UrlResolver.resolve(task.url)
            if (finalUrl != task.url) Diag.add("start: اللينك اتحوّل من ${task.url} إلى $finalUrl")
            val req = Engine.request(this, finalUrl)
            req.addOption("-o", File(dir, "%(title).80s.%(ext)s").absolutePath)
            req.addOption("--continue")
            req.addOption("--newline")
            req.addOption("--no-mtime")
            req.addOption("--retries", "5")
            req.addOption("--concurrent-fragments", "4")
            val cookies = AppSettings.cookiesText.trim()
            if (cookies.isNotEmpty()) {
                val cookieFile = File(cacheDir, "cookies.txt")
                runCatching { cookieFile.writeText(cookies) }
                if (cookieFile.exists() && cookieFile.length() > 0) {
                    req.addOption("--cookies", cookieFile.absolutePath)
                    Diag.add("start: بستخدم الكوكيز المحفوظة (${cookieFile.length()} بايت)")
                }
            }
            val limit = AppSettings.speedLimit
            if (limit.isNotEmpty()) req.addOption("--limit-rate", limit)
            if (AppSettings.skipSponsor) req.addOption("--sponsorblock-remove", "sponsor,selfpromo,interaction")
            if (AppSettings.downloadSubs) {
                req.addOption("--write-subs")
                req.addOption("--write-auto-subs")
                req.addOption("--sub-langs", "ar.*,en.*")
                if (Engine.ffmpegReady) req.addOption("--convert-subs", "srt")
            }
            if (task.selector.isNotEmpty()) req.addOption("-f", task.selector)
            if (task.isAudio) {
                req.addOption("-x")
                req.addOption("--audio-format", task.format)
            } else {
                req.addOption("--merge-output-format", task.format)
            }

            Diag.add("START ${task.url} | format=${task.selector} ext=${task.format} audio=${task.isAudio}")
            Diag.add("cmd: " + runCatching { req.buildCommand().joinToString(" ") }.getOrDefault(""))

            YoutubeDL.getInstance().execute(req, task.id) { progress, eta, line ->
                if (line.isNotBlank()) Diag.add(line)
                ProgressLineParser.applyToTask(task, progress, eta, line)
                if (line.contains("Destination:")) {
                    val name = line.substringAfter("Destination:").trim().substringAfterLast('/')
                    if (name.isNotBlank()) task.title = name.substringBeforeLast('.')
                }
                if (progress >= 0f) task.status = buildStatusText(task)
                val now = System.currentTimeMillis()
                if (now - lastNotifUpdate > 700) {
                    lastNotifUpdate = now
                    DownloadStore.update(task)
                    TaskBus.notifyChanged()
                    updateNotification(task)
                }
            }

            val persisted = DownloadStore.get(task.id)
            if (persisted?.state == TaskState.PAUSED) return

            val files = dir.listFiles()?.filter {
                it.isFile && !it.name.endsWith(".part") && !it.name.endsWith(".ytdl") && !it.name.endsWith(".temp")
            } ?: emptyList()
            val finalFile = files.maxByOrNull { it.length() }
            if (finalFile != null) {
                val uri = MediaSaver.save(this, finalFile, task.isAudio)
                if (uri == null) {
                    task.state = TaskState.ERROR
                    task.error = "الملف اتحمّل بس مقدرناش نحفظه في المجلد."
                    task.status = task.error!!
                } else {
                    task.savedPath = uri.toString()
                    task.progress = 100
                    task.state = TaskState.COMPLETED
                    task.error = null
                    task.status = "تم التحميل ✓ (Downloads/${AppSettings.saveFolder})"
                    dir.deleteRecursively()
                }
            } else {
                task.state = TaskState.ERROR
                task.error = "التحميل خلص من غير ما يطلع ملف."
                task.status = task.error!!
            }
        } catch (t: Throwable) {
            Diag.addError(t)
            val persisted = DownloadStore.get(task.id)?.state
            if (persisted == TaskState.PAUSED) {
                task.state = TaskState.PAUSED
                task.status = "متوقف عند ${task.progress}%"
            } else {
                task.state = TaskState.ERROR
                task.error = arabicError(t)
                task.status = task.error!!
            }
        } finally {
            DownloadStore.update(task)
            TaskBus.notifyChanged()
            updateNotification(task)
            active.remove(task.id)
            pump()
        }
    }

    private fun buildStatusText(t: DownloadTask): String {
        val parts = mutableListOf("جاري التحميل: ${t.progress}%")
        ProgressLineParser.ratio(t)?.let { parts.add(it) }
        if (t.speedText.isNotEmpty()) parts.add(t.speedText)
        if (t.eta > 0) parts.add("باقي " + formatEta(t.eta))
        return parts.joinToString(" • ")
    }

    private fun arabicError(t: Throwable): String {
        val m = t.message ?: t.toString()
        val low = m.lowercase()
        val raw = m.lines().lastOrNull { it.isNotBlank() }?.trim()?.take(180)
        val base = when {
            low.contains("sign in to confirm") || low.contains("not a bot") ->
                "يوتيوب رفض الطلب من الشبكة دي. جرّب شبكة تانية أو بعد شوية."
            low.contains("unsupported url") -> "الموقع ده مش مدعوم في المحرك."
            low.contains("403") -> "السيرفر رفض التحميل (403). جرّب رابط تاني."
            low.contains("404") -> "الفيديو مش موجود أو اتحذف."
            low.contains("private") || low.contains("login") || low.contains("sign in required") || low.contains("cookies") ->
                "الفيديو خاص أو الموقع طالب تسجيل دخول."
            low.contains("not available in your country") || low.contains("geo") || low.contains("blocked in your country") ->
                "الفيديو محجوب في بلدك."
            low.contains("removed") || low.contains("deleted") || low.contains("no longer available") ->
                "الفيديو اتمسح أو مش متاح."
            low.contains("unable to download") || low.contains("urlopen error") || low.contains("timed out") ->
                "مشكلة في الشبكة. اتأكد من النت وجرّب تاني."
            low.contains("drm") -> "الفيديو محمي (DRM) ومش ينفع يتحمل."
            low.contains("no video formats found") && (low.contains("facebook") || low.contains("fb")) ->
                "فيسبوك محتاج تسجيل دخول — فعّل «كوكيز فيسبوك» من الإعدادات والصق كوكيز المتصفح، وبعدها جرّب تاني."
            low.contains("no video formats found") ->
                "مفيش صيغة فيديو متاحة في اللينك ده. جرّب تفتحه في المتصفح وتاخد اللينك المباشر للفيديو."
            else -> "فشل التحميل: " + m.take(160)
        }
        return if (raw.isNullOrEmpty() || base.contains(raw)) base else base + "\n(" + raw + ")"
    }

    private fun pause(id: String) {
        val t = DownloadStore.get(id) ?: return
        t.state = TaskState.PAUSED
        t.status = "متوقف عند ${t.progress}%"
        t.eta = -1
        DownloadStore.update(t)
        if (active.contains(id)) {
            runCatching { YoutubeDL.getInstance().destroyProcessById(id) }
        } else {
            queue.remove(id)
        }
        TaskBus.notifyChanged()
        updateNotification(t)
    }

    private fun resume(id: String) {
        val t = DownloadStore.get(id) ?: return
        if (t.state == TaskState.COMPLETED) return
        if (active.contains(id)) {
            t.state = TaskState.PAUSED
            DownloadStore.update(t)
            runCatching { YoutubeDL.getInstance().destroyProcessById(id) }
            return
        }
        t.state = TaskState.QUEUED
        t.error = null
        t.status = "في الانتظار..."
        DownloadStore.update(t)
        if (!queue.contains(id)) queue.addLast(id)
        startForegroundSafe(buildNotification(t))
        TaskBus.notifyChanged()
        pump()
    }

    private fun cancel(id: String) {
        val t = DownloadStore.get(id) ?: return
        queue.remove(id)
        if (active.contains(id)) {
            t.state = TaskState.ERROR
            t.error = "اتلغى"
            t.status = "اتلغى"
            DownloadStore.update(t)
            runCatching { YoutubeDL.getInstance().destroyProcessById(id) }
        } else {
            runCatching { File(t.dirPath).deleteRecursively() }
            DownloadStore.remove(id)
        }
        TaskBus.notifyChanged()
        updateNotification(t)
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val mgr = getSystemService(NotificationManager::class.java)
            if (mgr.getNotificationChannel(CHANNEL_ID) == null) {
                val ch = NotificationChannel(CHANNEL_ID, "تحميل الفيديوهات", NotificationManager.IMPORTANCE_LOW)
                ch.setShowBadge(false)
                mgr.createNotificationChannel(ch)
            }
        }
    }

    private fun buildNotification(task: DownloadTask?): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("Mans Downloader")
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
        if (task == null) {
            builder.setContentText("جاهز للتحميل").setProgress(0, 0, true)
        } else {
            builder.setContentTitle(task.title.take(48))
            when (task.state) {
                TaskState.DOWNLOADING -> {
                    builder.setContentText(buildStatusText(task))
                    builder.setProgress(100, task.progress, task.progress <= 0)
                    val pauseIntent = PendingIntent.getService(
                        this, task.id.hashCode(),
                        Intent(this, DownloadService::class.java).apply {
                            action = ACTION_PAUSE; putExtra(EXTRA_ID, task.id)
                        },
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                    )
                    builder.addAction(android.R.drawable.ic_media_pause, "إيقاف", pauseIntent)
                }
                TaskState.COMPLETED -> builder.setContentText("خلص ✓").setProgress(0, 0, false)
                TaskState.PAUSED -> {
                    builder.setContentText("متوقف • ${task.progress}%")
                    val resumeIntent = PendingIntent.getService(
                        this, task.id.hashCode() + 7,
                        Intent(this, DownloadService::class.java).apply {
                            action = ACTION_RESUME; putExtra(EXTRA_ID, task.id)
                        },
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                    )
                    builder.addAction(android.R.drawable.ic_media_play, "استكمال", resumeIntent)
                }
                else -> builder.setContentText(task.status.take(60))
            }
        }
        return builder.build()
    }

    private fun formatEta(sec: Long): String = when {
        sec >= 3600 -> "${sec / 3600}س ${(sec % 3600) / 60}د"
        sec >= 60 -> "${sec / 60}د ${sec % 60}ث"
        else -> "${sec}ث"
    }

    private fun updateNotification(task: DownloadTask?) {
        if (task != null && !AppSettings.notificationsEnabled) return
        try {
            val mgr = getSystemService(NotificationManager::class.java)
            mgr.notify(NOTIF_ID, buildNotification(task))
        } catch (_: Throwable) {}
    }

    private fun startForegroundSafe(n: Notification) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(NOTIF_ID, n, android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            } else {
                startForeground(NOTIF_ID, n)
            }
        } catch (_: Throwable) {}
    }

    private fun stopForegroundCompat() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) stopForeground(STOP_FOREGROUND_REMOVE)
            else @Suppress("DEPRECATION") stopForeground(true)
        } catch (_: Throwable) {}
        stopSelf()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        active.toList().forEach { runCatching { YoutubeDL.getInstance().destroyProcessById(it) } }
        scope.coroutineContext[Job]?.cancel()
        super.onDestroy()
    }
}
