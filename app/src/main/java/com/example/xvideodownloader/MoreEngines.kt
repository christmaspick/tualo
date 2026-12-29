package com.example.xvideodownloader

import java.net.URLEncoder
import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Jsoup

internal val credentialLinks =
    linkedMapOf(
        "SerpApi" to "https://serpapi.com/manage-api-key",
        "SauceNAO" to "https://saucenao.com/user.php?page=search-api",
        "Vision" to "https://cloud.google.com/vision/docs/setup",
        "YouTube" to "https://developers.google.com/youtube/v3/getting-started",
        "Brave" to "https://api.search.brave.com/app/keys",
        "Pixabay" to "https://pixabay.com/api/docs/",
        "Pexels" to "https://www.pexels.com/api/",
        "Flickr" to "https://www.flickr.com/services/apps/create/apply/",
        "GIPHY" to "https://developers.giphy.com/dashboard/",
        "Vimeo" to "https://developer.vimeo.com/apps",
        "X" to "https://developer.x.com/en/portal/dashboard",
    )

internal fun encodedTerm(text: String) = URLEncoder.encode(text, "UTF-8").replace("+", "%20")

private fun JSONArray?.objects() =
    if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }

private fun JSONObject.s(field: String) = optString(field, "").takeUnless { it == "null" }.orEmpty()

private fun JSONObject.list(field: String) = optJSONArray(field).objects()

private fun JSONObject.child(field: String) = optJSONObject(field) ?: JSONObject()

internal enum class Feed(val auth: String? = null) {
    SO,
    DM,
    WIKI,
    NASA,
    NATURE,
    DAN,
    PIXIV("SerpApi"),
    PINS("SerpApi"),
    FLICKR("Flickr"),
    YANDEX("SerpApi"),
    PIXABAY("Pixabay"),
    PEXELS("Pexels"),
    YOUTUBE("YouTube"),
    BRAVE("Brave"),
    GIPHY("GIPHY"),
    VIMEO("Vimeo"),
    X("X");

    fun request(query: String, key: String, video: Boolean): SearchRequest {
        if (auth != null) require(key.isNotBlank() && key.all { it.code in 33..126 })
        val q = encodedTerm(query)
        val k = encodedTerm(key)
        val type = if (video) "videos" else "images"
        val url =
            when (this) {
                SO -> "https://image.so.com/j?q=$q&sn=0&pn=36"
                DM ->
                    "https://api.dailymotion.com/videos?search=$q&fields=id,title,thumbnail_360_url&limit=24"
                WIKI ->
                    "https://commons.wikimedia.org/w/api.php?action=query&format=json&generator=search&gsrsearch=$q%20filetype%3A${if(video)"video" else "bitmap"}&gsrnamespace=6&gsrlimit=24&prop=imageinfo&iiprop=url%7Cmime&iiurlwidth=240"
                NASA ->
                    "https://images-api.nasa.gov/search?q=$q&media_type=${if(video)"video" else "image"}&page_size=24"
                NATURE -> "https://api.inaturalist.org/v1/taxa?q=$q&per_page=24"
                DAN -> "https://danbooru.donmai.us/posts.json?tags=$q%20rating%3Ag&limit=24"
                PIXIV,
                PINS -> {
                    val site = if (this == PIXIV) "pixiv.net/artworks/" else "pinterest.com/pin/"
                    "https://serpapi.com/search.json?engine=google_images&q=${encodedTerm("site:$site ")}$q&api_key=$k"
                }
                FLICKR ->
                    "https://www.flickr.com/services/rest/?method=flickr.photos.search&api_key=$k&text=$q&media=photos&safe_search=1&extras=url_s,tags&per_page=24&format=json&nojsoncallback=1"
                YANDEX -> "https://serpapi.com/search.json?engine=yandex_images&text=$q&api_key=$k"
                PIXABAY ->
                    "https://pixabay.com/api/${if(video)"videos/" else ""}?key=$k&q=$q&safesearch=true&per_page=24"
                PEXELS ->
                    "https://api.pexels.com/${if(video)"videos" else "v1"}/search?query=$q&per_page=24"
                YOUTUBE ->
                    "https://www.googleapis.com/youtube/v3/search?part=snippet&type=video&maxResults=24&q=$q&key=$k"
                BRAVE -> "https://api.search.brave.com/res/v1/$type/search?q=$q"
                GIPHY -> "https://api.giphy.com/v1/gifs/search?api_key=$k&q=$q&limit=24&rating=g"
                VIMEO -> "https://api.vimeo.com/videos?query=$q&per_page=24"
                X ->
                    "https://api.x.com/2/tweets/search/recent?query=$q%20has%3A$type%20-is%3Aretweet&expansions=attachments.media_keys&media.fields=type,url,preview_image_url&max_results=24"
            }
        val headers =
            when (this) {
                PEXELS -> mapOf("Authorization" to key)
                VIMEO,
                X -> mapOf("Authorization" to "Bearer $key")
                BRAVE -> mapOf("X-Subscription-Token" to key, "Accept" to "application/json")
                else -> emptyMap()
            }
        return SearchRequest(url, headers = headers)
    }

