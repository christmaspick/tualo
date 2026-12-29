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
    val more: List<MediaResult> = emptyList(),
    val images: Map<String, Bitmap> = emptyMap(),
    val status: String = "",
    val busy: Boolean = false,
)

internal class KeywordModel : ViewModel() {
    val state = MutableLiveData(MediaSearchState())
    var useText = false
    var query = ""
        set(value) {
            if (value.trim() != field.trim() && state.value!!.status.isNotEmpty()) {
                stop()
                state.value = MediaSearchState()
            }
            field = value
        }

    var expanded = false
    var filter = 0

    private val main = Handler(Looper.getMainLooper())
    private val workers = Executors.newFixedThreadPool(6)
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

    fun search(settings: Map<String, String>) {
        val term = query.trim()
        if (term.isBlank()) return
        stop()
        val id = generation
        val http = SearchHttp()
        session = http
        expanded = false
        val ranker = KeywordRanker(term)
        val sources =
            MediaIndex.entries.filter {
                it.enabled(settings) &&
                    when (it) {
                        MediaIndex.ENCYCLOPEDIA -> hasHan(term) && term.length <= 40 && '/' !in term
                        MediaIndex.CARDS -> term.length in 2..60
                        else -> true
                    }
            }
        if (sources.isEmpty()) {
            state.value = MediaSearchState(status = "没有适用的引擎，请打开引擎设置")
            return
        }
        val results = mutableMapOf<MediaIndex, List<MediaResult>>()
        val failed = mutableListOf<String>()

        val loaded = mutableSetOf<String>()
        state.value = MediaSearchState(status = "正在搜索「$term」…", busy = true)
        for (source in sources) workers.execute {
            if (id != generation) return@execute
            val batch = runCatching {
                val raw =
                    try {
                        http.fetch(source.request(term, settings[source.credential].orEmpty()))
                    } catch (e: IllegalStateException) {
                        if (source == MediaIndex.ENCYCLOPEDIA && e.message?.contains("404") == true)
                            return@runCatching emptyList()
                        throw e
                    }
                source.parse(String(raw, Charsets.UTF_8), 36)
            }
            main.post {
                if (id != generation) return@post
                val name = source.label + if (source.video) "视频" else "图片"
                batch.exceptionOrNull()?.let { e ->
                    val reason =
                        when (e.message) {
                            "访问被拒绝，请检查授权或密钥" -> "（授权受限）"
                            "已限流或额度用尽" -> "（限流或额度用尽）"
                            else -> if (e is java.net.SocketTimeoutException) "（超时）" else ""
                        }
                    failed.add(name + reason)
                }

                results[source] = batch.getOrDefault(emptyList())
                val (rows, more) = ranker.rank(results).partition(ranker::primary)
                val busy = results.size < sources.size
                val status =
                    if (busy) "正在搜索 · ${results.size}/${sources.size}"
                    else
                        (if (rows.isEmpty() && more.isNotEmpty()) "仅找到扩展结果"
                        else if (rows.isEmpty()) "没有匹配全部关键词的结果，请试试更短的关键词"
                        else "「$term」匹配 ${rows.size} 条") +
                            (if (failed.isEmpty()) "" else "\n未能访问：${failed.joinToString("、")}")
                state.value =
                    state.value!!.copy(rows = rows, more = more, status = status, busy = busy)
                for (hit in rows + more) if (hit.thumb.isNotEmpty() && loaded.add(hit.thumb))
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
                        while (size / options.inSampleSize > 160) options.inSampleSize *= 2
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
