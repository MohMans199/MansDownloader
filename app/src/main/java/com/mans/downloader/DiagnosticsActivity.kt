package com.mans.downloader

import android.content.Intent
import android.os.Bundle
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat

/** شاشة تشخيص: آخر أسطر المحرك + حالة التحديث + الإصدار. */
class DiagnosticsActivity : AppCompatActivity() {

    private lateinit var box: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Diag.attach(applicationContext)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(30, 30, 30, 30)
            setBackgroundColor(col(R.color.bg_main))
        }

        root.addView(TextView(this).apply {
            text = "التشخيص — الإصدار ${BuildConfig.VERSION_NAME}"
            textSize = 17f
            setTextColor(col(R.color.text_primary))
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        })

        val upd = TextView(this).apply {
            textSize = 11f
            setTextColor(col(R.color.launcher_bg))
            setTextIsSelectable(true)
        }
        root.addView(upd)
        upd.text = Diag.tail(250).lines().filter { it.contains("update:") }.takeLast(8)
            .joinToString("\n").ifBlank { "update: لسه مفيش فحص تحديث" }

        val engineInfo = TextView(this).apply {
            textSize = 11f
            setTextColor(col(R.color.text_primary))
            setTextIsSelectable(true)
        }
        root.addView(engineInfo)
        engineInfo.text = buildString {
            append("المحرك: ")
            append(runCatching { Engine.version(applicationContext) }.getOrDefault("غير معروف"))
            append("\nنسخة احتياطية: ")
            append(if (Engine.hasBackup(applicationContext)) Engine.backupFile(applicationContext).absolutePath else "مفيش")
            append("\nالتحديث التلقائي: ")
            append(if (AppSettings.autoUpdateEngine) "مفعّل" else "مقفول")
        }

        val engineActions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        engineActions.addView(btn("رجّع المحرك القديم") {
            if (!Engine.hasBackup(applicationContext)) {
                Toast.makeText(this, "مفيش نسخة احتياطية", Toast.LENGTH_SHORT).show()
            } else {
                val ok = Engine.restoreFromBackup(applicationContext)
                Toast.makeText(this, if (ok) "رجعنا المحرك القديم — اقفل التطبيق وافتحه" else "فشل الرجوع", Toast.LENGTH_LONG).show()
                reload()
            }
        })
        engineActions.addView(btn("تحديث تلقائي: تشغيل/إيقاف") {
            AppSettings.autoUpdateEngine = !AppSettings.autoUpdateEngine
            Toast.makeText(this, if (AppSettings.autoUpdateEngine) "التحديث التلقائي مفعّل" else "التحديث التلقائي مقفول", Toast.LENGTH_SHORT).show()
            recreate()
        })
        root.addView(engineActions)

        val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        actions.addView(btn("فحص التحديثات") { UpdateFlow.check(this, manual = true) })
        actions.addView(btn("تحديث اللوج") { reload() })
        actions.addView(btn("مشاركة") { share() })
        actions.addView(btn("مسح") {
            Diag.clear()
            reload()
            Toast.makeText(this, "اتمسح", Toast.LENGTH_SHORT).show()
        })
        root.addView(actions)

        box = TextView(this).apply {
            textSize = 10.5f
            setTextColor(col(R.color.text_primary))
            setTextIsSelectable(true)
            typeface = android.graphics.Typeface.MONOSPACE
        }
        root.addView(ScrollView(this).apply { addView(box) }, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
        ))

        setContentView(root)
        reload()
    }

    private fun col(id: Int): Int = ContextCompat.getColor(this, id)

    private fun reload() {
        box.text = Diag.tail(250)
    }

    private fun share() {
        val i = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, "Mans Downloader — log")
            putExtra(Intent.EXTRA_TEXT, Diag.tail(250))
        }
        startActivity(Intent.createChooser(i, "مشاركة السجل"))
    }

    private fun btn(t: String, onClick: () -> Unit): Button = Button(this).apply {
        text = t
        setTextColor(col(R.color.text_primary))
        setBackgroundColor(col(R.color.bg_surface_2))
        setOnClickListener { onClick() }
    }
}
