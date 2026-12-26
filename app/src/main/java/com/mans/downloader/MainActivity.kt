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

class MainActivity : AppCompatActivity() {

    private val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    private var isEngineReady = false
    private var isAudioMode = false
    private var previewStreamUrl: String? = null
    private var picker: FormatPicker? = null
    private lateinit var previewCard: View
    private var optTrimStart = ""
    private var optTrimEnd = ""
    private var optSubs = false
    private var optSponsor = false
    private var optEmbedThumb = true
    private lateinit var qualitySpinner: Spinner
    private lateinit var formatSpinner: Spinner

    private val tasks: MutableList<DownloadTask> get() = DownloadStore.tasks

    /** سحب تلقائي: بيتنفذ بعد اللصق أو المشاركة. */
    private var triggerPreview: (() -> Unit)? = null
    private var lastAutoPreviewUrl: String = ""
    private val queueListener: () -> Unit = { runOnUiThread { updateQueueUI() } }
    private lateinit var adapter: DownloadsAdapter

    private val videoQualityItems = listOf(
        FormatPicker.Quality(FormatPicker.AUTO, "أفضل جودة"),
        FormatPicker.Quality("h2160", "2160p (4K)"),
        FormatPicker.Quality("h1440", "1440p (2K)"),
        FormatPicker.Quality("h1080", "1080p (Full HD)"),
        FormatPicker.Quality("h720", "720p (HD)"),
        FormatPicker.Quality("h480", "480p"),
        FormatPicker.Quality("h360", "360p"),
        FormatPicker.Quality("h240", "240p"),
        FormatPicker.Quality("h144", "144p")
    )

    private val audioQualityItems = listOf(
        FormatPicker.Quality("abr_320", "320 kbps (أعلى جودة)"),
        FormatPicker.Quality("abr_192", "192 kbps (متوسطة)"),
        FormatPicker.Quality("abr_128", "128 kbps (خفيفة)")
    )

    private val videoFormats = listOf("mp4", "mkv", "webm")
    private val audioFormats = listOf("mp3", "m4a", "wav", "flac", "opus")

    private lateinit var urlInput: EditText
    private lateinit var pageHome: android.widget.ScrollView
    private lateinit var pageDownloads: View
    private lateinit var downloadsHeader: TextView
    private lateinit var emptyQueueText: TextView
    private lateinit var downloadsRecycler: RecyclerView

