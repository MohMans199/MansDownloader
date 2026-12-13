package com.mans.downloader

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.widget.Toast
import java.util.Locale

object Util {
    fun humanSize(bytes: Long): String {
        if (bytes <= 0) return "؟"
        val kb = bytes / 1024.0
        val mb = kb / 1024.0
        val gb = mb / 1024.0
        return when {
            gb >= 1 -> String.format(Locale.US, "%.2f جيجا", gb)
            mb >= 1 -> String.format(Locale.US, "%.1f ميجا", mb)
            else -> String.format(Locale.US, "%.0f ك.ب", kb)
        }
    }

    fun humanDuration(seconds: Int): String {
        if (seconds <= 0) return ""
        val h = seconds / 3600
        val m = (seconds % 3600) / 60
        val s = seconds % 60
        return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, s)
        else String.format(Locale.US, "%d:%02d", m, s)
    }

    fun openFile(ctx: Context, path: String?, fallbackUrl: String?) {
        try {
            if (!path.isNullOrEmpty() && path.startsWith("content://")) {
                val uri = Uri.parse(path)
                val mime = if (path.contains("audio", true)) "audio/*" else "video/*"
                val i = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(uri, mime)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                ctx.startActivity(i)
                return
            }
        } catch (t: Throwable) { }
        Toast.makeText(ctx, "الملف محفوظ في معرض الصور — افتحه من هناك", Toast.LENGTH_LONG).show()
    }

    fun isProbablyUrl(s: String): Boolean {
        val t = s.trim()
        if (t.isEmpty()) return false
        return t.startsWith("http://", true) || t.startsWith("https://", true)
    }

    fun toast(ctx: Context, msg: String) {
        Toast.makeText(ctx, msg, Toast.LENGTH_SHORT).show()
    }

    fun mediaExtFor(container: String): String = when (container.lowercase()) {
        "mkv" -> "mkv"
        "webm" -> "webm"
        else -> "mp4"
    }

    fun canPostNotifications(ctx: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
        return ctx.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) == android.content.pm.PackageManager.PERMISSION_GRANTED
    }
}
