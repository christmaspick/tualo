package com.example.xvideodownloader

import java.io.File
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.util.concurrent.CancellationException

internal val publicPixivHosts = listOf("pixiv.re", "pixiv.cat")

// Keep timings in memory only. Separate metadata latency from file throughput.
internal class PixivRanking(private val now: () -> Long = System::nanoTime) {
    private data class Sample(val score: Double, val time: Long)
    private val samples = mutableMapOf<String, Sample>()

    @Synchronized fun record(host: String, score: Double) {
        val previous = samples[host]?.score ?: 0.0
        val value = if (score > 0 && previous > 0) previous * .3 + score * .7 else score
        samples[host] = Sample(value, now())
    }

    @Synchronized fun ordered(hosts: List<String>, samplePair: Boolean = false): List<String> {
        val time = now()
        samples.entries.removeAll { time - it.value.time > 300_000_000_000L }
        val ranked = hosts.sortedByDescending { samples[it]?.score ?: 0.0 }
        // Sample the first two routes on separate pages, never fetch a file twice for timing.
        if (samplePair && hosts.size >= 2 && (samples[hosts[0]]?.score ?: 0.0) > 0 &&
            hosts[1] !in samples && ranked.first() == hosts[0]) {
            return listOf(hosts[1]) + (ranked - hosts[1])
        }
        return ranked
    }
}

internal val pixivMetadata = PixivRanking()
internal val pixivTransfers = PixivRanking()

internal fun <T> pixivTry(hosts: List<String>, attempt: (String) -> T): T {
    var first: Exception? = null
    for (host in hosts) {
        try {
            return attempt(host)
        } catch (e: Exception) {
            if (e is CancellationException || e is InterruptedException || e is ContentExcluded) throw e
            if (first == null) first = e
        }
    }
    throw first ?: IllegalStateException("Pixiv")
}

internal fun originalPath(raw: String, id: String, page: Int): String {
    val uri = URI(raw)
    require(uri.scheme == "https" && uri.rawAuthority == "i.pximg.net" &&
        uri.rawQuery == null && uri.rawFragment == null && id.matches(Regex("[0-9]+")) &&
        uri.rawPath.matches(Regex("""/img-original/img/\d{4}(?:/\d{2}){5}/${id}(?:-[a-fA-F0-9]{32})?_p$page\.(?:jpe?g|png|webp|gif)""")))
    return uri.rawPath
}

internal data class PixivHead(val status: Int, val origin: String = "", val location: String = "")

internal fun pixivHead(url: URL, control: TransferControl): PixivHead {
    var current: HttpURLConnection? = null
    return control.interruptible({ current?.disconnect() }) {
        val c = url.openConnection() as HttpURLConnection
        current = c
        try {
            c.instanceFollowRedirects = false
            c.requestMethod = "HEAD"
            c.connectTimeout = 4000
            c.readTimeout = 6000
            PixivHead(c.responseCode, c.getHeaderField("X-Origin-Url").orEmpty(), c.getHeaderField("Location").orEmpty())
        } finally {
            c.disconnect()
        }
    }
}

// The suffix on the public lookup URL is not the file format. Trust only the
// validated Pixiv origin path, never a redirect target supplied by a mirror.
internal fun publicPages(id: String, expected: Int?, probe: (String) -> PixivHead): List<String> {
    require(id.matches(Regex("[0-9]+")))
    val first = probe("/$id.jpg")
    fun original(head: PixivHead, index: Int): String {
        check(head.status == 200)
        originalPath(head.origin, id, index)
        return head.origin
    }
    if (first.status == 200) {
        check(expected == null || expected == 1)
        if (ugoiraCover(first.origin, id)) return listOf(first.origin)
        return listOf(original(first, 0))
    }
    check(first.status in listOf(301,302) && first.location == "/$id-1.jpg")
    val pages = mutableListOf<String>()
    for (page in 1..101) {
        val head = probe("/$id-$page.jpg")
        if (head.status == 404 && expected == null && pages.size >= 2) return pages
        check(page <= 100)
        pages.add(original(head, page - 1))
        if (pages.size == expected) return pages
    }
    error("Pixiv")
}

internal fun verifyPixivImage(file: File) {
    val bytes = ByteArray(12)
    file.inputStream().use { java.io.DataInputStream(it).readFully(bytes) }
    fun at(offset: Int, value: String) = String(bytes, offset, value.length, Charsets.ISO_8859_1) == value
    check(when (file.extension) {
        "jpeg", "jpg" -> at(0, "\u00ff\u00d8\u00ff")
        "png" -> at(0, "\u0089PNG\r\n\u001a\n")
        "gif" -> at(0, "GIF87a") || at(0, "GIF89a")
        "webp" -> at(0, "RIFF") && at(8, "WEBP")
        else -> false
    }) { tr("Invalid Pixiv image", "Pixiv 返回了无效图片", "Pixiv 傳回了無效圖片") }
}