    override fun onCreate(savedInstanceState: Bundle?) {
        AppSettings.init(applicationContext)
        androidx.appcompat.app.AppCompatDelegate.setDefaultNightMode(
            if (AppSettings.darkMode) androidx.appcompat.app.AppCompatDelegate.MODE_NIGHT_YES
            else androidx.appcompat.app.AppCompatDelegate.MODE_NIGHT_NO
        )
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        Diag.attach(applicationContext)
        AppSettings.init(applicationContext)
        DownloadStore.init(applicationContext)
        TaskBus.add(queueListener)
        askStoragePermissionIfNeeded()
        askNotificationPermission()

        val engineStatusText = findViewById<TextView>(R.id.engineStatusText)
        val btnSettings = findViewById<MaterialButton>(R.id.btnSettings)
        btnSettings.setOnClickListener { startActivity(Intent(this, SettingsActivity::class.java)) }
        val btnTheme = findViewById<MaterialButton>(R.id.btnTheme)
        btnTheme.text = if (AppSettings.darkMode) "🌙" else "☀️"
        btnTheme.setOnClickListener {
            val next = !AppSettings.darkMode
            AppSettings.darkMode = next
            androidx.appcompat.app.AppCompatDelegate.setDefaultNightMode(
                if (next) androidx.appcompat.app.AppCompatDelegate.MODE_NIGHT_YES
                else androidx.appcompat.app.AppCompatDelegate.MODE_NIGHT_NO
            )
            recreate()
        }
        scope.launch {
            delay(2500)
            UpdateFlow.check(this@MainActivity, manual = false)
        }
        urlInput = findViewById(R.id.urlInput)
        val platformBadge = findViewById<TextView>(R.id.platformBadge)
        val btnPaste = findViewById<MaterialButton>(R.id.btnPaste)
        val btnPreview = findViewById<MaterialButton>(R.id.btnPreview)
        val btnClear = findViewById<MaterialButton>(R.id.btnClear)

        previewCard = findViewById(R.id.previewCard)
        val previewThumb = findViewById<ImageView>(R.id.previewThumb)
        val previewTitle = findViewById<TextView>(R.id.previewTitle)
        val previewMeta = findViewById<TextView>(R.id.previewMeta)
        val btnPlayPreview = findViewById<MaterialButton>(R.id.btnPlayPreview)

        val btnModeVideo = findViewById<MaterialButton>(R.id.btnModeVideo)
        val btnModeAudio = findViewById<MaterialButton>(R.id.btnModeAudio)
        qualitySpinner = findViewById(R.id.qualitySpinner)
        formatSpinner = findViewById(R.id.formatSpinner)
        val btnStartDownload = findViewById<MaterialButton>(R.id.btnStartDownload)
        val btnClearFinished = findViewById<MaterialButton>(R.id.btnClearFinished)

        pageHome = findViewById(R.id.pageHome)
        pageDownloads = findViewById(R.id.pageDownloads)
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

        qualitySpinner.adapter = createPickerAdapter(videoQualityItems)
        formatSpinner.adapter = createDarkAdapter(videoFormats)

        btnModeVideo.setOnClickListener {
            isAudioMode = false
            btnModeVideo.backgroundTintList = ColorStateList.valueOf(Color.parseColor("#FF3B5C"))
            btnModeVideo.setTextColor(Color.WHITE)
            btnModeAudio.backgroundTintList = ColorStateList.valueOf(Color.parseColor("#1C2230"))
            btnModeAudio.setTextColor(Color.parseColor("#9AA5B8"))
            qualitySpinner.adapter = createPickerAdapter(videoQualityItems)
            formatSpinner.adapter = createDarkAdapter(videoFormats)
        }

        btnModeAudio.setOnClickListener {
            isAudioMode = true
            btnModeAudio.backgroundTintList = ColorStateList.valueOf(Color.parseColor("#FF3B5C"))
            btnModeAudio.setTextColor(Color.WHITE)
            btnModeVideo.backgroundTintList = ColorStateList.valueOf(Color.parseColor("#1C2230"))
            btnModeVideo.setTextColor(Color.parseColor("#9AA5B8"))
            qualitySpinner.adapter = createPickerAdapter(audioQualityItems)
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
            if (!clip.isNullOrBlank()) {
                urlInput.setText(extractUrl(clip))
                // سحب تلقائي فورًا بعد اللصق بدل ما يضغط «معاينة» كل مرة
                urlInput.postDelayed({ triggerPreview?.invoke() }, 150)
            }
        }

        btnClear.setOnClickListener {
            urlInput.text.clear()
            previewCard.visibility = View.GONE
            previewStreamUrl = null
        }

        triggerPreview = {
            val now = extractUrl(urlInput.text.toString())
            // منع التكرار: مش بنعيد المعاينة لنفس اللينك، ومش بنعملها وفيه تحميل شغال
            if (now.startsWith("http") && now != lastAutoPreviewUrl && DownloadStore.activeCount() == 0 && btnPreview.isEnabled) {
                lastAutoPreviewUrl = now
                btnPreview.performClick()
            }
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
                        val finalUrl = UrlResolver.resolve(cleanUrl)
                        Diag.add("preview: $finalUrl | yt-dlp=${Engine.version(this@MainActivity)}")
                        // الافتراضي دائمًا بدون جلسة دخول. لا نجرّب الكوكيز إلا لو رسالة المحرك
                        // نفسها تشير إلى مصادقة مطلوبة؛ الكوكيز القديمة لا ينبغي أن تكسر رابطًا عامًا.
                        var attempt = runCatching {
                            Engine.info(this@MainActivity, finalUrl, useCookies = false)
                        }
                        var lastErr = attempt.exceptionOrNull()
                        if (attempt.isFailure && !AppSettings.cookiesText.isNullOrBlank() &&
                            shouldRetryWithCookies(lastErr?.message.orEmpty())
                        ) {
                            Diag.add("preview: المنصة طلبت مصادقة — محاولة واحدة بالكوكيز المحفوظة")
                            attempt = runCatching {
                                Engine.info(this@MainActivity, finalUrl, useCookies = true)
                            }
                            lastErr = attempt.exceptionOrNull()
                        }
                        if (attempt.isFailure) {
                            // بدائل فيسبوك تُجرّب أولًا كروابط عامة بلا كوكيز، ثم كوكيز فقط
                            // عند ظهور خطأ مصادقة صريح.
                            for (alt in FbFix.alternates(finalUrl, lastErr?.message.orEmpty())) {
                                Diag.add("preview: بجرب لينك بديل $alt")
                                attempt = runCatching {
                                    Engine.info(this@MainActivity, alt, useCookies = false)
                                }
                                lastErr = attempt.exceptionOrNull()
                                if (attempt.isFailure && !AppSettings.cookiesText.isNullOrBlank() &&
                                    shouldRetryWithCookies(lastErr?.message.orEmpty())
                                ) {
                                    Diag.add("preview: البديل طلب مصادقة — محاولة بالكوكيز")
                                    attempt = runCatching {
                                        Engine.info(this@MainActivity, alt, useCookies = true)
                                    }
                                    lastErr = attempt.exceptionOrNull()
                                }
                                if (attempt.isSuccess) break
                            }
                        }
                        val info = attempt.getOrElse { throw it }
                        val bmp = info.thumbnail?.let { loadBitmapFromUrl(it) }
                        Triple(info, bmp, pickBestPlayableStream(info))
                    }
                    val info = result.first
                    val bmp = result.second
                    previewStreamUrl = result.third
                    picker = FormatPicker(info.formats ?: arrayListOf(), Engine.ffmpegReady)
                    refreshFormatSpinners()

                    val durSec = info.duration
                    val durText = if (durSec > 0) String.format("%02d:%02d", durSec / 60, durSec % 60) else "غير محددة"
                    previewTitle.text = info.title ?: "فيديو بدون عنوان"
                    previewMeta.text = "${info.uploader ?: ""}  •  المدة: $durText"
                    if (bmp != null) previewThumb.setImageBitmap(bmp)
                    if (!previewStreamUrl.isNullOrBlank()) {
                        btnPlayPreview.visibility = View.VISIBLE
                    }
                } catch (e: Exception) {
                    Diag.add("preview: فشل نهائي على ${cleanUrl.take(180)}")
                    Diag.addError(e)
                    val raw = e.message ?: e.toString()
                    val hint = FbFix.arabicHint(raw, cleanUrl) ?: generalExtractionHint(raw)
                    previewTitle.text = "تعذر جلب المعاينة"
                    previewMeta.text = hint
                    previewMeta.setOnClickListener(null)
                    if (hint.contains("كوكيز")) {
                        previewMeta.text = hint + "\n(اضغط هنا لفتح الإعدادات)"
                        previewMeta.setOnClickListener {
                            startActivity(Intent(this@MainActivity, SettingsActivity::class.java))
                        }
                    }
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


        btnClearFinished.setOnClickListener {
            tasks.filter { it.state == TaskState.COMPLETED || it.state == TaskState.ERROR }.map { it.id }.forEach { DownloadStore.remove(it) }
            updateQueueUI()
        }

        handleShareIntent(intent)

        // تجهيز المحرك
        scope.launch {
            try {
                withContext(Dispatchers.IO) { Engine.ensure(application) }
                // تحديث المحرك التلقائي (٢٤ ساعة) — بيعتذر لو فيه تحميل شغال
                scope.launch {
                    val r = withContext(Dispatchers.IO) { runCatching { Engine.autoUpdateIfDue(applicationContext) }.getOrDefault("skip") }
                    if (r == "ok" || r == "rolled-back") Diag.add("engine: نتيجة التحديث التلقائي = $r")
                }
                isEngineReady = true
                btnStartDownload.isEnabled = true
                engineStatusText.text = "● المحرك جاهز (${Engine.version(application)})"
                engineStatusText.setTextColor(Color.parseColor("#2ECC71"))
            } catch (e: Exception) {
                engineStatusText.text = "● خطأ في المحرك: ${e.message}"
                engineStatusText.setTextColor(Color.parseColor("#E74C3C"))
            }
        }

        // بدء تحميل جديد — بيقبل أكتر من رابط (كل واحد في سطر)
        btnStartDownload.setOnClickListener { startDownloadsFromInput() }
        findViewById<MaterialButton>(R.id.btnAdvanced).setOnClickListener { showAdvancedOptions() }
    }

