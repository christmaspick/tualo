package com.example.xvideodownloader

import java.net.URI

enum class Platform(val label: String) {
    X("X"),
    BILIBILI("Bilibili"),
    PIXIV("Pixiv"),
    DOUYIN("抖音"),
    TIKTOK("TikTok"),
    REDDIT("Reddit"),
    BLUESKY("Bluesky"),
    INVALID("未知平台"),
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
    require(list.isNotEmpty()) { "请粘贴作品的 HTTPS 链接" }
    require(list.size <= 100 && list.sumOf { it.length } <= 100000) { "请分批提交，每批最多 100 条链接" }
    list.forEachIndexed { i, url ->
        require(detectPlatform(url) != Platform.INVALID) {
            "第 ${i+1} 条链接无效，请使用 ${PLATFORMS} 的 HTTPS 作品链接"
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
        text.contains("HTTP Error 567", true) -> "视频线路暂不可用，请稍后重试或选择较低画质"
        text.contains("Clean playback unavailable", true) -> "平台未提供可用的无水印播放源"
        text.contains("Douyin share page unavailable", true) -> "抖音未返回公开作品，请检查分享链接或稍后重试"
        text.contains("[reddit", true) &&
            Regex("(?i)403|login|cookies|blocked").containsMatchIn(text) ->
            "Reddit 暂未开放该帖子，可尝试公开的 v.redd.it 视频链接"
        text.contains("TikTok", true) && text.contains("webpage video data", true) ->
            "TikTok 暂未返回视频数据，请确认作品公开，并稍后重试完整链接"
        text.contains("No video could be found in this post", true) ||
            text.contains("Reddit video unavailable", true) -> "这条帖子未提供可下载的公开视频"
        text.isEmpty() -> "请检查链接和网络后重试"
        Regex(
                "(?i)NSFW|NsfwLoggedOut|age.?restrict|age.?verif|sensitive (content|media)|adult content"
            )
            .containsMatchIn(text) -> "平台要求登录或年龄验证，请在「设置 → 内容」授权并确认账号权限"
        text.contains("No video could be found in this tweet", true) ||
            text.contains("is not a video", true) -> "X 未返回可下载的公开媒体，请核对帖子链接及可见性"
        Regex("(?i)HTTP(?: Error)? 429|too many requests").containsMatchIn(text) ->
            "平台请求过于频繁，请稍后重试或调大批量间隔"
        Regex("(?i)geo.?restricted|not available in your (country|region)|地区限制")
            .containsMatchIn(text) -> "平台未在当前地区提供此作品"
        Regex("(?i)HTTP(?: Error)? 40[13]|sign.?in|log.?in|cookies|premium|members.only|会员|登录")
            .containsMatchIn(text) -> "平台拒绝访问或需要授权，请在「设置 → 内容」确认访问权限"
        text.contains("Requested format is not available", true) -> "没有符合要求的画质，请选择最高画质后重试"
        else -> text.take(180)
    }
}

internal fun clipboardLinks(raw: String): List<String> {
    require(raw.isNotBlank()) { "剪贴板为空，请先复制作品链接" }
    val supported =
        sharedUrls(raw)
            .filter { detectPlatform(it) != Platform.INVALID }
            .distinct()
            .take(101)
            .toList()
    require(supported.isNotEmpty()) { "剪贴板中没有支持的作品链接" }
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
                "B站主线路 · ${downloadError(first.message).take(85)}\n备用线路 · ${downloadError(second.message).take(75)}",
                second,
            )
        }
    }
}
