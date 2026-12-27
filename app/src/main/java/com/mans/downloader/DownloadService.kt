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
    @Volatile private var foregroundReady = false
    /** عدد مرات إعادة المحاولة بلينك فيسبوك بديل لكل مهمة. */
    private val fbRetries = java.util.concurrent.ConcurrentHashMap<String, Int>()
    /** المهام اللي جربنا فيها إنقاذ فيسبوك المباشر (مرة واحدة لكل مهمة). */
    private val rescueTried = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private val engineResetTried = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private val resumePending = java.util.Collections.synchronizedSet(mutableSetOf<String>())

    private fun activeSnapshot(): List<String> = synchronized(active) { active.toList() }

    override fun onCreate() {
        super.onCreate()
        Diag.attach(applicationContext)
        AppSettings.init(applicationContext)
        DownloadStore.init(applicationContext)
        createChannel()
        foregroundReady = startForegroundSafe(buildNotification(null))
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
            synchronized(queue) { if (!queue.contains(it.id)) queue.addLast(it.id) }
        }
        runCatching {
            val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager
            cm.registerDefaultNetworkCallback(object : android.net.ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: android.net.Network) {
                    Diag.add("network: شبكة متاحة — بعيد المحاولة")
                    pump()
                }

                override fun onCapabilitiesChanged(
                    network: android.net.Network,
                    caps: android.net.NetworkCapabilities
                ) {
                    val onWifi = caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) ||
                        caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_ETHERNET)
                    if (!AppSettings.wifiOnly) { pump(); return }
                    if (!onWifi) {
                        Diag.add("wifi-only: الشبكة بقت بيانات موبايل — بوقف التحميلات")
                        activeSnapshot().forEach { id ->
                            val t = DownloadStore.get(id) ?: return@forEach
                            t.state = TaskState.PAUSED
                            t.status = "اتوقف: واي فاي فقط مفعّل والشبكة بقت بيانات"
                            DownloadStore.update(t)
                            runCatching { YoutubeDL.getInstance().destroyProcessById(id) }
                        }
                        TaskBus.notifyChanged()
                    }
                }

                override fun onLost(network: android.net.Network) {
                    Diag.add("network: الشبكة اتقطعت")
                    if (!AppSettings.wifiOnly) return
                    val wifi = isOnWifi()
                    Diag.add("wifi-only: واي فاي=$wifi")
                    if (!wifi) {
                        activeSnapshot().forEach { id ->
                            val t = DownloadStore.get(id) ?: return@forEach
                            t.state = TaskState.PAUSED
                            t.status = "اتوقف: الواي فاي قطع (واي فاي فقط مفعّل)"
                            DownloadStore.update(t)
                            runCatching { YoutubeDL.getInstance().destroyProcessById(id) }
                            TaskBus.notifyChanged()
                        }
                    }
                }
            })
        }
        pump()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action
        val id = intent?.getStringExtra(EXTRA_ID)
        if (!foregroundReady) foregroundReady = startForegroundSafe(buildNotification(id?.let { DownloadStore.get(it) }))
        if (action == null) {
            DownloadStore.all().filter { it.state == TaskState.QUEUED }.forEach {
                synchronized(queue) { if (!queue.contains(it.id)) queue.addLast(it.id) }
            }
            pump()
            return START_STICKY
        }
        when (action) {
            ACTION_START -> if (id != null) {
                synchronized(queue) {
                    if (!active.contains(id) && !queue.contains(id)) queue.addLast(id)
                }
                pump()
            }
            ACTION_PAUSE -> if (id != null) pause(id)
            ACTION_RESUME -> if (id != null) resume(id)
            ACTION_CANCEL -> if (id != null) cancel(id)
        }
        return START_STICKY
    }

    /** بيشغّل لحد maxParallel تحميل في نفس الوقت. */
    @Synchronized
    private fun pump() {
        if (!foregroundReady) foregroundReady = startForegroundSafe(buildNotification(null))
        if (!foregroundReady) {
            Diag.add("pump: الخدمة مش في الوضع الأمامي — مش هبدأ تحميل")
            // نوضّح للمستخدم بدل ما المهمة تفضل "في الانتظار" من غير سبب
            val waiting = synchronized(queue) { queue.toList() }
            var touched = false
            waiting.forEach { id ->
                val t = DownloadStore.get(id) ?: return@forEach
                if (t.state == TaskState.QUEUED) {
                    t.status = "مقدرناش نشغّل خدمة التحميل — افتح التطبيق تاني وابدأ من جديد"
                    DownloadStore.update(t)
                    touched = true
                }
            }
            if (touched) TaskBus.notifyChanged()
            return
        }
        if (AppSettings.wifiOnly && !isOnWifi()) {
            Diag.add("wifi-only: مستني شبكة واي فاي — التحميل متوقف مؤقتًا")
            return
        }
        val limit = AppSettings.maxParallel
        while (active.size < limit) {
            val nextId = synchronized(queue) { queue.removeFirstOrNull() } ?: break
            val task = DownloadStore.get(nextId) ?: continue
            if (task.state == TaskState.COMPLETED || task.state == TaskState.ERROR ||
                task.state == TaskState.DOWNLOADING || active.contains(nextId)
            ) continue
            if (!active.add(nextId)) continue   // ضمان عدم تشغيل نفس المهمة مرتين
            scope.launch { runTask(task) }
        }
        if (active.isEmpty() && DownloadStore.activeCount() == 0) stopForegroundCompat()
    }

    private fun runTask(task: DownloadTask) {
        task.state = TaskState.DOWNLOADING
        task.error = null
        task.status = "جاري التجهيز..."
        task.progress = 0
        task.eta = -1
        task.speedText = ""
        task.downloadedBytes = -1
        task.totalBytes = -1
        DownloadStore.update(task)
        TaskBus.notifyChanged()
        updateNotification(task)

        val dir = File(cacheDir, "task_${task.id}")
        if (!dir.exists() && !dir.mkdirs()) Diag.add("start: مقدرتش أعمل مجلد المهمة ${dir.absolutePath}")
        val runStartMs = System.currentTimeMillis()
        Engine.taskStarted()
        task.dirPath = dir.absolutePath
        var fbRetryUrl: String? = null

        try {
            Engine.ensure(this)
            val finalUrl = UrlResolver.resolve(task.url)
            if (finalUrl != task.url) Diag.add("start: اللينك اتحوّل من ${task.url} إلى $finalUrl")
            val req = Engine.request(this, finalUrl, task.playlist)
            // ملف واحد: اسم ثابت آمن. قائمة تشغيل: اسم فريد لكل عنصر (وإلا العناصر بتكتب فوق بعض)
            val outTemplate = if (task.playlist) File(dir, "%(playlist_index)03d-%(id)s.%(ext)s")
                              else File(dir, "media.%(ext)s")
            req.addOption("-o", outTemplate.absolutePath)
            req.addOption("--continue")
            req.addOption("--newline")
            req.addOption("--no-mtime")
            req.addOption("--retries", "5")
            req.addOption("--concurrent-fragments", "4")
            val cookies = AppSettings.cookiesText.trim()
            // فيسبوك: بنجرب الأول من غير كوكيز (معظم الروابط العامة بتشتغل)، والكوكيز محاولة تانية.
            val sendCookies = cookies.isNotEmpty() && (!FbFix.isFacebook(finalUrl) || task.triedWithCookies)
            if (sendCookies) {
                val host = runCatching { java.net.URL(finalUrl).host }.getOrNull() ?: "facebook.com"
                val norm = Cookies.normalize(cookies, host)
                if (norm == null) {
                    Diag.add("start: شكل الكوكيز مش مفهوم — مش هتتبعت")
                } else {
                    val cookieFile = File(dir, "cookies.txt")
                    runCatching { cookieFile.writeText(norm) }
                    if (cookieFile.exists() && cookieFile.length() > 0) {
                        req.addOption("--cookies", cookieFile.absolutePath)
                        Diag.add("start: بستخدم الكوكيز المحفوظة (${cookieFile.length()} بايت)")
                    }
                }
            } else if (cookies.isNotEmpty()) {
                Diag.add("start: فيسبوك — أول محاولة من غير كوكيز")
            }
            val limit = AppSettings.speedLimit
            if (limit.isNotEmpty()) req.addOption("--limit-rate", limit)
            if (task.sponsor || AppSettings.skipSponsor) {
                req.addOption("--sponsorblock-remove", "sponsor,selfpromo,interaction")
            }
            if (task.subs || AppSettings.downloadSubs) {
                req.addOption("--write-subs")
                req.addOption("--write-auto-subs")
                req.addOption("--sub-langs", "ar.*,en.*")
                if (Engine.ffmpegReady) req.addOption("--convert-subs", "srt")
            }
            if (task.title.isBlank() || task.title.startsWith("http")) {
                runCatching { YoutubeDL.getInstance().getInfo(finalUrl).title }
                    .getOrNull()?.takeIf { it.isNotBlank() }?.let {
                        task.title = it
                        DownloadStore.update(task)
                        TaskBus.notifyChanged()
                    }
            }
            if (task.selector.isNotEmpty()) req.addOption("-f", task.selector)
            val trimStart = task.trimStart.trim()
            val trimEnd = task.trimEnd.trim()
            if (trimStart.isNotEmpty() || trimEnd.isNotEmpty()) {
                val sSec = parseTime(trimStart)
                val eSec = parseTime(trimEnd)
                if (sSec != null || eSec != null) {
                    val from = formatTime(sSec ?: 0L)
                    val to = if (eSec != null) formatTime(eSec) else "inf"
                    req.addOption("--download-sections", "*$from-$to")
                    req.addOption("--force-keyframes-at-cuts")
                    Diag.add("trim: من $from إلى $to")
                }
            }
            if (task.isAudio) {
                req.addOption("-x")
                req.addOption("--audio-format", task.format)
                if (Engine.ffmpegReady && (task.embedThumb || AppSettings.embedThumbnail)) {
                    req.addOption("--embed-thumbnail")
                    req.addOption("--add-metadata")
                    Diag.add("audio: هضمّن غلاف الفيديو والبيانات")
                }
            } else {
                req.addOption("--merge-output-format", task.format)
                // --merge-output-format مش بيحوّل، بيدمج بس. remux بيغيّر الحاوية بدون إعادة ترميز.
                if (Engine.ffmpegReady) req.addOption("--remux-video", task.format)
            }

            Diag.add("START ${task.url} | format=${task.selector} ext=${task.format} audio=${task.isAudio}")
            Diag.add("cmd: " + runCatching { req.buildCommand().joinToString(" ") }.getOrDefault(""))

            YoutubeDL.getInstance().execute(req, task.id) { progress, eta, line ->
                if (line.isNotBlank()) Diag.add(line)
                ProgressLineParser.applyToTask(task, progress, eta, line)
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

            val mediaExt = setOf(
                "mp4", "mkv", "webm", "mov", "m4a", "mp3", "opus", "flac", "wav", "ogg", "ts", "avi", "3gp", "m4v"
            )
            val files = dir.listFiles()?.filter {
                it.isFile &&
                    it.lastModified() >= runStartMs - 2000 &&
                    it.extension.lowercase() in mediaExt &&
                    !it.name.endsWith(".part") && !it.name.endsWith(".ytdl") && !it.name.endsWith(".temp")
            } ?: emptyList()
            if (files.isNotEmpty()) {
                var saved = 0
                var lastUri: android.net.Uri? = null
                for (f in files.sortedBy { it.name }) {
                    val base = if (task.playlist) f.nameWithoutExtension else task.title
                    val uri = MediaSaver.save(this, f, task.isAudio, base)
                    if (uri != null) { saved++; lastUri = uri }
                }
                if (saved == 0) {
                    task.state = TaskState.ERROR
                    task.error = "الملفات اتحمّلت بس مقدرناش نحفظها في المجلد."
                    task.status = task.error!!
                } else {
                    task.savedPath = lastUri?.toString() ?: ""
                    task.progress = 100
                    task.state = TaskState.COMPLETED
                    task.error = null
                    task.status = if (task.playlist && saved > 1)
                        "تم تحميل $saved ملف ✓ (المعرض: ${if (task.isAudio) "Music" else "Movies"}/${MediaSaver.sanitizeFolder(AppSettings.saveFolder)})"
                    else "تم التحميل ✓ (المعرض: ${if (task.isAudio) "Music" else "Movies"}/${MediaSaver.sanitizeFolder(AppSettings.saveFolder)})"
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
                // فيسبوك: لو اللينك share/story فشل، نجرب صيغة watch?v=<id> أو reel/<id>
                // لو فشل من غير كوكيز وفيه كوكيز محفوظة: نجرب تاني بالكوكيز الأول
                val msg = t.message ?: ""
                if (!task.triedWithCookies && AppSettings.cookiesText.isNotBlank() &&
                    (FbFix.requiresCookies(msg) || msg.lowercase().contains("login"))
                ) {
                    task.triedWithCookies = true
                    task.state = TaskState.QUEUED
                    task.status = "بجرب تاني بالكوكيز المحفوظة..."
                    DownloadStore.update(task)
                    fbRetryUrl = task.url
                    Diag.add("cookies: إعادة محاولة بالكوكيز")
                    return
                }
                // محاولة الإنقاذ الأخيرة لفيسبوك: فيديو عادي بس (مش صوت ولا قائمة تشغيل)
                if (FbFix.isFacebook(task.url) && !task.isAudio && !task.playlist && rescueTried.add(task.id)) {
                    task.status = "بجرب محاولة إنقاذ — ممكن الجودة تكون أقل..."
                    DownloadStore.update(task)
                    TaskBus.notifyChanged()
                    val rescuedFile = FbRescue.tryRescue(this, task.url, File(dir, "rescue.mp4"))
                    if (rescuedFile != null) {
                        val withAudio = FbRescue.hasAudio(rescuedFile)
                        val uri = MediaSaver.save(this, rescuedFile, false, task.title)
                        if (uri != null) {
                            task.savedPath = uri.toString()
                            task.progress = 100
                            task.state = TaskState.COMPLETED
                            task.error = null
                            task.status = if (withAudio)
                                "تم التحميل ✓ (محاولة إنقاذ — الجودة ممكن تكون أقل)"
                            else
                                "اتحفظ فيديو بدون صوت (محاولة إنقاذ) — الملف في المعرض: Movies/${MediaSaver.sanitizeFolder(AppSettings.saveFolder)}"
                            Diag.add("rescue: نجحت (صوت=$withAudio)")
                            DownloadStore.update(task)
                            TaskBus.notifyChanged()
                            updateNotification(task)
                            notifyDone(task)
                            return
                        }
                        Diag.add("rescue: الملف اتنزّل بس الحفظ في المعرض فشل")
                    }
                    Diag.add("rescue: فشلت — هرجع لرسالة الخطأ العادية")
                }
                // إصلاح ذاتي: لو المحرك مش عارف خيار من خيارات المكتبة (زي --js-runtimes)
                if (msg.contains("no such option") && engineResetTried.add(task.id)) {
                    Diag.add("engine: خيار غير معروف — بصفّر المحرك وأعيد المحاولة")
                    Engine.forceReset(this)
                    runCatching { Engine.ensure(this) }
                    task.state = TaskState.QUEUED
                    task.status = "بيحدّث المحرك ويعيد المحاولة..."
                    DownloadStore.update(task)
                    fbRetryUrl = task.url
                    return
                }
                val used = fbRetries[task.id] ?: 0
                val alt = if (used < 2) FbFix.alternates(task.url, msg).getOrNull(used) else null
                if (alt != null) {
                    fbRetries[task.id] = used + 1
                    fbRetryUrl = alt
                    task.state = TaskState.QUEUED
                    task.status = "اللينك ده مش بيشتغل — بجرب لينك تاني للفيديو..."
                    Diag.add("fb: فشل على ${task.url} — هجرب $alt")
                } else {
                    task.state = TaskState.ERROR
                    task.error = arabicError(t, task.url)
                    task.status = task.error!!
                }
            }
        } finally {
            // لو المستخدم ألغى المهمة، مش بنرجّعها للقائمة
            if (DownloadStore.get(task.id) != null) {
                DownloadStore.update(task)
                updateNotification(task)
                if (task.state == TaskState.COMPLETED) notifyDone(task)
            }
            TaskBus.notifyChanged()
            Engine.taskFinished()
            active.remove(task.id)
            // لو المستخدم ألغى المهمة وهي شغالة: المجلد يتنضف هنا بعد ما العملية تخلص
            if (DownloadStore.get(task.id) == null) runCatching { File(task.dirPath).deleteRecursively() }
            // إعادة المحاولة بلينك فيسبوك بديل
            fbRetryUrl?.let { alt ->
                DownloadStore.get(task.id)?.let { t2 ->
                    t2.url = alt
                    t2.state = TaskState.QUEUED
                    t2.status = "في الانتظار..."
                    DownloadStore.update(t2)
                    synchronized(queue) { if (!queue.contains(t2.id)) queue.addLast(t2.id) }
                    TaskBus.notifyChanged()
                }
            }
            // لو المستخدم طلب استكمال وهي شغالة: ننفذه بعد ما العملية القديمة تقفل
            val shouldResume = synchronized(resumePending) { resumePending.remove(task.id) }
            if (shouldResume) {
                DownloadStore.get(task.id)?.let { t ->
                    t.state = TaskState.QUEUED
                    t.error = null
                    t.status = "في الانتظار..."
                    DownloadStore.update(t)
                    synchronized(queue) { if (!queue.contains(t.id)) queue.addLast(t.id) }
                }
            }
            pump()
        }
    }

    /** "1:20" أو "80" أو "01:02:03" → ثواني. */
    private fun parseTime(raw: String): Long? {
        if (raw.isBlank()) return null
        val parts = raw.split(":").map { it.trim().toLongOrNull() ?: return null }
        return when (parts.size) {
            1 -> parts[0]
            2 -> parts[0] * 60 + parts[1]
            3 -> parts[0] * 3600 + parts[1] * 60 + parts[2]
            else -> null
        }
    }

    private fun formatTime(sec: Long): String =
        if (sec >= 3600) String.format("%d:%02d:%02d", sec / 3600, (sec % 3600) / 60, sec % 60)
        else String.format("%d:%02d", sec / 60, sec % 60)

    private fun isOnWifi(): Boolean {
        return try {
            val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager
            val n = cm.activeNetwork
            if (n == null) false else {
                val caps = cm.getNetworkCapabilities(n)
                caps != null && (caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) ||
                    caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_ETHERNET))
            }
        } catch (_: Throwable) {
            true
        }
    }

    private fun buildStatusText(t: DownloadTask): String {
        val parts = mutableListOf("جاري التحميل: ${t.progress}%")
        ProgressLineParser.ratio(t)?.let { parts.add(it) }
        if (t.speedText.isNotEmpty()) parts.add(t.speedText)
        val eta = ProgressLineParser.etaSeconds(t)
        if (eta > 0) parts.add("باقي " + formatEta(eta))
        return parts.joinToString(" • ")
    }

    private fun arabicError(t: Throwable, sourceUrl: String = ""): String {
        val m = t.message ?: t.toString()
        val low = m.lowercase()
        val raw = m.lines().lastOrNull { it.isNotBlank() }?.trim()?.take(180)
        FbFix.arabicHint(m, sourceUrl)?.let { hint ->
            if (!hint.contains("كوكيز")) return hint
            val raw = AppSettings.cookiesText.trim()
            return when {
                raw.isEmpty() ->
                    "الفيديو ده محتاج تسجيل دخول، ومفيش كوكيز مضافة. افتح الإعدادات ← «كوكيز فيسبوك» (فيه شرح خطوة بخطوة) وبعدها جرّب تاني."
                !Cookies.looksValid(raw) ->
                    "الكوكيز اللي مضافة شكلها مش صح. لازم تلصق ملف cookies.txt (صيغة Netscape) أو هيدر name=value; name2=value2 — شوف الشرح في الإعدادات."
                else ->
                    "الكوكيز مضافة بس مش كافية — غالبًا منتهية أو الحساب مش شايف الفيديو. جرّب تمسح الكوكيز من الإعدادات وتجرّب من غيرها الأول (كتير من الفيديوهات العامة بتشتغل بدونها)، ولو لسه مش شغال جدّدها."
            }
        }
        val host = runCatching { java.net.URL(sourceUrl).host?.lowercase() }.getOrNull().orEmpty()
        if (host.contains("instagram") &&
            (low.contains("login") || low.contains("not available") || low.contains("empty media") ||
                low.contains("rate-limit") || low.contains("requested content"))
        ) {
            return "انستجرام بيمنع تحميل المحتوى ده من غير تسجيل دخول. زوّد كوكيز انستجرام من الإعدادات (فيه شرح جوه) وجرّب تاني."
        }
        if (host.contains("tiktok") && (low.contains("unable") || low.contains("not available") || low.contains("unsupported"))) {
            return "تيك توك مش بيدي الفيديو ده. اتأكد إن اللينك لفيديو عام، أو جرّب تفتحه في المتصفح وتاخد اللينك من هناك."
        }
        val base = when {
            low.contains("sign in to confirm") || low.contains("not a bot") ->
                "يوتيوب طلب تأكيد إنك مش بوت. جرّب شبكة تانية (واي فاي بدل بيانات أو العكس)، أو زوّد كوكيز يوتيوب من الإعدادات، أو استنى شوية وجرّب تاني."
            low.contains("unsupported url") -> "الموقع ده مش مدعوم في المحرك."
            low.contains("429") || low.contains("too many requests") ->
                "الموقع بيحد من عدد الطلبات (429). استنى دقيقة وجرّب تاني."
            low.contains("403") -> "السيرفر رفض التحميل (403). جرّب رابط تاني أو حدّث المحرك من الإعدادات."
            low.contains("timed out") || low.contains("timeout") ->
                "الاتصال أخد وقت طويل ومكملش. جرّب شبكة أسرع أو جرّب تاني."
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
            synchronized(queue) { queue.remove(id) }
        }
        TaskBus.notifyChanged()
        updateNotification(t)
    }

    private fun resume(id: String) {
        val t = DownloadStore.get(id) ?: return
        if (t.state == TaskState.COMPLETED) return
        if (active.contains(id)) {
            // بنسجل طلب الاستكمال ونقفل العملية القديمة؛ التنفيذ بيتم في finally بتاعة runTask
            synchronized(resumePending) { resumePending.add(id) }
            t.state = TaskState.PAUSED
            t.status = "بيتم الاستكمال..."
            DownloadStore.update(t)
            runCatching { YoutubeDL.getInstance().destroyProcessById(id) }
            TaskBus.notifyChanged()
            return
        }
        t.state = TaskState.QUEUED
        t.error = null
        t.status = "في الانتظار..."
        DownloadStore.update(t)
        synchronized(queue) { if (!queue.contains(id)) queue.addLast(id) }
        startForegroundSafe(buildNotification(t))
        TaskBus.notifyChanged()
        pump()
    }

    private fun cancel(id: String) {
        val t = DownloadStore.get(id)
        synchronized(queue) { queue.remove(id) }
        // الإلغاء فوري: المهمة تتشال من القائمة على طول، والعملية تتقفل، والمؤقتات تتنضف
        runCatching { YoutubeDL.getInstance().destroyProcessById(id) }
        DownloadStore.remove(id)
        if (t != null && !active.contains(id)) runCatching { File(t.dirPath).deleteRecursively() }
        Diag.add("cancel: $id اتلغت واتشالت من القائمة")
        TaskBus.notifyChanged()
        if (active.isEmpty() && DownloadStore.activeCount() == 0) stopForegroundCompat()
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
                    val others = activeSnapshot().count { it != task.id }
                    val suffix = if (others > 0) " • +$others تحميل تاني" else ""
                    builder.setContentText(buildStatusText(task) + suffix)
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

    /** إشعار منفصل بعد ما التحميل يخلص — عشان ما يتمسحش مع إغلاق خدمة المقدمة. */
    private fun notifyDone(task: DownloadTask) {
        if (!AppSettings.notificationsEnabled) return
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission("android.permission.POST_NOTIFICATIONS") != android.content.pm.PackageManager.PERMISSION_GRANTED
        ) return
        try {
            val mgr = getSystemService(NotificationManager::class.java)
            val open = PendingIntent.getActivity(
                this, task.id.hashCode(), Intent(this, MainActivity::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val n = NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setContentTitle(task.title.take(48))
                .setContentText(if (task.state == TaskState.COMPLETED) "تم التحميل ✓" else task.status.take(60))
                .setContentIntent(open)
                .setAutoCancel(true)
                .setOnlyAlertOnce(true)
                .build()
            mgr.notify(2000 + (task.id.hashCode() and 0x7FF), n)
        } catch (_: Throwable) {}
    }

    private fun updateNotification(task: DownloadTask?) {
        // إشعار الخدمة الأمامية لازم يفضل يتحدث حتى لو المستخدم عطّل إشعارات الاكتمال

        try {
            val mgr = getSystemService(NotificationManager::class.java)
            mgr.notify(NOTIF_ID, buildNotification(task))
        } catch (_: Throwable) {}
    }

    private fun startForegroundSafe(n: Notification): Boolean {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(NOTIF_ID, n, android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            } else {
                startForeground(NOTIF_ID, n)
            }
            true
        } catch (t: Throwable) {
            Diag.add("service: فشل الدخول للوضع الأمامي — ${t.javaClass.simpleName}: ${t.message}")
            false
        }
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
        activeSnapshot().forEach { runCatching { YoutubeDL.getInstance().destroyProcessById(it) } }
        scope.coroutineContext[Job]?.cancel()
        super.onDestroy()
    }
}
