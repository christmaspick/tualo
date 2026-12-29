package com.example.xvideodownloader

import android.content.Context
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.util.zip.ZipInputStream
import org.json.JSONObject

class PixivDownloader(
    private val context: Context,
    private val control: TransferControl = TransferControl(),
) {
    data class Work(
        val id: String,
        val title: String,
        val animated: Boolean,
        val count: Int,
        val original: String,
    )

    private fun <T> read(address: String, action: (InputStream) -> T): T {
        val url = URL(address)
        require(
            url.protocol == "https" &&
                (url.host == "www.pixiv.net" || url.host.endsWith(".pximg.net"))
        )
        var active: HttpURLConnection? = null
        return control.interruptible({ active?.disconnect() }) {
            val connection = url.openConnection() as HttpURLConnection
            active = connection
            try {
                connection.connectTimeout = 15000
                connection.readTimeout = 30000
                connection.instanceFollowRedirects = false
                if (pixivApi(address) && context.platformPrefs.getBoolean("pixiv", false)) {
                    android.webkit.CookieManager.getInstance().getCookie(address)?.let {
                        connection.setRequestProperty("Cookie", it)
                    }
                }
                connection.setRequestProperty("User-Agent", "Mozilla/5.0 (Android) tualo")
                connection.setRequestProperty("Referer", "https://www.pixiv.net/")
                check(connection.responseCode == 200) {
                    "Pixiv 无法访问（HTTP ${connection.responseCode}）"
                }
                connection.inputStream.use(action)
            } finally {
                connection.disconnect()
            }
        }
    }

    private fun api(path: String): JSONObject =
        read("https://www.pixiv.net/ajax/illust/$path") {
            val response = JSONObject(it.bufferedReader().readText())
            check(!response.optBoolean("error", true)) { response.optString("message", "作品不可访问") }
            response
        }

    fun inspect(link: String): Work {
        val id = artId.find(URI(link).path)!!.groupValues[1]
        val body = api(id).getJSONObject("body")
        checkLabel(body.optInt("xRestrict") > 0, context.includeSensitive)
        if (
            body.optInt("illustType") != 2 &&
                body.optInt("pageCount", 1) == 1 &&
                body.optJSONObject("urls")?.optString("original")?.startsWith("https://") != true
        )
            error("Pixiv 未提供原图，请在「平台与内容」登录并确认账号的年龄验证和浏览设置")
        return Work(
            id,
            body.optString("title", "Pixiv_$id"),
            body.getInt("illustType") == 2,
            body.optInt("pageCount", 1),
            body.optJSONObject("urls")?.optString("original").orEmpty(),
        )
    }

    private fun source(address: String): URL =
        URL(address).also {
            require(
                it.protocol == "https" && it.host.endsWith(".pximg.net") && it.userInfo == null
            ) {
                "无法获取原始文件"
            }
        }

    fun download(
        link: String,
        dir: File,
        format: String,
        report: (String, Int) -> Unit,
        save: (Media) -> Unit,
    ) {
        val work = inspect(link)
        val id = work.id
        if (!work.animated) {
            val pages =
                if (work.count > 1) {
                    val array = api("$id/pages").getJSONArray("body")
                    check(array.length() == work.count) { "作品页数不完整" }
                    List(work.count) {
                        array.getJSONObject(it).getJSONObject("urls").getString("original")
                    }
                } else listOf(work.original)
            pages.forEachIndexed { index, address ->
                control.checkPoint()
                val url = source(address)
                val file =
                    File(
                        dir,
                        pageName(
                            id,
                            index,
                            work.count,
                            url.path.substringAfterLast('.').lowercase(),
                        ),
                    )
                val saved = File(dir, "page$index.saved")
                val key = transferKey(url.path)
                if (saved.isFile && saved.readText() == key) return@forEachIndexed
                val label = if (work.count > 1) "原图 ${index+1}/${work.count}" else "原图"
                report(label, -1)
                fetchFile(url, file, control) { report("$label · $it%", it) }
                save(Media(file, work.title, label))
                saved.writeText(key)
                file.delete()
            }
            return
        }
        report("下载动图帧包", -1)
        val body = api("$id/ugoira_meta").getJSONObject("body")
        val address =
            sequenceOf(
                    body.optString("originalSrc"),
                    body.optString("src"),
                    body.optJSONObject("urls")?.optString("original"),
                )
                .filterNotNull()
                .first { it.startsWith("https://") }
        val frames = body.getJSONArray("frames")
        require(frames.length() in 1..10000) { "动图帧数超出范围" }
        val timeline = List(frames.length()) { frames.getJSONObject(it) }
        val indices = timeline.mapIndexed { index, obj -> obj.getString("file") to index }.toMap()
        val names = mutableMapOf<Int, String>()
        var budget = 1024L * 1024 * 1024
        val archive = File(dir, "frames.zip")
        if (!archive.exists())
            fetchFile(source(address), archive, control) { report("帧包 · $it%", it) }
        control.checkPoint()
        report("正在解压", -1)
        try {
            archive.inputStream().use { stream ->
                ZipInputStream(stream.buffered()).use { zip ->
                    val buffer = ByteArray(65536)
                    while (true) {
                        val item = zip.nextEntry ?: break
                        val index = indices[item.name] ?: error("帧包与作品信息不一致")
                        val ext = item.name.substringAfterLast('.').lowercase()
                        require(ext in listOf("jpg", "png", "jpeg", "webp") && index !in names)
                        val name = "frame$index.$ext"
                        names[index] = name
                        File(dir, name).outputStream().use { out ->
                            while (true) {
                                control.checkPoint()
                                val n = zip.read(buffer)
                                if (n < 0) break
                                budget -= n
                                check(budget >= 0) { "动图解压后超过 1 GB" }
                                out.write(buffer, 0, n)
                            }
                        }
                    }
                }
            }
            check(names.size == timeline.size) { "动图帧不完整" }
        } catch (e: Exception) {
            archive.delete()
            throw e
        }
        File(dir, "frames.txt")
            .writeText(
                frameList(
                    timeline.mapIndexed { i, obj -> names.getValue(i) to obj.getInt("delay") }
                )
            )
        com.yausername.ffmpeg.FFmpeg.getInstance().init(context.applicationContext)
        report("正在合成 $format · ${names.size} 帧", -1)
        val output = File(dir, "Pixiv_$id.${format.lowercase()}")
        val bin = File(context.applicationInfo.nativeLibraryDir, "libffmpeg.so")
        var running: Process? = null
        control.interruptible({ running?.destroy() }) {
            output.delete()
            val process =
                ProcessBuilder(listOf(bin.path) + encodeArgs(output.name))
                    .directory(dir)
                    .apply {
                        environment()["LD_LIBRARY_PATH"] =
                            listOf("ffmpeg", "python").joinToString(":") {
                                File(
                                        context.noBackupFilesDir,
                                        "youtubedl-android/packages/$it/usr/lib",
                                    )
                                    .path
                            } + ":" + context.applicationInfo.nativeLibraryDir
                        redirectErrorStream(true)
                    }
                    .start()
            running = process
            val log = process.inputStream.bufferedReader().use { it.readText() }
            check(process.waitFor() == 0 && output.length() > 0) { "动图编码失败 ${log.takeLast(180)}" }
        }
        save(Media(output, work.title, format))
    }
}
