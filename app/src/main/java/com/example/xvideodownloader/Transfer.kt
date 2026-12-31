package com.example.xvideodownloader

import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.CancellationException
import kotlin.concurrent.thread

class TransferControl(private val notifyState: (String) -> Unit = {}) {
    @Volatile
    var paused = false
        private set

    @Volatile
    var cancelled = false
        private set

    // Count network payload only, excluding resumed bytes and local copies.
    @Volatile var receivedBytes = 0L
        internal set

    private val lock = Object()

    private class Operation(val stop: () -> Unit) {
        @Volatile var interrupted = false
        var stopper: Thread? = null
    }

    private var active: Operation? = null

    fun toggle() = change(false)

    fun cancel() = change(true)

    private fun change(cancel: Boolean) {
        synchronized(lock) {
            if (cancelled) return
            cancelled = cancel
            paused = !cancel && !paused
            notifyState(if (cancel) tr("Canceling…", "正在取消…", "正在取消…") else if (paused) tr("Paused", "已暂停", "已暫停") else tr("Resuming…", "正在继续…", "正在繼續…"))
            lock.notifyAll()
            if (!paused && !cancel) return
            val op = active ?: return
            if (op.interrupted) return
            op.interrupted = true
            // Engine registration may lag behind execute(). Retry only for this operation.
            op.stopper =
                thread(isDaemon = true) {
                    while (synchronized(lock) { active === op }) {
                        runCatching { op.stop() }
                        Thread.sleep(150)
                    }
                }
        }
    }

    fun checkPoint() {
        synchronized(lock) {
            while (paused) lock.wait()
            if (cancelled) throw CancellationException()
        }
    }

    fun <T> interruptible(stop: () -> Unit, work: () -> T): T {
        while (true) {
            val op = Operation(stop)
            synchronized(lock) {
                checkPoint()
                active = op
            }
            try {
                val result = work()
                synchronized(lock) {
                    active = null
                    if (!op.interrupted) return result
                }
            } catch (e: Exception) {
                synchronized(lock) {
                    active = null
                    if (!op.interrupted) throw e
                }
            } finally {
                synchronized(lock) { active = null }
                op.stopper?.join()
            }
        }
    }

    fun copy(input: InputStream, out: OutputStream) {
        val buf = ByteArray(65536)
        while (true) {
            checkPoint()
            val n = input.read(buf)
            if (n < 0) break
            out.write(buf, 0, n)
        }
    }
}

fun transferKey(vararg parts: String): String =
    MessageDigest.getInstance("SHA-256")
        .digest(parts.joinToString("\u0000").toByteArray())
        .joinToString("") { "%02x".format(it) }

fun pageName(id: String, index: Int, count: Int, extension: String): String {
    require(index in 0 until count && extension in listOf("jpeg", "jpg", "png", "webp", "gif"))
    val suffix =
        if (count == 1) "" else "_p${(index+1).toString().padStart(count.toString().length,'0')}"
    return "Pixiv_$id$suffix.$extension"
}

// Resume only when the origin can validate the existing partial representation.
fun fetchFile(address: URL, file: File, control: TransferControl, progress: (Int) -> Unit) =
    fetchFile(address, file, control, null, progress)

