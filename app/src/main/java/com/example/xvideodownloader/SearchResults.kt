package com.example.xvideodownloader

import java.net.URI
import kotlin.math.abs
import kotlin.math.roundToInt
import org.json.JSONObject
import org.jsoup.Jsoup

enum class Engine(val label: String, val credential: String? = null) {
    LENS("Google Lens", "SerpApi"),
    BING("Bing 以图搜图", "SerpApi"),
    IQDB("IQDB"),
    TRACE("trace.moe"),
    VISION("Google Cloud Vision", "Vision"),
    SAUCE("SauceNAO", "SauceNAO"),
}

data class Hit(
    val engine: Engine,
    val title: String,
    val page: String,
    val thumb: String,
    val exact: Boolean = false,
    val percent: Int? = null,
    val local: Int? = null,
) {
    val score
        get() = percent ?: local ?: -1

    val strong
        get(): Boolean {
            if (exact) return true
            if (local != null && local < 60) return false
            if (local != null && local >= 94) return true
            val threshold =
                when (engine) {
                    Engine.TRACE -> 96
                    Engine.IQDB -> 90
                    else -> 92
                }
            return percent != null && percent >= threshold && (local == null || local >= 75)
        }
}

data class Match(val hit: Hit, val engines: List<Engine>)

fun safeWeb(raw: String): String? =
    runCatching {
            val text = if (raw.startsWith("//")) "https:$raw" else raw
            val u = URI(text)
            require(
                u.scheme == "https" &&
                    u.host != null &&
                    u.rawUserInfo == null &&
                    u.port in listOf(443, -1)
            )
            text
        }
        .getOrNull()

fun rankHits(hits: List<Hit>): List<Match> {
    val order =
        compareByDescending<Hit> { it.exact }
            .thenByDescending { it.strong }
            .thenByDescending { it.score }
            .thenByDescending { it.local ?: -1 }
            .thenBy { it.page }
    return hits
        .filter { safeWeb(it.page) != null }
        .sortedWith(order)
        .groupBy { it.page.substringBefore("#").trimEnd('/') }
        .values
        .map { group ->
            Match(group.first(), group.map { it.engine }.distinct().sortedBy { it.ordinal })
        }
}

// Compare full-frame luminance structure and small neighborhoods separately.
// Color distance alone can make unrelated images on white backgrounds look alike.
fun visualScore(a: IntArray, b: IntArray, side: Int): Int {
    require(side > 1 && a.size == side * side && b.size == a.size)
    fun y(c: Int) = ((c shr 16 and 255) * 3 + (c shr 8 and 255) * 6 + (c and 255)) / 10.0
    var colors = 0.0
    for (i in a.indices) for (s in 0..16 step 8) colors +=
        abs((a[i] shr s and 255) - (b[i] shr s and 255))
    fun structure(block: Int): Double {
        var sum = 0.0
        for (top in 0 until side step block) for (left in 0 until side step block) {
            var x = 0.0
            var z = 0.0
            var xx = 0.0
            var zz = 0.0
            var xz = 0.0
            var n = 0
            for (r in top until minOf(top + block, side)) for (c in
                left until minOf(left + block, side)) {
                val u = y(a[r * side + c])
                val v = y(b[r * side + c])
                x += u
                z += v
                xx += u * u
                zz += v * v
                xz += u * v
                n++
            }
            val stabilizer = 58.52 * n
            val contrast =
                (2 * (xz - x * z / n) + stabilizer) / (xx + zz - (x * x + z * z) / n + stabilizer)
            val light = (2 * x * z + 1024.0 * n * n) / (x * x + z * z + 1024.0 * n * n)
            sum += n * contrast.coerceIn(0.0, 1.0) * light
        }
        return sum / a.size
    }
    val color = (1 - colors / (3 * a.size * 90.0)).coerceAtLeast(0.0)
    return (color * (55 * structure(side) + 45 * structure(8))).roundToInt().coerceIn(0, 99)
}

internal fun visualEvidence(a: IntArray, b: IntArray, side: Int): Int {
    fun detail(pixels: IntArray): Boolean {
        for (shift in 0..16 step 8) {
            var total = 0.0
            var squares = 0.0
            for (pixel in pixels) {
                val v = pixel shr shift and 255
                total += v
                squares += v * v
            }
            if (squares / pixels.size - (total / pixels.size) * (total / pixels.size) > 64)
                return true
        }
        return false
    }
    return if (detail(a) && detail(b)) visualScore(a, b, side) else 0
}

private fun JSONObject.rows(name: String): List<JSONObject> {
    val array = optJSONArray(name) ?: return emptyList()
    return (0 until minOf(50, array.length())).mapNotNull { array.optJSONObject(it) }
}

