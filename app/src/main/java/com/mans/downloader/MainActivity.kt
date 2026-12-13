package com.mans.downloader

import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.BitmapFactory
import android.graphics.Color
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.*
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButton
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import kotlinx.coroutines.*
import java.io.File
import java.io.FileInputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID

enum class TaskState { DOWNLOADING, PAUSED, COMPLETED, ERROR }

data class DownloadTask(
    val id: String = UUID.randomUUID().toString().substring(0, 8),
    val url: String,
    var title: String,
    val isAudio: Boolean,
    val quality: String,
    val format: String,
    var progress: Int = 0,
    var status: String = "جاري التجهيز...",
    var state: TaskState = TaskState.DOWNLOADING,
    var userPaused: Boolean = false,
    var userCancelled: Boolean = false,
    var savedUri: Uri? = null
)

class MainActivity : AppCompatActivity() {

    private val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    private var isEngineReady = false
    private var isAudioMode = false
    private var previewStreamUrl: String? = null

    private val tasks = mutableListOf<DownloadTask>()
    private lateinit var adapter: DownloadsAdapter

    private val videoQualities = listOf(
        "أعلى جودة متاحة (Best)",
        "2160p (4K)",
        "1440p (2K)",
        "1080p (Full HD)",
        "720p (HD)",
        "480p",
        "360p",
        "240p",
        "144p"
    )
    private val videoFormats = listOf("mp4", "mkv", "webm")

    private val audioQualities = listOf(
        "320 kbps (أعلى جودة)",
        "192 kbps (متوسطة)",
        "128 kbps (خفيفة)"
    )
    private val audioFormats = listOf("mp3", "m4a", "wav", "flac", "opus")

    private lateinit var urlInput: EditText
    private lateinit var pageHome: View
    private lateinit var pageDownloads: View
    private lateinit var tabHome: MaterialButton
    private lateinit var tabDownloads: MaterialButton
    private lateinit var downloadsHeader: TextView
    private lateinit var emptyQueueText: TextView
    private lateinit var downloadsRecycler: RecyclerView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        val engineStatusText = findViewById<TextView>(R.id.engineStatusText)
        val btnUpdateEngine = findViewById<MaterialButton>(R.id.btnUpdateEngine)
        val btnAppUpdate = findViewById<MaterialButton>(R.id.btnAppUpdate)
        btnAppUpdate.text = "v" + BuildConfig.VERSION_NAME
        btnAppUpdate.setOnClickListener { checkAppUpdate(manual = true) }
        scope.launch {
            delay(2500)
            checkAppUpdate(manual = false)
        }
        urlInput = findViewById(R.id.urlInput)
        val platformBadge = findViewById<TextView>(R.id.platformBadge)
        val btnPaste = findViewById<MaterialButton>(R.id.btnPaste)
        val btnPreview = findViewById<MaterialButton>(R.id.btnPreview)
        val btnClear = findViewById<MaterialButton>(R.id.btnClear)

        val previewCard = findViewById<View>(R.id.previewCard)
        val previewThumb = findViewById<ImageView>(R.id.previewThumb)
        val previewTitle = findViewById<TextView>(R.id.previewTitle)
        val previewMeta = findViewById<TextView>(R.id.previewMeta)
        val btnPlayPreview = findViewById<MaterialButton>(R.id.btnPlayPreview)

        val btnModeVideo = findViewById<MaterialButton>(R.id.btnModeVideo)
        val btnModeAudio = findViewById<MaterialButton>(R.id.btnModeAudio)
        val qualitySpinner = findViewById<Spinner>(R.id.qualitySpinner)
        val formatSpinner = findViewById<Spinner>(R.id.formatSpinner)
        val btnStartDownload = findViewById<MaterialButton>(R.id.btnStartDownload)
        val btnClearFinished = findViewById<MaterialButton>(R.id.btnClearFinished)

        pageHome = findViewById(R.id.pageHome)
        pageDownloads = findViewById(R.id.pageDownloads)
        tabHome = findViewById(R.id.tabHome)
        tabDownloads = findViewById(R.id.tabDownloads)
        downloadsHeader = findViewById(R.id.downloadsHeader)
        emptyQueueText = findViewById(R.id.emptyQueueText)
        downloadsRecycler = findViewById(R.id.downloadsRecycler)

