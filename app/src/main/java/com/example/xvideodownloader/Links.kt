package com.example.xvideodownloader

import java.net.URI

enum class Platform(private val title: String) {
    X("X"),
    BILIBILI("Bilibili"),
    PIXIV("Pixiv"),
    DOUYIN("抖音"),
    TIKTOK("TikTok"),
    REDDIT("Reddit"),
    BLUESKY("Bluesky"),
    INVALID("未知平台");
    val label: String get() = when(this) {
        DOUYIN -> tr("Douyin", title, title)
        INVALID -> tr("Unknown platform", title, "未知平台")
        else -> title
    }
}

fun detectPlatform(url: String): Platform =
    runCatching {
            val uri = URI(url)
            require(
                uri.scheme.equals("https", true) &&
                    uri.userInfo == null &&
                    uri.port in listOf(-1, 443)
            )
            when (uri.host?.lowercase()) {
                "x.com",
                "www.x.com",
                "twitter.com",
                "www.twitter.com",
                "mobile.twitter.com" -> Platform.X
                "bilibili.com",
                "www.bilibili.com",
                "m.bilibili.com",
                "b23.tv",
                "www.b23.tv",
                "space.bilibili.com" -> Platform.BILIBILI
                "pixiv.net",
                "www.pixiv.net",
                "m.pixiv.net" ->
                    if (artId.containsMatchIn(uri.path)) Platform.PIXIV else Platform.INVALID
                else -> videoTarget(uri)?.platform ?: Platform.INVALID
            }
        }
        .getOrDefault(Platform.INVALID)

val artId = Regex("""^/(?:[a-z]{2}/)?artworks/(\d+)/?$""")

private val webLinks = Regex("""https?://[^\s,;，；。！？【】《》<>"）]+""", RegexOption.IGNORE_CASE)

internal fun sharedUrls(raw: CharSequence) =
    webLinks.findAll(raw).map { it.value.trimEnd('.', ')', ']') }

fun links(raw: String): List<String> {
    val list = sharedUrls(raw).distinct().toList()
    require(list.isNotEmpty()) { tr("Paste an HTTPS post link", "请粘贴作品的 HTTPS 链接", "請貼上作品的 HTTPS 連結") }
    require(list.size <= 100 && list.sumOf { it.length } <= 100000) { tr("Split the batch into groups of at most 100 links", "请分批提交，每批最多 100 条链接", "請分批提交，每批最多 100 條連結") }
    list.forEachIndexed { i, url ->
        require(detectPlatform(url) != Platform.INVALID) {
            when (language) { Language.EN -> "Invalid link ${i+1}. Use HTTPS links from X, Bilibili, Pixiv, Douyin, TikTok, Reddit or Bluesky."; Language.HANT -> "第 ${i+1} 條連結無效，請使用 ${PLATFORMS} 的 HTTPS 作品連結"; else -> "第 ${i+1} 条链接无效，请使用 ${PLATFORMS} 的 HTTPS 作品链接" }
        }
    }
    return list
}

internal const val BEST_QUALITY = "最高画质"

fun formatFor(quality: String): String {
    val limit = quality.removeSuffix("P").toIntOrNull()?.let { "[height<=$it]" }.orEmpty()
    return "bestvideo$limit+bestaudio/best$limit"
}

data class QueueResult(val success: Int, val failed: List<String>, val skipped: List<String>)

fun queueResult(urls: List<String>, completed: Int, failed: List<String>): QueueResult {
    require(completed in failed.size..urls.size)
    return QueueResult(completed - failed.size, failed.toList(), urls.drop(completed))
}

