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

    fun all(): List<DownloadTask> = synchronized(lock) { tasks.toList() }

    fun get(id: String): DownloadTask? = synchronized(lock) { tasks.firstOrNull { it.id == id } }

    fun add(t: DownloadTask) = synchronized(lock) { tasks.add(0, t); persist(force = true) }

    fun remove(id: String) = synchronized(lock) { tasks.removeAll { it.id == id }; persist(force = true) }

    fun update(t: DownloadTask) = synchronized(lock) {
        val i = tasks.indexOfFirst { it.id == t.id }
        if (i >= 0) tasks[i] = t else tasks.add(0, t)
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
                synchronized(lock) { scheduled = false }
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