    private fun urlsFromInput(): List<String> {
        val raw = urlInput.text.toString()
        val found = LinkedHashSet<String>()
        Regex("https?://[^\\s\"'<>]+").findAll(raw).forEach {
            found.add(it.value.trim().trimEnd(',', '،', ')'))
        }
        return found.toList()
    }

    private fun startDownloadsFromInput() {
        val urls = urlsFromInput()
        if (urls.isEmpty()) {
            Toast.makeText(this, "حط رابط فيديو صحيح الأول", Toast.LENGTH_SHORT).show()
            return
        }
        val withList = urls.firstOrNull { PlaylistHelper.hasPlaylistParam(it) }
        if (withList != null) {
            askPlaylist(withList, urls)
        } else {
            enqueueAll(urls)
        }
    }

    private fun askPlaylist(url: String, allUrls: List<String>) {
        AlertDialog.Builder(this)
            .setTitle("الرابط فيه قائمة تشغيل")
            .setMessage("تحمّل القائمة كلها، ولا تختار فيديوهات معينة؟")
            .setPositiveButton("القائمة كلها") { _, _ -> enqueueAll(allUrls, playlist = true) }
            .setNeutralButton("اختار من القائمة") { _, _ -> chooseFromPlaylist(url, allUrls) }
            .setNegativeButton("الفيديو بس") { _, _ -> enqueueAll(allUrls) }
            .show()
    }

