package com.example.xvideodownloader

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.ViewModel
import java.util.concurrent.Executors

internal data class MediaSearchState(
    val rows: List<MediaResult> = emptyList(),
    val images: Map<String, Bitmap> = emptyMap(),
    val status: String = "",
    val busy: Boolean = false,
)

internal class KeywordModel : ViewModel() {
    val state = MutableLiveData(MediaSearchState())
    var useText = false
    var query = ""
    var filter = 0
    var google = false
    private val main = Handler(Looper.getMainLooper())
    private val workers = Executors.newFixedThreadPool(4)
    private val previews = Executors.newFixedThreadPool(3)
    private var session = SearchHttp()
    @Volatile private var generation = 0

    private fun stop() {
        generation++
        session.cancel()
    }

    fun cancel() {
        stop()
        state.value = state.value!!.copy(busy = false, status = "搜索已停止，已保留返回的结果")
    }

    fun search(key: String) {
        val term = query.trim()
        if (term.isBlank()) return
        stop()
        val id = generation
        val http = SearchHttp()
        session = http
        val sources = MediaIndex.entries.filter { !it.google || (google && key.isNotBlank()) }
        val results = mutableMapOf<MediaIndex, List<MediaResult>>()
        val failed = mutableListOf<String>()
        val empty = mutableListOf<String>()
        val loaded = mutableSetOf<String>()
        state.value = MediaSearchState(status = "正在搜索「$term」…", busy = true)
        for (source in sources) workers.execute {
            if (id != generation) return@execute
            val batch = runCatching {
                source.parse(String(http.fetch(source.request(term, key)), Charsets.UTF_8))
            }
            main.post {
                if (id != generation) return@post
                val name = source.label + if (source.video) "视频" else "图片"
                if (batch.isFailure) failed.add(name)
                else if (batch.getOrNull().isNullOrEmpty()) empty.add(name)
                results[source] = batch.getOrDefault(emptyList())
                val rows = mergeMedia(results)
                val busy = results.size < sources.size
                val status =
                    if (busy) "正在搜索 · ${results.size}/${sources.size}"
                    else
                        (if (rows.isEmpty()) "暂无结果，请尝试其他关键词" else "「$term」共 ${rows.size} 条结果") +
                            (if (empty.isEmpty()) "" else "\n未返回结果：${empty.joinToString("、")}") +
                            (if (failed.isEmpty()) "" else "\n未能访问：${failed.joinToString("、")}")
                state.value = state.value!!.copy(rows = rows, status = status, busy = busy)
                for (hit in rows) if (hit.thumb.isNotEmpty() && loaded.add(hit.thumb))
                    preview(id, http, hit.thumb)
            }
        }
    }

    private fun preview(id: Int, http: SearchHttp, url: String) {
        previews.execute {
            if (id != generation || !allowedPreview(url)) return@execute
            val bitmap =
                runCatching {
                        val data = http.fetch(SearchRequest(url), true)
                        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                        BitmapFactory.decodeByteArray(data, 0, data.size, options)
                        val size = maxOf(options.outWidth, options.outHeight)
                        require(size in 1..12000)
                        options.inJustDecodeBounds = false
                        options.inSampleSize = 1
                        while (size / options.inSampleSize > 240) options.inSampleSize *= 2
                        BitmapFactory.decodeByteArray(data, 0, data.size, options)
                    }
                    .getOrNull() ?: return@execute
            main.post {
                if (id == generation) {
                    val s = state.value!!
                    state.value = s.copy(images = s.images + (url to bitmap))
                }
            }
        }
    }

    override fun onCleared() {
        stop()
        workers.shutdownNow()
        previews.shutdownNow()
    }
}
