package com.mans.downloader

import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity

/** كل منطق «في تحديث جديد؟» في مكان واحد — الفحص التلقائي وزر الإعدادات. */
object UpdateFlow {

    fun check(activity: AppCompatActivity, manual: Boolean) {
        if (manual) Toast.makeText(activity, "بجيب آخر إصدار…", Toast.LENGTH_SHORT).show()
        Thread {
            val custom = AppSettings.updateSource
            val info = runCatching {
                if (custom.isNotEmpty()) AppUpdater.fetchFromCustomSource(activity.applicationContext, custom)
                else AppUpdater.fetchLatest()
            }.getOrNull()
            activity.runOnUiThread {
                if (info == null) {
                    Diag.add("update: فشل الفحص — شوف الأسطر اللي فوق للسبب")
                    if (manual) {
                        AlertDialog.Builder(activity)
                            .setTitle("الفحص فشل")
                            .setMessage(
                                "مش قادر أوصل لمصدر التحديث.\n\n" +
                                    "الأسباب الشائعة: النت واقف، أو جيت هاب محجوب.\n" +
                                    "تقدر تحط لينك APK مباشر في «مصدر التحديث» هنا في الإعدادات.\n" +
                                    "التفاصيل الكاملة في شاشة التشخيص."
                            )
                            .setPositiveButton("شاشة التشخيص") { _, _ ->
                                activity.startActivity(
                                    android.content.Intent(activity, DiagnosticsActivity::class.java)
                                )
                            }
                            .setNegativeButton("تمام", null)
                            .show()
                    }
                    return@runOnUiThread
                }
                val current = AppUpdater.currentVersion()
                val newer = if (info.versionCode > 0) info.versionCode > AppUpdater.currentVersionCode()
                            else AppUpdater.isNewer(info.version, current)
                if (!newer) {
                    if (manual) Toast.makeText(activity, "أنت على أحدث إصدار ($current)", Toast.LENGTH_LONG).show()
                    return@runOnUiThread
                }
                val sizeMb = if (info.sizeBytes > 0) "%.1f ميجا".format(info.sizeBytes / 1048576.0) else "غير معروف"
                AlertDialog.Builder(activity)
                    .setTitle("تحديث التطبيق متاح")
                    .setMessage("الإصدار الجديد: ${info.version}\nالمقاس: $sizeMb\n\n${info.notes.take(400)}")
                    .setPositiveButton("تحميل وتثبيت") { _, _ -> download(activity, info) }
                    .setNegativeButton("لاحقاً", null)
                    .show()
            }
        }.start()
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
        dlg.show()
        Thread {
            val result = runCatching {
                AppUpdater.downloadApk(activity.applicationContext, info) { p ->
                    activity.runOnUiThread { runCatching { dlg.setMessage("$p%") } }
                }
            }
            activity.runOnUiThread {
                runCatching { dlg.dismiss() }
                result.onSuccess { file ->
                    Toast.makeText(activity, "خلص التحميل، كمّل التثبيت", Toast.LENGTH_SHORT).show()
                    AppUpdater.installApk(activity, file)
                }.onFailure { e ->
                    AlertDialog.Builder(activity)
                        .setTitle("التحميل فشل")
                        .setMessage(e.message ?: "خطأ غير معروف")
                        .setPositiveButton("حسناً", null)
                        .show()
                }
            }
        }.start()
    }
}
