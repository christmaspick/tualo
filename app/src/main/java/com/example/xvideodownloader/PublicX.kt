package com.example.xvideodownloader

import org.json.JSONArray
import org.json.JSONObject

internal const val PUBLIC_CHANNEL_DEFAULT = true

internal enum class PublicX(val label: String, val host: String) {
    FX("FxTwitter", "api.fxtwitter.com"),
    VX("VxTwitter", "api.vxtwitter.com"),
}

internal fun vxPost(link: XLink, data: JSONObject, include: Boolean): XPost? {
    if (data.optString("tweetID") != link.id || data.optBoolean("protected")) return null
    checkLabel(data.optBoolean("possibly_sensitive"), include)
    val media = data.optJSONArray("media_extended") ?: return null
    if (media.length() !in 1..4) return null
    val details = JSONArray()
    for (i in 0 until media.length()) {
        val m = media.optJSONObject(i) ?: return null
        val type =
            when (m.optString("type")) {
                "image",
                "photo" -> "photo"
                "video" -> "video"
                "gif",
                "animated_gif" -> "animated_gif"
                else -> return null
            }
        val url = m.optString("url")
        val item = JSONObject().put("type", type).put("original_info", m.optJSONObject("size"))
        if (type == "photo") item.put("media_url_https", url)
        else {
            item.put("media_url_https", m.optString("thumbnail_url"))
            val variants = JSONArray().put(JSONObject().put("url", url))
            item.put("video_info", JSONObject().put("variants", variants))
        }
        details.put(item)
    }
    return parseX(link, JSONObject().put("id_str", link.id).put("mediaDetails", details))
}

internal data class PublicRequest(
    val link: XLink,
    val fx: Boolean = PUBLIC_CHANNEL_DEFAULT,
    val vx: Boolean = PUBLIC_CHANNEL_DEFAULT,
    val include: Boolean,
)

internal class PostCache {
    private var saved: Pair<PublicRequest, XPost>? = null
    private var time = 0L

    @Synchronized
    fun put(request: PublicRequest, post: XPost, now: Long) {
        saved = request to post
        time = now
    }

    @Synchronized
    fun take(request: PublicRequest, now: Long): XPost? {
        val entry = saved ?: return null
        if (entry.first != request) return null
        saved = null
        return entry.second.takeIf { now - time in 0L..120000L }
    }
}

internal fun resolvePublic(
    request: PublicRequest,
    fetch: (PublicX) -> JSONObject?,
    failure: (PublicX, String) -> Unit,
): XPost? {
    for (source in PublicX.entries) {
        if (source == PublicX.FX && !request.fx || source == PublicX.VX && !request.vx) continue
        try {
            val json = fetch(source) ?: continue
            val post =
                when (source) {
                    PublicX.FX -> publicPost(request.link, json, request.include)
                    PublicX.VX -> vxPost(request.link, json, request.include)
                }
            if (post != null) return post.copy(provider = source.label)
            failure(source, tr("No media available", "未返回可用媒体", "未返回可用媒體"))
        } catch (e: java.io.IOException) {
            failure(source, e.javaClass.simpleName)
        } catch (_: org.json.JSONException) {
            failure(source, tr("Invalid response format", "返回格式异常", "返回格式異常"))
        }
    }
    return null
}
