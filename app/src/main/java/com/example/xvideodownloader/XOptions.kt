package com.example.xvideodownloader

import java.net.URL
import org.json.JSONArray
import org.json.JSONObject

internal val imageSizes get() =
    linkedMapOf(
        "orig" to tr("Original", "原图", "原圖"),
        "large" to tr("Large · up to 2048 px", "大图 · 最长边上限 2048 px", "大圖 · 最長邊上限 2048 px"),
        "medium" to tr("Medium · up to 1200 px", "中图 · 最长边上限 1200 px", "中圖 · 最長邊上限 1200 px"),
        "small" to tr("Small · up to 680 px", "小图 · 最长边上限 680 px", "小圖 · 最長邊上限 680 px"),
    )

internal val XSource.resolution: String
    get() = if (width > 0 && height > 0) "$width × $height" else tr("Source quality", "源画质", "源畫質")

internal val XItem.kind
    get() =
        when {
            animated || sources.first().extension == "gif" -> "动图"
            video -> "视频"
            else -> "图片"
        }

internal val XItem.displayKind: String
    get() = when (kind) {
        "视频" -> tr("Video", "视频", "影片")
        "图片" -> tr("Image", "图片", "圖片")
        else -> tr("Animation", "动图", "動圖")
    }

internal fun XItem.menu(): Map<String, String> {
    val map = linkedMapOf<String, String>()
    if (!video) {
        map["orig"] = tr("Original", "原图", "原圖") + if (dimensions.isEmpty()) "" else " · $dimensions"
        if (sources.first().extension != "gif") map.putAll(imageSizes.filterKeys { it != "orig" })
    } else {
        map["auto"] = if (animated) tr("Best quality · GIF", "最高画质 · GIF", "最高畫質 · GIF") else tr("Follow quality setting (best by default)", "跟随画质设置（默认最高）", "跟隨畫質設定（預設最高）")
        sources
            .filter { it.extension == "mp4" }
            .sortedWith(compareByDescending<XSource> { it.height }.thenByDescending { it.rate })
            .forEach { map.putIfAbsent("v:${it.resolution}", it.resolution) }
        if (sources.any { it.extension == "gif" }) map["auto"] = tr("Original GIF", "原始 GIF", "原始 GIF")
    }
    map["skip"] = tr("Skip this item", "不下载此项", "不下載此項")
    return map
}

internal fun XItem.select(key: String, quality: String): XSource {
    val source = sources.first()
    if (key == "auto" || key.isBlank()) return choose(quality)
    if (!video && key in imageSizes && (source.extension != "gif" || key == "orig"))
        return source.copy(url = URL(source.url.toString().replace("name=orig", "name=$key")))
    return sources
        .filter { it.extension == "mp4" && "v:${it.resolution}" == key }
        .maxByOrNull { it.rate } ?: error(tr("Resolution unavailable. Analyze again.", "已选分辨率不可用，请重新解析", "已選解析度不可用，請重新解析"))
}

internal fun XPost.selection(raw: String, quality: String): List<Pair<XItem, XSource>> {
    val choices = if (raw.isBlank()) JSONObject() else JSONObject(raw)
    if (choices.length() > 0)
        check(choices.keys().asSequence().toSet() == items.map { it.index.toString() }.toSet()) {
            tr("Media list changed. Analyze again.", "媒体列表已变化，请重新解析", "媒體列表已變化，請重新解析")
        }
    return items
        .mapNotNull { item ->
            val key = choices.optString(item.index.toString(), "auto")
            if (key == "skip") null else item to item.select(key, quality)
        }
        .also { check(it.isNotEmpty()) { tr("Select at least one item", "请至少选择一项媒体", "請至少選擇一項媒體") } }
}

internal fun publicPost(link: XLink, root: JSONObject, include: Boolean): XPost? {
    val tweet = root.optJSONObject("tweet") ?: return null
    if (tweet.optString("id") != link.id) return null
    checkLabel(tweet.optBoolean("possibly_sensitive"), include)
    val all = tweet.optJSONObject("media")?.optJSONArray("all") ?: return null
    if (all.length() !in 1..4) return null
    val details = JSONArray()
    for (i in 0 until all.length()) {
        val obj = all.optJSONObject(i) ?: return null
        val kind =
            when (obj.optString("type")) {
                "gif",
                "animated_gif" -> "animated_gif"
                "video" -> "video"
                "photo" -> "photo"
                else -> return null
            }
        val item = JSONObject().put("type", kind).put("original_info", obj)
        item.put("media_url_https", obj.optString("thumbnail_url"))
        if (kind == "photo") item.put("media_url_https", obj.optString("url"))
        else {
            val formats = obj.optJSONArray("formats") ?: JSONArray()
            val variants = JSONArray()
            for (j in 0 until formats.length()) variants.put(formats.opt(j))
            variants.put(JSONObject().put("url", obj.optString("url")))
            item.put("video_info", JSONObject().put("variants", variants))
        }
        details.put(item)
    }
    return parseX(link, JSONObject().put("mediaDetails", details))
}
