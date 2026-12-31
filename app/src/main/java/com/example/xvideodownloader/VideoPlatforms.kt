package com.example.xvideodownloader

import android.content.Context
import com.yausername.youtubedl_android.YoutubeDLRequest
import java.io.File
import java.net.HttpURLConnection
import java.net.URI

internal const val PLATFORMS = "X、B站、Pixiv、抖音、TikTok、Reddit、Bluesky"

internal data class VideoTarget(
    val platform: Platform,
    val address: String,
    val extractor: String?,
    val short: Boolean = false,
    val album: Boolean = false,
)

private val biliPath =
    Regex("""(?i)/(?:zh-(?:hant|hans|tw|cn|hk)/)?video/(BV[a-z0-9]{10}|av[0-9]+)/?""")
private val biliPart = Regex("""(?:^|&)p=([1-9][0-9]{0,5})(?:&|$)""")
private val dyPath = Regex("""/(?:share/)?(?:video|note|slides)/([0-9]+)/?""")
private val dyModal = Regex("""(?:^|&)modal_id=([0-9]+)(?:&|$)""")
private val tkPath = Regex("""/(?:@[\w.-]+/(?:video|photo)|embed)/[0-9]+/?""")
private val redditPath =
    Regex("""/(?:((?:r|user)/[A-Za-z0-9_-]+)/)?comments/([a-zA-Z0-9]+)(?:/.*)?""")
private val blueskyPath =
    Regex("""/profile/(?:[A-Za-z0-9.-]+|did:(?:plc|web):[A-Za-z0-9.:-]+)/post/[a-zA-Z0-9]+/?""")
private val shortCode = Regex("""/[A-Za-z0-9_-]+/?""")

internal fun videoTarget(uri: URI): VideoTarget? {
    if (!uri.scheme.equals("https", true) || uri.userInfo != null || uri.port !in listOf(-1, 443))
        return null
    val host = uri.host?.lowercase() ?: return null
    val path = uri.rawPath ?: return null
    fun redirect(platform: Platform) = VideoTarget(platform, uri.toASCIIString(), null, true)
    return when (host) {
        "b23.tv" -> if (shortCode.matches(path)) redirect(Platform.BILIBILI) else null
        "www.bilibili.com",
        "m.bilibili.com",
        "bilibili.com" -> {
            val id = biliPath.matchEntire(path)?.groupValues?.get(1)
            val part = biliPart.find(uri.rawQuery.orEmpty())?.groupValues?.get(1)
            val suffix = if (part == null || part == "1") "" else "?p=$part"
            val address =
                if (id != null) "https://www.bilibili.com/video/$id/$suffix"
                else uri.toASCIIString()
            VideoTarget(Platform.BILIBILI, address, null)
        }
        "v.douyin.com" -> if (shortCode.matches(path)) redirect(Platform.DOUYIN) else null
        "douyin.com",
        "www.douyin.com",
        "iesdouyin.com",
        "www.iesdouyin.com" -> {
            val id =
                dyPath.matchEntire(path)?.groupValues?.get(1)
                    ?: dyModal.find(uri.rawQuery.orEmpty())?.groupValues?.get(1)
                    ?: return null
            val album = path.contains("/note/") || path.contains("/slides/")
            val kind = if (album) "note" else "video"
            VideoTarget(
                Platform.DOUYIN,
                "https://www.douyin.com/$kind/$id",
                "TualoDouyin",
                album = album,
            )
        }
        "vm.tiktok.com",
        "vt.tiktok.com" -> if (shortCode.matches(path)) redirect(Platform.TIKTOK) else null
        "tiktok.com",
        "www.tiktok.com",
        "m.tiktok.com" -> {
            when {
                path.startsWith("/t/") && shortCode.matches(path.removePrefix("/t")) ->
                    redirect(Platform.TIKTOK)
                tkPath.matches(path) ->
                    VideoTarget(
                        Platform.TIKTOK,
                        "https://www.tiktok.com$path",
                        "TualoTikTok",
                        album = path.contains("/photo/"),
                    )
                else -> null
            }
        }
        "reddit.com",
        "www.reddit.com",
        "old.reddit.com",
        "m.reddit.com",
        "np.reddit.com" -> {
            if (Regex("""/(?:r/[A-Za-z0-9_-]+/)?s/[a-zA-Z0-9]+/?""").matches(path))
                return redirect(Platform.REDDIT)
            val m = redditPath.matchEntire(path) ?: return null
            val prefix = m.groupValues[1].let { if (it.isEmpty()) "" else "/$it" }
            VideoTarget(
                Platform.REDDIT,
                "https://www.reddit.com$prefix/comments/${m.groupValues[2]}/",
                "Reddit",
            )
        }
        "redd.it" ->
            if (shortCode.matches(path))
                VideoTarget(
                    Platform.REDDIT,
                    "https://www.reddit.com/comments/${path.trim('/')}/",
                    "Reddit",
                )
            else null
        "v.redd.it" -> {
            val id =
                Regex(
                        """/([A-Za-z0-9]+)(?:/(?:DASHPlaylist\.mpd|HLSPlaylist\.m3u8|DASH_\d+\.mp4)?)?"""
                    )
                    .matchEntire(path)
                    ?.groupValues
                    ?.get(1) ?: return null
            VideoTarget(Platform.REDDIT, "https://v.redd.it/$id", "TualoReddit")
        }
        "bsky.app",
        "www.bsky.app" ->
            if (blueskyPath.matches(uri.path))
                VideoTarget(Platform.BLUESKY, "https://bsky.app${uri.path.trimEnd('/')}", "Bluesky")
            else null
        else -> null
    }
}