    private fun chooseFromPlaylist(url: String, allUrls: List<String>) {
        Toast.makeText(this, "بجيب عناصر القائمة…", Toast.LENGTH_SHORT).show()
        scope.launch {
            val entries = withContext(Dispatchers.IO) {
                runCatching { PlaylistHelper.list(url) }.getOrDefault(emptyList())
            }
            if (entries.isEmpty()) {
                Toast.makeText(
                    this@MainActivity,
                    "مقدرتش أجيب عناصر القائمة — جرّب «القائمة كلها» أو الفيديو بس",
                    Toast.LENGTH_LONG
                ).show()
                return@launch
            }
            val labels = entries.map { it.title.take(70) }.toTypedArray()
            val checked = BooleanArray(entries.size) { false }
            AlertDialog.Builder(this@MainActivity)
                .setTitle("اختار من القائمة (${entries.size} فيديو)")
                .setMultiChoiceItems(labels, checked) { _, which, isChecked -> checked[which] = isChecked }
                .setPositiveButton("تحميل المختار") { _, _ ->
                    val chosen = entries.filterIndexed { i, _ -> checked[i] }.map { it.url }
                    if (chosen.isEmpty()) {
                        Toast.makeText(this@MainActivity, "مختارتش حاجة", Toast.LENGTH_SHORT).show()
                    } else {
                        enqueueAll(chosen)
                    }
                }
                .setNegativeButton("إلغاء", null)
                .show()
        }
    }

    /** لا نطلب كوكيز لمجرد فشل الاستخراج؛ فقط عند وجود علامة مصادقة واضحة. */
    private fun shouldRetryWithCookies(error: String): Boolean {
        if (error.isBlank()) return false
        if (FbFix.requiresCookies(error)) return true
        val low = error.lowercase()
        return low.contains("login_required") ||
            low.contains("please log in") ||
            low.contains("please sign in") ||
            low.contains("you must log in") ||
            low.contains("authentication required") ||
            low.contains("not logged in") ||
            low.contains("cookies are required")
    }

