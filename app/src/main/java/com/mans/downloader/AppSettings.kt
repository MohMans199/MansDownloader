package com.mans.downloader

import android.content.Context
import android.content.SharedPreferences

/** إعدادات المستخدم: عدد التحميلات المتوازية، حد السرعة، مجلد الحفظ، الإشعارات. */
object AppSettings {
    private const val PREFS = "mans_prefs"
    private const val KEY_PARALLEL = "max_parallel"
    private const val KEY_RATELIMIT = "speed_limit"
    private const val KEY_FOLDER = "save_folder"
    private const val KEY_NOTIFS = "notifications_enabled"
    private const val KEY_SPONSOR = "skip_sponsor"
    private const val KEY_SUBS = "download_subs"
    private const val KEY_UPDATE_SOURCE = "update_source"
    private const val KEY_COOKIES = "cookies_text"
    private const val KEY_DARK = "dark_mode"
    private const val KEY_WIFI_ONLY = "wifi_only"
    private const val KEY_EMBED_THUMB = "embed_thumb"
    private const val KEY_LAST_UPDATE = "last_update_status"
    private const val KEY_ENGINE_UPDATED_AT = "engine_updated_at"
    private const val KEY_AUTO_ENGINE_UPDATE = "auto_engine_update"
    private const val KEY_ENGINE_LIB_TAG = "engine_lib_tag"

    private lateinit var prefs: SharedPreferences

    fun init(context: Context) {
        if (!::prefs.isInitialized) {
            prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        }
    }

    /** نسخة مكتبة youtubedl-android اللي المحرك المخزّن متوافق معاها. */
    var engineLibTag: String
        get() = prefs.getString(KEY_ENGINE_LIB_TAG, "") ?: ""
        set(v) = prefs.edit().putString(KEY_ENGINE_LIB_TAG, v).apply()

    /** تحديث المحرك التلقائي: مقفول افتراضيًا — الأمان أهم من الأتمتة. */
    var autoUpdateEngine: Boolean
        get() = prefs.getBoolean(KEY_AUTO_ENGINE_UPDATE, false)
        set(v) = prefs.edit().putBoolean(KEY_AUTO_ENGINE_UPDATE, v).apply()

    /** آخر مرة اتحدّث فيها محرك yt-dlp تلقائيًا (مللي ثانية). */
    var lastEngineUpdateAt: Long
        get() = prefs.getLong(KEY_ENGINE_UPDATED_AT, 0L)
        set(v) = prefs.edit().putLong(KEY_ENGINE_UPDATED_AT, v).apply()

    /** عدد التحميلات المتزامنة (١ إلى ٤). */
    var maxParallel: Int
        get() = prefs.getInt(KEY_PARALLEL, 3).coerceIn(1, 4)
        set(v) = prefs.edit().putInt(KEY_PARALLEL, v.coerceIn(1, 4)).apply()

    /** حد السرعة: "" = مفتوحة، أو قيمة زي 1M / 500K. */
    var speedLimit: String
        get() = prefs.getString(KEY_RATELIMIT, "") ?: ""
        set(v) = prefs.edit().putString(KEY_RATELIMIT, v.trim()).apply()

    /** اسم المجلد جوه Downloads اللي بيتحفظ فيه الملف. */
    var saveFolder: String
        get() = prefs.getString(KEY_FOLDER, "MansDownloader")?.ifBlank { "MansDownloader" } ?: "MansDownloader"
        set(v) = prefs.edit().putString(KEY_FOLDER, v.trim().ifBlank { "MansDownloader" }).apply()

    var notificationsEnabled: Boolean
        get() = prefs.getBoolean(KEY_NOTIFS, true)
        set(v) = prefs.edit().putBoolean(KEY_NOTIFS, v).apply()

    var skipSponsor: Boolean
        get() = prefs.getBoolean(KEY_SPONSOR, true)
        set(v) = prefs.edit().putBoolean(KEY_SPONSOR, v).apply()

    /** مصدر تحديث بديل: لينك APK مباشر. فاضي = جيت هاب. */
    var updateSource: String
        get() = prefs.getString(KEY_UPDATE_SOURCE, "") ?: ""
        set(v) = prefs.edit().putString(KEY_UPDATE_SOURCE, v.trim()).apply()

    /** كوكيز بصيغة Netscape — بتتخزن على الجهاز بس. */
    var cookiesText: String
        get() = prefs.getString(KEY_COOKIES, "") ?: ""
        set(v) = prefs.edit().putString(KEY_COOKIES, v).apply()

    /** الوضع الليلي (افتراضي مفعّل). */
    var darkMode: Boolean
        get() = prefs.getBoolean(KEY_DARK, true)
        set(v) = prefs.edit().putBoolean(KEY_DARK, v).apply()

    /** يمنع التحميل على بيانات الموبايل. */
    var wifiOnly: Boolean
        get() = prefs.getBoolean(KEY_WIFI_ONLY, false)
        set(v) = prefs.edit().putBoolean(KEY_WIFI_ONLY, v).apply()

    /** يضمّن غلاف الفيديو في ملفات الصوت. */
    var embedThumbnail: Boolean
        get() = prefs.getBoolean(KEY_EMBED_THUMB, true)
        set(v) = prefs.edit().putBoolean(KEY_EMBED_THUMB, v).apply()

    /** نتيجة آخر فحص تحديث — بتظهر في الإعدادات. */
    var lastUpdateStatus: String
        get() = prefs.getString(KEY_LAST_UPDATE, "") ?: ""
        set(v) = prefs.edit().putString(KEY_LAST_UPDATE, v).apply()

    var downloadSubs: Boolean
        get() = prefs.getBoolean(KEY_SUBS, false)
        set(v) = prefs.edit().putBoolean(KEY_SUBS, v).apply()
}
