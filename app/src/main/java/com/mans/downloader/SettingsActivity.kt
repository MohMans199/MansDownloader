package com.mans.downloader

import android.content.Intent
import android.os.Bundle
import android.text.InputType
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat

/** شاشة الإعدادات — بألوان الثيم (نهاري/ليلي). */
class SettingsActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AppSettings.init(applicationContext)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(40, 40, 40, 60)
            setBackgroundColor(col(R.color.bg_main))
        }

        root.addView(label("الإعدادات", 20f, R.color.text_primary, true))

        // عدد التحميلات المتوازية
        root.addView(label("عدد التحميلات في نفس الوقت: ١ إلى ٤", 13f, R.color.text_muted, false, top = 18))
        val parallelText = label("الحالي: ${AppSettings.maxParallel}", 14f, R.color.text_primary, true)
        root.addView(parallelText)
        val seek = SeekBar(this).apply {
            max = 3
            progress = AppSettings.maxParallel - 1
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    parallelText.text = "الحالي: ${p + 1}"
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        }
        root.addView(seek)

        // حد السرعة
        root.addView(label("حد السرعة (فاضي = بدون حد، مثال: 1M أو 500K)", 13f, R.color.text_muted, false, top = 20))
        val speed = edit(AppSettings.speedLimit, "بدون حد")
        root.addView(speed)

        // مجلد الحفظ
        root.addView(label("مجلد الحفظ داخل Downloads", 13f, R.color.text_muted, false, top = 20))
        val folder = edit(AppSettings.saveFolder, "MansDownloader")
        root.addView(folder)

        // تحديث المحرك التلقائي (مقفول افتراضيًا)
        root.addView(label("تحديث محرك yt-dlp تلقائيًا كل ٢٤ ساعة", 13f, R.color.text_muted, false, top = 20))
        val autoSwitch = android.widget.Switch(this).apply {
            isChecked = AppSettings.autoUpdateEngine
            setTextColor(col(R.color.text_primary))
            text = if (isChecked) "مفعّل" else "مقفول (الأفضل)"
            setOnCheckedChangeListener { _, v ->
                AppSettings.autoUpdateEngine = v
                text = if (v) "مفعّل" else "مقفول (الأفضل)"
            }
        }
        root.addView(autoSwitch)
        root.addView(label("سيبها مقفولة إلا لو فيه مشكلة معروفة في المحرك — التحديث بيغيّر المحرك اللي التحميل بيعتمد عليه.", 11f, R.color.text_muted, false))

        // مصدر التحديث البديل
        root.addView(label("مصدر التحديث (لينك APK مباشر — سيبها فاضية لجيت هاب)", 13f, R.color.text_muted, false, top = 20))
        val updateSrc = edit(AppSettings.updateSource, "https://example.com/MansDownloader.apk")
        root.addView(updateSrc)

        // كوكيز
        root.addView(label("كوكيز فيسبوك (اختياري) — الصق كوكيز المتصفح بصيغة Netscape", 13f, R.color.text_muted, false, top = 22))
        val cookiesBox = EditText(this).apply {
            setText(AppSettings.cookiesText)
            hint = "# Netscape HTTP Cookie File"
            setTextColor(col(R.color.text_primary))
            setHintTextColor(col(R.color.text_muted))
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            minLines = 3
        }
        root.addView(cookiesBox)
        root.addView(label("بتتخزن على الجهاز بس، ومش بتتبعت لأي مكان.", 11f, R.color.text_muted, false))
        root.addView(label(
            "إزاي تجيب الكوكيز:\n" +
                "١) على الكمبيوتر: نزّل إضافة «Get cookies.txt LOCALLY» في كروم/فايرفوكس.\n" +
                "٢) افتح الموقع وانت مسجّل دخول، ودوس على الإضافة → Export.\n" +
                "٣) هينزل ملف cookies.txt — انقله للموبايل واستورده بالزر تحت.\n" +
                "٤) أو افتح الملف وانسخ محتواه والصقه في الخانة اللي فوق.\n" +
                "الكوكيز بتموّت بعد فترة، فلو التحميل رجع يفشل جدّدها بنفس الطريقة.",
            11.5f, R.color.text_muted, false, top = 6
        ))
        root.addView(button("استيراد ملف كوكيز", R.color.bg_surface_2) {
            val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "*/*"
            }
            runCatching { startActivityForResult(intent, 21) }
        })

        // مفاتيح
        val wifiOnly = toggle("تحميل على واي فاي بس (مش بيستخدم بيانات الموبايل)", AppSettings.wifiOnly, top = 24)
        root.addView(wifiOnly)
        val embedThumb = toggle("ضمّن غلاف الفيديو في ملفات الصوت (mp3)", AppSettings.embedThumbnail)
        root.addView(embedThumb)
        val notif = toggle("إظهار إشعار التحميل", AppSettings.notificationsEnabled)
        root.addView(notif)
        val sponsor = toggle("تخطي مقاطع الرعاية (YouTube)", AppSettings.skipSponsor)
        root.addView(sponsor)
        val subs = toggle("تنزيل الترجمة العربية/الإنجليزية", AppSettings.downloadSubs)
        root.addView(subs)

        root.addView(button("حفظ", R.color.launcher_bg) {
            AppSettings.maxParallel = seek.progress + 1
            AppSettings.speedLimit = speed.text.toString().trim()
            AppSettings.saveFolder = folder.text.toString().trim()
            AppSettings.updateSource = updateSrc.text.toString().trim()
            AppSettings.cookiesText = cookiesBox.text.toString()
            AppSettings.wifiOnly = wifiOnly.isChecked
            AppSettings.embedThumbnail = embedThumb.isChecked
            AppSettings.notificationsEnabled = notif.isChecked
            AppSettings.skipSponsor = sponsor.isChecked
            AppSettings.downloadSubs = subs.isChecked
            Toast.makeText(this, "اتحفظت الإعدادات", Toast.LENGTH_SHORT).show()
            finish()
        })

        root.addView(label("الإصدار ${BuildConfig.VERSION_NAME} (code ${BuildConfig.VERSION_CODE})", 13f, R.color.text_primary, true, top = 24))
        root.addView(label(
            AppSettings.lastUpdateStatus.ifBlank { "لسه مفيش فحص تحديث" },
            12f, R.color.text_muted, false
        ))
        root.addView(button("فحص التحديثات", R.color.launcher_bg) {
            UpdateFlow.check(this, manual = true)
        })
        root.addView(button("تحديث محرك yt-dlp", R.color.bg_surface_2) {
            Toast.makeText(this, "بحدّث المحرك…", Toast.LENGTH_SHORT).show()
            Thread {
                val msg = runCatching { Engine.updateEngine(applicationContext) }
                    .getOrElse { "فشل: ${it.message}" }
                runOnUiThread { Toast.makeText(this, msg, Toast.LENGTH_LONG).show() }
            }.start()
        })
        root.addView(button("شاشة التشخيص (اللوج)", R.color.bg_surface_2) {
            startActivity(Intent(this, DiagnosticsActivity::class.java))
        })

        setContentView(ScrollView(this).apply { addView(root) })
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == 21 && resultCode == RESULT_OK && data?.data != null) {
            val txt = runCatching {
                contentResolver.openInputStream(data.data!!)?.bufferedReader()?.use { it.readText() }
            }.getOrNull()
            if (txt.isNullOrBlank()) {
                Toast.makeText(this, "مقدرتش أقرا الملف", Toast.LENGTH_SHORT).show()
            } else {
                AppSettings.cookiesText = txt
                Toast.makeText(this, "اتقرأ ملف الكوكيز (${txt.length} حرف) — دوس حفظ", Toast.LENGTH_LONG).show()
                recreate()
            }
        }
    }

    private fun col(id: Int): Int = ContextCompat.getColor(this, id)

    private fun edit(value: String, hintText: String): EditText = EditText(this).apply {
        setText(value)
        hint = hintText
        setTextColor(col(R.color.text_primary))
        setHintTextColor(col(R.color.text_muted))
        inputType = InputType.TYPE_CLASS_TEXT
    }

    private fun toggle(text: String, checked: Boolean, top: Int = 0): Switch = Switch(this).apply {
        this.text = text
        isChecked = checked
        setTextColor(col(R.color.text_primary))
        if (top > 0) setPadding(0, top, 0, 0)
    }

    private fun label(t: String, size: Float, colorRes: Int, bold: Boolean, top: Int = 0): TextView =
        TextView(this).apply {
            text = t
            textSize = size
            setTextColor(col(colorRes))
            if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
            if (top > 0) setPadding(0, top, 0, 4)
        }

    private fun button(t: String, colorRes: Int, onClick: () -> Unit): Button =
        Button(this).apply {
            text = t
            setTextColor(if (colorRes == R.color.launcher_bg) android.graphics.Color.WHITE else col(R.color.text_primary))
            setBackgroundColor(col(colorRes))
            setOnClickListener { onClick() }
            setPadding(0, 18, 0, 18)
        }
}
