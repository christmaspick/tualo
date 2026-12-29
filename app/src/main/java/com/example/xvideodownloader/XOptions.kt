package com.example.xvideodownloader

import java.net.URL
import org.json.JSONArray
import org.json.JSONObject

internal val imageSizes =
    linkedMapOf(
        "orig" to "原图",
        "large" to "大图 · 最长边上限 2048 px",
        "medium" to "中图 · 最长边上限 1200 px",
        "small" to "小图 · 最长边上限 680 px",
    )

internal val XSource.resolution: String
    get() =
        Regex("""/(\d+)x(\d+)/""").find(url.path)?.let {
            "${it.groupValues[1]} × ${it.groupValues[2]}"
        } ?: "源画质"

internal val XItem.kind
    get() =
        when {
            animated || sources.first().extension == "gif" -> "动图"
            video -> "视频"
            else -> "图片"
        }

internal fun XItem.menu(): Map<String, String> {
    val map = linkedMapOf<String, String>()
    if (!video) {
        map["orig"] = "原图" + if (dimensions.isEmpty()) "" else " · $dimensions"
        if (sources.first().extension != "gif") map.putAll(imageSizes.filterKeys { it != "orig" })
    } else {
        map["auto"] = if (animated) "最高画质 · GIF" else "跟随画质设置（默认最高）"
        sources
            .filter { it.extension == "mp4" }
            .sortedWith(compareByDescending<XSource> { it.height }.thenByDescending { it.rate })
            .forEach { map.putIfAbsent("v:${it.resolution}", it.resolution) }
        if (sources.any { it.extension == "gif" }) map["auto"] = "原始 GIF"
    }
    map["skip"] = "不下载此项"
    return map
}

internal fun XItem.select(key: String, quality: String): XSource {
    val source = sources.first()
    if (key == "auto" || key.isBlank()) return choose(quality)
    if (!video && key in imageSizes && (source.extension != "gif" || key == "orig"))
        return source.copy(url = URL(source.url.toString().replace("name=orig", "name=$key")))
    return sources
        .filter { it.extension == "mp4" && "v:${it.resolution}" == key }
        .maxByOrNull { it.rate } ?: error("已选分辨率不可用，请重新解析")
}

internal fun XPost.selection(raw: String, quality: String): List<Pair<XItem, XSource>> {
    val choices = if (raw.isBlank()) JSONObject() else JSONObject(raw)
    if (choices.length() > 0)
        check(choices.keys().asSequence().toSet() == items.map { it.index.toString() }.toSet()) {
            "媒体列表已变化，请重新解析"
        }
    return items
        .mapNotNull { item ->
            val key = choices.optString(item.index.toString(), "auto")
            if (key == "skip") null else item to item.select(key, quality)
        }
        .also { check(it.isNotEmpty()) { "请至少选择一项媒体" } }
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
