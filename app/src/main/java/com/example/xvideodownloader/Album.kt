package com.example.xvideodownloader

import java.io.File
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import org.json.JSONObject
import org.json.JSONTokener
import org.jsoup.Jsoup

internal data class Photo(val sources: List<String>, val size: String)

internal data class Album(val id: String, val title: String, val photos: List<Photo>) {
    fun indices(choice: String): List<Int> {
        if (choice.isBlank() || choice == "album:$id:all") return photos.indices.toList()
        val index = choice.substringAfterLast(':').toIntOrNull()
        check(index != null && index in photos.indices && choice == "album:$id:$index") {
            tr("Album changed. Analyze again.", "图集已变化，请重新解析", "圖集已變化，請重新解析")
        }
        return listOf(index)
    }
}

internal fun albumReferrer(host: String): String? =
    when {
        host.endsWith(".douyinpic.com") || host.endsWith(".byteimg.com") ->
            "https://www.douyin.com/"
        host.endsWith(".tiktokcdn.com") ||
            host.endsWith(".tiktokcdn-us.com") ||
            host.endsWith(".tiktokcdn-eu.com") -> "https://www.tiktok.com/"
        else -> null
    }

internal fun parseAlbum(html: String, target: VideoTarget): Album {
    val id = target.address.trimEnd('/').substringAfterLast('/')
    val dy = target.platform == Platform.DOUYIN
    val item =
        if (dy) {
            val marker = Regex("""\b_ROUTER_DATA\s*=\s*(?=\{)""").find(html) ?: error("抖音未返回公开图集")
            val data =
                (JSONTokener(html.substring(marker.range.last + 1)).nextValue() as JSONObject)
                    .getJSONObject("loaderData")
            data
                .keys()
                .asSequence()
                .mapNotNull {
                    val block = data.optJSONObject(it)
                    (block?.optJSONObject("videoInfoRes") ?: block?.optJSONObject("noteInfoRes"))
                        ?.optJSONArray("item_list")
                }
                .flatMap { a ->
                    (0 until a.length()).asSequence().mapNotNull { a.optJSONObject(it) }
                }
                .firstOrNull { it.optString("aweme_id") == id }
        } else {
            val doc = Jsoup.parse(html)
            val scope =
                doc.getElementById("__UNIVERSAL_DATA_FOR_REHYDRATION__")?.data()?.let {
                    JSONObject(it).optJSONObject("__DEFAULT_SCOPE__")
                }
            listOf("webapp.video-detail", "webapp.photo-detail")
                .mapNotNull {
                    scope?.optJSONObject(it)?.optJSONObject("itemInfo")?.optJSONObject("itemStruct")
                }
                .firstOrNull { it.optString("id") == id }
                ?: doc.getElementById("__NEXT_DATA__")?.data()?.let {
                    JSONObject(it)
                        .optJSONObject("props")
                        ?.optJSONObject("pageProps")
                        ?.optJSONObject("itemInfo")
                        ?.optJSONObject("itemStruct")
                        ?.takeIf { item -> item.optString("id") == id }
                }
                ?: doc.getElementById("SIGI_STATE")?.data()?.let {
                    JSONObject(it).optJSONObject("ItemModule")?.optJSONObject(id)
                }
        } ?: error(tr("Public album not found", "没有找到对应的公开图集", "沒有找到對應的公開圖集"))
    val images = (if (dy) item else item.optJSONObject("imagePost"))?.optJSONArray("images")
    check(images != null && images.length() in 1..100) { tr("No downloadable album. Check the link and visibility.", "未获取到可下载的图集，请检查作品链接和可见性", "未獲取到可下載的圖集，請檢查作品連結和可見性") }
    val photos =
        (0 until images.length()).map { i ->
            val image = images.getJSONObject(i)
            val fields =
                if (dy) listOf("origin_image", "original_image", "")
                else listOf("originalImage", "imageURL", "displayImage")
            val sources =
                fields
                    .flatMap { key ->
                        val node = if (key.isEmpty()) image else image.optJSONObject(key)
                        val urls =
                            node?.optJSONArray(if (dy) "url_list" else "urlList")
                                ?: return@flatMap emptyList()
                        (0 until urls.length()).map { urls.optString(it) }
                    }
                    .filter {
                        validCover(it) &&
                            albumReferrer(URI(it).host) != null &&
                            !it.contains("watermark", true)
                    }
                    .distinct()
            val w = image.optInt("width")
            val h = image.optInt("height")
            Photo(sources, if (w > 0 && h > 0) "$w × $h" else "")
        }
    check(photos.any { it.sources.isNotEmpty() }) { tr("No images available to save", "平台未提供可保存的图集图片", "平臺未提供可儲存的圖集圖片") }
    return Album(
        id,
        item.optString("desc").ifBlank { target.platform.label + tr(" album", " 图集", " 圖集") }.take(90),
        photos,
    )
}

