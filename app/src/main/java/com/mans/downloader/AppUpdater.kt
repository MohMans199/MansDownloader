package com.mans.downloader

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

/**
 * تحديث التطبيق من جوه التطبيق.
 * - المصدر الافتراضي: GitHub Releases (api.github.com/repos/MohMans199/MansDownloader/releases/latest)
 * - مصدر بديل اختياري من الإعدادات: أي لينك APK مباشر (لو جيت هاب محجوب).
 * كل خطوة بتتسجل في Diag عشان تظهر في شاشة التشخيص لو حصل فشل.
 */
object AppUpdater {

    private const val API_URL = "https://api.github.com/repos/MohMans199/MansDownloader/releases/latest"
    private const val USER_AGENT = "MansDownloader-Android"
    private const val MAX_REDIRECTS = 6

    data class ReleaseInfo(
        val version: String,
        val versionCode: Int,
        val apkUrl: String,
        val sizeBytes: Long,
        val notes: String,
        val pageUrl: String,
        val source: String
    )

    fun currentVersion(): String = BuildConfig.VERSION_NAME

    fun currentVersionCode(): Int = BuildConfig.VERSION_CODE

    /** يقارن نسختين مثل 1.10.2 و 1.9.9 — يرجع true لو a أحدث من b */
    fun isNewer(a: String, b: String): Boolean {
        fun parts(v: String) = v.trim().removePrefix("v").split(".", "-")
            .map { it.takeWhile(Char::isDigit).toIntOrNull() ?: 0 }
        val pa = parts(a)
        val pb = parts(b)
        val n = maxOf(pa.size, pb.size)
        for (i in 0 until n) {
            val x = pa.getOrElse(i) { 0 }
            val y = pb.getOrElse(i) { 0 }
            if (x != y) return x > y
        }
        return false
    }

    /** يقرأ آخر إصدار: الأول من GitHub API، ولو فشل (حجب/حد استخدام) من صفحة الإصدارات نفسها. */
    fun fetchLatest(): ReleaseInfo? {
        fetchLatestFromApi()?.let { return it }
        Diag.add("update: الـAPI مش شغال — بجرب صفحة الإصدارات بدون API")
        fetchLatestFromPage()?.let { return it }
        return null
    }

    private fun deviceAbiName(): String {
        val abis = Build.SUPPORTED_ABIS.map { it.lowercase() }
        return when {
            abis.any { it.contains("arm64") } -> "arm64-v8a"
            abis.any { it.contains("armeabi") } -> "armeabi-v7a"
            else -> "universal"
        }
    }