    private fun generalExtractionHint(error: String): String {
        val low = error.lowercase()
        return when {
            low.contains("http error 403") || low.contains("forbidden") ->
                "المنصة رفضت طلب التحميل (403). ده مش معناه تلقائيًا إن الفيديو محتاج تسجيل دخول؛ حدّث المحرك وجرّب بعد شوية."
            low.contains("http error 429") || low.contains("too many requests") ->
                "المنصة حظرت الطلبات مؤقتًا بسبب كثرتها. استنى شوية وجرّب تاني."
            low.contains("unsupported url") ->
                "المحرك مش متعرف على صيغة الرابط دي حاليًا. افتح الفيديو من التطبيق الأصلي وانسخ رابط المشاركة الكامل."
            low.contains("timed out") || low.contains("timeout") || low.contains("unable to download webpage") ->
                "الاتصال بالمنصة اتأخر أو فشل. اتأكد من الإنترنت وجرّب تاني."
            low.contains("login") || low.contains("sign in") || low.contains("registered users") ->
                "المنصة بتطلب تسجيل دخول لهذا المحتوى تحديدًا. الروابط العامة لا تحتاج كوكيز."
            else -> {
                val detail = error.lineSequence().firstOrNull { it.isNotBlank() }?.take(150).orEmpty()
                if (detail.isBlank()) "تعذر استخراج بيانات الفيديو. افتح التشخيص لمعرفة سبب الفشل بالتحديد."
                else "تعذر استخراج بيانات الفيديو من المنصة. التفاصيل: $detail"
            }
        }
    }

    /** محدد -f من مفتاح الجودة، لما المستخدم يختار قبل ما يعمل معاينة. */
    private fun selectorForKey(key: String?, audio: Boolean): String {
        if (audio) return "bestaudio/best"
        val k = key ?: FormatPicker.AUTO
        if (k == FormatPicker.AUTO) return if (Engine.ffmpegReady) "bv*+ba/b" else "b"
        val h = k.removePrefix("h").toIntOrNull()
            ?: return if (Engine.ffmpegReady) "bv*+ba/b" else "b"
        return if (Engine.ffmpegReady) "bv*[height<=$h]+ba/b[height<=$h]" else "b[height<=$h]"
    }

    private fun enqueueAll(urls: List<String>, playlist: Boolean = false) {
        val q = qualitySpinner.selectedItem as? FormatPicker.Quality
        val ext = (formatSpinner.selectedItem as? String)
            ?: if (isAudioMode) "m4a" else "mp4"
        val choice = picker?.resolve(if (isAudioMode) 1 else 0, q?.key ?: FormatPicker.AUTO, ext)
            ?: FormatPicker.Choice(
                selectorForKey(q?.key, isAudioMode),
                ext, isAudioMode, q?.label ?: "أفضل جودة"
            )
        urls.forEach { link ->
            val task = DownloadTask(
                url = link,
                title = link.take(55),
                isAudio = isAudioMode,
                quality = choice.label,
                format = choice.ext,
                selector = choice.formatId,
                playlist = playlist,
                trimStart = optTrimStart,
                trimEnd = optTrimEnd,
                subs = optSubs,
                sponsor = optSponsor,
                embedThumb = optEmbedThumb
            )
            DownloadStore.add(task)
            DownloadService.startTask(this, task.id)
        }
        urlInput.text.clear()
        previewCard.visibility = View.GONE
        previewStreamUrl = null
        updateQueueUI()
        showTab(home = false)
        Toast.makeText(this, "بدأ ${urls.size} تحميل", Toast.LENGTH_SHORT).show()
    }

