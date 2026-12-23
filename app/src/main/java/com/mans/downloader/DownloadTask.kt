package com.mans.downloader

import android.net.Uri
import org.json.JSONObject
import java.util.UUID

enum class TaskState { QUEUED, DOWNLOADING, PAUSED, COMPLETED, ERROR }

/**
 * مهمة تحميل واحدة. بتتحفظ على الديسك في DownloadStore عشان الطابور يعيش بعد قفل التطبيق.
 */
data class DownloadTask(
    val id: String = UUID.randomUUID().toString(),
    var url: String,
    var title: String,
    val isAudio: Boolean,
    val quality: String,
    val format: String,
    val selector: String = "",
    val playlist: Boolean = false,
    val trimStart: String = "",
    val trimEnd: String = "",
    val subs: Boolean = false,
    val sponsor: Boolean = false,
    val embedThumb: Boolean = false,
    var progress: Int = 0,
    var status: String = "في الانتظار...",
    var state: TaskState = TaskState.QUEUED,
    var userPaused: Boolean = false,
    var userCancelled: Boolean = false,
    var savedPath: String = "",
    var error: String? = null,
    var eta: Long = -1,
    var totalBytes: Long = -1,
    var downloadedBytes: Long = -1,
    var speedText: String = "",
    var dirPath: String = "",
    var triedWithCookies: Boolean = false,
    val createdAt: Long = System.currentTimeMillis()
) {
    fun savedUri(): Uri? = if (savedPath.isEmpty()) null else Uri.parse(savedPath)

    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id); put("url", url); put("title", title)
        put("isAudio", isAudio); put("quality", quality); put("format", format)
        put("selector", selector); put("playlist", playlist); put("progress", progress); put("status", status)
        put("trimStart", trimStart); put("trimEnd", trimEnd)
        put("subs", subs); put("sponsor", sponsor); put("embedThumb", embedThumb)
        put("state", state.name); put("savedPath", savedPath); put("error", error ?: "")
        put("createdAt", createdAt)
        put("eta", eta); put("totalBytes", totalBytes); put("downloadedBytes", downloadedBytes)
        put("speedText", speedText); put("dirPath", dirPath)
        put("userPaused", userPaused); put("userCancelled", userCancelled)
        put("triedWithCookies", triedWithCookies)
    }

    companion object {
        fun fromJson(o: JSONObject): DownloadTask {
            val state = runCatching { TaskState.valueOf(o.optString("state", "QUEUED")) }
                .getOrDefault(TaskState.QUEUED)
            return DownloadTask(
                id = o.optString("id"),
                url = o.optString("url"),
                title = o.optString("title", "فيديو"),
                isAudio = o.optBoolean("isAudio"),
                quality = o.optString("quality", "أفضل جودة"),
                format = o.optString("format", "mp4"),
                selector = o.optString("selector", ""),
                playlist = o.optBoolean("playlist"),
                trimStart = o.optString("trimStart", ""),
                trimEnd = o.optString("trimEnd", ""),
                subs = o.optBoolean("subs"),
                sponsor = o.optBoolean("sponsor"),
                embedThumb = o.optBoolean("embedThumb"),
                progress = o.optInt("progress"),
                status = o.optString("status", ""),
                state = state,
                savedPath = o.optString("savedPath", ""),
                error = o.optString("error", "").ifEmpty { null },
                eta = o.optLong("eta", -1),
                totalBytes = o.optLong("totalBytes", -1),
                downloadedBytes = o.optLong("downloadedBytes", -1),
                speedText = o.optString("speedText", ""),
                dirPath = o.optString("dirPath", ""),
                userPaused = o.optBoolean("userPaused", false),
                userCancelled = o.optBoolean("userCancelled", false),
                triedWithCookies = o.optBoolean("triedWithCookies", false),
                createdAt = o.optLong("createdAt", System.currentTimeMillis())
            )
        }
    }
}