        adapter = DownloadsAdapter(
            tasks,
            onPlay = { task -> playDownloadedTask(task) },
            onPause = { task -> pauseTask(task) },
            onResume = { task -> resumeTask(task) },
            onCancel = { task -> cancelOrDeleteTask(task) }
        )
        downloadsRecycler.layoutManager = LinearLayoutManager(this)
        downloadsRecycler.adapter = adapter

        qualitySpinner.adapter = createDarkAdapter(videoQualities)
        formatSpinner.adapter = createDarkAdapter(videoFormats)

        btnModeVideo.setOnClickListener {
            isAudioMode = false
            btnModeVideo.backgroundTintList = ColorStateList.valueOf(Color.parseColor("#FF3B5C"))
            btnModeVideo.setTextColor(Color.WHITE)
            btnModeAudio.backgroundTintList = ColorStateList.valueOf(Color.parseColor("#1C2230"))
            btnModeAudio.setTextColor(Color.parseColor("#9AA5B8"))
            qualitySpinner.adapter = createDarkAdapter(videoQualities)
            formatSpinner.adapter = createDarkAdapter(videoFormats)
        }

        btnModeAudio.setOnClickListener {
            isAudioMode = true
            btnModeAudio.backgroundTintList = ColorStateList.valueOf(Color.parseColor("#FF3B5C"))
            btnModeAudio.setTextColor(Color.WHITE)
            btnModeVideo.backgroundTintList = ColorStateList.valueOf(Color.parseColor("#1C2230"))
            btnModeVideo.setTextColor(Color.parseColor("#9AA5B8"))
            qualitySpinner.adapter = createDarkAdapter(audioQualities)
            formatSpinner.adapter = createDarkAdapter(audioFormats)
        }

