package com.mans.downloader

import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File

object MediaSaver {

    /** يحفظ الملف في مجلد الحفظ اللي اختاره المستخدم جوه Downloads، ويرجع Uri أو null. */
    /** ينضّف الاسم من الرموز اللي بتكسر المسارات على أندرويد. */
    fun sanitize(raw: String): String {
        val cleaned = raw
            .replace(Regex("[\\\\/:*?\"<>|·\n\r\t]"), "_")
            .replace(Regex("[\u0000-\u001F]"), "")
            .replace(Regex("\\s+"), " ")
            .trim()
            .take(60)
            .trim()
            .trimEnd('.', ' ')
        return cleaned.ifEmpty { "video" }
    }

    fun save(context: Context, source: File, audioOnly: Boolean, baseName: String = ""): Uri? {
        val ext = source.name.substringAfterLast('.', if (audioOnly) "m4a" else "mp4")
        val fileName = sanitize(baseName.ifBlank { source.nameWithoutExtension }) + "." + ext
        val mime = guessMime(fileName, audioOnly)
        val folder = AppSettings.saveFolder
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                put(MediaStore.MediaColumns.MIME_TYPE, mime)
                put(MediaStore.MediaColumns.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/$folder")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val uri = context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: return null
            return try {
                val outStream = context.contentResolver.openOutputStream(uri)
                    ?: throw java.io.IOException("MediaStore output stream is null")
                outStream.use { out -> source.inputStream().use { it.copyTo(out) } }
                values.clear()
                values.put(MediaStore.MediaColumns.IS_PENDING, 0)
                context.contentResolver.update(uri, values, null, null)
                source.delete()
                uri
            } catch (t: Throwable) {
                runCatching { context.contentResolver.delete(uri, null, null) }
                null
            }
        } else {
            val dir = File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), folder
            )
            if (!dir.exists()) dir.mkdirs()
            val dest = File(dir, fileName)
            return try {
                source.copyTo(dest, overwrite = true)
                source.delete()
                MediaScannerConnection.scanFile(context, arrayOf(dest.absolutePath), arrayOf(mime), null)
                Uri.fromFile(dest)
            } catch (t: Throwable) { null }
        }
    }

    private fun guessMime(name: String, audioOnly: Boolean): String {
        val ext = name.substringAfterLast('.', "").lowercase()
        return when (ext) {
            "mp4", "m4v" -> if (audioOnly) "audio/mp4" else "video/mp4"
            "mkv" -> "video/x-matroska"
            "webm" -> if (audioOnly) "audio/webm" else "video/webm"
            "ts" -> "video/mp2t"
            "mp3" -> "audio/mpeg"
            "m4a" -> "audio/mp4"
            "opus" -> "audio/opus"
            "flac" -> "audio/flac"
            "wav" -> "audio/wav"
            else -> if (audioOnly) "audio/*" else "video/*"
        }
    }
}
