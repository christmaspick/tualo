package com.example.xvideodownloader

import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import android.content.ContentValues
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.ZipInputStream
import java.io.FileOutputStream

/**
 * Public-only Pixiv downloader.
 * Does not use cookies, OAuth tokens, or attempt to bypass private/restricted works.
 */
class PixivDownloader(private val context: Context) {
    data class Artwork(val id: String, val title: String, val imageUrl: String)
    data class Ugoira(val id: String, val zipUrl: String, val frames: List<Frame>)
    data class Frame(val file: String, val delayMs: Int)

    private fun get(url: String): ByteArray {
        val c = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15000
            readTimeout = 30000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "Mozilla/5.0 (Android) XPlayer")
            setRequestProperty("Referer", "https://www.pixiv.net/")
        }
        return try { c.inputStream.use { it.readBytes() } } finally { c.disconnect() }
    }

    private fun artworkId(link: String): String {
        val id = Regex("""/artworks/(\d+)""").find(link)?.groupValues?.get(1)
        return id ?: error("不是有效的 Pixiv 作品链接")
    }

    /** Read the public artwork page's OpenGraph image; supports public single illustrations. */
    fun fetchArtwork(link: String): Artwork {
        val id = artworkId(link)
        val html = String(get("https://www.pixiv.net/artworks/$id"), Charsets.UTF_8)
        fun meta(key: String): String? {
            val patterns = listOf(
                Regex("""<meta[^>]+property=["']$key["'][^>]+content=["']([^"']+)["']""", RegexOption.IGNORE_CASE),
                Regex("""<meta[^>]+content=["']([^"']+)["'][^>]+property=["']$key["']""", RegexOption.IGNORE_CASE)
            )
            return patterns.firstNotNullOfOrNull { it.find(html)?.groupValues?.get(1) }
        }
        val image = meta("og:image")?.replace("&amp;", "&")
            ?: error("无法读取公开作品原图；作品可能受限或 Pixiv 页面结构已变化")
        val title = meta("og:title") ?: "Pixiv_$id"
        return Artwork(id, title, image)
    }

    /** Public Pixiv AJAX endpoint. Pixiv may require authorization for some works. */
    fun fetchUgoira(link: String): Ugoira {
        val id = artworkId(link)
        val json = JSONObject(String(get("https://www.pixiv.net/ajax/illust/$id/ugoira_meta"), Charsets.UTF_8))
        if (json.optBoolean("error", true) || !json.has("body")) error(json.optString("message", "该作品不是可访问的 Ugoira 动图"))
        val body = json.getJSONObject("body")
        val urls = body.getJSONObject("urls")
        val zip = urls.optString("original").takeIf { it.isNotBlank() }
            ?: urls.optString("medium").takeIf { it.isNotBlank() }
            ?: error("Pixiv 未提供动图压缩包地址")
        val arr = body.getJSONArray("frames")
        val frames = (0 until arr.length()).map { i ->
            val f = arr.getJSONObject(i)
            Frame(f.getString("file"), f.optInt("delay", 100).coerceAtLeast(20))
        }
        if (frames.isEmpty()) error("动图帧列表为空")
        return Ugoira(id, zip, frames)
    }

    /** Downloads original illustration to Pictures/X player. */
    fun downloadArtwork(link: String): Uri {
        val a = fetchArtwork(link)
        val bytes = get(a.imageUrl)
        val ext = when {
            a.imageUrl.contains(".png", true) -> "png"
            a.imageUrl.contains(".webp", true) -> "webp"
            else -> "jpg"
        }
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "Pixiv_${a.id}.$ext")
            put(MediaStore.Images.Media.MIME_TYPE, when(ext) { "png" -> "image/png"; "webp" -> "image/webp"; else -> "image/jpeg" })
            put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/tualo")
        }
        val uri = context.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            ?: error("无法创建相册图片")
        context.contentResolver.openOutputStream(uri)?.use { it.write(bytes) } ?: error("无法保存图片")
        return uri
    }

    /**
     * Downloads the original Ugoira ZIP and extracts frames in Pixiv's exact order.
     * The delay manifest is preserved so GIF/MP4 encoding can use the original timing.
     */
    fun downloadUgoiraFrames(link: String, outputDir: File): Pair<File, List<Frame>> {
        val u = fetchUgoira(link)
        outputDir.mkdirs()
        val zip = File(outputDir, "Pixiv_${u.id}_ugoira.zip")
        zip.writeBytes(get(u.zipUrl))
        val extracted = File(outputDir, "Pixiv_${u.id}_frames").apply { mkdirs() }
        ZipInputStream(zip.inputStream().buffered()).use { zis ->
            while (true) {
                val entry = zis.nextEntry ?: break
                if (!entry.isDirectory && !entry.name.contains("..") && !entry.name.startsWith("/")) {
                    val out = File(extracted, File(entry.name).name)
                    FileOutputStream(out).use { zis.copyTo(it) }
                }
                zis.closeEntry()
            }
        }
        val available = extracted.listFiles()?.map { it.name }?.toSet().orEmpty()
        val ordered = u.frames.filter { available.contains(it.file) }
        if (ordered.size != u.frames.size) error("动图帧不完整，已保留原始 ZIP：$zip")
        File(extracted, "frames_timing.txt").writeText(ordered.joinToString("\n") { "${it.file}\t${it.delayMs}" })
        return zip to ordered
    }
}
