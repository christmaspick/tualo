package com.example.xvideodownloader

import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.net.URLEncoder
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.concurrent.thread
import org.json.JSONObject

data class SearchRequest(
    val url: String,
    val type: String? = null,
    val body: ByteArray? = null,
    val headers: Map<String, String> = emptyMap(),
)

fun multipart(
    url: String,
    fields: List<Pair<String, String>>,
    name: String,
    jpeg: ByteArray,
): SearchRequest {
    val boundary = "tualo-${UUID.randomUUID()}"
    val bytes = ByteArrayOutputStream()
    fun line(value: String) {
        bytes.write((value + "\r\n").toByteArray())
    }
    for ((key, value) in fields) {
        line("--$boundary")
        line("Content-Disposition: form-data; name=\"$key\"")
        line("")
        line(value)
    }
    line("--$boundary")
    line("Content-Disposition: form-data; name=\"$name\"; filename=\"query.jpg\"")
    line("Content-Type: image/jpeg")
    line("")
    bytes.write(jpeg)
    line("")
    line("--$boundary--")
    return SearchRequest(url, "multipart/form-data; boundary=$boundary", bytes.toByteArray())
}

fun allowedPreview(raw: String): Boolean {
    val host = URI(safeWeb(raw) ?: return false).host.lowercase()
    return listOf(
            "qhimgs1.com",
            "qhimgs0.com",
            "qhimgs.com",
            "qhimg.com",
            "dmcdn.net",
            "upload.wikimedia.org",
            "thumb.wikimedia.org",
            "images-assets.nasa.gov",
            "static.inaturalist.org",
            "inaturalist-open-data.s3.amazonaws.com",
            "cdn.donmai.us",
            "avatars.mds.yandex.net",
            "pixabay.com",
            "ytimg.com",
            "imgs.search.brave.com",
            "giphy.com",
            "vimeocdn.com",
            "pbs.twimg.com",
            "videos.pexels.com",
            "iqdb.org",
            "saucenao.com",
            "trace.moe",
            "serpapi.com",
            "gstatic.com",
            "bing.net",
            "bing.com",
            "googleusercontent.com",
            "images.pexels.com",
            "staticflickr.com",
            "archive.org",
            "hdslb.com",
            "storage.moegirl.org.cn",
            "cdn.233.momobako.com",
        )
        .any { host == it || host.endsWith(".$it") }
}

class SearchHttp {
    private val calls = ConcurrentHashMap<HttpURLConnection, Boolean>()
    @Volatile private var cancelled = false

    fun cancel() {
        cancelled = true
        thread(isDaemon = true) { calls.keys.forEach { runCatching { it.disconnect() } } }
    }

    fun fetch(request: SearchRequest, preview: Boolean = false): ByteArray {
        check(!cancelled)
        val conn = URL(request.url).openConnection() as HttpURLConnection
        calls[conn] = true
        try {
            check(!cancelled)
            conn.connectTimeout = if (preview) 4000 else 12000
            conn.readTimeout = if (preview) 5000 else 30000
            conn.instanceFollowRedirects = false
            conn.useCaches = false
            conn.setRequestProperty(
                "User-Agent",
                "tualo/1.10 (https://github.com/christmaspick/tualo)",
            )
            request.headers.forEach { (name, value) -> conn.setRequestProperty(name, value) }
            request.body?.let {
                conn.requestMethod = "POST"
                conn.setRequestProperty("Content-Type", request.type!!)
                conn.doOutput = true
                conn.setFixedLengthStreamingMode(it.size)
                conn.outputStream.use { out -> out.write(it) }
            }
            when (conn.responseCode) {
                200 -> Unit
                401,
                403 -> error("访问被拒绝，请检查授权或密钥")
                429 -> error("已限流或额度用尽")
                else -> error("请求失败（HTTP ${conn.responseCode}）")
            }
            val limit = if (preview) 1024 * 1024 else 4 * 1024 * 1024
            val bytes = ByteArrayOutputStream()
            conn.inputStream.use { input ->
                val buf = ByteArray(16384)
                while (true) {
                    check(!cancelled && !Thread.currentThread().isInterrupted)
                    val n = input.read(buf)
                    if (n < 0) break
                    check(bytes.size() + n <= limit) { "响应过大" }
                    bytes.write(buf, 0, n)
                }
            }
            return bytes.toByteArray()
        } finally {
            calls.remove(conn)
            conn.disconnect()
        }
    }
}

class SearchClient(
    private val image: ByteArray,
    private val keys: Map<String, String>,
    private val send: (SearchRequest) -> ByteArray,
) {
    private fun encode(s: String) = URLEncoder.encode(s, "UTF-8")

    private fun key(name: String) = keys[name]?.takeIf { it.isNotBlank() } ?: error("需要 $name 密钥")

    // Share the upload, including an upload failure, between concurrent Lens and Bing calls.
    private val upload by lazy {
        runCatching {
            val req =
                multipart(
                    "https://serpapi.com/image",
                    listOf("api_key" to key("SerpApi")),
                    "image",
                    image,
                )
            JSONObject(String(send(req), Charsets.UTF_8)).optString("image_id").also {
                check(it.isNotBlank() && it != "null") { "SerpApi 上传失败" }
            }
        }
    }

    fun find(engine: Engine): List<Hit> {
        val request =
            when (engine) {
                Engine.LENS,
                Engine.BING -> {
                    val service =
                        if (engine == Engine.LENS) "google_lens&type=all&safe=active"
                        else "bing_reverse_image"
                    SearchRequest(
                        "https://serpapi.com/search.json?engine=$service&image_id=${encode(upload.getOrThrow())}&api_key=${encode(key("SerpApi"))}"
                    )
                }
                Engine.VISION -> {
                    val apiKey = key("Vision")
                    val content =
                        android.util.Base64.encodeToString(image, android.util.Base64.NO_WRAP)
                    val json =
                        """{"requests":[{"image":{"content":"$content"},"features":[{"type":"WEB_DETECTION","maxResults":24}]}]}"""
                    SearchRequest(
                        "https://vision.googleapis.com/v1/images:annotate",
                        "application/json",
                        json.toByteArray(),
                        mapOf("X-Goog-Api-Key" to apiKey),
                    )
                }
                Engine.IQDB ->
                    multipart(
                        "https://iqdb.org/",
                        listOf(1, 2, 3, 4, 5, 6, 11, 13).map { "service[]" to it.toString() },
                        "file",
                        image,
                    )
                Engine.TRACE ->
                    SearchRequest("https://api.trace.moe/search?anilistInfo", "image/jpeg", image)
                Engine.SAUCE ->
                    multipart(
                        "https://saucenao.com/search.php",
                        listOf(
                            "api_key" to key("SauceNAO"),
                            "output_type" to "2",
                            "db" to "999",
                            "numres" to "12",
                            "hide" to "3",
                        ),
                        "file",
                        image,
                    )
            }
        return parseResults(engine, String(send(request), Charsets.UTF_8))
            .distinctBy { it.page }
            .take(12)
    }
}
