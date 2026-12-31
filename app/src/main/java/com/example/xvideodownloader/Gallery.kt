package com.example.xvideodownloader

import android.content.*
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.edit
import java.io.File
import org.json.JSONArray
import org.json.JSONObject

data class Media(val file: File, val title: String, val quality: String)

fun Context.publish(media: Media, url: String, control: TransferControl) {
    val file = media.file
    require(file.length() > 0) { tr("Empty file", "文件为空", "檔案為空") }
    val mime =
        when (file.extension.lowercase()) {
            "gif" -> "image/gif"
            "jpg",
            "jpeg" -> "image/jpeg"
            "png" -> "image/png"
            "webp" -> "image/webp"
            "avif" -> "image/avif"
            "mkv" -> "video/x-matroska"
            "webm" -> "video/webm"
            "mp4",
            "m4v" -> "video/mp4"
            else -> error(tr("Unknown file format", "无法识别文件格式", "無法識別檔案格式"))
        }
    val image = mime.startsWith("image/")
    val folder = if (image) Environment.DIRECTORY_PICTURES else Environment.DIRECTORY_MOVIES
    val collection =
        if (image) MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        else MediaStore.Video.Media.EXTERNAL_CONTENT_URI
    val values =
        ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, file.name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            if (Build.VERSION.SDK_INT >= 29) {
                put(MediaStore.MediaColumns.RELATIVE_PATH, "$folder/tualo")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            } else {
                val dir = File(Environment.getExternalStoragePublicDirectory(folder), "tualo")
                check(dir.isDirectory || dir.mkdirs()) { tr("Cannot create media folder", "无法创建相册目录", "無法建立相簿目錄") }
                put(
                    MediaStore.MediaColumns.DATA,
                    File(dir, "${System.currentTimeMillis()}_${file.name}").absolutePath,
                )
            }
        }
    val uri = contentResolver.insert(collection, values) ?: error(tr("Cannot create media file", "无法创建相册文件", "無法建立相簿檔案"))
    try {
        contentResolver.openOutputStream(uri)?.use { out ->
            file.inputStream().use { control.copy(it, out) }
        } ?: error(tr("Cannot write to gallery", "无法写入相册", "無法寫入相簿"))
        if (Build.VERSION.SDK_INT >= 29) {
            val ready = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
            check(contentResolver.update(uri, ready, null, null) > 0) { tr("Cannot publish to gallery", "无法发布到相册", "無法釋出到相簿") }
        }
    } catch (e: Exception) {
        contentResolver.delete(uri, null, null)
        throw e
    }
    History(this).add(url, media.title, media.quality, file.length(), uri.toString())
    DownloadService.preview.postValue(uri.toString())
}

class History(context: Context) {
    private val prefs = context.getSharedPreferences("download_history", Context.MODE_PRIVATE)

    companion object {
        private val lock = Any()
    }

    fun read(): MutableList<JSONObject> =
        synchronized(lock) {
            val raw = prefs.getString("history_json", null)
            if (raw == null) {
                val old =
                    prefs
                        .getString("items", "")
                        .orEmpty()
                        .lines()
                        .mapNotNull {
                            val p = it.split('\t')
                            if (p.size < 6) null
                            else
                                entry(
                                    p[4],
                                    p[1],
                                    p[2],
                                    p[3].toLongOrNull() ?: 0,
                                    p[5],
                                    p[0].toLongOrNull() ?: 0,
                                )
                        }
                        .take(500)
                        .toMutableList()
                write(old)
                old
            } else {
                val array = runCatching { JSONArray(raw) }.getOrDefault(JSONArray())
                (0 until array.length()).mapNotNull { array.optJSONObject(it) }.toMutableList()
            }
        }

    private fun entry(url: String, title: String, q: String, size: Long, uri: String, time: Long) =
        JSONObject().apply {
            put("time", time)
            put("title", title)
            put("quality", q)
            put("bytes", size)
            put("url", url)
            put("uri", uri)
            put("platform", detectPlatform(url).label)
            put("status", "success")
        }

    private fun write(list: List<JSONObject>) {
        prefs.edit {
            putString("history_json", JSONArray(list.take(500)).toString()).remove("items")
        }
    }

    fun add(url: String, title: String, q: String, size: Long, uri: String) =
        synchronized(lock) {
            write(listOf(entry(url, title, q, size, uri, System.currentTimeMillis())) + read())
        }

    fun delete(uri: String) =
        synchronized(lock) { write(read().filterNot { it.optString("uri") == uri }) }

    fun clear() = synchronized(lock) { write(emptyList()) }
}