    /** خيارات متقدمة: قص جزء، ترجمة، تخطي الرعاية، غلاف الصوت. */
    private fun showAdvancedOptions() {
        val pad = (16 * resources.displayMetrics.density).toInt()
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
        }
        box.addView(TextView(this).apply {
            text = "خيارات متقدمة"
            textSize = 17f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextColor(androidx.core.content.ContextCompat.getColor(this@MainActivity, R.color.text_primary))
        })
        box.addView(TextView(this).apply {
            text = "قص جزء من الفيديو (اتركه فاضي للتحميل كامل) — الصيغة mm:ss أو hh:mm:ss"
            textSize = 12f
            setTextColor(androidx.core.content.ContextCompat.getColor(this@MainActivity, R.color.text_muted))
            setPadding(0, pad / 2, 0, 0)
        })
        val fromBox = EditText(this).apply {
            hint = "من (مثال 1:20)"
            setText(optTrimStart)
            setTextColor(androidx.core.content.ContextCompat.getColor(this@MainActivity, R.color.text_primary))
            inputType = android.text.InputType.TYPE_CLASS_TEXT
        }
        val toBox = EditText(this).apply {
            hint = "إلى (مثال 2:45)"
            setText(optTrimEnd)
            setTextColor(androidx.core.content.ContextCompat.getColor(this@MainActivity, R.color.text_primary))
            inputType = android.text.InputType.TYPE_CLASS_TEXT
        }
        box.addView(fromBox)
        box.addView(toBox)
        val subsSwitch = Switch(this).apply {
            text = "تحميل الترجمة (عربي/إنجليزي)"
            isChecked = optSubs
            setTextColor(androidx.core.content.ContextCompat.getColor(this@MainActivity, R.color.text_primary))
        }
        val sponsorSwitch = Switch(this).apply {
            text = "تخطي مقاطع الرعاية (يوتيوب)"
            isChecked = optSponsor
            setTextColor(androidx.core.content.ContextCompat.getColor(this@MainActivity, R.color.text_primary))
        }
        val thumbSwitch = Switch(this).apply {
            text = "ضمّن غلاف الفيديو في ملفات الصوت"
            isChecked = optEmbedThumb
            setTextColor(androidx.core.content.ContextCompat.getColor(this@MainActivity, R.color.text_primary))
        }
        box.addView(subsSwitch)
        box.addView(sponsorSwitch)
        box.addView(thumbSwitch)
        val done = com.google.android.material.button.MaterialButton(this).apply {
            text = "تم"
            setOnClickListener { }
        }
        box.addView(done)

