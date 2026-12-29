package com.example.xvideodownloader

import android.app.Application
import android.content.ContentResolver
import android.graphics.*
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.exifinterface.media.ExifInterface
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.MutableLiveData
import java.io.ByteArrayOutputStream
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.max

private fun decode(bytes: ByteArray, maxSide: Int): Bitmap {
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
    val side = max(options.outWidth, options.outHeight)
    require(side in 1..50000)
    options.inJustDecodeBounds = false
    while (side / options.inSampleSize.coerceAtLeast(1) > maxSide * 1.5) options.inSampleSize =
        options.inSampleSize.coerceAtLeast(1) * 2
    val raw = requireNotNull(BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options))
    val exif = runCatching { ExifInterface(bytes.inputStream()) }.getOrNull()
    val matrix = Matrix()
    if (exif?.isFlipped == true) matrix.postScale(-1f, 1f)
    matrix.postRotate(exif?.rotationDegrees?.toFloat() ?: 0f)
    val scale = (maxSide.toFloat() / max(raw.width, raw.height)).coerceAtMost(1f)
    matrix.postScale(scale, scale)
    val oriented = Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, matrix, true)
    if (!oriented.hasAlpha()) return oriented
    return Bitmap.createBitmap(oriented.width, oriented.height, Bitmap.Config.ARGB_8888).apply {
        Canvas(this).apply {
            drawColor(Color.WHITE)
            drawBitmap(oriented, 0f, 0f, null)
        }
    }
}

private fun sample(image: Bitmap) =
    IntArray(32 * 32).also {
        Bitmap.createScaledBitmap(image, 32, 32, true).getPixels(it, 0, 32, 0, 0, 32, 32)
    }

private fun prepare(resolver: ContentResolver, uri: Uri): Pair<Bitmap, ByteArray> {
    val bytes = ByteArrayOutputStream()
    requireNotNull(resolver.openInputStream(uri)).use { input ->
        val buf = ByteArray(65536)
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            require(bytes.size() + n <= 32 * 1024 * 1024)
            bytes.write(buf, 0, n)
        }
    }
    var bitmap = decode(bytes.toByteArray(), 1280)
    while (true) {
        for (quality in listOf(92, 82, 70)) {
            bytes.reset()
            check(bitmap.compress(Bitmap.CompressFormat.JPEG, quality, bytes))
            if (bytes.size() <= 490000) return bitmap to bytes.toByteArray()
        }
        bitmap =
            Bitmap.createScaledBitmap(
                bitmap,
                (bitmap.width * 3 / 4).coerceAtLeast(1),
                (bitmap.height * 3 / 4).coerceAtLeast(1),
                true,
            )
    }
}

data class SearchState(
    val image: Bitmap? = null,
    val loading: Boolean = false,
    val note: String = "",
    val statuses: Map<Engine, String> = emptyMap(),
    val hits: List<Hit> = emptyList(),
    val previews: Map<String, Bitmap> = emptyMap(),
    val busy: Boolean = false,
)

class SearchModel(application: Application) : AndroidViewModel(application) {
    val state = MutableLiveData(SearchState())
    val selected = mutableSetOf(Engine.IQDB, Engine.TRACE)
    var showAll = false
    private val main = Handler(Looper.getMainLooper())
    private val loader = Executors.newSingleThreadExecutor()
    private var jobs = Executors.newFixedThreadPool(5)
    private var images = Executors.newFixedThreadPool(5)
    private var session = SearchHttp()
    private var generation = 0
    private var jpeg: ByteArray? = null

    private fun publish(id: Int, change: (SearchState) -> SearchState) {
        main.post { if (id == generation) state.value = change(state.value!!) }
    }

    private fun stop() {
        generation++
        session.cancel()
        jobs.shutdownNow()
        images.shutdownNow()
    }

    fun cancel() {
        stop()
        val s = state.value!!
        state.value =
            s.copy(
                busy = false,
                note = "已停止，保留已返回的结果",
                statuses = s.statuses.mapValues { if (it.value == "搜索中") "已取消" else it.value },
            )
    }

    override fun onCleared() {
        stop()
        loader.shutdownNow()
    }

    fun select(resolver: ContentResolver, uri: Uri) {
        stop()
        val id = generation
        jpeg = null
        showAll = false
        state.value = SearchState(loading = true, note = "读取图片中…")
        loader.execute {
            val result = runCatching { prepare(resolver, uri) }.getOrNull()
            publish(id) {
                jpeg = result?.second
                if (result == null) {
                    ErrorLog.add(
                        getApplication<Application>(),
                        "搜图 · 读取图片",
                        "图片无法解码、无读取权限或超过 32 MB",
                    )
                    SearchState(note = "无法读取，请选用 32 MB 以内的图片")
                } else SearchState(image = result.first)
            }
        }
    }

    private fun message(e: Exception) =
        when (e) {
            is java.net.SocketTimeoutException -> "请求超时"
            is IllegalStateException ->
                e.message?.takeIf { it.length < 50 && it.any { c -> c.code > 255 } } ?: "搜索失败"
            is java.io.IOException -> "网络连接失败"
            else -> "无法读取平台响应"
        }

    fun search(keys: Map<String, String>) {
        val photo = state.value?.image ?: return
        val data = jpeg ?: return
        stop()
        val id = generation
        val http = SearchHttp()
        session = http
        val workers = Executors.newFixedThreadPool(5)
        val thumbs = Executors.newFixedThreadPool(5)
        jobs = workers
        images = thumbs
        val original = sample(photo)
        val client = SearchClient(data, keys) { http.fetch(it) }
        val engines = selected.toList()
        val pending = AtomicInteger(engines.size)
        showAll = false
        state.value = SearchState(photo, statuses = engines.associateWith { "搜索中" }, busy = true)
        fun done() {
            if (pending.decrementAndGet() == 0) publish(id) { it.copy(busy = false) }
        }
        for (engine in engines) workers.execute {
            try {
                val rows = client.find(engine)
                publish(id) { s ->
                    s.copy(
                        statuses = s.statuses + (engine to "${rows.size} 条"),
                        hits = s.hits + rows,
                    )
                }
                for (hit in rows) {
                    if (!allowedPreview(hit.thumb)) continue
                    pending.incrementAndGet()
                    thumbs.execute {
                        try {
                            val bitmap = decode(http.fetch(SearchRequest(hit.thumb), true), 224)
                            val score = visualEvidence(original, sample(bitmap), 32)
                            publish(id) { s ->
                                s.copy(
                                    previews = s.previews + (hit.thumb to bitmap),
                                    hits =
                                        s.hits.map { if (it == hit) it.copy(local = score) else it },
                                )
                            }
                        } catch (_: Exception) {
                            /* Keep the source link even when the preview expires. */
                        } finally {
                            done()
                        }
                    }
                }
            } catch (e: Exception) {
                publish(id) { s ->
                    ErrorLog.add(
                        getApplication<Application>(),
                        "搜图 · ${engine.label}",
                        message(e),
                        e,
                    )
                    s.copy(statuses = s.statuses + (engine to message(e)))
                }
            } finally {
                done()
            }
        }
    }
}
