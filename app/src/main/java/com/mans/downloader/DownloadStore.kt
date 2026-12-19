package com.mans.downloader

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.AtomicFile
import org.json.JSONArray
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors

/** بث تغييرات الطابور للواجهة (الخدمة بتحدّث، والشاشة بتترسم). */
object TaskBus {
    private val handler = Handler(Looper.getMainLooper())
    private val listeners = CopyOnWriteArrayList<() -> Unit>()

    fun add(l: () -> Unit) { listeners.add(l) }
    fun remove(l: () -> Unit) { listeners.remove(l) }

    fun notifyChanged() {
        handler.post { listeners.forEach { runCatching { it() } } }
    }
}

/** طابور التحميلات محفوظ على الديسك (AtomicFile) — بيكمّل بعد موت العملية. */
object DownloadStore {
    private val lock = Any()
    val tasks: MutableList<DownloadTask> = mutableListOf()
    private var loaded = false
    private lateinit var file: File
    private var atomic: AtomicFile? = null
    private val writer = Executors.newSingleThreadExecutor()
    @Volatile private var dirty = false
    @Volatile private var scheduled = false

    fun init(context: Context) {
        synchronized(lock) {
            if (loaded) return
            file = File(context.filesDir, "tasks.json")
            atomic = AtomicFile(file)
            if (file.exists()) {
                runCatching {
                    val arr = JSONArray(String(atomic!!.readFully(), Charsets.UTF_8))
                    for (i in 0 until arr.length()) tasks.add(DownloadTask.fromJson(arr.getJSONObject(i)))
                }
            }
            loaded = true
        }
    }

    /** نسخة مستقلة من المهمة — عشان اللي ياخدها ميعدّلش الكائن اللي جوه المخزن من غير قفل. */
    private fun DownloadTask.deepCopy(): DownloadTask = DownloadTask.fromJson(toJson())

    /** بينقل الحقول المتغيرة للكائن المحفوظ مع الحفاظ على نفس المرجع (الواجهة بتقرأ القايمة الحية). */
    private fun DownloadTask.copyMutableFieldsFrom(src: DownloadTask) {
        title = src.title
        progress = src.progress
        status = src.status
        state = src.state
        userPaused = src.userPaused
        userCancelled = src.userCancelled
        savedPath = src.savedPath
        error = src.error
        eta = src.eta
        totalBytes = src.totalBytes
        downloadedBytes = src.downloadedBytes
        speedText = src.speedText
        dirPath = src.dirPath
    }

    fun all(): List<DownloadTask> = synchronized(lock) { tasks.map { it.deepCopy() } }

    fun get(id: String): DownloadTask? = synchronized(lock) { tasks.firstOrNull { it.id == id }?.deepCopy() }

    fun add(t: DownloadTask) = synchronized(lock) { tasks.add(0, t.deepCopy()); persist(force = true) }

    fun remove(id: String) = synchronized(lock) { tasks.removeAll { it.id == id }; persist(force = true) }

    fun update(t: DownloadTask) = synchronized(lock) {
        val existing = tasks.firstOrNull { it.id == t.id }
        if (existing != null) existing.copyMutableFieldsFrom(t) else tasks.add(0, t.deepCopy())
        val terminal = t.state == TaskState.COMPLETED || t.state == TaskState.ERROR
        persist(force = terminal)
    }

    fun activeCount(): Int = synchronized(lock) {
        tasks.count { it.state == TaskState.QUEUED || it.state == TaskState.DOWNLOADING }
    }

    private fun persist(force: Boolean) {
        synchronized(lock) {
            dirty = true
            if (scheduled) {
                if (force) writer.execute { runCatching { writeNow() } }
                return
            }
            scheduled = true
        }
        writer.execute {
            runCatching {
                Thread.sleep(700)
                var guard = 0
                while (guard < 20) {
                    val needWrite = synchronized(lock) {
                        if (dirty) { dirty = false; true } else { scheduled = false; false }
                    }
                    if (!needWrite) return@runCatching
                    writeNow()
                    guard++
                }
                // وصلنا لحد المحاولات: لو لسه فيه تحديث مش مكتوب نجدول كتابة تانية بدل ما نضيّعه
                val stillDirty = synchronized(lock) { if (dirty) true else { scheduled = false; false } }
                if (stillDirty) {
                    writer.execute {
                        runCatching {
                            synchronized(lock) { dirty = false }
                            writeNow()
                            synchronized(lock) { scheduled = false }
                        }
                    }
                }
            }
        }
    }

    private fun writeNow() {
        val bytes = synchronized(lock) {
            val arr = JSONArray()
            tasks.forEach { arr.put(it.toJson()) }
            arr.toString().toByteArray(Charsets.UTF_8)
        }
        var out: java.io.FileOutputStream? = null
        try {
            out = atomic!!.startWrite()
            out.write(bytes); out.flush(); atomic!!.finishWrite(out); out = null
        } catch (t: Throwable) {
            runCatching { if (out != null) atomic!!.failWrite(out) }
            dirty = true
            Diag.add("store: فشل حفظ الطابور — ${t.javaClass.simpleName}: ${t.message}")
        }
    }
}