private fun readAlbum(target: VideoTarget, control: TransferControl): Album {
    val id = target.address.trimEnd('/').substringAfterLast('/')
    val dy = target.platform == Platform.DOUYIN
    val pages =
        if (dy)
            listOf(
                "https://www.iesdouyin.com/share/video/$id/",
                "https://www.iesdouyin.com/share/slides/$id/",
                "https://www.iesdouyin.com/share/note/$id/",
            )
        else
            listOf(
                    target.address.replace("/video/", "/photo/"),
                    target.address.replace("/photo/", "/video/"),
                )
                .distinct()
    var active: HttpURLConnection? = null
    for (page in pages) {
        try {
            return control.interruptible({ active?.disconnect() }) {
                val c = URL(page).openConnection() as HttpURLConnection
                active = c
                try {
                    c.instanceFollowRedirects = false
                    c.connectTimeout = 10000
                    c.readTimeout = 15000
                    c.setRequestProperty(
                        "User-Agent",
                        if (dy)
                            "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0.0.0 Mobile Safari/537.36"
                        else
                            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0.0.0 Safari/537.36",
                    )
                    check(c.responseCode == 200) { when (language) { Language.EN -> "Album request failed (HTTP ${c.responseCode})"; Language.HANT -> "圖集請求失敗（HTTP ${c.responseCode}）"; else -> "图集请求失败（HTTP ${c.responseCode}）" } }
                    val html =
                        c.inputStream.bufferedReader().use { r ->
                            val out = StringBuilder()
                            val buf = CharArray(8192)
                            while (true) {
                                val n = r.read(buf)
                                if (n < 0) break
                                check(out.length + n <= 8_000_000) { tr("Album page too large", "图集页面过大", "圖集頁面過大") }
                                out.append(buf, 0, n)
                            }
                            out.toString()
                        }
                    parseAlbum(html, target)
                } finally {
                    c.disconnect()
                }
            }
        } catch (e: Exception) {
            control.checkPoint()
            if (page == pages.last()) throw e
        }
    }
    error(tr("Album unavailable", "图集暂不可用", "圖集暫不可用"))
}

internal fun <T> routeMedia(
    target: VideoTarget?,
    control: TransferControl,
    album: (Album) -> T,
    video: () -> T,
): T {
    if (target == null || target.platform !in listOf(Platform.DOUYIN, Platform.TIKTOK))
        return video()
    if (!target.album) {
        try {
            return video()
        } catch (e: Exception) {
            if (e.message?.contains("Tualo photo album") != true) throw e
        }
    }
    return album(readAlbum(target, control))
}

internal fun photoExtension(bytes: ByteArray): String {
    val magic = String(bytes, Charsets.ISO_8859_1)
    return when {
        magic.startsWith("\u00ff\u00d8\u00ff") -> "jpg"
        magic.startsWith("\u0089PNG\r\n\u001a\n") -> "png"
        magic.startsWith("RIFF") && magic.startsWith("WEBP", 8) -> "webp"
        magic.startsWith("GIF87a") || magic.startsWith("GIF89a") -> "gif"
        magic.startsWith("ftypavif", 4) -> "avif"
        else -> error(tr("Image format unavailable", "图片格式不可用", "圖片格式不可用"))
    }
}

internal fun Album.download(
    dir: File,
    choice: String,
    control: TransferControl,
    progress: (String, Int) -> Unit,
    preview: (String) -> Unit,
    save: (Media) -> Unit,
    fetch: (URL, File, TransferControl, (Int) -> Unit) -> Unit = ::fetchFile,
) {
    val failed = mutableListOf<Int>()
    for (i in indices(choice)) {
        control.checkPoint()
        val name = "Album_${id}_${(i+1).toString().padStart(3,'0')}"
        val done = File(dir, "$name.saved")
        if (done.exists()) continue
        val photo = photos[i]
        val label = when (language) { Language.EN -> "Image ${i+1}/${photos.size}"; Language.HANT -> "第 ${i+1}/${photos.size} 張"; else -> "第 ${i+1}/${photos.size} 张" }
        var ready: File? = null
        for ((j, url) in photo.sources.withIndex()) {
            preview(url)
            progress(label, -1)
            val raw = File(dir, "$name-$j.tmp")
            try {
                fetch(URL(url), raw, control) { progress(label, it) }
                val bytes = ByteArray(12)
                raw.inputStream().use { java.io.DataInputStream(it).readFully(bytes) }
                val file = File(dir, "$name.${photoExtension(bytes)}")
                check(raw.renameTo(file))
                ready = file
                break
            } catch (e: Exception) {
                control.checkPoint()
            }
        }
        if (ready == null) {
            failed.add(i + 1)
            continue
        }
        save(
            Media(
                ready,
                title,
                listOf(label, photo.size).filter { it.isNotEmpty() }.joinToString(" · "),
            )
        )
        done.createNewFile()
        ready.delete()
    }
    check(failed.isEmpty()) {
        val ids = failed.joinToString(", ")
        tr("Retry missing images ($ids). Saved images will be skipped.", "第 ${ids} 张未保存，请重试。已保存的图片会跳过", "請重試未儲存的圖片（$ids），已儲存的圖片會略過。")
    }
}