fun parseResults(engine: Engine, text: String): List<Hit> {
    if (engine == Engine.IQDB) {
        val doc = Jsoup.parse(text, "https://iqdb.org/")
        val percent = Regex("""(\d{1,3})%\s*similarity""", RegexOption.IGNORE_CASE)
        val hits =
            doc.select("table").mapNotNull { table ->
                val score =
                    percent.find(table.text())?.groupValues?.get(1)?.toIntOrNull()
                        ?: return@mapNotNull null
                val image = table.selectFirst("a[href] img[src]") ?: return@mapNotNull null
                val page =
                    safeWeb(image.closest("a")?.absUrl("href").orEmpty()) ?: return@mapNotNull null
                Hit(
                    engine,
                    URI(page).host,
                    page,
                    image.absUrl("src"),
                    percent = score.coerceIn(0, 100),
                )
            }
        if (
            hits.isEmpty() &&
                !doc.text().contains("no relevant matches", true) &&
                !doc.text().contains("no matches", true)
        )
            error("未能识别 IQDB 返回的内容")
        return hits
    }
    val data = JSONObject(text)
    check(
        data.optString("error").isBlank() &&
            data.optJSONObject("header")?.optInt("status", 0)?.let { it >= 0 } != false
    ) {
        "服务拒绝搜索，请检查密钥、图片或额度"
    }
    return when (engine) {
        Engine.VISION -> {
            val response = data.getJSONArray("responses").getJSONObject(0)
            check(!response.has("error")) { "请检查 Vision 权限或额度" }
            response
                .optJSONObject("webDetection")
                ?.rows("pagesWithMatchingImages")
                .orEmpty()
                .mapNotNull { item ->
                    val page = safeWeb(item.optString("url")) ?: return@mapNotNull null
                    val full = item.rows("fullMatchingImages")
                    Hit(
                        engine,
                        Jsoup.parse(item.optString("pageTitle")).text().ifBlank { URI(page).host },
                        page,
                        "",
                        exact = full.isNotEmpty(),
                    )
                }
        }
        Engine.LENS,
        Engine.BING -> {
            val bing = engine == Engine.BING
            val groups =
                if (bing) listOf("pages_with_this_image", "related_content")
                else listOf("exact_matches", "visual_matches")
            groups.flatMap { key ->
                data.rows(key).mapNotNull { item ->
                    val page =
                        safeWeb(item.optString(if (bing) "source" else "link"))
                            ?: return@mapNotNull null
                    Hit(
                        engine,
                        item.optString("title").ifBlank { URI(page).host },
                        page,
                        item.optString("thumbnail"),
                        exact = key == groups.first() || item.optBoolean("exact_matches"),
                    )
                }
            }
        }
        Engine.TRACE ->
            data.rows("result").mapNotNull { row ->
                val anime = row.optJSONObject("anilist")
                val id = anime?.optInt("id") ?: row.optInt("anilist")
                if (id <= 0 || anime?.optBoolean("isAdult") == true) return@mapNotNull null
                val title =
                    anime?.optJSONObject("title")?.optString("native")?.takeUnless {
                        it.isBlank() || it == "null"
                    } ?: row.optString("filename", "动画截图")
                val ep =
                    row.optString("episode")
                        .takeUnless { it.isBlank() || it == "null" }
                        ?.let { " · 第 $it 集" }
                        .orEmpty()
                val sec = row.optInt("from")
                Hit(
                    engine,
                    "$title$ep · ${sec/60}分${sec%60}秒",
                    "https://anilist.co/anime/$id",
                    row.optString("image"),
                    percent = (row.optDouble("similarity", 0.0) * 100).toInt().coerceIn(0, 100),
                )
            }
        Engine.SAUCE ->
            data.rows("results").flatMap { row ->
                val header = row.optJSONObject("header") ?: return@flatMap emptyList()
                val info = row.optJSONObject("data") ?: return@flatMap emptyList()
                val urls = info.optJSONArray("ext_urls") ?: return@flatMap emptyList()
                if (header.optInt("hidden") != 0) return@flatMap emptyList()
                (0 until minOf(4, urls.length())).mapNotNull { i ->
                    val page = safeWeb(urls.optString(i)) ?: return@mapNotNull null
                    Hit(
                        engine,
                        info.optString("title").ifBlank {
                            info.optString("source").ifBlank { URI(page).host }
                        },
                        page,
                        header.optString("thumbnail"),
                        percent = header.optDouble("similarity", 0.0).toInt().coerceIn(0, 100),
                    )
                }
            }
        else -> emptyList()
    }
}