    fun read(raw: String, video: Boolean, add: (String, String, String, String) -> Unit) {
        if (this == DAN) {
            for (row in JSONArray(raw).objects()) {
                if (
                    row.s("rating") != "g" ||
                        row.optBoolean("is_deleted") ||
                        row.optBoolean("is_banned")
                )
                    continue
                val id = row.s("id").toLongOrNull() ?: continue
                val title =
                    listOf("character", "copyright", "artist")
                        .joinToString(" ") { row.s("tag_string_$it") }
                        .replace('_', ' ')
                add(
                    title,
                    "https://danbooru.donmai.us/posts/$id",
                    row.s("preview_file_url"),
                    row.s("tag_string_general").take(100),
                )
            }
            return
        }
        val root = JSONObject(raw)
        check(!root.has("error") && !root.has("errors"))
        fun emit(title: String, page: String, thumb: String) = add(title, page, thumb, "")
        when (this) {
            SO ->
                for (r in root.getJSONArray("list").objects()) {
                    val page = r.s("link").replaceFirst(Regex("^http://"), "https://")
                    if (!page.startsWith("https://pic.360.com/"))
                        emit(Jsoup.parse(r.s("title")).text(), page, r.s("thumb"))
                }
            DM ->
                for (r in root.list("list")) {
                    val id = r.s("id")
                    if (id.matches(Regex("[a-zA-Z0-9]+")))
                        emit(
                            r.s("title"),
                            "https://www.dailymotion.com/video/$id",
                            r.s("thumbnail_360_url"),
                        )
                }
            WIKI -> {
                val pages = root.child("query").child("pages")
                for (key in pages.keys()) {
                    val r = pages.child(key)
                    val info = r.list("imageinfo").firstOrNull() ?: continue
                    emit(
                        r.s("title").removePrefix("File:"),
                        info.s("descriptionurl"),
                        info.s("thumburl"),
                    )
                }
            }
            NASA ->
                for (r in root.child("collection").list("items")) {
                    val data = r.list("data").firstOrNull() ?: continue
                    val id = data.s("nasa_id")
                    if (id.isBlank()) continue
                    val thumb =
                        r.list("links")
                            .firstOrNull { it.s("render") == "image" }
                            ?.s("href")
                            .orEmpty()
                            .replace(" ", "%20")
                    emit(
                        data.s("title"),
                        "https://images.nasa.gov/details?id=${encodedTerm(id)}",
                        thumb,
                    )
                }
            NATURE ->
                for (r in root.list("results")) {
                    val id = r.s("id").toLongOrNull() ?: continue
                    emit(
                        listOf(r.s("preferred_common_name"), r.s("name"), r.s("matched_term"))
                            .filter { it.isNotBlank() }
                            .distinct()
                            .joinToString(" · "),
                        "https://www.inaturalist.org/taxa/$id",
                        r.child("default_photo").s("medium_url"),
                    )
                }
            PIXIV,
            PINS ->
                for (r in root.list("images_results")) {
                    val page = safeWeb(r.s("link")) ?: continue
                    val uri = java.net.URI(page)
                    val domain = if (this == PIXIV) "pixiv.net" else "pinterest.com"
                    if (
                        (uri.host == domain || uri.host.endsWith(".$domain")) &&
                            uri.path
                                .orEmpty()
                                .contains(if (this == PIXIV) "/artworks/" else "/pin/")
                    )
                        emit(r.s("title"), page, r.s("thumbnail"))
                }
            FLICKR -> {
                check(root.s("stat") == "ok")
                for (r in root.child("photos").list("photo")) {
                    val id = r.s("id").toLongOrNull() ?: continue
                    val owner = r.s("owner")
                    if (owner.matches(Regex("[a-zA-Z0-9@_-]+")))
                        add(
                            r.s("title"),
                            "https://www.flickr.com/photos/$owner/$id/",
                            r.s("url_s"),
                            r.s("tags"),
                        )
                }
            }
            YANDEX ->
                for (r in root.list("images_results")) emit(
                    r.s("title"),
                    r.s("link"),
                    r.s("thumbnail"),
                )
            PIXABAY ->
                for (r in root.list("hits")) emit(
                    r.s("tags"),
                    r.s("pageURL"),
                    if (video) r.child("videos").child("tiny").s("thumbnail") else r.s("previewURL"),
                )
            PEXELS ->
                for (r in root.list(if (video) "videos" else "photos")) {
                    val page = r.s("url")
                    if (video)
                        emit(
                            page.trimEnd('/').substringAfterLast('/').replace('-', ' '),
                            page,
                            r.s("image"),
                        )
                    else emit(r.s("alt"), page, r.child("src").s("medium"))
                }
            YOUTUBE ->
                for (r in root.list("items")) {
                    val id = r.child("id").s("videoId")
                    if (!id.matches(Regex("[-a-zA-Z0-9_]{11}"))) continue
                    val s = r.child("snippet")
                    emit(
                        Jsoup.parse(s.s("title")).text(),
                        "https://www.youtube.com/watch?v=$id",
                        s.child("thumbnails").child("medium").s("url"),
                    )
                }
            BRAVE ->
                for (r in root.list("results")) emit(
                    r.s("title"),
                    r.s("url"),
                    r.child("thumbnail").s("src"),
                )
            GIPHY ->
                for (r in root.list("data")) emit(
                    r.s("title"),
                    r.s("url"),
                    r.child("images").child("fixed_width_small").s("url"),
                )
            VIMEO ->
                for (r in root.list("data")) emit(
                    r.s("name"),
                    r.s("link"),
                    r.child("pictures")
                        .list("sizes")
                        .minByOrNull { kotlin.math.abs(it.optInt("width") - 240) }
                        ?.s("link")
                        .orEmpty(),
                )
            X -> {
                val media = root.child("includes").list("media").associateBy { it.s("media_key") }
                for (r in root.list("data")) {
                    val id = r.s("id").toLongOrNull() ?: continue
                    val keys = r.child("attachments").optJSONArray("media_keys") ?: continue
                    val item =
                        (0 until keys.length())
                            .mapNotNull { media[keys.optString(it)] }
                            .firstOrNull { it.s("type") == if (video) "video" else "photo" }
                            ?: continue
                    emit(
                        r.s("text"),
                        "https://x.com/i/status/$id",
                        item.s(if (video) "preview_image_url" else "url"),
                    )
                }
            }
            DAN -> error("Unexpected object")
        }
    }
}
