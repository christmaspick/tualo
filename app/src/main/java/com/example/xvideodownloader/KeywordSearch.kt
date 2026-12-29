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
    val tags: String = "",
)

internal enum class MediaIndex(val label: String, val video: Boolean, val feed: Feed? = null) {
    ENCYCLOPEDIA("萌娘百科", false),
    CARDS("百鸽卡片库", false),
    BILI("哔哩哔哩", true),
    BING_IMAGES("Bing", false),
    BING_VIDEO("Bing", true),
    PEXELS("Pexels", false),
    PEXELS_VIDEO("Pexels", true),
    FLICKR("Flickr", false),
    ARCHIVE("Internet Archive", false),
    ARCHIVE_VIDEO("Internet Archive", true),
    SO("360", false, Feed.SO),
    DM_VIDEO("Dailymotion", true, Feed.DM),
    WIKI("维基共享资源", false, Feed.WIKI),
    WIKI_VIDEO("维基共享资源", true, Feed.WIKI),
    NASA("NASA", false, Feed.NASA),
    NASA_VIDEO("NASA", true, Feed.NASA),
    NATURE("iNaturalist", false, Feed.NATURE),
    DAN("Danbooru · 普通级", false, Feed.DAN),
    YANDEX("Yandex", false, Feed.YANDEX),
    PIXIV("Google · Pixiv", false, Feed.PIXIV),
    PINS("Google · Pinterest", false, Feed.PINS),
    FLICKR_API("Flickr API", false, Feed.FLICKR),
    PIXABAY("Pixabay", false, Feed.PIXABAY),
    PIXABAY_VIDEO("Pixabay", true, Feed.PIXABAY),
    PEXELS_API("Pexels API", false, Feed.PEXELS),
    PEXELS_API_VIDEO("Pexels API", true, Feed.PEXELS),
    YOUTUBE_VIDEO("YouTube", true, Feed.YOUTUBE),
    BRAVE("Brave", false, Feed.BRAVE),
    BRAVE_VIDEO("Brave", true, Feed.BRAVE),
    GIPHY("GIPHY", false, Feed.GIPHY),
    VIMEO_VIDEO("Vimeo", true, Feed.VIMEO),
    X("X 近期帖子", false, Feed.X),
    X_VIDEO("X 近期帖子", true, Feed.X),
    GOOGLE("Google", false),
    GOOGLE_VIDEO("Google", true);

    val google
        get() = this == GOOGLE || this == GOOGLE_VIDEO

    val credential: String?
        get() = if (google) "SerpApi" else feed?.auth

    val setting
        get() = "use.$name"

    val defaultOn
        get() = credential == null && feed != Feed.DAN

    fun enabled(config: Map<String, String>): Boolean {
        val checked = config[setting]?.let { it == "1" } ?: defaultOn
        return checked && (credential == null || !config[credential].isNullOrBlank())
    }

