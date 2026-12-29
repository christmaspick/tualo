package com.example.xvideodownloader

import android.content.Context
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import java.io.File
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import org.json.JSONArray
import org.json.JSONObject

internal data class XLink(val id: String, val index: Int?, val kind: String) {
    companion object {
        private val pattern =
            Regex(
                """^/(?:(?:i/web|\w+)/status|statuses)/(\d{1,20})(?:/(photo|video)/([1-9]\d?))?/?$"""
            )

        fun parse(url: String): XLink? {
            if (detectPlatform(url) != Platform.X) return null
            val m = pattern.matchEntire(URI(url).path) ?: return null
            return XLink(m.groupValues[1], m.groupValues[3].toIntOrNull(), m.groupValues[2])
        }
    }
}

// X embed widget uses the nonzero digits of (Number(id) / 1e15 * PI).toString(36).
internal fun embedDigits(id: String): String {
    val value = id.toDouble() / 1e15 * Math.PI
    var integer = value.toLong()
    var fraction = value - integer
    var epsilon = Math.ulp(value) / 2
    val digits = mutableListOf<Int>()
    while (fraction > 0 && fraction >= epsilon) {
        epsilon *= 36
        fraction *= 36
        val digit = fraction.toInt()
        digits.add(digit)
        fraction -= digit
        if ((fraction > 0.5 || (fraction == 0.5 && digit % 2 == 1)) && fraction + epsilon > 1) {
            while (digits.lastOrNull() == 35) digits.removeAt(digits.lastIndex)
            if (digits.isEmpty()) integer++ else digits[digits.lastIndex]++
            break
        }
    }
    return (integer.toString(36) + digits.joinToString("") { it.toString(36) }).replace("0", "")
}

internal data class XSource(
    val url: URL,
    val extension: String,
    val height: Int = 0,
    val rate: Long = 0,
    val width: Int = 0,
)

internal data class XItem(
    val index: Int,
    val sources: List<XSource>,
    val animated: Boolean = false,
    val dimensions: String = "",
    val cover: String = "",
) {
    val video
        get() = animated || sources.first().extension == "mp4"

    fun choose(quality: String): XSource {
        sources
            .firstOrNull { it.extension == "gif" }
            ?.let {
                return it
            }
        val limit = if (animated) null else quality.removeSuffix("P").toIntOrNull()
        return sources
            .filter { !video || limit == null || it.height in 1..limit }
            .maxWithOrNull(
                compareBy<XSource> { it.width.toLong() * it.height }
                    .thenBy { it.height }
                    .thenBy { it.rate }
            ) ?: error("没有符合要求的画质，请选择最高画质后重试")
    }
}

internal data class XPost(val id: String, val items: List<XItem>, val provider: String = "X") {
    val heights
        get() =
            items
                .flatMap { it.sources }
                .map { it.height }
                .filter { limit ->
                    limit > 0 &&
                        items.all { item ->
                            !item.video ||
                                item.animated ||
                                item.sources.any { it.height in 1..limit }
                        }
                }
                .distinct()
                .sortedDescending()

    val summary
        get() =
            "$provider · 视频 ${items.count { it.kind=="视频" }} 个 · 图片 ${items.count { it.kind=="图片" }} 张 · 动图 ${items.count { it.kind=="动图" }} 个"

    fun download(
        context: Context,
        dir: File,
        quality: String,
        choices: String,
        control: TransferControl,
        report: (String, Int) -> Unit,
        save: (Media) -> Unit,
    ) {
        val selected = selection(choices, quality)
        selected.forEachIndexed { i, (item, source) ->
            control.checkPoint()
            val name = "X_${id}_${item.index}"
            val file = File(dir, "$name.${source.extension}")
            val marker = File(dir, "$name.saved")
            DownloadService.preview.postValue(item.previewUrl())
            val key = transferKey(source.url.toString(), item.kind)
            if (marker.isFile && marker.readText() == key) return@forEachIndexed
            val convert = item.animated && source.extension == "mp4"
            val label =
                when {
                    source.extension == "gif" -> "原始 GIF"
                    convert -> "GIF · ${source.resolution}（转换）"
                    item.video -> "视频 · ${source.resolution}"
                    else -> imageSizes[source.url.query?.substringAfter("name=")] ?: "原图"
                } + " ${i+1}/${selected.size}"
            report(label, -1)
            fetchFile(source.url, file, control) { report("$label · $it%", it) }
            if (source.extension == "gif") checkGif(file)
            val output =
                if (convert) {
                    report("正在按原分辨率转换 GIF", -1)
                    val gif = File(dir, "$name.gif")
                    encodeAnimation(context, control, gif, gifArgs(file.name, gif.name))
                    gif
                } else file
            save(Media(output, name, label))
            marker.writeText(key)
            file.delete()
            if (convert) output.delete()
        }
    }
}