        urlInput.addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(s: Editable?) {
                val u = s?.toString()?.lowercase() ?: ""
                val (label, color) = when {
                    u.contains("youtu") -> "YouTube" to "#E74C3C"
                    u.contains("tiktok") -> "TikTok" to "#000000"
                    u.contains("facebook") || u.contains("fb.watch") -> "Facebook" to "#1877F2"
                    u.contains("instagram") -> "Instagram" to "#E1306C"
                    u.contains("twitter") || u.contains("x.com") -> "X / Twitter" to "#1DA1F2"
                    u.contains("reddit") -> "Reddit" to "#FF4500"
                    else -> "" to ""
                }
                if (label.isNotEmpty()) {
                    platformBadge.text = label
                    platformBadge.setBackgroundColor(Color.parseColor(color))
                    platformBadge.visibility = View.VISIBLE
                } else {
                    platformBadge.visibility = View.GONE
                }
            }
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
        })

        btnPaste.setOnClickListener {
            val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            val clip = clipboard.primaryClip?.getItemAt(0)?.text?.toString()
            if (!clip.isNullOrBlank()) urlInput.setText(extractUrl(clip))
        }

        btnClear.setOnClickListener {
            urlInput.text.clear()
            previewCard.visibility = View.GONE
            previewStreamUrl = null
        }

        // معاينة الفيديو (الصورة + العنوان + المدة + رابط التشغيل)
        btnPreview.setOnClickListener {
            val cleanUrl = extractUrl(urlInput.text.toString())
            if (!isEngineReady || cleanUrl.isEmpty() || !cleanUrl.startsWith("http")) {
                Toast.makeText(this, "حط رابط فيديو صحيح الأول", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }

            previewCard.visibility = View.VISIBLE
            previewTitle.text = "جاري فحص الفيديو وجلب المعاينة..."
            previewMeta.text = ""
            previewThumb.setImageDrawable(null)
            btnPlayPreview.visibility = View.GONE
            previewStreamUrl = null
            btnPreview.isEnabled = false

            scope.launch {
                try {
                    val result = withContext(Dispatchers.IO) {
                        val info = YoutubeDL.getInstance().getInfo(cleanUrl)
                        val bmp = info.thumbnail?.let { loadBitmapFromUrl(it) }
                        Triple(info, bmp, info.url)
                    }
                    val info = result.first
                    val bmp = result.second
                    previewStreamUrl = result.third

                    val durSec = info.duration
                    val durText = if (durSec > 0) String.format("%02d:%02d", durSec / 60, durSec % 60) else "غير محددة"
                    previewTitle.text = info.title ?: "فيديو بدون عنوان"
                    previewMeta.text = "${info.uploader ?: ""}  •  المدة: $durText"
                    if (bmp != null) previewThumb.setImageBitmap(bmp)
                    if (!previewStreamUrl.isNullOrBlank()) {
                        btnPlayPreview.visibility = View.VISIBLE
                    }
                } catch (e: Exception) {
                    previewTitle.text = "تعذر جلب المعاينة"
                    previewMeta.text = e.message?.take(90) ?: "تأكد من الرابط"
                } finally {
                    btnPreview.isEnabled = true
                }
            }
        }

        btnPlayPreview.setOnClickListener {
            val stream = previewStreamUrl
            if (!stream.isNullOrBlank()) {
                showVideoPlayerDialog(Uri.parse(stream), previewTitle.text.toString())
            }
        }

        tabHome.setOnClickListener { showTab(home = true) }
        tabDownloads.setOnClickListener { showTab(home = false) }

        btnClearFinished.setOnClickListener {
            tasks.removeAll { it.state == TaskState.COMPLETED }
            updateQueueUI()
        }

        handleShareIntent(intent)

        // تجهيز المحرك
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    YoutubeDL.getInstance().init(application)
                    FFmpeg.getInstance().init(application)
                }
                isEngineReady = true
                btnStartDownload.isEnabled = true
                engineStatusText.text = "● المحرك جاهز (FFmpeg مفعّل)"
                engineStatusText.setTextColor(Color.parseColor("#2ECC71"))
            } catch (e: Exception) {
                engineStatusText.text = "● خطأ في المحرك: ${e.message}"
                engineStatusText.setTextColor(Color.parseColor("#E74C3C"))
            }
        }

        // زر التحديث (تحديث محرك yt-dlp)
        btnUpdateEngine.setOnClickListener {
            if (!isEngineReady) return@setOnClickListener
            btnUpdateEngine.isEnabled = false
            btnUpdateEngine.text = "..."
            scope.launch {
                try {
                    val status = withContext(Dispatchers.IO) {
                        YoutubeDL.getInstance().updateYoutubeDL(application)
                    }
                    Toast.makeText(this@MainActivity, "تحديث المحرك: $status", Toast.LENGTH_SHORT).show()
                } catch (e: Exception) {
                    Toast.makeText(this@MainActivity, "فشل التحديث: ${e.message}", Toast.LENGTH_SHORT).show()
                } finally {
                    btnUpdateEngine.isEnabled = true
                    btnUpdateEngine.text = "تحديث"
                }
            }
        }

        // بدء تحميل جديد (يدعم تعدد التحميلات في نفس الوقت)
        btnStartDownload.setOnClickListener {
            val cleanUrl = extractUrl(urlInput.text.toString())
            if (cleanUrl.isEmpty() || !cleanUrl.startsWith("http")) {
                Toast.makeText(this, "حط رابط فيديو صحيح الأول", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }

            val task = DownloadTask(
                url = cleanUrl,
                title = cleanUrl.take(55),
                isAudio = isAudioMode,
                quality = qualitySpinner.selectedItem.toString(),
                format = formatSpinner.selectedItem.toString()
            )
            tasks.add(0, task)
            urlInput.text.clear()
            previewCard.visibility = View.GONE
            previewStreamUrl = null
            updateQueueUI()
            showTab(home = false)
            startTaskWorker(task)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleShareIntent(intent)
    }

    private fun handleShareIntent(intent: Intent?) {
        if (intent?.action == Intent.ACTION_SEND && intent.type == "text/plain") {
            val sharedText = intent.getStringExtra(Intent.EXTRA_TEXT)
            if (!sharedText.isNullOrBlank()) {
                urlInput.setText(extractUrl(sharedText))
                showTab(home = true)
            }
        }
    }

    private fun extractUrl(raw: String): String {
        val trimmed = raw.trim()
        return Regex("https?://[^\\s\"'<>]+").find(trimmed)?.value ?: trimmed
    }

    private fun loadBitmapFromUrl(urlStr: String) = try {
        val conn = URL(urlStr).openConnection() as HttpURLConnection
        conn.connectTimeout = 7000
        conn.readTimeout = 7000
        conn.inputStream.use { BitmapFactory.decodeStream(it) }
    } catch (_: Exception) {
        null
    }

    private fun showVideoPlayerDialog(uri: Uri, title: String) {
        val container = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            setPadding(0, 12, 0, 12)
        }
        val videoView = VideoView(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                650
            )
        }
        val controller = MediaController(this)
        controller.setAnchorView(videoView)
        videoView.setMediaController(controller)
        videoView.setVideoURI(uri)
        container.addView(videoView)

        val dialog = AlertDialog.Builder(this)
            .setTitle(title.take(45))
            .setView(container)
            .setNegativeButton("إغلاق") { d, _ ->
                videoView.stopPlayback()
                d.dismiss()
            }
            .create()

        dialog.setOnShowListener { videoView.start() }
        dialog.show()
    }

    private fun playDownloadedTask(task: DownloadTask) {
        val uri = task.savedUri
        if (uri == null) {
            Toast.makeText(this, "الملف محفوظ في Downloads/MansDownloader", Toast.LENGTH_SHORT).show()
            return
        }
        try {
            val mime = if (task.isAudio) "audio/*" else "video/*"
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, mime)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(intent)
        } catch (_: Exception) {
            showVideoPlayerDialog(uri, task.title)
        }
    }

    private fun showTab(home: Boolean) {
        pageHome.visibility = if (home) View.VISIBLE else View.GONE
        pageDownloads.visibility = if (home) View.GONE else View.VISIBLE

        tabHome.backgroundTintList = ColorStateList.valueOf(Color.parseColor(if (home) "#FF3B5C" else "#1C2230"))
        tabHome.setTextColor(if (home) Color.WHITE else Color.parseColor("#8F9BB3"))

        tabDownloads.backgroundTintList = ColorStateList.valueOf(Color.parseColor(if (!home) "#FF3B5C" else "#1C2230"))
        tabDownloads.setTextColor(if (!home) Color.WHITE else Color.parseColor("#8F9BB3"))
    }

    private fun updateQueueUI() {
        val activeCount = tasks.count { it.state == TaskState.DOWNLOADING || it.state == TaskState.PAUSED }
        tabDownloads.text = "📥 التحميلات ($activeCount)"
        downloadsHeader.text = "قائمة التحميلات (${tasks.size})"
        emptyQueueText.visibility = if (tasks.isEmpty()) View.VISIBLE else View.GONE
        downloadsRecycler.visibility = if (tasks.isEmpty()) View.GONE else View.VISIBLE
        adapter.notifyDataSetChanged()
    }

    private fun startTaskWorker(task: DownloadTask) {
        task.userPaused = false
        task.userCancelled = false
        task.state = TaskState.DOWNLOADING
        task.status = "جاري سحب بيانات الفيديو..."
        updateQueueUI()

        scope.launch {
            val taskDir = File(cacheDir, "task_${task.id}")
            if (!taskDir.exists()) taskDir.mkdirs()

            try {
                var finalUri: Uri? = null
                withContext(Dispatchers.IO) {
                    try {
                        val info = YoutubeDL.getInstance().getInfo(task.url)
                        if (!info.title.isNullOrBlank()) {
                            task.title = info.title!!
                            runOnUiThread { adapter.notifyDataSetChanged() }
                        }
                    } catch (_: Exception) {}

                    val request = YoutubeDLRequest(task.url)
                    request.addOption("-o", "${taskDir.absolutePath}/%(title).80s.%(ext)s")
                    request.addOption("--no-playlist")
                    request.addOption("--continue")
                    request.addOption("--geo-bypass")
                    request.addOption("--retries", "3")

                    if (task.isAudio) {
                        val bitrate = task.quality.split(" ")[0]
                        request.addOption("-f", "bestaudio/best")
                        request.addOption("-x")
                        request.addOption("--audio-format", task.format)
                        request.addOption("--audio-quality", "${bitrate}K")
                    } else {
                        if (task.quality.contains("Best")) {
                            request.addOption("-f", "bestvideo+bestaudio/best")
                        } else {
                            val height = task.quality.split("p")[0]
                            request.addOption("-f", "bestvideo[height<=$height]+bestaudio/best[height<=$height]/best")
                        }
                        request.addOption("--merge-output-format", task.format)
                    }

                    YoutubeDL.getInstance().execute(request, task.id) { progress, etaInSeconds, _ ->
                        runOnUiThread {
                            if (progress >= 0) {
                                task.progress = progress.toInt().coerceIn(0, 100)
                                task.status = "جاري التحميل: ${task.progress}%  •  متبقي ${etaInSeconds}ث"
                                adapter.notifyDataSetChanged()
                            }
                        }
                    }

                    val files = taskDir.listFiles()?.filter { it.isFile && !it.name.endsWith(".part") } ?: emptyList()
                    for (file in files) {
                        finalUri = saveFileToDownloads(file)
                    }
                    taskDir.deleteRecursively()
                }

                task.savedUri = finalUri
                task.progress = 100
                task.state = TaskState.COMPLETED
                task.status = "تم التحميل بنجاح ✓ (Downloads/MansDownloader)"
                updateQueueUI()
            } catch (e: Exception) {
                when {
                    task.userCancelled -> {
                        taskDir.deleteRecursively()
                        tasks.remove(task)
                    }
                    task.userPaused -> {
                        task.state = TaskState.PAUSED
                        task.status = "متوقف مؤقتاً عند ${task.progress}% (اضغط استئناف للإكمال)"
                    }
                    else -> {
                        task.state = TaskState.ERROR
                        task.status = "خطأ: ${e.message?.take(85) ?: "تعذر التحميل"}"
                    }
                }
                updateQueueUI()
            }
        }
    }

    private fun pauseTask(task: DownloadTask) {
        if (task.state == TaskState.DOWNLOADING) {
            task.userPaused = true
            task.status = "جاري الإيقاف المؤقت..."
            adapter.notifyDataSetChanged()
            YoutubeDL.getInstance().destroyProcessById(task.id)
        }
    }

    private fun resumeTask(task: DownloadTask) {
        if (task.state == TaskState.PAUSED || task.state == TaskState.ERROR) {
            startTaskWorker(task)
        }
    }

    private fun cancelOrDeleteTask(task: DownloadTask) {
        if (task.state == TaskState.DOWNLOADING) {
            task.userCancelled = true
            task.status = "جاري الإلغاء..."
            adapter.notifyDataSetChanged()
            YoutubeDL.getInstance().destroyProcessById(task.id)
        } else {
            File(cacheDir, "task_${task.id}").deleteRecursively()
            tasks.remove(task)
            updateQueueUI()
        }
    }

    private fun saveFileToDownloads(sourceFile: File): Uri? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, sourceFile.name)
                put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/MansDownloader")
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val uri = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            if (uri != null) {
                contentResolver.openOutputStream(uri)?.use { out ->
                    FileInputStream(sourceFile).use { input -> input.copyTo(out) }
                }
                values.clear()
                values.put(MediaStore.Downloads.IS_PENDING, 0)
                contentResolver.update(uri, values, null, null)
            }
            sourceFile.delete()
            uri
        } else {
            val destDir = File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                "MansDownloader"
            )
            if (!destDir.exists()) destDir.mkdirs()
            val destFile = File(destDir, sourceFile.name)
            sourceFile.copyTo(destFile, overwrite = true)
            sourceFile.delete()
            MediaScannerConnection.scanFile(this, arrayOf(destFile.absolutePath), null, null)
            Uri.fromFile(destFile)
        }
    }

    private fun createDarkAdapter(items: List<String>): ArrayAdapter<String> {
        return object : ArrayAdapter<String>(this, android.R.layout.simple_spinner_dropdown_item, items) {
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val view = super.getView(position, convertView, parent) as TextView
                view.setTextColor(Color.WHITE)
                view.setBackgroundColor(Color.parseColor("#1C2230"))
                return view
            }

            override fun getDropDownView(position: Int, convertView: View?, parent: ViewGroup): View {
                val view = super.getDropDownView(position, convertView, parent) as TextView
                view.setTextColor(Color.WHITE)
                view.setBackgroundColor(Color.parseColor("#141821"))
                return view
            }
        }
    }


    // ================= تحديث التطبيق من جوه التطبيق =================

    private fun checkAppUpdate(manual: Boolean) {
        if (manual) Toast.makeText(this, "بجيب آخر إصدار…", Toast.LENGTH_SHORT).show()
        scope.launch {
            val info = withContext(Dispatchers.IO) {
                runCatching { AppUpdater.fetchLatest() }.getOrNull()
            }
            if (info == null) {
                if (manual) {
                    Toast.makeText(
                        this@MainActivity,
                        "مش قادر أتأكد من التحديثات، اتأكد من الاتصال بالنت",
                        Toast.LENGTH_LONG
                    ).show()
                }
                return@launch
            }
            val current = AppUpdater.currentVersion()
            if (!AppUpdater.isNewer(info.version, current)) {
                if (manual) {
                    Toast.makeText(this@MainActivity, "أنت على أحدث إصدار ($current)", Toast.LENGTH_LONG).show()
                }
                return@launch
            }
            val sizeMb = if (info.sizeBytes > 0) "%.1f ميجا".format(info.sizeBytes / 1048576.0) else "غير معروف"
            val msg = "الإصدار الجديد: ${info.version}\nالمقاس: $sizeMb\n\n${info.notes.take(400)}"
            AlertDialog.Builder(this@MainActivity)
                .setTitle("تحديث التطبيق متاح")
                .setMessage(msg)
                .setPositiveButton("تحميل وتثبيت") { _, _ -> startAppUpdate(info) }
                .setNegativeButton("لاحقاً", null)
                .show()
        }
    }

    private fun startAppUpdate(info: AppUpdater.ReleaseInfo) {
        if (!AppUpdater.canInstallPackages(this)) {
            AlertDialog.Builder(this)
                .setTitle("محتاج إذن التثبيت")
                .setMessage("فعّل «السماح من هذا المصدر» لهذا التطبيق، وبعدها ارجع ودوس زر التحديث تاني.")
                .setPositiveButton("فتح الإعدادات") { _, _ -> AppUpdater.openInstallPermissionSettings(this) }
                .setNegativeButton("إلغاء", null)
                .show()
            return
        }
        val dlg = AlertDialog.Builder(this)
            .setTitle("جاري تحميل التحديث")
            .setMessage("0%")
            .setCancelable(false)
            .create()
        dlg.show()
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    AppUpdater.downloadApk(this@MainActivity, info) { p ->
                        runOnUiThread { dlg.setMessage("$p%") }
                    }
                }
            }
            dlg.dismiss()
            result.onSuccess { file ->
                Toast.makeText(this@MainActivity, "خلص التحميل، كمّل التثبيت", Toast.LENGTH_SHORT).show()
                AppUpdater.installApk(this@MainActivity, file)
            }.onFailure { e ->
                AlertDialog.Builder(this@MainActivity)
                    .setTitle("التحميل فشل")
                    .setMessage(e.message ?: "خطأ غير معروف")
                    .setPositiveButton("حسناً", null)
                    .show()
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        scope.cancel()
    }
}