internal fun expandVideo(target: VideoTarget, location: (URI) -> String?): VideoTarget {
    var current = target
    repeat(5) {
        if (!current.short) return current
        val uri = URI(current.address)
        val next = location(uri)?.let { uri.resolve(it) }?.let(::videoTarget)
        check(next != null && next.platform == target.platform && next != current) {
            tr("Cannot expand short link. Paste the full link.", "短链接无法展开，请粘贴原作品的完整链接", "短連結無法展開，請貼上原作品的完整連結")
        }
        current = next
    }
    check(!current.short) { tr("Too many redirects. Paste the full link.", "短链接跳转次数过多，请粘贴完整链接", "短連結跳轉次數過多，請貼上完整連結") }
    return current
}

@Synchronized
internal fun pluginFolder(context: Context, asset: String): File {
    val root =
        File(context.filesDir, "plugins-${BuildConfig.VERSION_CODE}-${asset.substringBefore('.')}")
    val plugin = File(root, "media/yt_dlp_plugins/extractor/$asset")
    val source = context.assets.open(asset).use { it.readBytes() }
    if (!plugin.isFile || !source.contentEquals(plugin.readBytes())) {
        plugin.parentFile!!.mkdirs()
        val tmp = File(root, "extractor.tmp")
        tmp.writeBytes(source)
        check(tmp.renameTo(plugin))
    }
    return root
}

internal fun resolveTarget(
    url: String,
    control: TransferControl = TransferControl(),
): VideoTarget? {
    val target = videoTarget(URI(url)) ?: return null
    val resolved =
        expandVideo(target) { uri ->
            var active: HttpURLConnection? = null
            control.interruptible({ active?.disconnect() }) {
                val c = uri.toURL().openConnection() as HttpURLConnection
                active = c
                try {
                    c.instanceFollowRedirects = false
                    c.connectTimeout = 8000
                    c.readTimeout = 10000
                    c.setRequestProperty(
                        "User-Agent",
                        "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 Chrome/130.0 Mobile Safari/537.36",
                    )
                    if (c.responseCode in 300..399) c.getHeaderField("Location") else null
                } finally {
                    c.disconnect()
                }
            }
        }
    return resolved
}

internal fun Context.videoRequest(
    url: String,
    resolved: VideoTarget? = resolveTarget(url),
): YoutubeDLRequest {
    if (resolved == null || resolved.platform == Platform.BILIBILI)
        return YoutubeDLRequest(resolved?.address ?: url).apply {
            if (detectPlatform(url) == Platform.BILIBILI) {
                addOption(
                    "--plugin-dirs",
                    pluginFolder(applicationContext, "tualo_bili.py").absolutePath,
                )
                addOption("--socket-timeout", "20")
                addOption("--playlist-end", "1")
                addOption("-S", "res,vcodec:h264,acodec:aac")
            }
        }
    return YoutubeDLRequest(resolved.address).apply {
        val extractor = requireNotNull(resolved.extractor)
        if (extractor.startsWith("Tualo"))
            addOption(
                "--plugin-dirs",
                pluginFolder(applicationContext, "tualo_video.py").absolutePath,
            )
        addOption("--use-extractors", extractor)
        addOption("--playlist-end", "1")
        addOption("--socket-timeout", "20")
    }
}

internal fun videoDetails(raw: String): org.json.JSONObject {
    val data = org.json.JSONObject(raw)
    val entry = data.optJSONArray("entries")?.optJSONObject(0) ?: data
    check((entry.optJSONArray("formats")?.length() ?: 0) > 0) { tr("No downloadable video", "该帖子没有可供下载的视频", "該帖子沒有可供下載的影片") }
    return entry
}

internal fun videoSize(file: File): String? =
    runCatching {
            val reader = android.media.MediaMetadataRetriever()
            try {
                reader.setDataSource(file.absolutePath)
                val w =
                    reader
                        .extractMetadata(
                            android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH
                        )
                        ?.toIntOrNull() ?: return null
                val h =
                    reader
                        .extractMetadata(
                            android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT
                        )
                        ?.toIntOrNull() ?: return null
                val angle =
                    reader.extractMetadata(
                        android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION
                    )
                if (angle == "90" || angle == "270") "$h × $w" else "$w × $h"
            } finally {
                reader.release()
            }
        }
        .getOrNull()