private fun JSONArray.objects() = (0 until length()).mapNotNull { optJSONObject(it) }

private fun cdn(raw: String, host: String): URL? {
    val uri = runCatching { URI(raw) }.getOrNull() ?: return null
    if (uri.scheme != "https" || uri.rawAuthority != host || uri.fragment != null) return null
    return uri.toURL()
}

private fun photo(raw: String): XSource? {
    val url = cdn(raw, "pbs.twimg.com") ?: return null
    val match =
        Regex("""/media/([\w-]+)(?:\.(jpe?g|png|webp|gif))?""").matchEntire(url.path) ?: return null
    val ext =
        match.groupValues[2].ifEmpty {
            Regex("""(?:^|&)format=(jpe?g|png|webp|gif)(?:&|$)""")
                .find(url.query.orEmpty())
                ?.groupValues
                ?.get(1) ?: return null
        }
    if (ext == "gif") return XSource(url, ext)
    return XSource(
        URL("https://pbs.twimg.com/media/${match.groupValues[1]}?format=$ext&name=orig"),
        ext,
    )
}

private fun variant(data: JSONObject): XSource? {
    val url = cdn(data.optString("url", data.optString("src")), "video.twimg.com") ?: return null
    if (!url.path.endsWith(".mp4", true)) return null
    val dims = Regex("""/(\d+)x(\d+)/""").find(url.path)?.groupValues
    val width = dims?.get(1)?.toIntOrNull() ?: data.optInt("width").coerceAtLeast(0)
    val height = dims?.get(2)?.toIntOrNull() ?: data.optInt("height").coerceAtLeast(0)
    return XSource(url, "mp4", height, data.optLong("bitrate", data.optLong("bit_rate")), width)
}

internal fun parseX(link: XLink, data: JSONObject): XPost? {
    if (data.has("id_str") && data.optString("id_str") != link.id) return null
    val details = data.optJSONArray("mediaDetails")?.objects().orEmpty()
    val items = mutableListOf<XItem>()
    if (details.isEmpty()) {
        val photos = data.optJSONArray("photos")?.objects().orEmpty()
        if (data.has("video") || photos.isEmpty() || photos.size > 4) return null
        photos.forEachIndexed { i, obj ->
            items.add(XItem(i + 1, listOf(photo(obj.optString("url")) ?: return null)))
        }
    } else {
        if (details.size > 4) return null
        details.forEachIndexed { i, obj ->
            if (link.index != null && link.index != i + 1) return@forEachIndexed
            val sources =
                when (obj.optString("type")) {
                    "photo" -> listOf(photo(obj.optString("media_url_https")) ?: return null)
                    "video",
                    "animated_gif" ->
                        obj.optJSONObject("video_info")
                            ?.optJSONArray("variants")
                            ?.objects()
                            ?.mapNotNull { v ->
                                if (obj.optString("type") == "animated_gif")
                                    photo(v.optString("url"))?.takeIf { it.extension == "gif" }
                                        ?: variant(v)
                                else variant(v)
                            }
                            .orEmpty()
                    else -> return null
                }
            if (sources.isEmpty()) return null
            val info = obj.optJSONObject("original_info")
            val w = info?.optInt("width") ?: 0
            val h = info?.optInt("height") ?: 0
            items.add(
                XItem(
                    i + 1,
                    sources,
                    obj.optString("type") == "animated_gif" ||
                        sources.any { it.url.path.startsWith("/tweet_video/") },
                    if (w > 0 && h > 0) "$w × $h" else "",
                    obj.optString("media_url_https"),
                )
            )
        }
    }
    val chosen = items.filter { link.index == null || it.index == link.index }
    if (
        chosen.isEmpty() ||
            (link.kind.isNotEmpty() &&
                !chosen.first().animated &&
                chosen.first().video != (link.kind == "video"))
    )
        return null
    return XPost(link.id, chosen)
}

