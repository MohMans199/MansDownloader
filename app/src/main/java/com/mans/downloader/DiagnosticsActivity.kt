package com.mans.downloader

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity

/** شاشة تشخيص بسيطة: آخر أسطر المحرك + أخطاء التحميل + الإصدار. */
class DiagnosticsActivity : AppCompatActivity() {

    private lateinit var box: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Diag.attach(applicationContext)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(30, 30, 30, 30)
            setBackgroundColor(Color.parseColor("#0B0D12"))
        }

        val head = TextView(this).apply {
            text = "التشخيص — الإصدار ${BuildConfig.VERSION_NAME}"
            textSize = 17f
            setTextColor(Color.WHITE)
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        }
        root.addView(head)

        val upd = TextView(this).apply {
            textSize = 11f
            setTextColor(Color.parseColor("#7BD88F"))
            setTextIsSelectable(true)
        }
        root.addView(upd)
        upd.text = Diag.tail(250).lines().filter { it.contains("update:") }.takeLast(8)
            .joinToString("\n").ifBlank { "update: لسه مفيش فحص تحديث" }

        val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        actions.addView(btn("تحديث") { reload() })
        actions.addView(btn("مشاركة") { share() })
        actions.addView(btn("مسح") {
            Diag.clear()
            reload()
            Toast.makeText(this, "اتمسح", Toast.LENGTH_SHORT).show()
        })
        root.addView(actions)

        box = TextView(this).apply {
            textSize = 10.5f
            setTextColor(Color.parseColor("#B8C4D8"))
            setTextIsSelectable(true)
            typeface = android.graphics.Typeface.MONOSPACE
        }
        val scroll = ScrollView(this).apply { addView(box) }
        root.addView(scroll, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
        ))

        setContentView(root)
        reload()
    }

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
        setTextColor(Color.WHITE)
        setBackgroundColor(Color.parseColor("#2E4053"))
        setOnClickListener { onClick() }
    }
}