        val sheet = com.google.android.material.bottomsheet.BottomSheetDialog(this)
        sheet.setContentView(box)
        done.setOnClickListener {
            optTrimStart = fromBox.text.toString().trim()
            optTrimEnd = toBox.text.toString().trim()
            optSubs = subsSwitch.isChecked
            optSponsor = sponsorSwitch.isChecked
            optEmbedThumb = thumbSwitch.isChecked
            Diag.add("options: قص='$optTrimStart'-'$optTrimEnd' subs=$optSubs sponsor=$optSponsor thumb=$optEmbedThumb")
            Toast.makeText(this, "الخيارات اتحفظت للتحميل الجاي", Toast.LENGTH_SHORT).show()
            sheet.dismiss()
        }
        sheet.show()
    }

    override fun onBackPressed() {
        if (pageDownloads.visibility == View.VISIBLE) {
            showTab(home = true)
        } else {
            @Suppress("DEPRECATION")
            super.onBackPressed()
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
                urlInput.postDelayed({ triggerPreview?.invoke() }, 300)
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

    /** أفضل ستريم قابل للتشغيل: ملف فيه صوت وفيديو مع بعض، وإلا أعلى جودة فيديو. */
    private fun pickBestPlayableStream(info: com.yausername.youtubedl_android.mapper.VideoInfo): String? {
        val formats = info.formats ?: return info.url
        val muxed = formats.filter {
            (it.vcodec ?: "none") != "none" && (it.acodec ?: "none") != "none" && !it.url.isNullOrBlank()
        }.maxByOrNull { it.height }
        if (muxed?.url != null) return muxed.url
        val videoOnly = formats.filter { (it.vcodec ?: "none") != "none" && !it.url.isNullOrBlank() }
            .maxByOrNull { it.height }
        return videoOnly?.url ?: info.url
    }

    /** هيدرز حقيقية للمشغل: بعض المواقع بترفض التشغيل من غير UA و Referer و كوكيز. */
    private fun playHeadersFor(url: String): Map<String, String> {
        val h = mutableMapOf("User-Agent" to Engine.UA)
        runCatching {
            val u = java.net.URL(url)
            h["Referer"] = "${u.protocol}://${u.host}/"
            val host = u.host ?: "facebook.com"
            val raw = AppSettings.cookiesText.trim()
            if (raw.isNotEmpty()) Cookies.headerForHost(raw, host)?.let { h["Cookie"] = it }
        }
        return h
    }

    private fun showVideoPlayerDialog(uri: Uri, title: String) {
        val playerView = androidx.media3.ui.PlayerView(this).apply {
            layoutParams = FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, 640)
            setShowBuffering(androidx.media3.ui.PlayerView.SHOW_BUFFERING_ALWAYS)
        }
        val headers = playHeadersFor(uri.toString())
        val dataSourceFactory = androidx.media3.datasource.DefaultHttpDataSource.Factory()
            .setDefaultRequestProperties(headers)
            .setUserAgent(Engine.UA)
        val mediaSourceFactory = androidx.media3.exoplayer.source.DefaultMediaSourceFactory(dataSourceFactory)
        val player = androidx.media3.exoplayer.ExoPlayer.Builder(this)
            .setMediaSourceFactory(mediaSourceFactory)
            .build()
        playerView.player = player
        player.setMediaItem(androidx.media3.common.MediaItem.fromUri(uri))
        player.prepare()
        player.playWhenReady = true

        val container = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            addView(playerView)
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle(title.take(45))
            .setView(container)
            .setNegativeButton("إغلاق") { d, _ ->
                runCatching { player.release() }
                d.dismiss()
            }
            .create()
        dialog.setOnDismissListener { runCatching { player.release() } }
        dialog.show()
    }

    private fun playDownloadedTask(task: DownloadTask) {
        val uri = task.savedUri()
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

    /** شاشة واحدة: مفيش تابات — showTab(false) بتنزل لقسم التحميلات بس. */
    private fun showTab(home: Boolean) {
        if (home) return
        pageDownloads.post {
            runCatching { pageHome.smoothScrollTo(0, pageDownloads.top) }
        }
    }

    private fun updateQueueUI() {
        val activeCount = tasks.count { it.state == TaskState.DOWNLOADING || it.state == TaskState.PAUSED }
        downloadsHeader.text = "قائمة التحميلات (${tasks.size})" +
            if (activeCount > 0) " — شغال $activeCount" else ""
        emptyQueueText.visibility = if (tasks.isEmpty()) View.VISIBLE else View.GONE
        downloadsRecycler.visibility = if (tasks.isEmpty()) View.GONE else View.VISIBLE
        adapter.notifyDataSetChanged()
    }

    /** يبني قوائم الجودة والصيغة من الصيغ اللي المحرك رجّعها فعلًا، وبيحافظ على اختيار المستخدم. */
    private fun refreshFormatSpinners() {
        val p = picker ?: return
        val kind = if (isAudioMode) 1 else 0
        val qualities = p.qualities(kind)
        if (qualities.isEmpty()) return
        val wanted = (qualitySpinner.selectedItem as? FormatPicker.Quality)?.key
        qualitySpinner.adapter = createPickerAdapter(qualities)
        val chosen = qualities.firstOrNull { it.key == wanted }
            ?: closestQuality(qualities, wanted)
            ?: qualities.first()
        val idx = qualities.indexOf(chosen)
        if (idx >= 0) qualitySpinner.setSelection(idx)
        if (wanted != null && wanted != chosen.key && wanted != FormatPicker.AUTO) {
            Toast.makeText(
                this,
                "الفيديو ده مافيهوش ${wanted.removePrefix("h")}p — أقرب متاح: ${chosen.label}",
                Toast.LENGTH_LONG
            ).show()
        }
        formatSpinner.adapter = createDarkAdapter(p.extensions(kind, chosen.key))
        qualitySpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                val key = qualities.getOrNull(position)?.key ?: return
                formatSpinner.adapter = createDarkAdapter(p.extensions(kind, key))
            }

            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }
    }

    /** أقرب جودة متاحة لا تتجاوز المطلوب، وإلا أقل جودة متاحة. */
    private fun closestQuality(list: List<FormatPicker.Quality>, wanted: String?): FormatPicker.Quality? {
        val h = wanted?.removePrefix("h")?.toIntOrNull() ?: return null
        val heights = list.mapNotNull { q ->
            q.key.removePrefix("h").toIntOrNull()?.takeIf { it > 0 }?.let { it to q }
        }
        return heights.filter { it.first <= h }.maxByOrNull { it.first }?.second
            ?: heights.minByOrNull { it.first }?.second
    }

    private fun pauseTask(task: DownloadTask) {
        DownloadService.command(this, DownloadService.ACTION_PAUSE, task.id)
    }

    private fun resumeTask(task: DownloadTask) {
        DownloadService.command(this, DownloadService.ACTION_RESUME, task.id)
    }

    private fun cancelOrDeleteTask(task: DownloadTask) {
        DownloadService.command(this, DownloadService.ACTION_CANCEL, task.id)
    }

    /** أندرويد ٨ و٩ محتاجين صلاحية كتابة خارجية وقت التشغيل عشان الحفظ في المعرض ينجح. */
    private fun askStoragePermissionIfNeeded() {
        if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P) {
            if (checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE) !=
                android.content.pm.PackageManager.PERMISSION_GRANTED
            ) {
                runCatching {
                    requestPermissions(arrayOf(android.Manifest.permission.WRITE_EXTERNAL_STORAGE), 8)
                }
            }
        }
    }

    private fun askNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) !=
                android.content.pm.PackageManager.PERMISSION_GRANTED
            ) {
                runCatching {
                    requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 7)
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        updateQueueUI()
    }

    private fun createPickerAdapter(items: List<FormatPicker.Quality>): ArrayAdapter<FormatPicker.Quality> {
        return object : ArrayAdapter<FormatPicker.Quality>(this, android.R.layout.simple_spinner_dropdown_item, items) {
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val view = super.getView(position, convertView, parent) as TextView
                // لازم نكتب النص بنفسنا: الافتراضي بيطبع toString() فيظهر Quality(key=__auto__)
                view.text = items.getOrNull(position)?.label ?: ""
                view.setTextColor(Color.WHITE)
                view.setBackgroundColor(androidx.core.content.ContextCompat.getColor(this@MainActivity, R.color.bg_surface_2))
                return view
            }

            override fun getDropDownView(position: Int, convertView: View?, parent: ViewGroup): View {
                val view = super.getDropDownView(position, convertView, parent) as TextView
                view.text = items.getOrNull(position)?.label ?: ""
                view.setTextColor(Color.WHITE)
                view.setBackgroundColor(androidx.core.content.ContextCompat.getColor(this@MainActivity, R.color.bg_surface))
                return view
            }
        }
    }

    private fun createDarkAdapter(items: List<String>): ArrayAdapter<String> {
        return object : ArrayAdapter<String>(this, android.R.layout.simple_spinner_dropdown_item, items) {
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val view = super.getView(position, convertView, parent) as TextView
                view.setTextColor(Color.WHITE)
                view.setBackgroundColor(androidx.core.content.ContextCompat.getColor(this@MainActivity, R.color.bg_surface_2))
                return view
            }

            override fun getDropDownView(position: Int, convertView: View?, parent: ViewGroup): View {
                val view = super.getDropDownView(position, convertView, parent) as TextView
                view.setTextColor(Color.WHITE)
                view.setBackgroundColor(androidx.core.content.ContextCompat.getColor(this@MainActivity, R.color.bg_surface))
                return view
            }
        }
    }


    override fun onDestroy() {
        super.onDestroy()
        TaskBus.remove(queueListener)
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
            TaskState.QUEUED -> "#5DADE2"
            TaskState.DOWNLOADING -> "#FF3B5C"
        }
        holder.progress.progressTintList = ColorStateList.valueOf(Color.parseColor(barColor))

        holder.btnPlayDone.visibility = if (task.state == TaskState.COMPLETED) View.VISIBLE else View.GONE
        holder.btnPause.visibility =
            if (task.state == TaskState.DOWNLOADING || task.state == TaskState.QUEUED) View.VISIBLE else View.GONE
        holder.btnResume.visibility = if (task.state == TaskState.PAUSED || task.state == TaskState.ERROR) View.VISIBLE else View.GONE
        holder.btnResume.text = if (task.state == TaskState.ERROR) "🔄 إعادة" else "▶ استئناف"
        holder.btnCancel.text = if (task.state == TaskState.DOWNLOADING) "✖ إلغاء" else "🗑 حذف"

        holder.btnPlayDone.setOnClickListener { onPlay(task) }
        holder.btnPause.setOnClickListener { onPause(task) }
        holder.btnResume.setOnClickListener { onResume(task) }
        holder.btnCancel.setOnClickListener { onCancel(task) }
    }
}