fun downloadError(message: String?): String {
    val text = errorDetail(message)
    return when {
        text.contains("HTTP Error 567", true) -> tr("Stream unavailable. Retry later or select a lower quality.", "视频线路暂不可用，请稍后重试或选择较低画质", "影片線路暫不可用，請稍後重試或選擇較低畫質")
        text.contains("Clean playback unavailable", true) -> tr("No watermark-free stream available", "平台未提供可用的无水印播放源", "平臺未提供可用的無水印播放源")
        text.contains("Douyin share page unavailable", true) -> tr("No public Douyin post. Check the link or retry later.", "抖音未返回公开作品，请检查分享链接或稍后重试", "抖音未返回公開作品，請檢查分享連結或稍後重試")
        text.contains("[reddit", true) &&
            Regex("(?i)403|login|cookies|blocked").containsMatchIn(text) ->
            tr("Reddit post unavailable. Try a public v.redd.it link.", "Reddit 暂未开放该帖子，可尝试公开的 v.redd.it 视频链接", "Reddit 暫未開放該帖子，可嘗試公開的 v.redd.it 影片連結")
        text.contains("TikTok", true) && text.contains("webpage video data", true) ->
            tr("Check that the TikTok post is public, then retry with the full link.", "TikTok 暂未返回视频数据，请确认作品公开，并稍后重试完整链接", "TikTok 暫未返回影片資料，請確認作品公開，並稍後重試完整連結")
        text.contains("No video could be found in this post", true) ||
            text.contains("Reddit video unavailable", true) -> tr("No downloadable public video on this post", "这条帖子未提供可下载的公开视频", "這條帖子未提供可下載的公開影片")
        text.isEmpty() -> tr("Check your link and connection", "请检查链接和网络后重试", "請檢查連結和網路後重試")
        Regex(
                "(?i)NSFW|NsfwLoggedOut|age.?restrict|age.?verif|sensitive (content|media)|adult content"
            )
            .containsMatchIn(text) -> tr("Sign-in or age verification required. Check Settings → Content.", "平台要求登录或年龄验证，请在「设置 → 内容」授权并确认账号权限", "平臺要求登入或年齡驗證，請在「設定 → 內容」授權並確認賬號許可權")
        text.contains("No video could be found in this tweet", true) ||
            text.contains("is not a video", true) -> tr("No public X media. Check the post link and visibility.", "X 未返回可下载的公开媒体，请核对帖子链接及可见性", "X 未返回可下載的公開媒體，請核對帖子連結及可見性")
        Regex("(?i)HTTP(?: Error)? 429|too many requests").containsMatchIn(text) ->
            tr("Rate limit reached. Retry later or increase the batch interval.", "平台请求过于频繁，请稍后重试或调大批量间隔", "平臺請求過於頻繁，請稍後重試或調大批次間隔")
        Regex("(?i)geo.?restricted|not available in your (country|region)|地区限制")
            .containsMatchIn(text) -> tr("Unavailable in your region", "平台未在当前地区提供此作品", "平臺未在當前地區提供此作品")
        Regex("(?i)HTTP(?: Error)? 40[13]|sign.?in|log.?in|cookies|premium|members.only|会员|登录")
            .containsMatchIn(text) -> tr("Access denied. Check permissions under Settings → Content.", "平台拒绝访问或需要授权，请在「设置 → 内容」确认访问权限", "平臺拒絕訪問或需要授權，請在「設定 → 內容」確認訪問許可權")
        text.contains("Requested format is not available", true) -> tr("Quality unavailable. Retry with Best quality.", "没有符合要求的画质，请选择最高画质后重试", "沒有符合要求的畫質，請選擇最高畫質後重試")
        else -> text.take(180)
    }
}

internal fun clipboardLinks(raw: String): List<String> {
    require(raw.isNotBlank()) { tr("Clipboard empty. Copy a link first.", "剪贴板为空，请先复制作品链接", "剪貼簿為空，請先複製作品連結") }
    val supported =
        sharedUrls(raw)
            .filter { detectPlatform(it) != Platform.INVALID }
            .distinct()
            .take(101)
            .toList()
    require(supported.isNotEmpty()) { tr("No supported links on the clipboard", "剪贴板中没有支持的作品链接", "剪貼簿中沒有支援的作品連結") }
    return links(supported.joinToString("\n"))
}

internal fun isCompletedVideo(name: String): Boolean {
    val stem = name.substringBeforeLast('.')
    return name.substringAfterLast('.').lowercase() in listOf("mp4", "webm", "mkv", "m4v") &&
        !stem.endsWith(".temp") &&
        !Regex("""\.f[0-9]+(?:-cdn[0-9]+)?(?:-[0-9]+)?$""").containsMatchIn(stem)
}

internal fun errorDetail(message: String?): String {
    val raw = message.orEmpty().trim()
    val reason = raw.substringAfterLast("ERROR:").trim().ifBlank { raw }
    return reason
        .substringBefore("please report this issue", reason)
        .trimEnd(' ', ',', ';')
        .ifBlank { reason }
}

internal fun biliQuality(quality: String): Int {
    val height = quality.removeSuffix("P").toIntOrNull() ?: return 80
    return when {
        height >= 1080 -> 80
        height >= 720 -> 64
        height >= 480 -> 32
        else -> 16
    }
}

internal fun <T> withBiliFallback(
    url: String,
    control: TransferControl,
    attempt: (Boolean) -> T,
): T {
    try {
        return attempt(false)
    } catch (first: Exception) {
        if (detectPlatform(url) != Platform.BILIBILI) throw first
        control.checkPoint()
        try {
            return attempt(true)
        } catch (second: Exception) {
            control.checkPoint()
            throw IllegalStateException(
                when (language) { Language.EN -> "Bilibili · ${downloadError(first.message).take(85)}\nFallback · ${downloadError(second.message).take(75)}"; Language.HANT -> "B站主線路 · ${downloadError(first.message).take(85)}\n備用線路 · ${downloadError(second.message).take(75)}"; else -> "B站主线路 · ${downloadError(first.message).take(85)}\n备用线路 · ${downloadError(second.message).take(75)}" },
                second,
            )
        }
    }
}