class DownloadsAdapter(
    private val items: List<DownloadTask>,
    private val onPlay: (DownloadTask) -> Unit,
    private val onPause: (DownloadTask) -> Unit,
    private val onResume: (DownloadTask) -> Unit,
    private val onCancel: (DownloadTask) -> Unit
) : RecyclerView.Adapter<DownloadsAdapter.VH>() {

    class VH(view: View) : RecyclerView.ViewHolder(view) {
        val title: TextView = view.findViewById(R.id.itemTitle)
        val format: TextView = view.findViewById(R.id.itemFormat)
        val progress: ProgressBar = view.findViewById(R.id.itemProgress)
        val status: TextView = view.findViewById(R.id.itemStatus)
        val btnPlayDone: MaterialButton = view.findViewById(R.id.btnPlayDone)
        val btnPause: MaterialButton = view.findViewById(R.id.btnPause)
        val btnResume: MaterialButton = view.findViewById(R.id.btnResume)
        val btnCancel: MaterialButton = view.findViewById(R.id.btnCancel)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val v = LayoutInflater.from(parent.context).inflate(R.layout.item_download, parent, false)
        return VH(v)
    }

    override fun getItemCount() = items.size

    override fun onBindViewHolder(holder: VH, position: Int) {
        val task = items[position]
        holder.title.text = task.title
        holder.format.text = task.format.uppercase()
        holder.progress.progress = task.progress
        holder.status.text = task.status

        val barColor = when (task.state) {
            TaskState.PAUSED -> "#F39C12"
            TaskState.COMPLETED -> "#2ECC71"
            TaskState.ERROR -> "#E74C3C"
            TaskState.DOWNLOADING -> "#FF3B5C"
        }
        holder.progress.progressTintList = ColorStateList.valueOf(Color.parseColor(barColor))

        holder.btnPlayDone.visibility = if (task.state == TaskState.COMPLETED) View.VISIBLE else View.GONE
        holder.btnPause.visibility = if (task.state == TaskState.DOWNLOADING) View.VISIBLE else View.GONE
        holder.btnResume.visibility = if (task.state == TaskState.PAUSED || task.state == TaskState.ERROR) View.VISIBLE else View.GONE
        holder.btnResume.text = if (task.state == TaskState.ERROR) "🔄 إعادة" else "▶ استئناف"
        holder.btnCancel.text = if (task.state == TaskState.DOWNLOADING) "✖ إلغاء" else "🗑 حذف"

        holder.btnPlayDone.setOnClickListener { onPlay(task) }
        holder.btnPause.setOnClickListener { onPause(task) }
        holder.btnResume.setOnClickListener { onResume(task) }
        holder.btnCancel.setOnClickListener { onCancel(task) }
    }
}
