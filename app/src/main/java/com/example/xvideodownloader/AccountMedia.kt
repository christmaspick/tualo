package com.example.xvideodownloader

import java.net.URI
import org.json.JSONArray
import org.json.JSONObject

internal fun pixivPage(address: String): Boolean {
    val uri = runCatching { URI(address) }.getOrNull() ?: return false
    return uri.scheme == "https" &&
        uri.rawAuthority in setOf("www.pixiv.net", "accounts.pixiv.net", "pixiv.net")
}

internal fun pixivApi(address: String): Boolean {
    if (!pixivPage(address)) return false
    val uri = URI(address)
    return uri.host == "www.pixiv.net" &&
        uri.rawPath.matches(Regex("""/ajax/illust/\d+(/pages|/ugoira_meta)?"""))
}

internal class ContentExcluded(message: String) : IllegalStateException(message)

internal fun checkLabel(marked: Boolean, include: Boolean) {
    if (marked && !include) throw ContentExcluded(tr("This post is marked sensitive. Check Settings → Content.", "此作品带有敏感内容标记，可在「设置 → 内容」修改偏好", "此作品帶有敏感內容標記，可在「設定 → 內容」修改偏好"))
}

internal fun xApiPost(link: XLink, response: JSONObject, include: Boolean): XPost? {
    val post = response.optJSONObject("data") ?: return null
    if (post.optString("id") != link.id) return null
    checkLabel(post.optBoolean("possibly_sensitive"), include)
    val keys = post.optJSONObject("attachments")?.optJSONArray("media_keys") ?: return null
    val media = response.optJSONObject("includes")?.optJSONArray("media") ?: return null
    if (keys.length() !in 1..4) return null
    val byKey =
        (0 until media.length())
            .mapNotNull { media.optJSONObject(it) }
            .associateBy { it.optString("media_key") }
    val items = JSONArray()
    for (i in 0 until keys.length()) {
        val obj = byKey[keys.optString(i)] ?: return null
        val item = JSONObject().put("type", obj.optString("type")).put("original_info", obj)
        item.put("media_url_https", obj.optString("preview_image_url"))
        if (obj.optString("type") == "photo") item.put("media_url_https", obj.optString("url"))
        else {
            val variants = obj.optJSONArray("variants") ?: JSONArray()
            if (obj.optString("type") == "animated_gif" && obj.has("url"))
                variants.put(JSONObject().put("url", obj.optString("url")))
            item.put("video_info", JSONObject().put("variants", variants))
        }
        items.put(item)
    }
    return parseX(link, JSONObject().put("id_str", link.id).put("mediaDetails", items))
}