internal fun fetchFile(address: URL, file: File, control: TransferControl, expectedOrigin: String?, progress: (Int) -> Unit) {
    val part = File(file.path + ".part")
    val metadata = File(file.path + ".validator")
    var connection: HttpURLConnection? = null
    control.interruptible({ connection?.disconnect() }) {
        var retried = false
        while (true) {
            val validator = if (metadata.isFile) metadata.readText() else ""
            val offset = if (validator.isBlank()) 0 else part.length()
            val c = address.openConnection() as HttpURLConnection
            connection = c
            try {
                val animationVideo = address.host in animationHosts
                val pixiv = animationVideo || expectedOrigin != null || address.host in setOf("i.pximg.net", "i.pixiv.cat", "i.pixiv.re")
                c.connectTimeout = if (pixiv) 5500 else 15000
                c.readTimeout = if (pixiv) 12000 else 30000
                c.instanceFollowRedirects = false
                val fromX = address.host in setOf("pbs.twimg.com", "video.twimg.com")
                c.setRequestProperty(
                    "Referer",
                    if (fromX) "https://x.com/"
                    else albumReferrer(address.host) ?: "https://www.pixiv.net/",
                )
                c.setRequestProperty("User-Agent", "Mozilla/5.0 (Android) tualo")
                c.setRequestProperty("Accept-Encoding", "identity")
                if (offset > 0) {
                    c.setRequestProperty("Range", "bytes=$offset-")
                    c.setRequestProperty("If-Range", validator)
                }
                val status = c.responseCode
                if (animationVideo && status in listOf(200, 206)) {
                    check(c.contentType.orEmpty().substringBefore(";").trim().equals("video/mp4", true)) {
                        tr("Invalid animation video", "备用渠道未返回 MP4 视频", "備用渠道未傳回 MP4 影片")
                    }
                }
                if (expectedOrigin != null && status in listOf(200, 206)) {
                    check(c.getHeaderField("X-Origin-Url") == expectedOrigin) {
                        tr("Pixiv source mismatch", "Pixiv 原图地址不匹配", "Pixiv 原圖位址不符")
                    }
                }
                if (fromX && status in listOf(200, 206)) {
                    val mime = c.contentType.orEmpty().substringBefore(";").lowercase()
                    check(
                        mime == "application/octet-stream" ||
                            (if (address.host == "pbs.twimg.com") mime.startsWith("image/")
                            else mime == "video/mp4")
                    ) {
                        tr("Invalid X media", "X 未返回有效的媒体文件", "X 未返回有效的媒體檔案")
                    }
                }
                val tag =
                    c.getHeaderField("ETag")?.takeIf { it.startsWith('"') }
                        ?: c.getHeaderField("Last-Modified").orEmpty()
                val range =
                    Regex("""bytes (\d+)-(\d+)/(\d+)""")
                        .matchEntire(c.getHeaderField("Content-Range").orEmpty())
                        ?.groupValues
                val append =
                    status == 206 &&
                        offset > 0 &&
                        range != null &&
                        range[1].toLong() == offset &&
                        range[2].toLong() + 1 == range[3].toLong() &&
                        (tag.isBlank() || tag == validator)
                if (!append && offset > 0 && (status == 416 || status == 206) && !retried) {
                    retried = true
                    metadata.delete()
                    continue
                }
                check(status == 200 || append) { when (language) { Language.EN -> "Media request failed (HTTP $status)"; Language.HANT -> "媒體請求失敗（HTTP $status）"; else -> "媒体请求失败（HTTP $status）" } }
                val total =
                    if (append) range!![3].toLong()
                    else c.getHeaderField("Content-Length")?.toLongOrNull() ?: -1L
                java.io.FileOutputStream(part, append).use { out ->
                    if (!append) metadata.writeText(tag)
                    c.inputStream.use { input ->
                        val buf = ByteArray(65536)
                        var size = if (append) offset else 0L
                        var last = -1
                        while (true) {
                            if (control.paused || control.cancelled) throw CancellationException()
                            val n = input.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            control.receivedBytes += n
                            size += n
                            if (total > 0) {
                                val p = (size * 100 / total).toInt().coerceAtMost(100)
                                if (p != last) progress(p)
                                last = p
                            }
                        }
                        check(size > 0 && (total < 0 || size == total)) { tr("Incomplete file. Retry to resume.", "文件不完整，可重试续传", "檔案不完整，可重試續傳") }
                    }
                }
                check(part.renameTo(file)) { tr("Cannot save temporary file", "临时文件无法保存", "臨時檔案無法儲存") }
                metadata.delete()
                break
            } finally {
                c.disconnect()
            }
        }
    }
}