    /**
     * بدون GitHub API: صفحة releases/latest بترجّع redirect فيه اسم التاج،
     * وبعدها بنبني لينك الملف مباشرة — مش بتتقيد بحدود الـAPI (60 طلب/ساعة).
     */
    private fun fetchLatestFromPage(): ReleaseInfo? {
        val pageUrl = "https://github.com/MohMans199/MansDownloader/releases/latest"
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(pageUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = 15000
                readTimeout = 15000
                instanceFollowRedirects = false
                setRequestProperty("User-Agent", USER_AGENT)
            }
            val code = conn.responseCode
            val location = conn.getHeaderField("Location") ?: ""
            Diag.add("update: صفحة الإصدارات HTTP $code — $location")
            val tag = location.substringAfterLast("/tag/", "").trim()
            if (tag.isEmpty()) return null
            val version = tag.removePrefix("v")
            val abi = deviceAbiName()
            val asset = "MansDownloader-$version-$abi.apk"
            val url = "https://github.com/MohMans199/MansDownloader/releases/download/$tag/$asset"
            Diag.add("update: من الصفحة — إصدار $version، ملف $asset")
            ReleaseInfo(
                version = version,
                versionCode = 0,
                apkUrl = url,
                sizeBytes = 0,
                notes = "",
                pageUrl = "https://github.com/MohMans199/MansDownloader/releases/tag/$tag",
                source = "github-page"
            )
        } catch (t: Throwable) {
            Diag.add("update: فشل قراءة صفحة الإصدارات — ${t.javaClass.simpleName}: ${t.message}")
            null
        } finally {
            runCatching { conn?.disconnect() }
        }
    }

    /** يقرأ آخر إصدار من GitHub API. أي فشل بيتسجل في Diag مع السبب. */
    private fun fetchLatestFromApi(): ReleaseInfo? {
        Diag.add("update: GET $API_URL")
        val conn = try {
            URL(API_URL).openConnection() as HttpURLConnection
        } catch (t: Throwable) {
            Diag.add("update: فشل فتح الاتصال — ${t.message}")
            return null
        }
        try {
            conn.connectTimeout = 15000
            conn.readTimeout = 15000
            conn.requestMethod = "GET"
            conn.setRequestProperty("Accept", "application/vnd.github+json")
            conn.setRequestProperty("User-Agent", USER_AGENT)
            val code = conn.responseCode
            Diag.add("update: رد جيت هاب HTTP $code")
            if (code != 200) {
                Diag.add("update: فشل — السيرفر رد $code (ممكن حجب أو حدود استخدام)")
                return null
            }
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            val json = JSONObject(body)
            val tag = json.optString("tag_name", "").trim()
            if (tag.isEmpty()) {
                Diag.add("update: فشل — مفيش tag_name في الرد")
                return null
            }
            val version = tag.removePrefix("v")
            val assets = json.optJSONArray("assets")
            if (assets == null || assets.length() == 0) {
                Diag.add("update: فشل — مفيش ملفات (assets) في الإصدار $version")
                return null
            }
            data class Asset(val name: String, val url: String, val size: Long)
            val apks = mutableListOf<Asset>()
            for (i in 0 until assets.length()) {
                val a = assets.getJSONObject(i)
                val name = a.optString("name", "")
                if (name.endsWith(".apk", ignoreCase = true)) {
                    apks.add(
                        Asset(
                            name = name,
                            url = a.optString("browser_download_url", ""),
                            size = a.optLong("size", 0L)
                        )
                    )
                }
            }
            if (apks.isEmpty()) {
                Diag.add("update: فشل — مفيش asset بامتداد .apk")
                return null
            }
            val deviceAbis = Build.SUPPORTED_ABIS.map { it.lowercase() }
            val wanted = when {
                deviceAbis.any { it.contains("arm64") } -> "arm64-v8a"
                deviceAbis.any { it.contains("armeabi") } -> "armeabi-v7a"
                else -> null
            }
            val chosen = (wanted?.let { w -> apks.firstOrNull { it.name.lowercase().contains(w) } })
                ?: apks.firstOrNull { it.name.lowercase().contains("universal") }
                ?: apks.first()
            Diag.add("update: معمارية الجهاز ${deviceAbis.joinToString(",")} → اخترت ${chosen.name}")
            val apkUrl = chosen.url
            val size = chosen.size
            Diag.add("update: آخر إصدار $version — لينك الملف: $apkUrl")
            return ReleaseInfo(
                version = version,
                versionCode = 0,
                apkUrl = apkUrl,
                sizeBytes = size,
                notes = json.optString("body", ""),
                pageUrl = json.optString("html_url", ""),
                source = "github"
            )
        } catch (t: Throwable) {
            Diag.add("update: فشل — ${t.javaClass.simpleName}: ${t.message}")
            return null
        } finally {
            conn.disconnect()
        }
    }

    /**
     * مصدر بديل: لينك APK مباشر من الإعدادات.
     * بينزّل الملف ويقرا رقم الإصدار من الـAPK نفسه (PackageManager).
     */
    fun fetchFromCustomSource(context: Context, url: String): ReleaseInfo? {
        Diag.add("update: مصدر بديل من الإعدادات — $url")
        val file = try {
            downloadApk(context, ReleaseInfo("custom", 0, url, 0, "", url, "custom")) { }
        } catch (t: Throwable) {
            Diag.add("update: فشل تنزيل المصدر البديل — ${t.message}")
            return null
        }
        val pm = context.packageManager
        val info = if (Build.VERSION.SDK_INT >= 33) {
            pm.getPackageArchiveInfo(file.absolutePath, PackageManager.PackageInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            pm.getPackageArchiveInfo(file.absolutePath, 0)
        }
        if (info == null) {
            Diag.add("update: فشل — الملف اللي نزل مش APK صالح")
            return null
        }
        if (info.packageName != context.packageName) {
            Diag.add("update: فشل — الـAPK بتاع حزمة تانية: ${info.packageName}")
            return null
        }
        val vName = info.versionName ?: "0"
        val vCode = if (Build.VERSION.SDK_INT >= 28) info.longVersionCode.toInt() else info.versionCode
        Diag.add("update: المصدر البديل فيه إصدار $vName ($vCode) — المثبت ${currentVersion()} (${currentVersionCode()})")
        return ReleaseInfo(
            version = vName,
            versionCode = vCode,
            apkUrl = url,
            sizeBytes = file.length(),
            notes = "تحديث من المصدر البديل في الإعدادات",
            pageUrl = url,
            source = "custom"
        )
    }

    /** يحمّل الـAPK مع متابعة الـredirect يدويًا (جيت هاب بيحوّل لـobjects.githubusercontent.com). */
    fun downloadApk(context: Context, info: ReleaseInfo, onProgress: (Int) -> Unit): File {
        val dir = File(context.cacheDir, "updates").apply { mkdirs() }
        val safeName = "MansDownloader-${info.version.replace(Regex("[^A-Za-z0-9._-]"), "_")}.apk"
        val outFile = File(dir, safeName)
        if (outFile.exists()) outFile.delete()

        var currentUrl = info.apkUrl
        var hops = 0
        var conn: HttpURLConnection? = null
        while (hops <= MAX_REDIRECTS) {
            val c = URL(currentUrl).openConnection() as HttpURLConnection
            c.connectTimeout = 20000
            c.readTimeout = 20000
            c.instanceFollowRedirects = false
            c.setRequestProperty("User-Agent", USER_AGENT)
            val code = c.responseCode
            val location = c.getHeaderField("Location")
            if (code in 300..399 && !location.isNullOrBlank()) {
                c.disconnect()
                hops++
                val next = if (location.startsWith("http")) location else URL(URL(currentUrl), location).toString()
                Diag.add("update: redirect $code → $next")
                currentUrl = next
                continue
            }
            conn = c
            break
        }
        val c = conn ?: throw RuntimeException("redirects كتير")
        try {
            if (c.responseCode !in 200..299) {
                Diag.add("update: تنزيل الملف فشل — HTTP ${c.responseCode} من $currentUrl")
                throw RuntimeException("HTTP ${c.responseCode}")
            }
            Diag.add("update: تنزيل من $currentUrl (${c.contentLengthLong} بايت)")
            val total = c.contentLengthLong.takeIf { it > 0 } ?: info.sizeBytes
            var done = 0L
            var lastPct = -1
            c.inputStream.use { input ->
                FileOutputStream(outFile).use { output ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val read = input.read(buf)
                        if (read <= 0) break
                        output.write(buf, 0, read)
                        done += read
                        if (total > 0) {
                            val pct = ((done * 100) / total).toInt().coerceIn(0, 100)
                            if (pct != lastPct) { lastPct = pct; onProgress(pct) }
                        }
                    }
                    output.flush()
                }
            }
            if (total > 0 && outFile.length() < total * 99 / 100) {
                Diag.add("update: الملف ناقص (${outFile.length()} من $total)")
                throw RuntimeException("ملف ناقص")
            }
            Diag.add("update: التنزيل خلص — ${outFile.length()} بايت")
            return outFile
        } finally {
            c.disconnect()
        }
    }

    fun canInstallPackages(context: Context): Boolean {
        val ok = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.packageManager.canRequestPackageInstalls()
        } else true
        Diag.add("update: إذن تثبيت من مصدر غير معروف = $ok")
        return ok
    }

    fun openInstallPermissionSettings(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val intent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES)
                .setData(Uri.parse("package:${context.packageName}"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            runCatching { context.startActivity(intent) }
                .onFailure { Diag.add("update: مش قادر أفتح إعدادات التثبيت — ${it.message}") }
        }
    }

    fun installApk(context: Context, apk: File) {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", apk)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        Diag.add("update: فتح شاشة التثبيت لـ ${apk.name}")
        context.startActivity(intent)
    }
}