    fun request(query: String, key: String): SearchRequest {
        if (feed != null) return feed.request(query, key, video)
        fun encode(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")
        val q = encode(query)
        val locale = if (hasHan(query)) "zh-cn/" else ""
        val endpoint =
            when (this) {
                ENCYCLOPEDIA -> {
                    require(query != "." && query != ".." && '/' !in query)
                    "https://zh.moegirl.org.cn/$q"
                }
                CARDS -> "https://ygocdb.com/api/v0/?search=$q"
                BILI ->
                    "https://api.bilibili.com/x/web-interface/search/type?search_type=video&keyword=$q"
                BING_IMAGES,
                BING_VIDEO -> "https://www.bing.com/${if(video)"videos" else "images"}/search?q=$q"
                PEXELS,
                PEXELS_VIDEO -> {
                    require(query != "." && query != ".." && '/' !in query)
                    "https://www.pexels.com/${locale}search/${if(video)"videos/" else ""}?q=$q"
                }
                FLICKR ->
                    "https://www.flickr.com/services/feeds/photos_public.gne?tags=$q&format=json&nojsoncallback=1"
                ARCHIVE,
                ARCHIVE_VIDEO -> {
                    val phrase = query.replace('\\', ' ').replace('"', ' ').trim()
                    require(phrase.isNotBlank())
                    val search =
                        encode("\"$phrase\" AND mediatype:${if(video)"movies" else "image"}")
                    "https://archive.org/advancedsearch.php?q=$search&fl%5B%5D=identifier&fl%5B%5D=title&rows=24&output=json"
                }
                GOOGLE,
                GOOGLE_VIDEO -> {
                    require(key.isNotBlank())
                    "https://serpapi.com/search.json?engine=${if(video)"google_videos" else "google_images"}&q=$q&api_key=${encode(key)}"
                }
                else -> error("Missing provider")
            }
        return SearchRequest(endpoint)
    }

    fun parse(raw: String, limit: Int = 12): List<MediaResult> {
        val hits = mutableListOf<MediaResult>()
        fun add(title: String, page: String, thumb: String, tags: String = "") {
            val url = safeWeb(page)?.substringBefore('#') ?: return
            if (hits.size >= limit || hits.any { it.page == url }) return
            val image = safeWeb(thumb)?.takeIf { allowedPreview(it) }.orEmpty()
            hits.add(
                MediaResult(
                    title.trim().take(180).ifBlank { URI(url).host },
                    url,
                    image,
                    video,
                    listOf(label),
                    tags.take(240),
                )
            )
        }
        if (feed != null) {
            feed.read(raw, video, ::add)
            return hits
        }
        when (this) {
            ENCYCLOPEDIA -> {
                val doc = Jsoup.parse(raw)
                val page = doc.selectFirst("link[rel=canonical]")?.attr("href").orEmpty()
                val image = doc.selectFirst("meta[property=og:image]")?.attr("content").orEmpty()
                val name = doc.title().substringBefore(" - 萌娘百科").trim()
                if (
                    name.isNotBlank() &&
                        page.startsWith("https://zh.moegirl.org.cn/") &&
                        image.startsWith("https://storage.moegirl.org.cn/")
                ) {
                    val small =
                        doc.select("img[src]")
                            .firstOrNull { it.attr("src").startsWith("$image!/fw/") }
                            ?.attr("src")
                    add(name, page, small ?: image)
                }
            }
            BILI -> {
                val root = JSONObject(raw)
                check(root.optInt("code") == 0)
                val list = root.optJSONObject("data")?.optJSONArray("result") ?: return hits
                for (i in 0 until list.length()) {
                    val item = list.optJSONObject(i) ?: continue
                    val bv = item.optString("bvid")
                    if (bv.matches(Regex("BV[a-zA-Z0-9]{10}"))) {
                        add(
                            Jsoup.parse(item.optString("title")).text(),
                            "https://www.bilibili.com/video/$bv/",
                            item.optString("pic").replaceFirst("http://", "https://"),
                        )
                    }
                }
            }
            CARDS -> {
                val cards = JSONObject(raw).optJSONArray("result") ?: return hits
                for (i in 0 until cards.length()) {
                    val card = cards.optJSONObject(i) ?: continue
                    val id = card.optString("id")
                    val names =
                        listOf("sc_name", "en_name", "cn_name", "jp_name", "md_name")
                            .map { card.optString(it).trim() }
                            .filter { it.isNotBlank() && it != "null" }
                            .distinct()
                    if (names.isNotEmpty() && id.matches(Regex("[1-9][0-9]{0,9}"))) {
                        add(
                            names.joinToString(" · "),
                            "https://ygocdb.com/card/$id",
                            "https://cdn.233.momobako.com/ygoimg/ygopro/$id.webp!/format/webp/fw/400/quality/85",
                        )
                    }
                }
            }
            PEXELS,
            PEXELS_VIDEO -> {
                val prefix = if (video) "/video/" else "/photo/"
                for (a in Jsoup.parse(raw).select("article a[href]")) {
                    val href = a.attr("href")
                    if (!href.removePrefix("/zh-cn").startsWith(prefix)) continue
                    val img = a.selectFirst("img") ?: continue
                    add(
                        img.attr("alt").ifBlank {
                            href.trim('/').substringAfter('/').replace('-', ' ')
                        },
                        "https://www.pexels.com$href",
                        img.attr("src"),
                    )
                    if (hits.size >= limit) break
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
                                item.optString("tags"),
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
        val key = hit.video to hit.page.substringBefore("#").trimEnd('/')
        val old = byPage[key]
        byPage[key] =
            old?.copy(
                providers = (old.providers + hit.providers).distinct(),
                thumb = old.thumb.ifBlank { hit.thumb },
            ) ?: hit
    }
    return byPage.values.toList()
}
