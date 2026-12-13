package com.mans.downloader

import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity

/**
 * كل منطق «في تحديث جديد؟» في مكان واحد — الفحص التلقائي وزر الإعدادات والتشخيص.
 * كل خطوة بتتسجل في Diag ببادئة "update:" عشان تبان في شاشة التشخيص.
 */
object UpdateFlow {

    fun check(activity: AppCompatActivity, manual: Boolean) {
        val installedName = AppUpdater.currentVersion()
        val installedCode = AppUpdater.currentVersionCode()
        Diag.add("update: بدء الفحص — المثبّت $installedName (code $installedCode) manual=$manual")
        if (manual) Toast.makeText(activity, "بجيب آخر إصدار…", Toast.LENGTH_SHORT).show()

        Thread {
            val custom = AppSettings.updateSource
            val info = runCatching {
                if (custom.isNotEmpty()) AppUpdater.fetchFromCustomSource(activity.applicationContext, custom)
                else AppUpdater.fetchLatest()
            }.getOrNull()

            activity.runOnUiThread {
                if (info == null) {
                    AppSettings.lastUpdateStatus = "فشل الفحص — ${Diag.tail(3).lines().lastOrNull { it.contains("update:") } ?: ""}"
                    Diag.add("update: فشل الفحص — شوف الأسطر اللي فوق للسبب")
                    if (manual) showFailureDialog(activity)
                    return@runOnUiThread
                }

                val newer = if (info.versionCode > 0) info.versionCode > installedCode
                            else AppUpdater.isNewer(info.version, installedName)
                Diag.add(
                    "update: المثبّت $installedName (code $installedCode) — آخر إصدار ${info.version}" +
                        if (info.versionCode > 0) " (code ${info.versionCode})" else ""
                )

                if (!newer) {
                    Diag.add("update: إنت على أحدث إصدار — مفيش تحديث")
                    AppSettings.lastUpdateStatus = "أنت على أحدث إصدار (${info.version})"
                    if (manual) {
                        Toast.makeText(activity, "أنت على أحدث إصدار ($installedName)", Toast.LENGTH_LONG).show()
                    }
                    return@runOnUiThread
                }

                Diag.add("update: فيه تحديث → ${info.version} — هعرض نافذة التحميل")
                AppSettings.lastUpdateStatus = "فيه تحديث متاح: ${info.version}"
                if (activity.isFinishing || (android.os.Build.VERSION.SDK_INT >= 17 && activity.isDestroyed)) {
                    Diag.add("update: الشاشة مقفولة — مش هعرض النافذة، التحديث متاح من الإعدادات")
                    return@runOnUiThread
                }
                val sizeMb = if (info.sizeBytes > 0) "%.1f ميجا".format(info.sizeBytes / 1048576.0) else "غير معروف"
                val dlg = AlertDialog.Builder(activity)
                    .setTitle("تحديث التطبيق متاح")
                    .setMessage("الإصدار الجديد: ${info.version}\nالمقاس: $sizeMb\n\n${info.notes.take(400)}")
                    .setPositiveButton("تحميل وتثبيت") { _, _ ->
                        Diag.add("update: المستخدم دوس تحميل")
                        download(activity, info)
                    }
                    .setNegativeButton("لاحقاً") { _, _ -> Diag.add("update: المستخدم دوس لاحقاً") }
                    .create()
                dlg.setOnDismissListener { Diag.add("update: النافذة اتقفلت") }
                runCatching { dlg.show() }.onFailure {
                    Diag.add("update: فشل عرض النافذة — ${it.javaClass.simpleName}: ${it.message}")
                }
            }
        }.start()
    }

    private fun showFailureDialog(activity: AppCompatActivity) {
        if (activity.isFinishing) return
        runCatching {
            AlertDialog.Builder(activity)
                .setTitle("الفحص فشل")
                .setMessage(
                    "مش قادر أوصل لمصدر التحديث.\n\n" +
                        "الأسباب الشائعة: النت واقف، أو جيت هاب محجوب.\n" +
                        "تقدر تحط لينك APK مباشر في «مصدر التحديث» في الإعدادات.\n" +
                        "التفاصيل الكاملة في شاشة التشخيص."
                )
                .setPositiveButton("شاشة التشخيص") { _, _ ->
                    activity.startActivity(android.content.Intent(activity, DiagnosticsActivity::class.java))
                }
                .setNegativeButton("تمام", null)
                .show()
        }
    }

    private fun download(activity: AppCompatActivity, info: AppUpdater.ReleaseInfo) {
        if (!AppUpdater.canInstallPackages(activity)) {
            AlertDialog.Builder(activity)
                .setTitle("محتاج إذن التثبيت")
                .setMessage("فعّل «السماح من هذا المصدر» لهذا التطبيق، وبعدها ارجع ودوس «فحص التحديثات» تاني.")
                .setPositiveButton("فتح الإعدادات") { _, _ -> AppUpdater.openInstallPermissionSettings(activity) }
                .setNegativeButton("إلغاء", null)
                .show()
            return
        }
        val dlg = AlertDialog.Builder(activity)
            .setTitle("جاري تحميل التحديث")
            .setMessage("0%")
            .setCancelable(false)
            .create()
        runCatching { dlg.show() }
        Thread {
            Diag.add("update: بدء تنزيل ${info.apkUrl}")
            var lastLogged = -10
            val result = runCatching {
                AppUpdater.downloadApk(activity.applicationContext, info) { p ->
                    if (p - lastLogged >= 10) {
                        lastLogged = p
                        Diag.add("update: التنزيل $p%")
                    }
                    activity.runOnUiThread { runCatching { dlg.setMessage("$p%") } }
                }
            }
            activity.runOnUiThread {
                runCatching { dlg.dismiss() }
                result.onSuccess { file ->
                    Diag.add("update: التنزيل خلص — ${file.length()} بايت، هفتح شاشة التثبيت")
                    AppSettings.lastUpdateStatus = "التحديث ${info.version} اتنزّل — جاري التثبيت"
                    Toast.makeText(activity, "خلص التحميل، كمّل التثبيت", Toast.LENGTH_SHORT).show()
                    runCatching { AppUpdater.installApk(activity, file) }.onFailure {
                        Diag.add("update: فشل فتح شاشة التثبيت — ${it.message}")
                    }
                }.onFailure { e ->
                    Diag.add("update: فشل التنزيل — ${e.javaClass.simpleName}: ${e.message}")
                    AppSettings.lastUpdateStatus = "فشل تنزيل التحديث"
                    runCatching {
                        AlertDialog.Builder(activity)
                            .setTitle("التحميل فشل")
                            .setMessage((e.message ?: "خطأ غير معروف") + "\n\nالتفاصيل في شاشة التشخيص.")
                            .setPositiveButton("حسناً", null)
                            .show()
                    }
                }
            }
        }.start()
    }
}
