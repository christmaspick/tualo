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

fun formatFor(quality: String): String {
    val limit = quality.removeSuffix("P").toIntOrNull()?.let { "[height<=$it]" }.orEmpty()
    return "bestvideo$limit+bestaudio/best$limit"
}

data class QueueResult(val success: Int, val failed: List<String>, val skipped: List<String>)

fun queueResult(urls: List<String>, completed: Int, failed: List<String>): QueueResult {
    require(completed in failed.size..urls.size)
    return QueueResult(completed - failed.size, failed.toList(), urls.drop(completed))
}
