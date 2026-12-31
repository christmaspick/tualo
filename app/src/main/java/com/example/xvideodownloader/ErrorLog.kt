package com.example.xvideodownloader

import android.content.Context
import android.content.SharedPreferences
import android.widget.ArrayAdapter
import android.widget.ListView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.edit
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject

internal data class LogEntry(
    val time: Long,
    val area: String,
    val detail: String,
    val version: String,
)

internal fun sanitizeLog(raw: String): String {
    val clean =
        raw.replace(Regex("""(?i)(?:https?|content|file)://\S+"""), "[链接已隐藏]")
            .replace(
                Regex(
                    """(?im)(?:authorization|cookie|api[_ -]?key|password|token|secret|signature|session[_-]?id)["']?\s*[:=]\s*[^\r\n]*"""
                ),
                tr("[Credentials hidden]", "[凭据已隐藏]", "[憑據已隱藏]"),
            )
            .replace(Regex("""(?:/storage/|/data/|/sdcard/)\S+"""), "[路径已隐藏]")
            .replace(Regex("""[a-zA-Z0-9_-]{32,}"""), "[已隐藏]")
            .replace(Regex("""\s+"""), " ")
            .trim()
    return clean.takeLast(600).ifBlank { tr("No error details", "未提供详细错误信息", "未提供詳細錯誤資訊") }
}

internal fun readEntries(json: String): List<LogEntry> {
    val array = runCatching { JSONArray(json) }.getOrNull() ?: return emptyList()
    return (0 until minOf(200, array.length())).mapNotNull { i ->
        val item = array.optJSONObject(i) ?: return@mapNotNull null
        LogEntry(
            item.optLong("time"),
            item.optString("area"),
            item.optString("detail"),
            item.optString("version"),
        )
    }
}

internal fun appendEntry(json: String, entry: LogEntry): String {
    val data = JSONArray()
    val clean = entry.copy(detail = sanitizeLog(entry.detail))
    for (row in listOf(clean) + readEntries(json).take(199)) {
        data.put(
            JSONObject()
                .put("time", row.time)
                .put("area", row.area)
                .put("detail", row.detail)
                .put("version", row.version)
        )
    }
    return data.toString()
}

internal object ErrorLog {
    private fun store(context: Context) =
        context.getSharedPreferences("error_log", Context.MODE_PRIVATE)

    private fun raw(prefs: SharedPreferences) = prefs.getString("entries", "[]") ?: "[]"

    @Synchronized
    fun add(context: Context, area: String, detail: String, cause: Throwable? = null) {
        runCatching {
            val prefs = store(context)
            val message = if (cause == null) detail else "${cause.javaClass.simpleName} · $detail"
            val data =
                appendEntry(
                    raw(prefs),
                    LogEntry(System.currentTimeMillis(), area, message, BuildConfig.VERSION_NAME),
                )
            prefs.edit { putString("entries", data) }
        }
    }

    @Synchronized
    private fun clear(prefs: SharedPreferences) {
        prefs.edit { remove("entries") }
    }

    fun show(activity: AppCompatActivity) {
        val prefs = store(activity)
        val date = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault())
        val list = ListView(activity)
        val adapter = ArrayAdapter<String>(activity, android.R.layout.simple_list_item_1)
        list.adapter = adapter
        val dialog =
            AlertDialog.Builder(activity)
                .setTitle(tr("Logs", "日志", "日誌"))
                .setView(list)
                .setPositiveButton(tr("Close", "关闭", "關閉"), null)
                .setNeutralButton(tr("Clear logs", "清空日志", "清空日誌"), null)
                .create()
        fun refresh() {
            val rows = readEntries(raw(prefs))
            dialog.setTitle(when (language) { Language.EN -> "Logs · ${rows.size}"; Language.HANT -> "日誌 · ${rows.size}"; else -> "日志 · ${rows.size}" })
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).isEnabled = rows.isNotEmpty()
            adapter.setNotifyOnChange(false)
            adapter.clear()
            if (rows.isEmpty()) adapter.add(tr("No errors recorded", "暂无错误记录", "暫無錯誤記錄"))
            rows.forEach { item ->
                adapter.add(
                    "${item.area}  ·  v${item.version}\n${date.format(Date(item.time))}\n${item.detail}"
                )
            }
            adapter.notifyDataSetChanged()
            list.isEnabled = rows.isNotEmpty()
        }
        val listener =
            SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
                if (dialog.isShowing) refresh()
            }
        dialog.setOnDismissListener { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
        dialog.show()
        prefs.registerOnSharedPreferenceChangeListener(listener)
        refresh()
        list.setOnItemClickListener { _, _, index, _ ->
            val text = adapter.getItem(index) ?: return@setOnItemClickListener
            val detail =
                AlertDialog.Builder(activity)
                    .setTitle(tr("Error details", "错误详情", "錯誤詳情"))
                    .setMessage(text)
                    .setPositiveButton(tr("Close", "关闭", "關閉"), null)
                    .show()
            detail.findViewById<TextView>(android.R.id.message)?.setTextIsSelectable(true)
        }
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
            AlertDialog.Builder(activity)
                .setMessage(tr("Clear all logs? History and saved files will remain.", "清空全部日志？下载历史和相册文件会保留。", "清空全部日誌？下載歷史和相簿檔案會保留。"))
                .setPositiveButton(tr("Clear", "清空", "清空")) { _, _ -> clear(prefs) }
                .setNegativeButton(tr("Cancel", "取消", "取消"), null)
                .show()
        }
    }
}