// Only load the packaged extractor from app-private storage.
@Synchronized
private fun installExtractor(context: Context): File {
    val root = File(context.filesDir, "x-plugins-${BuildConfig.VERSION_CODE}")
    val plugin = File(root, "media/yt_dlp_plugins/extractor/tualo_x.py")
    val source = context.assets.open("tualo_x.py").use { it.readBytes() }
    if (!plugin.isFile || !source.contentEquals(plugin.readBytes())) {
        plugin.parentFile!!.mkdirs()
        val tmp = File(root, "extractor.tmp")
        tmp.writeBytes(source)
        check(tmp.renameTo(plugin))
    }
    return root
}

private val recent = PostCache()

internal fun Context.lookupX(
    url: String,
    control: TransferControl = TransferControl(),
    download: Boolean = false,
): XPost? {
    val link = XLink.parse(url) ?: return null
    val request =
        PublicRequest(
            link,
            platformPrefs.getBoolean("publicX", PUBLIC_CHANNEL_DEFAULT),
            platformPrefs.getBoolean("publicVX", PUBLIC_CHANNEL_DEFAULT),
            includeSensitive,
        )
    if (download)
        recent.take(request, android.os.SystemClock.elapsedRealtime())?.let {
            return it
        }
    val issues = mutableListOf<String>()
    val postFromPublic =
        resolvePublic(
            request,
            { source ->
                readMetadata(URL("https://${source.host}/i/status/${link.id}"), control) { code ->
                    issues.add("${source.label} HTTP $code")
                }
            },
            { source, reason -> issues.add("${source.label} $reason") },
        )
    if (postFromPublic != null) {
        if (!download) recent.put(request, postFromPublic, android.os.SystemClock.elapsedRealtime())
        return postFromPublic
    }
    if (issues.isNotEmpty()) ErrorLog.add(this, "X · 公开解析", issues.joinToString("，"))
    control.checkPoint()
    XAccount.lookup(this, link, control)?.let {
        return it
    }
    val engine = YoutubeDL.getInstance()
    val process = "x-media-" + java.util.UUID.randomUUID()
    val post =
        control.interruptible({ engine.destroyProcessById(process) }) {
            try {
                engine.init(applicationContext)
                val request =
                    YoutubeDLRequest("https://x.com/i/status/${link.id}").apply {
                        addOption(
                            "--plugin-dirs",
                            installExtractor(applicationContext).absolutePath,
                        )
                        addOption("--use-extractors", "TualoMedia")
                        addOption("--no-warnings")
                        addOption("--socket-timeout", "10")
                        addOption("--retries", "0")
                        addOption("--ignore-no-formats-error")
                        addOption("--print", "%(tualo_media)j")
                    }
                val data = JSONObject(engine.execute(request, process).out.trim())
                checkLabel(data.optBoolean("possibly_sensitive"), includeSensitive)
                parseX(link, data)
            } catch (e: Exception) {
                // Do not retry an explicit authentication or rate-limit refusal.
                if (
                    Regex(
                            "(?i)带有敏感内容标记|NSFW|authentication|login required|protected tweet|HTTP Error 429"
                        )
                        .containsMatchIn(e.message.orEmpty())
                )
                    throw e
                null
            }
        }
    if (post != null) return post
    val endpoint =
        URL(
            "https://cdn.syndication.twimg.com/tweet-result?id=${link.id}&lang=en&token=${embedDigits(link.id)}"
        )
    val json =
        try {
            readMetadata(endpoint, control) {}
        } catch (_: java.io.IOException) {
            null
        } catch (_: org.json.JSONException) {
            null
        } ?: return null
    checkLabel(json.optBoolean("possibly_sensitive"), includeSensitive)
    return parseX(link, json)
}

private fun readMetadata(
    address: URL,
    control: TransferControl,
    httpError: (Int) -> Unit,
): JSONObject? {
    var active: HttpURLConnection? = null
    return control.interruptible({ active?.disconnect() }) {
        try {
            val c = address.openConnection() as HttpURLConnection
            active = c
            c.connectTimeout = 6000
            c.readTimeout = 8000
            c.instanceFollowRedirects = false
            c.setRequestProperty("Accept", "application/json")
            c.setRequestProperty("User-Agent", "tualo/${BuildConfig.VERSION_NAME} Android")
            if (c.responseCode != 200) {
                httpError(c.responseCode)
                return@interruptible null
            }
            val json =
                c.inputStream.bufferedReader().use { reader ->
                    val buf = CharArray(8192)
                    val result = StringBuilder()
                    while (true) {
                        val n = reader.read(buf)
                        if (n < 0) break
                        if (result.length + n > 1_048_576) return@interruptible null
                        result.append(buf, 0, n)
                    }
                    JSONObject(result.toString())
                }
            json
        } finally {
            active?.disconnect()
        }
    }
}
