package com.example.xvideodownloader

import java.net.URI

enum class Platform(val label: String) {
    X("X"),
    BILIBILI("Bilibili"),
    PIXIV("Pixiv"),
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
                else -> Platform.INVALID
            }
        }
        .getOrDefault(Platform.INVALID)

val artId = Regex("""^/(?:[a-z]{2}/)?artworks/(\d+)/?$""")

fun links(raw: String): List<String> {
    val list =
        Regex("""https?://[^\s,;，；。！？【】《》<>"）]+""", RegexOption.IGNORE_CASE)
            .findAll(raw)
            .map { it.value.trimEnd('.', ')', ']') }
            .distinct()
            .toList()
    require(list.isNotEmpty()) { "请粘贴作品的 HTTPS 链接" }
    require(list.size <= 100 && list.sumOf { it.length } <= 100000) { "请分批提交，每批最多 100 条链接" }
    list.forEachIndexed { i, url ->
        require(detectPlatform(url) != Platform.INVALID) {
            "第 ${i+1} 条链接无效，请使用 X、B站或 Pixiv 作品的 HTTPS 链接"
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
    val text = message.orEmpty().trim()
    return when {
        text.isEmpty() -> "请检查链接和网络后重试"
        Regex(
                "(?i)NSFW|NsfwLoggedOut|age.?restrict|age.?verif|sensitive (content|media)|adult content"
            )
            .containsMatchIn(text) -> "平台要求登录或年龄验证，请在「平台与内容」授权并确认账号权限"
        text.contains("No video could be found in this tweet", true) ||
            text.contains("is not a video", true) -> "X 未返回可下载的公开媒体，请核对帖子链接及可见性"
        Regex("(?i)HTTP(?: Error)? 429|too many requests").containsMatchIn(text) ->
            "平台请求过于频繁，请稍后重试或调大批量间隔"
        Regex("(?i)geo.?restricted|not available in your (country|region)|地区限制")
            .containsMatchIn(text) -> "平台未在当前地区提供此作品"
        Regex("(?i)HTTP(?: Error)? 40[13]|sign.?in|log.?in|cookies|premium|members.only|会员|登录")
            .containsMatchIn(text) -> "平台拒绝访问或需要授权，请在「平台与内容」确认访问权限"
        text.contains("Requested format is not available", true) -> "没有符合要求的画质，请选择最高画质后重试"
        else -> text.takeLast(180)
    }
}
