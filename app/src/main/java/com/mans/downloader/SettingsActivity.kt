package com.mans.downloader

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.text.InputType
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Spinner
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity

/** شاشة الإعدادات: عدد التحميلات المتوازية، حد السرعة، مجلد الحفظ، الإشعارات. */
class SettingsActivity : AppCompatActivity() {

    private val bg = "#0B0D12"
    private val card = "#141821"
    private val accent = "#FF3B5C"
    private val muted = "#8F9BB3"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AppSettings.init(applicationContext)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(40, 40, 40, 60)
            setBackgroundColor(Color.parseColor(bg))
        }

        root.addView(label("الإعدادات", 20f, "#FFFFFF", true))

        // عدد التحميلات المتوازية
        root.addView(label("عدد التحميلات في نفس الوقت: ١ إلى ٤", 13f, muted, false, top = 18))
        val parallelText = label("الحالي: ${AppSettings.maxParallel}", 14f, "#FFFFFF", true)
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
        root.addView(label("حد السرعة (فاضي = بدون حد، مثال: 1M أو 500K)", 13f, muted, false, top = 20))
        val speed = EditText(this).apply {
            setText(AppSettings.speedLimit)
            hint = "بدون حد"
            setTextColor(Color.WHITE)
            setHintTextColor(Color.parseColor(muted))
            inputType = InputType.TYPE_CLASS_TEXT
        }
        root.addView(speed)

        // مجلد الحفظ
        root.addView(label("مجلد الحفظ داخل Downloads", 13f, muted, false, top = 20))
        val folder = EditText(this).apply {
            setText(AppSettings.saveFolder)
            setTextColor(Color.WHITE)
            inputType = InputType.TYPE_CLASS_TEXT
        }
        root.addView(folder)

        // مصدر التحديث البديل
        root.addView(label("مصدر التحديث (لينك APK مباشر — سيبها فاضية لجيت هاب)", 13f, muted, false, top = 20))
        val updateSrc = EditText(this).apply {
            setText(AppSettings.updateSource)
            hint = "https://example.com/MansDownloader.apk"
            setTextColor(Color.WHITE)
            setHintTextColor(Color.parseColor(muted))
            inputType = InputType.TYPE_CLASS_TEXT
        }
        root.addView(updateSrc)

        // مفاتيح
        val notif = Switch(this).apply {
            text = "إظهار إشعار التحميل"
            isChecked = AppSettings.notificationsEnabled
            setTextColor(Color.WHITE)
            setPadding(0, 24, 0, 0)
        }
        root.addView(notif)

        val sponsor = Switch(this).apply {
            text = "تخطي مقاطع الرعاية (YouTube)"
            isChecked = AppSettings.skipSponsor
            setTextColor(Color.WHITE)
        }
        root.addView(sponsor)

        val wifiOnly = Switch(this).apply {
            text = "تحميل على واي فاي بس (مش بيستخدم بيانات الموبايل)"
            isChecked = AppSettings.wifiOnly
            setTextColor(Color.WHITE)
            setPadding(0, 24, 0, 0)
        }
        root.addView(wifiOnly)

        val embedThumb = Switch(this).apply {
            text = "ضمّن غلاف الفيديو في ملفات الصوت (mp3)"
            isChecked = AppSettings.embedThumbnail
            setTextColor(Color.WHITE)
        }
        root.addView(embedThumb)

        val subs = Switch(this).apply {
            text = "تنزيل الترجمة العربية/الإنجليزية"
            isChecked = AppSettings.downloadSubs
            setTextColor(Color.WHITE)
        }
        root.addView(subs)

        // كوكيز المواقع اللي بتطلب دخول (فيسبوك/إنستجرام)
        root.addView(label("كوكيز فيسبوك (اختياري) — الصق كوكيز المتصفح بصيغة Netscape", 13f, muted, false, top = 22))
        val cookiesBox = EditText(this).apply {
            setText(AppSettings.cookiesText)
            hint = "# Netscape HTTP Cookie File"
            setTextColor(Color.WHITE)
            setHintTextColor(Color.parseColor(muted))
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            minLines = 3
        }
        root.addView(cookiesBox)
        root.addView(label("بتتخزن على الجهاز بس، ومش بتتبعت لأي مكان.", 11f, muted, false))
        root.addView(button("استيراد ملف كوكيز", "#2E4053") {
            val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "*/*"
            }
            runCatching { startActivityForResult(intent, 21) }
        })

        root.addView(button("حفظ", accent) {
            AppSettings.maxParallel = seek.progress + 1
            AppSettings.speedLimit = speed.text.toString().trim()
            AppSettings.saveFolder = folder.text.toString().trim()
            AppSettings.notificationsEnabled = notif.isChecked
            AppSettings.skipSponsor = sponsor.isChecked
            AppSettings.downloadSubs = subs.isChecked
            AppSettings.updateSource = updateSrc.text.toString().trim()
            AppSettings.cookiesText = cookiesBox.text.toString()
            AppSettings.wifiOnly = wifiOnly.isChecked
            AppSettings.embedThumbnail = embedThumb.isChecked
            Toast.makeText(this, "اتحفظت الإعدادات", Toast.LENGTH_SHORT).show()
            finish()
        })

        root.addView(button("شاشة التشخيص (اللوج)", "#2E4053") {
            startActivity(Intent(this, DiagnosticsActivity::class.java))
        })

        root.addView(label("الإصدار ${BuildConfig.VERSION_NAME}", 13f, "#FFFFFF", true, top = 24))
        root.addView(button("فحص التحديثات", accent) {
            UpdateFlow.check(this, manual = true)
        })
        root.addView(button("تحديث محرك yt-dlp", "#2E4053") {
            Toast.makeText(this, "بحدّث المحرك…", Toast.LENGTH_SHORT).show()
            Thread {
                val msg = runCatching { Engine.updateEngine(applicationContext) }
                    .getOrElse { "فشل: ${it.message}" }
                runOnUiThread { Toast.makeText(this, msg, Toast.LENGTH_LONG).show() }
            }.start()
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

    private fun label(t: String, size: Float, color: String, bold: Boolean, top: Int = 0): TextView =
        TextView(this).apply {
            text = t
            textSize = size
            setTextColor(Color.parseColor(color))
            if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
            if (top > 0) setPadding(0, top, 0, 4)
        }

    private fun button(t: String, color: String, onClick: () -> Unit): Button =
        Button(this).apply {
            text = t
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.parseColor(color))
            setOnClickListener { onClick() }
            setPadding(0, 18, 0, 18)
        }
}
