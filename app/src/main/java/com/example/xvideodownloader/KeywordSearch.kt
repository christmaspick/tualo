package com.example.xvideodownloader

import java.net.URI
import java.net.URLEncoder
import org.json.JSONObject
import org.jsoup.Jsoup

internal data class MediaResult(
    val title: String,
    val page: String,
    val thumb: String,
    val video: Boolean,
    val providers: List<String>,
)

internal enum class MediaIndex(val label: String, val video: Boolean) {
    BING_IMAGES("Bing", false),
    BING_VIDEO("Bing", true),
    PEXELS("Pexels", false),
    PEXELS_VIDEO("Pexels", true),
    FLICKR("Flickr", false),
    ARCHIVE("Internet Archive", false),
    ARCHIVE_VIDEO("Internet Archive", true),
    GOOGLE("Google", false),
    GOOGLE_VIDEO("Google", true);

    val google
        get() = this == GOOGLE || this == GOOGLE_VIDEO

    fun request(query: String, key: String): SearchRequest {
        fun encode(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")
        val q = encode(query)
        val endpoint =
            when (this) {
                BING_IMAGES,
                BING_VIDEO -> "https://www.bing.com/${if(video)"videos" else "images"}/search?q=$q"
                PEXELS,
                PEXELS_VIDEO -> {
                    require(query != "." && query != ".." && '/' !in query)
                    "https://www.pexels.com/search/${if(video)"videos/" else ""}$q/"
                }
                FLICKR ->
                    "https://www.flickr.com/services/feeds/photos_public.gne?tags=$q&format=json&nojsoncallback=1"
                ARCHIVE,
                ARCHIVE_VIDEO -> {
                    val phrase = query.replace('\\', ' ').replace('"', ' ').trim()
                    require(phrase.isNotBlank())
                    val search =
                        encode("\"$phrase\" AND mediatype:${if(video)"movies" else "image"}")
                    "https://archive.org/advancedsearch.php?q=$search&fl%5B%5D=identifier&fl%5B%5D=title&rows=12&output=json"
                }
                GOOGLE,
                GOOGLE_VIDEO -> {
                    require(key.isNotBlank())
                    "https://serpapi.com/search.json?engine=${if(video)"google_videos" else "google_images"}&q=$q&api_key=${encode(key)}"
                }
            }
        return SearchRequest(endpoint)
    }

    fun parse(raw: String): List<MediaResult> {
        val hits = mutableListOf<MediaResult>()
        fun add(title: String, page: String, thumb: String) {
            val url = safeWeb(page)?.substringBefore('#') ?: return
            if (hits.size >= 12 || hits.any { it.page == url }) return
            val image = safeWeb(thumb)?.takeIf { allowedPreview(it) }.orEmpty()
            hits.add(
                MediaResult(
                    title.trim().take(180).ifBlank { URI(url).host },
                    url,
                    image,
                    video,
                    listOf(label),
                )
            )
        }
        when (this) {
            PEXELS,
            PEXELS_VIDEO -> {
                val prefix = if (video) "/video/" else "/photo/"
                for (a in Jsoup.parse(raw).select("article a[href]")) {
                    val href = a.attr("href")
                    if (!href.startsWith(prefix)) continue
                    val img = a.selectFirst("img") ?: continue
                    add(
                        img.attr("alt").ifBlank {
                            href.trim('/').substringAfter('/').replace('-', ' ')
                        },
                        "https://www.pexels.com$href",
                        img.attr("src"),
                    )
                    if (hits.size >= 12) break
                }
            }
            BING_IMAGES,
            BING_VIDEO -> {
                val elements = Jsoup.parse(raw).select(if (video) "[mmeta]" else "a.iusc[m]")
                for (el in elements) {
                    val meta =
                        runCatching { JSONObject(el.attr(if (video) "mmeta" else "m")) }.getOrNull()
                            ?: continue
                    val page =
                        if (video) meta.optString("pgurl").ifBlank { meta.optString("murl") }
                        else meta.optString("purl")
                    val title =
                        el.selectFirst(".mc_vtvc_title")
                            ?.text()
                            .orEmpty()
                            .ifBlank { el.selectFirst("img")?.attr("alt").orEmpty() }
                            .ifBlank { meta.optString("t") }
                    add(title, page, meta.optString("turl"))
                }
            }
            else -> {
                val json = JSONObject(raw)
                check(!json.has("error"))
                val entries =
                    when {
                        google ->
                            json.optJSONArray(if (video) "video_results" else "images_results")
                        this == FLICKR -> json.getJSONArray("items")
                        else -> json.getJSONObject("response").getJSONArray("docs")
                    } ?: return hits
                for (i in 0 until entries.length()) {
                    val item = entries.optJSONObject(i) ?: continue
                    val title = item.optString("title")
                    when {
                        google -> add(title, item.optString("link"), item.optString("thumbnail"))
                        this == FLICKR ->
                            add(
                                title,
                                item.optString("link"),
                                item.optJSONObject("media")?.optString("m").orEmpty(),
                            )
                        else -> {
                            val id = item.optString("identifier")
                            if (id.matches(Regex("[a-zA-Z0-9_][a-zA-Z0-9_.-]{0,220}")))
                                add(
                                    title,
                                    "https://archive.org/details/$id",
                                    "https://archive.org/services/img/$id",
                                )
                        }
                    }
                }
            }
        }
        return hits
    }
}

internal fun mergeMedia(groups: Map<MediaIndex, List<MediaResult>>): List<MediaResult> {
    val byPage = linkedMapOf<Pair<Boolean, String>, MediaResult>()
    val ordered = MediaIndex.entries.mapNotNull { groups[it] }
    for (i in 0 until (ordered.maxOfOrNull { it.size } ?: 0)) for (group in ordered) {
        val hit = group.getOrNull(i) ?: continue
        val key = hit.video to hit.page.trimEnd('/')
        val old = byPage[key]
        byPage[key] =
            old?.copy(
                providers = (old.providers + hit.providers).distinct(),
                thumb = old.thumb.ifBlank { hit.thumb },
            ) ?: hit
    }
    return byPage.values.toList()
}
