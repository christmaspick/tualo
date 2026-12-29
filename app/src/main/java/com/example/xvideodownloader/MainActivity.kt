package com.example.xvideodownloader

import android.app.Activity
import android.content.ContentValues
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.*
import android.graphics.drawable.Drawable
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.content.ContextCompat
import com.google.android.material.button.MaterialButton
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import com.yausername.youtubedl.YoutubeDL
import com.yausername.youtubedl.YoutubeDLRequest
import com.yausername.ffmpeg.FFmpeg
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity() {
    private val themePrefs by lazy { getSharedPreferences("appearance", MODE_PRIVATE) }
    private val isDark: Boolean get() = when (themePrefs.getString("mode", "system")) {
        "light" -> false
        "dark" -> true
        else -> (resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) == android.content.res.Configuration.UI_MODE_NIGHT_YES
    }
    private val bgColor: Int get() = if (isDark) Color.rgb(18, 20, 25) else Color.rgb(247,249,252)
    private val panelColor: Int get() = if (isDark) Color.rgb(32, 35, 42) else Color.WHITE
    private val primaryText: Int get() = if (isDark) Color.rgb(240,242,246) else Color.rgb(24,35,55)
    private val secondaryText: Int get() = if (isDark) Color.rgb(175,182,194) else Color.GRAY
    private val worker = Executors.newSingleThreadExecutor()
    private lateinit var linkInput: TextInputEditText
    private lateinit var quality: Spinner
    private lateinit var intervalInput: EditText
    private lateinit var status: TextView
    private lateinit var historyBox: LinearLayout
    private lateinit var drawer: LinearLayout
    private lateinit var mascot: ImageView
    private lateinit var content: LinearLayout
    private var formats: List<Int> = listOf(360, 480, 720, 1080)
    private var currentTitle = "X video"
    @Volatile private var batchPaused = false
    @Volatile private var batchCancelled = false
    private val batchMonitor = Object()
    private var failedBatchUrls: List<String> = emptyList()
    private val prefs by lazy { getSharedPreferences("download_history", MODE_PRIVATE) }

    override fun onCreate(savedInstanceState: Bundle?) {
        applySavedTheme()
        super.onCreate(savedInstanceState)
        try {
            YoutubeDL.getInstance().init(application)
            FFmpeg.getInstance().init(application)
        } catch (e: Exception) {
            Toast.makeText(this, "下载引擎初始化失败：${e.message}", Toast.LENGTH_LONG).show()
        }
        buildUi()
        consumeIntent(intent)
    }

    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); setIntent(intent); consumeIntent(intent) }

    private fun consumeIntent(intent: Intent?) {
        val shared = when (intent?.action) {
            Intent.ACTION_SEND -> intent.getStringExtra(Intent.EXTRA_TEXT)
            Intent.ACTION_VIEW -> intent.dataString
            else -> null
        }
        if (!shared.isNullOrBlank() && ::linkInput.isInitialized) linkInput.setText(shared)
    }

    private fun buildUi() {
        val root = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setBackgroundColor(bgColor) }
        drawer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(24), dp(12), dp(16)); setBackgroundColor(Color.rgb(13,55,145)); visibility = View.GONE }
        drawer.layoutParams = LinearLayout.LayoutParams(dp(240), -1)
        val brand = label("tualo", 20, Color.WHITE, true); drawer.addView(brand)
        drawer.addView(menuItem("⌂   首页") { showHome() })
        drawer.addView(menuItem("◷   下载历史") { showHistory() })
        drawer.addView(menuItem("▣   下载文件夹") { openDownloads() })
        drawer.addView(menuItem("ⓘ   使用说明") { showHelp() })
        drawer.addView(menuItem("◐   外观主题") { showThemeChooser() })

        content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(18), dp(20), dp(18)) }
        content.layoutParams = LinearLayout.LayoutParams(0, -1, 1f)
        val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val menu = MaterialButton(this).apply { text = "☰"; textSize = 20f; insetTop = 0; insetBottom = 0; setPadding(0,0,0,0); minWidth = dp(44); setOnClickListener { drawer.visibility = if (drawer.visibility == View.VISIBLE) View.GONE else View.VISIBLE } }
        top.addView(menu, LinearLayout.LayoutParams(dp(48), dp(48)))
        top.addView(label("tualo", 19, primaryText, true), LinearLayout.LayoutParams(0, -2, 1f))
        content.addView(top)
        content.addView(Space(this), LinearLayout.LayoutParams(1, dp(40)))
        content.addView(label("多平台媒体下载", 26, primaryText, true).apply { gravity = Gravity.CENTER })
        content.addView(label("支持 X、Bilibili 视频与 Pixiv 公开插画", 13, Color.GRAY, false).apply { gravity = Gravity.CENTER; setPadding(0, dp(8), 0, dp(24)) })
        mascot = ImageView(this).apply {
            setImageResource(R.drawable.mascot_idle)
            scaleType = ImageView.ScaleType.FIT_CENTER
            contentDescription = "tualo 水獭"
        }
        content.addView(mascot, LinearLayout.LayoutParams(dp(116), dp(116)).apply { gravity = Gravity.CENTER; bottomMargin = dp(12) })

        val inputLayout = TextInputLayout(this).apply { hint = "粘贴 X / Bilibili / Pixiv 链接"; boxBackgroundMode = TextInputLayout.BOX_BACKGROUND_OUTLINE; setBoxCornerRadii(dp(14).toFloat(), dp(14).toFloat(), dp(14).toFloat(), dp(14).toFloat()) }
        linkInput = TextInputEditText(this).apply { inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI or InputType.TYPE_TEXT_FLAG_MULTI_LINE; maxLines = 5; minLines = 2; textSize = 14f; gravity = Gravity.TOP }
        inputLayout.addView(linkInput); content.addView(inputLayout, LinearLayout.LayoutParams(-1, -2))

        val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER; setPadding(0, dp(12), 0, dp(18)) }
        val paste = MaterialButton(this).apply { text = "粘贴"; setOnClickListener { val cm = getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager; if (cm.hasPrimaryClip()) linkInput.setText(cm.primaryClip?.getItemAt(0)?.coerceToText(this@MainActivity)) } }
        val parse = MaterialButton(this).apply { text = "解析视频"; setOnClickListener { parseVideo() } }
        actions.addView(paste, LinearLayout.LayoutParams(0, dp(50), 1f).apply { marginEnd = dp(8) })
        actions.addView(parse, LinearLayout.LayoutParams(0, dp(50), 1f).apply { marginStart = dp(8) })
        content.addView(actions)

        content.addView(label("批量下载间隔（秒）", 14, primaryText, true))
        intervalInput = EditText(this).apply {
            setSingleLine(true); inputType = InputType.TYPE_CLASS_NUMBER
            setText("5"); hint = "每个链接下载完成后等待的秒数"
        }
        content.addView(intervalInput, LinearLayout.LayoutParams(-1, dp(48)))
        val batchButton = MaterialButton(this).apply {
            text = "☷  批量解析并下载"
            setOnClickListener { downloadBatch() }
        }
        content.addView(batchButton, LinearLayout.LayoutParams(-1, dp(52)).apply { topMargin = dp(8) })
        val batchControls = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        batchControls.addView(MaterialButton(this).apply { text = "暂停队列"; setOnClickListener { batchPaused = true; status.text = "批量队列已请求暂停；当前正在执行的单条下载完成后暂停。" } }, LinearLayout.LayoutParams(0, dp(46), 1f))
        batchControls.addView(MaterialButton(this).apply { text = "继续队列"; setOnClickListener { synchronized(batchMonitor) { batchPaused = false; batchMonitor.notifyAll() }; status.text = "批量队列继续执行。" } }, LinearLayout.LayoutParams(0, dp(46), 1f))
        batchControls.addView(MaterialButton(this).apply { text = "取消队列"; setOnClickListener { batchCancelled = true; synchronized(batchMonitor) { batchPaused = false; batchMonitor.notifyAll() }; status.text = "已请求取消批量队列；当前下载结束后停止。" } }, LinearLayout.LayoutParams(0, dp(46), 1f))
        content.addView(batchControls)

        content.addView(label("选择视频画质", 15, primaryText, true))
        quality = Spinner(this).apply { adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, listOf("自动 / 最高画质", "1080P", "720P", "480P", "360P")) }
        content.addView(quality, LinearLayout.LayoutParams(-1, dp(52)))
        val download = MaterialButton(this).apply { text = "⬇  下载视频"; textSize = 16f; setOnClickListener { downloadVideo() } }
        content.addView(download, LinearLayout.LayoutParams(-1, dp(54)).apply { topMargin = dp(18) })
        status = label("支持 X / Bilibili 视频与 Pixiv 公开插画；Ugoira 转码尚未完成", 12, Color.GRAY, false).apply { gravity = Gravity.CENTER; setPadding(0, dp(18), 0, dp(10)) }
        content.addView(status)
        historyBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val scroll = ScrollView(this); scroll.addView(content)
        root.addView(drawer); root.addView(scroll, LinearLayout.LayoutParams(0, -1, 1f))
        setContentView(root)
    }

    private fun parseVideo() {
        val url = linkInput.text?.toString()?.trim().orEmpty()
        val platform = detectPlatform(url)
        if (platform == Platform.INVALID) { status.text = "请输入有效的 X、Bilibili 或 Pixiv 链接"; return }
        if (platform == Platform.PIXIV) {
            status.text = "正在检查 Pixiv 公开作品…"
            worker.execute {
                val service = PixivDownloader(this)
                val artwork = runCatching { service.fetchArtwork(url) }.getOrNull()
                val ugoira = runCatching { service.fetchUgoira(url) }.getOrNull()
                runOnUiThread {
                    status.text = when {
                        ugoira != null -> "识别到 Pixiv Ugoira：${ugoira.frames.size} 帧。可下载原始帧包；GIF/MP4 转换尚未接入。"
                        artwork != null -> "识别到公开 Pixiv 插画：${artwork.title}。可下载原图。"
                        else -> "无法读取作品，可能需要授权或作品不可访问。"
                    }
                }
            }
            return
        }
        setMascotState("link")
        status.text = "正在解析${platform.label}视频信息…"
        worker.execute {
            try {
                val req = YoutubeDLRequest(url).apply { addOption("--dump-single-json"); addOption("--no-warnings"); addOption("--no-playlist") }
                val response = YoutubeDL.getInstance().execute(req)
                val json = JSONObject(response.out)
                currentTitle = json.optString("title", "X video")
                val heights = mutableSetOf<Int>()
                val array = json.optJSONArray("formats")
                if (array != null) for (i in 0 until array.length()) { val h = array.optJSONObject(i)?.optInt("height", 0) ?: 0; if (h > 0) heights.add(h) }
                formats = heights.sortedDescending().ifEmpty { listOf(1080,720,480,360) }
                runOnUiThread {
                    setMascotState("idle")
                    status.text = "解析成功：$currentTitle\n可选清晰度：${formats.joinToString(" / ") { "${it}P" }}"
                    val options = mutableListOf("自动 / 最高画质") + formats.map { "${it}P" }
                    quality.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, options)
                }
            } catch (e: Exception) { runOnUiThread { setMascotState("error"); status.text = "解析失败：${e.message ?: "链接不可用或视频受限"}" } }
        }
    }

    private fun downloadBatch() {
        val raw = linkInput.text?.toString().orEmpty()
        // Accept one URL per line, or URLs separated by spaces/commas/semicolons.
        val urls = Regex("https?://[^\\s,;]+", RegexOption.IGNORE_CASE)
            .findAll(raw).map { it.value.trim().trimEnd('.', ')', ']', '，', '。') }
            .distinct().toList()
        if (urls.isEmpty()) { status.text = "请先粘贴多个视频链接，每行一个"; return }
        if (urls.size > 100) { status.text = "单批最多处理 100 个链接，请分批提交"; return }
        val invalid = urls.filter { detectPlatform(it) == Platform.INVALID || detectPlatform(it) == Platform.PIXIV }
        if (invalid.isNotEmpty()) {
            status.text = "发现不支持的视频链接（Pixiv 图片/动图不纳入视频批量队列）：${invalid.size} 个。请检查链接后重试。"
            return
        }
        val delaySeconds = intervalInput.text?.toString()?.toLongOrNull()?.coerceIn(0, 3600) ?: 5L
        val selected = quality.selectedItem?.toString().orEmpty()
        val height = Regex("(\\d+)").find(selected)?.groupValues?.get(1)?.toIntOrNull()
        setMascotState("batch")
        status.text = "批量任务已加入：${urls.size} 个链接，间隔 ${delaySeconds} 秒。"
        worker.execute {
            var success = 0
            val failures = mutableListOf<String>()
            batchCancelled = false
            urls.forEachIndexed { index, url ->
                synchronized(batchMonitor) { while (batchPaused && !batchCancelled) batchMonitor.wait() }
                if (batchCancelled) { failures += "队列已取消，剩余 ${urls.size - index} 项未执行"; return@forEachIndexed }
                runOnUiThread { status.text = "批量下载 ${index + 1}/${urls.size}\n正在解析并下载：$url" }
                try {
                    val platform = detectPlatform(url)
                    val dir = File(cacheDir, "tualo_downloads").apply { mkdirs() }
                    val before = dir.listFiles()?.map { it.absolutePath }?.toSet() ?: emptySet()
                    val template = File(dir, "%(title).70s_%(id)s.%(ext)s").absolutePath
                    val format = if (height == null) "best[ext=mp4]/best" else "bestvideo[height<=${height}]+bestaudio/best[height<=${height}]/best"
                    val request = YoutubeDLRequest(url).apply {
                        addOption("--no-playlist"); addOption("-f", format)
                        addOption("--merge-output-format", "mp4"); addOption("-o", template)
                        addOption("--no-warnings")
                    }
                    YoutubeDL.getInstance().execute(request)
                    val file = dir.listFiles()?.filter { it.isFile && it.absolutePath !in before && !it.name.endsWith(".part") }
                        ?.maxByOrNull { it.lastModified() }
                        ?: error("下载完成但未找到本次任务生成的文件")
                    val byteCount = file.length()
                    val title = file.nameWithoutExtension
                    val galleryUri = publishToGallery(file)
                    saveHistory(url, title, selected, byteCount, galleryUri)
                    file.delete()
                    success++
                } catch (e: Exception) {
                    failures += "${index + 1}. $url：${e.message ?: "下载失败"}"
                }
                if (index < urls.lastIndex && delaySeconds > 0) {
                    var remaining = delaySeconds * 1000
                    while (remaining > 0 && !batchCancelled) {
                        synchronized(batchMonitor) { while (batchPaused && !batchCancelled) batchMonitor.wait() }
                        val step = minOf(remaining, 250L); Thread.sleep(step); remaining -= step
                    }
                }
            }
            failedBatchUrls = failures.mapNotNull { line -> Regex("https?://[^\\s]+", RegexOption.IGNORE_CASE).find(line)?.value }
            prefs.edit().putString("failed_urls", failedBatchUrls.joinToString("\n")).apply()
            runOnUiThread {
                setMascotState(if (failures.isEmpty()) "success" else "error")
                status.text = "批量任务结束：成功 $success/${urls.size}，失败 ${failures.size}。" +
                    if (failures.isEmpty()) "\n所有成功文件已保存到手机相册 / Movies/tualo。"
                    else "\n" + failures.take(5).joinToString("\n")
                Toast.makeText(this, "批量下载完成：成功 $success，失败 ${failures.size}", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun downloadVideo() {
        val url = linkInput.text?.toString()?.trim().orEmpty()
        val platform = detectPlatform(url)
        if (platform == Platform.INVALID) { status.text = "请先输入有效的 X 或 Bilibili 视频链接"; return }
        if (platform == Platform.PIXIV) {
            status.text = "正在下载 Pixiv 内容…"
            worker.execute {
                try {
                    val service = PixivDownloader(this)
                    val artwork = runCatching { service.fetchArtwork(url) }.getOrNull()
                    if (artwork != null) {
                        val uri = service.downloadArtwork(url)
                        saveHistory(url, artwork.title, "原图", runCatching { contentResolver.openFileDescriptor(uri, "r")?.statSize ?: 0L }.getOrDefault(0L), uri.toString())
                        runOnUiThread { status.text = "Pixiv 原图已保存到手机相册。" }
                    } else {
                        val temp = File(cacheDir, "pixiv_ugoira")
                        val (zip, frames) = service.downloadUgoiraFrames(url, temp)
                        runOnUiThread { status.text = "Ugoira 原始帧已下载：${frames.size} 帧。ZIP：${zip.name}。GIF/MP4 编码仍待接入。" }
                    }
                } catch (e: Exception) { runOnUiThread { status.text = "Pixiv 下载失败：${e.message}" } }
            }
            return
        }
        val selected = quality.selectedItem?.toString().orEmpty()
        val height = Regex("(\\d+)").find(selected)?.groupValues?.get(1)?.toIntOrNull()
        setMascotState("downloading")
        status.text = "正在下载${platform.label}内容，请保持网络连接…"
        worker.execute {
            try {
                val dir = File(cacheDir, "tualo_downloads").apply { mkdirs() }
                val before = dir.listFiles()?.map { it.absolutePath }?.toSet() ?: emptySet()
                val template = File(dir, "%(title).80s_%(id)s.%(ext)s").absolutePath
                val format = if (height == null) "best[ext=mp4]/best" else "bestvideo[height<=${height}]+bestaudio/best[height<=${height}]/best"
                val req = YoutubeDLRequest(url).apply {
                    addOption("--no-playlist"); addOption("-f", format); addOption("--merge-output-format", "mp4"); addOption("-o", template)
                }
                YoutubeDL.getInstance().execute(req)
                val file = dir.listFiles()?.filter { it.isFile && it.absolutePath !in before && !it.name.endsWith(".part") }?.maxByOrNull { it.lastModified() } ?: error("未找到本次下载生成的文件")
                val saved = publishToGallery(file)
                saveHistory(url, currentTitle, selected, file.length(), saved)
                file.delete()
                runOnUiThread { setMascotState("success"); status.text = "下载完成！已保存到手机相册 / Movies/tualo/${file.name}"; Toast.makeText(this, "视频已保存到相册", Toast.LENGTH_LONG).show() }
            } catch (e: Exception) { runOnUiThread { setMascotState("error"); status.text = "下载失败：${e.message ?: "请检查链接或网络"}" } }
        }
    }

    private fun publishToGallery(source: File): String {
        val mime = when (source.extension.lowercase()) { "webm" -> "video/webm"; "mkv" -> "video/x-matroska"; else -> "video/mp4" }
        val values = ContentValues().apply { put(MediaStore.MediaColumns.DISPLAY_NAME, source.name); put(MediaStore.MediaColumns.MIME_TYPE, mime); put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/tualo") }
        val uri = contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values) ?: error("无法创建相册视频")
        try {
            contentResolver.openOutputStream(uri)?.use { out -> FileInputStream(source).use { it.copyTo(out) } } ?: error("无法写入下载文件")
            return uri.toString()
        } catch (e: Exception) {
            contentResolver.delete(uri, null, null)
            throw e
        }
    }

    private fun readHistory(): MutableList<JSONObject> {
        if (!prefs.contains("history_json")) {
            val migrated = mutableListOf<JSONObject>()
            (prefs.getString("items", "") ?: "").lines().filter { it.isNotBlank() }.forEach { row ->
                val p = row.split('\t')
                if (p.size >= 6) migrated.add(JSONObject().apply {
                    put("time", p[0].toLongOrNull() ?: 0L); put("title", p[1]); put("quality", p[2])
                    put("bytes", p[3].toLongOrNull() ?: 0L); put("url", p[4]); put("uri", p[5])
                    put("platform", detectPlatform(p[4]).label); put("status", "success")
                })
            }
            writeHistory(migrated.take(500))
            return migrated.take(500).toMutableList()
        }
        val raw = prefs.getString("history_json", "[]") ?: "[]"
        return runCatching { val a = org.json.JSONArray(raw); MutableList(a.length()) { a.getJSONObject(it) } }.getOrDefault(mutableListOf())
    }
    private fun writeHistory(items: List<JSONObject>) {
        val a = org.json.JSONArray(); items.forEach { a.put(it) }; prefs.edit().putString("history_json", a.toString()).apply()
    }
    private fun saveHistory(url: String, title: String, q: String, bytes: Long, uri: String) {
        val item = JSONObject().apply {
            put("time", System.currentTimeMillis()); put("title", title); put("quality", q)
            put("bytes", bytes); put("url", url); put("uri", uri)
            put("platform", detectPlatform(url).label); put("status", "success")
        }
        val list = readHistory(); list.add(0, item); writeHistory(list.take(500))
    }

    private fun showHistory() {
        content.removeAllViews(); content.addView(label("下载历史", 24, primaryText, true))
        val entries = readHistory()
        if (entries.isEmpty()) content.addView(label("暂无下载记录", 14, secondaryText, false))
        entries.forEachIndexed { index, item ->
            val date = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(item.optLong("time")))
            val size = android.text.format.Formatter.formatFileSize(this, item.optLong("bytes"))
            val card = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12),dp(12),dp(12),dp(8)); setBackgroundColor(panelColor) }
            card.addView(label(item.optString("title", "未命名文件"), 15, primaryText, true))
            card.addView(label("${item.optString("platform", "媒体")} · ${item.optString("quality", "自动")} · $size", 12, secondaryText, false))
            card.addView(label(date, 12, secondaryText, false))
            val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            actions.addView(MaterialButton(this).apply { text = "打开文件"; setOnClickListener { val u = Uri.parse(item.optString("uri")); try { startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(u, contentResolver.getType(u) ?: "*/*").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)) } catch (_: Exception) { Toast.makeText(this@MainActivity, "无法打开该文件", Toast.LENGTH_SHORT).show() } } })
            actions.addView(MaterialButton(this).apply { text = "删除记录"; setOnClickListener { val list = readHistory().toMutableList(); list.removeAt(index); writeHistory(list); showHistory() } })
            card.addView(actions); content.addView(card, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        }
        content.addView(MaterialButton(this).apply { text = "重试上次批量失败项"; isEnabled = (prefs.getString("failed_urls", "") ?: "").isNotBlank(); setOnClickListener { linkInput.setText(prefs.getString("failed_urls", "")); showHome(); downloadBatch() } })
        content.addView(MaterialButton(this).apply { text = "清空下载历史"; setOnClickListener { writeHistory(emptyList()); showHistory() } })
        content.addView(menuItem("返回首页") { showHome() })
    }

    private fun applySavedTheme() {
        val mode = when (themePrefs.getString("mode", "system")) {
            "light" -> AppCompatDelegate.MODE_NIGHT_NO
            "dark" -> AppCompatDelegate.MODE_NIGHT_YES
            else -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
        }
        AppCompatDelegate.setDefaultNightMode(mode)
    }
    private fun showThemeChooser() {
        val choices = arrayOf("跟随系统", "浅色模式", "深色模式")
        val values = arrayOf("system", "light", "dark")
        val current = values.indexOf(themePrefs.getString("mode", "system")).coerceAtLeast(0)
        android.app.AlertDialog.Builder(this).setTitle("选择外观主题")
            .setSingleChoiceItems(choices, current) { dialog, which ->
                themePrefs.edit().putString("mode", values[which]).apply()
                applySavedTheme(); dialog.dismiss(); recreate()
            }.setNegativeButton("取消", null).show()
    }

    private fun setMascotState(state: String) {
        if (!::mascot.isInitialized) return
        val res = when (state) {
            "downloading" -> R.drawable.mascot_downloading
            "success" -> R.drawable.mascot_success
            "error" -> R.drawable.mascot_error
            "paused" -> R.drawable.mascot_paused
            "batch" -> R.drawable.mascot_batch
            "link" -> R.drawable.mascot_link
            "retry" -> R.drawable.mascot_retry
            else -> R.drawable.mascot_idle
        }
        mascot.setImageResource(res)
    }

    private fun showHome() { buildUi() }
    private fun showHelp() { Toast.makeText(this, "仅用于下载你有权保存的公开内容；受保护或需要登录的内容可能无法解析。", Toast.LENGTH_LONG).show() }
    private fun openDownloads() { val i = Intent(android.app.DownloadManager.ACTION_VIEW_DOWNLOADS); try { startActivity(i) } catch (_: Exception) { Toast.makeText(this, "请在系统文件管理器中打开 Download/XDownloader", Toast.LENGTH_LONG).show() } }
    private enum class Platform(val label: String) { X("X"), BILIBILI("Bilibili"), PIXIV("Pixiv"), INVALID("未知平台") }

    private fun detectPlatform(url: String): Platform = runCatching {
        val u = Uri.parse(url.trim())
        if (u.scheme != "https") return@runCatching Platform.INVALID
        when (u.host?.lowercase()) {
            "x.com", "www.x.com", "twitter.com", "www.twitter.com" -> Platform.X
            "bilibili.com", "www.bilibili.com", "m.bilibili.com", "b23.tv", "www.b23.tv", "space.bilibili.com" -> Platform.BILIBILI
            "pixiv.net", "www.pixiv.net", "m.pixiv.net" -> Platform.PIXIV
            else -> Platform.INVALID
        }
    }.getOrDefault(Platform.INVALID)
    private fun menuItem(text: String, action: () -> Unit) = TextView(this).apply { this.text = text; textSize = 15f; setTextColor(Color.WHITE); setPadding(0, dp(20), 0, dp(20)); setOnClickListener { action() } }
    private fun label(text: String, size: Int, color: Int, bold: Boolean) = TextView(this).apply { this.text = text; textSize = size.toFloat(); setTextColor(color); if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD) }
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onDestroy() { worker.shutdown(); super.onDestroy() }
}


/** Lightweight GIF mascot view used for the active-download animation. */
class GifMascotView(context: android.content.Context) : View(context) {
    private val movie: android.graphics.Movie? = try {
        context.resources.openRawResource(com.example.xvideodownloader.R.drawable.mascot_downloading).use { android.graphics.Movie.decodeStream(it) }
    } catch (_: Exception) { null }
    private val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG or android.graphics.Paint.FILTER_BITMAP_FLAG)
    private var started = 0L
    override fun onDraw(canvas: android.graphics.Canvas) {
        super.onDraw(canvas)
        val m = movie ?: return
        if (started == 0L) started = android.os.SystemClock.uptimeMillis()
        val duration = if (m.duration() > 0) m.duration() else 960
        val rel = ((android.os.SystemClock.uptimeMillis() - started) % duration).toInt()
        m.setTime(rel)
        val scale = minOf(width.toFloat() / m.width(), height.toFloat() / m.height())
        val save = canvas.save()
        canvas.translate((width - m.width() * scale) / 2f, (height - m.height() * scale) / 2f)
        canvas.scale(scale, scale)
        m.draw(canvas, 0f, 0f, paint)
        canvas.restoreToCount(save)
        postInvalidateDelayed(40)
    }
}
