package com.example.xvideodownloader

import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.widget.doAfterTextChanged
import com.google.android.material.button.MaterialButton
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import java.text.SimpleDateFormat
import java.util.*
import kotlin.concurrent.thread
import org.json.JSONObject

class MainActivity : AppCompatActivity() {
    private val prefs by lazy { getSharedPreferences("download_history", MODE_PRIVATE) }
    private val appearance by lazy { getSharedPreferences("appearance", MODE_PRIVATE) }
    private val history by lazy { History(this) }
    private val dark
        get() =
            (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                Configuration.UI_MODE_NIGHT_YES

    private val ink
        get() = if (dark) Color.WHITE else Color.rgb(21, 40, 66)

    private val muted
        get() = if (dark) Color.LTGRAY else Color.rgb(74, 95, 120)

    private val panel
        get() = if (dark) Color.rgb(34, 43, 57) else Color.WHITE

    private val input by lazy { EditText(this) }
    private val interval by lazy { EditText(this) }
    private val quality by lazy { Spinner(this) }
    private val animation by lazy { Spinner(this) }
    private val status by lazy { label("", 14) }
    private val mascot by lazy { ImageView(this) }
    private val gif by lazy { GifMascotView(this) }
    private val bar by lazy { ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal) }
    private val start by lazy { button("下载到相册") { submit() } }
    private val parse by lazy { button("解析作品") { inspect() } }
    private val pause by lazy {
        button("暂停") {
            DownloadService.paused = !DownloadService.paused
            status.text = if (DownloadService.paused) "当前项完成后暂停" else "继续下载"
            refreshButtons()
        }
    }
    private val cancel by lazy {
        button("取消剩余") {
            DownloadService.cancelled = true
            DownloadService.paused = false
            status.text = "当前项完成后停止"
            refreshButtons()
        }
    }
    private val controls by lazy { row(pause, cancel) }
    private val restore by lazy {
        button("恢复上次中断的链接") {
            val raw =
                listOf("active_failures", "pending").joinToString("\n") {
                    prefs.getString(it, "").orEmpty()
                }
            input.setText(raw.trim())
            status.text = "已填入中断的链接，请检查后下载"
        }
    }
    private var inspecting = false
    private var pending: Intent? = null
    private val defaults = listOf("自动", "1080P", "720P", "480P", "360P")

    private fun dp(n: Int) = (n * resources.displayMetrics.density).toInt()

    private fun label(value: String, size: Int = 15, color: Int = ink) =
        TextView(this).apply {
            text = value
            textSize = size.toFloat()
            setTextColor(color)
            setPadding(0, dp(6), 0, dp(6))
        }

    private fun button(value: String, action: () -> Unit) =
        MaterialButton(this).apply {
            text = value
            minWidth = 0
            setOnClickListener { action() }
        }

    private fun row(vararg views: View) =
        LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            views.forEach {
                addView(
                    it,
                    LinearLayout.LayoutParams(0, -2, 1f).apply { setMargins(dp(3), 0, dp(3), 0) },
                )
            }
        }

    private fun options(spinner: Spinner, items: List<String>) {
        spinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, items)
        spinner.minimumHeight = dp(48)
    }

    private fun applyTheme() {
        AppCompatDelegate.setDefaultNightMode(
            when (appearance.getString("mode", "system")) {
                "dark" -> AppCompatDelegate.MODE_NIGHT_YES
                "light" -> AppCompatDelegate.MODE_NIGHT_NO
                else -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
            }
        )
    }

    override fun onCreate(saved: Bundle?) {
        applyTheme()
        super.onCreate(saved)
        androidx.core.view.WindowCompat.setDecorFitsSystemWindows(window, false)
        androidx.core.view.WindowCompat.getInsetsController(window, window.decorView)
            .isAppearanceLightStatusBars = !dark
        val scroll =
            ScrollView(this).apply {
                setBackgroundColor(if (dark) Color.rgb(19, 26, 37) else Color.rgb(244, 248, 253))
            }
        ViewCompat.setOnApplyWindowInsetsListener(scroll) { view, windows ->
            val insets =
                windows.getInsets(
                    WindowInsetsCompat.Type.systemBars() or
                        WindowInsetsCompat.Type.displayCutout() or
                        WindowInsetsCompat.Type.ime()
                )
            view.setPadding(insets.left, insets.top, insets.right, insets.bottom)
            windows
        }
        val body =
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(18), dp(12), dp(18), dp(24))
            }
        scroll.addView(body)
        setContentView(scroll)
        body.addView(
            row(
                label("tualo", 24).apply { paint.isFakeBoldText = true },
                button("历史") { showHistory() },
                button("设置") { settings() },
            )
        )
        body.addView(mascot, LinearLayout.LayoutParams(-1, dp(98)))
        body.addView(gif, LinearLayout.LayoutParams(-1, dp(98)))
        body.addView(status.apply { gravity = Gravity.CENTER })
        body.addView(bar)
        body.addView(controls)
        body.addView(restore)
        body.addView(label("作品链接", 18))
        body.addView(
            input.apply {
                hint = "X、Bilibili 或 Pixiv，可批量粘贴"
                minLines = 3
                maxLines = 6
                gravity = Gravity.TOP
                inputType =
                    InputType.TYPE_CLASS_TEXT or
                        InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                        InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                setPadding(dp(12), dp(12), dp(12), dp(12))
                setBackgroundColor(panel)
                doAfterTextChanged {
                    options(quality, defaults)
                    refreshButtons()
                }
            }
        )
        body.addView(
            row(
                button("粘贴") {
                    val clip =
                        getSystemService(android.content.ClipboardManager::class.java).primaryClip
                    if (clip != null && clip.itemCount > 0)
                        input.setText(clip.getItemAt(0).coerceToText(this))
                },
                parse,
                button("清空") { input.text.clear() },
            )
        )
        body.addView(row(label("视频画质上限"), label("Pixiv 动图格式")))
        options(quality, defaults)
        options(animation, listOf("MP4", "GIF"))
        body.addView(row(quality, animation))
        body.addView(
            row(
                label("批量间隔（秒）"),
                interval.apply {
                    inputType = InputType.TYPE_CLASS_NUMBER
                    hint = "0–3600"
                    setText(saved?.getString("delay") ?: prefs.getInt("interval", 5).toString())
                },
            )
        )
        body.addView(start, LinearLayout.LayoutParams(-1, dp(60)))
        body.addView(label("视频保存至 Movies/tualo，图片及 GIF 保存至 Pictures/tualo。多页插画仅保存第一页。", 13, muted))
        input.setText(saved?.getString("input") ?: shared(intent))
        animation.setSelection(saved?.getInt("anim") ?: prefs.getInt("anim", 0))
        quality.setSelection(defaults.indexOf(saved?.getString("quality")).coerceAtLeast(0))
        pending = saved?.getParcelable("pending")
        DownloadService.state.observe(this) { render(it) }
    }

    private fun shared(i: Intent) =
        when (i.action) {
            Intent.ACTION_VIEW -> i.dataString
            Intent.ACTION_SEND -> i.getStringExtra(Intent.EXTRA_TEXT)
            else -> null
        }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        shared(intent)?.let { input.setText(it) }
    }

    override fun onSaveInstanceState(out: Bundle) {
        out.putString("input", input.text.toString())
        out.putString("delay", interval.text.toString())
        out.putString("quality", quality.selectedItem?.toString())
        out.putInt("anim", animation.selectedItemPosition)
        out.putParcelable("pending", pending)
        super.onSaveInstanceState(out)
    }

    private fun refreshButtons() {
        val state = DownloadService.state.value ?: return
        start.isEnabled = !state.busy && !inspecting && pending == null
        parse.isEnabled = start.isEnabled
        start.text = if (state.busy) "正在下载…" else "下载到相册"
        pause.text = if (DownloadService.paused) "继续" else "暂停"
        pause.isEnabled = !DownloadService.cancelled
        cancel.isEnabled = !DownloadService.cancelled
        controls.visibility = if (state.batch) View.VISIBLE else View.GONE
        restore.visibility =
            if (
                !state.busy &&
                    listOf("pending", "active_failures").any {
                        !prefs.getString(it, "").isNullOrBlank()
                    }
            )
                View.VISIBLE
            else View.GONE
    }

    private fun render(s: State) {
        status.text = s.message
        bar.visibility = if (s.busy) View.VISIBLE else View.GONE
        bar.isIndeterminate = s.progress < 0
        if (s.progress >= 0) bar.progress = s.progress
        gif.visibility = if (s.icon == "downloading") View.VISIBLE else View.GONE
        mascot.visibility = if (gif.visibility == View.VISIBLE) View.GONE else View.VISIBLE
        mascot.setImageResource(
            when (s.icon) {
                "error" -> R.drawable.mascot_error
                "success" -> R.drawable.mascot_success
                "paused" -> R.drawable.mascot_paused
                "link" -> R.drawable.mascot_link
                "retry" -> R.drawable.mascot_retry
                "batch" -> R.drawable.mascot_batch
                else -> R.drawable.mascot_idle
            }
        )
        refreshButtons()
    }

    private fun valid(): List<String>? =
        runCatching { links(input.text.toString()) }
            .getOrElse {
                render(State(it.message.orEmpty(), "error"))
                null
            }

    private fun inspect() {
        val urls = valid() ?: return
        if (urls.size > 1) {
            status.text = "已识别 ${urls.size} 条不同链接，下载时将逐一解析"
            return
        }
        val url = urls.first()
        inspecting = true
        render(State("正在读取作品…", "link", true))
        thread {
            var heights = listOf<Int>()
            val result =
                try {
                    if (detectPlatform(url) == Platform.PIXIV) {
                        val work = PixivDownloader(application).inspect(url)
                        val type = if (work.animated) "动图" else "插画 · 共 ${work.count} 页"
                        State("${work.title} · $type", "success")
                    } else {
                        val engine = YoutubeDL.getInstance()
                        engine.init(application)
                        val request =
                            YoutubeDLRequest(url).apply {
                                addOption("--dump-single-json")
                                addOption("--no-playlist")
                                addOption("--no-warnings")
                            }
                        val data = JSONObject(engine.execute(request).out)
                        val formats = data.getJSONArray("formats")
                        heights =
                            (0 until formats.length())
                                .map { formats.getJSONObject(it).optInt("height") }
                                .filter { it > 0 }
                                .distinct()
                                .sortedDescending()
                        State(data.optString("title", "解析成功"), "success")
                    }
                } catch (e: Exception) {
                    State("解析失败：${e.message?.takeLast(180)}", "error")
                }
            runOnUiThread {
                if (isDestroyed || isFinishing) return@runOnUiThread
                inspecting = false
                if (runCatching { links(input.text.toString()) }.getOrNull() != urls)
                    render(State("链接已改变，请重新解析"))
                else {
                    if (heights.isNotEmpty())
                        options(quality, listOf("自动") + heights.map { "${it}P" })
                    render(result)
                }
            }
        }
    }

    private fun submit() {
        val urls = valid() ?: return
        val seconds = interval.text.toString().toIntOrNull()
        if (seconds == null || seconds !in 0..3600) {
            interval.error = "请输入 0 到 3600"
            return
        }
        prefs
            .edit()
            .putInt("interval", seconds)
            .putInt("anim", animation.selectedItemPosition)
            .apply()
        pending =
            Intent(this, DownloadService::class.java).apply {
                putStringArrayListExtra("urls", ArrayList(urls))
                putExtra("quality", quality.selectedItem.toString())
                putExtra("animation", animation.selectedItem.toString())
                putExtra("interval", seconds)
            }
        refreshButtons()
        val permission =
            when {
                Build.VERSION.SDK_INT <= 28 -> android.Manifest.permission.WRITE_EXTERNAL_STORAGE
                Build.VERSION.SDK_INT >= 33 && !prefs.getBoolean("asked", false) ->
                    android.Manifest.permission.POST_NOTIFICATIONS
                else -> null
            }
        if (
            permission != null &&
                checkSelfPermission(permission) != PackageManager.PERMISSION_GRANTED
        ) {
            if (Build.VERSION.SDK_INT >= 33) prefs.edit().putBoolean("asked", true).apply()
            requestPermissions(arrayOf(permission), 42)
        } else launch()
    }

    override fun onRequestPermissionsResult(
        code: Int,
        permissions: Array<out String>,
        results: IntArray,
    ) {
        super.onRequestPermissionsResult(code, permissions, results)
        if (code != 42) return
        if (
            Build.VERSION.SDK_INT <= 28 &&
                results.firstOrNull() != PackageManager.PERMISSION_GRANTED
        ) {
            pending = null
            render(State("此系统需要存储权限才能保存到相册", "error"))
        } else launch()
    }

    private fun launch() {
        val task = pending ?: return
        pending = null
        try {
            start.isEnabled = false
            parse.isEnabled = false
            ContextCompat.startForegroundService(this, task)
        } catch (e: Exception) {
            render(State("无法启动下载：${e.message}", "error"))
        }
    }

    private fun settings() {
        AlertDialog.Builder(this)
            .setTitle("设置与帮助")
            .setItems(arrayOf("外观主题", "打开系统相册", "系统下载列表", "使用说明")) { _, i ->
                when (i) {
                    0 -> {
                        val modes = listOf("system", "light", "dark")
                        AlertDialog.Builder(this)
                            .setTitle("外观主题")
                            .setSingleChoiceItems(
                                arrayOf("跟随系统", "浅色", "深色"),
                                modes.indexOf(appearance.getString("mode", "system")),
                            ) { dialog, index ->
                                appearance.edit().putString("mode", modes[index]).apply()
                                dialog.dismiss()
                                applyTheme()
                            }
                            .show()
                    }
                    1 ->
                        runCatching {
                                startActivity(
                                    Intent(Intent.ACTION_MAIN)
                                        .addCategory(Intent.CATEGORY_APP_GALLERY)
                                )
                            }
                            .onFailure { showHistory() }
                    2 ->
                        runCatching {
                                startActivity(
                                    Intent(android.app.DownloadManager.ACTION_VIEW_DOWNLOADS)
                                )
                            }
                            .onFailure { showHistory() }
                    else ->
                        AlertDialog.Builder(this)
                            .setTitle("使用说明")
                            .setMessage(
                                "仅保存有权下载的公开内容。每批最多 100 条，可直接下载。画质选项为上限，自动模式优先最高可用画质。\n\n暂停与取消在当前作品完成后生效。进程中断后可重新提交剩余链接，当前文件从头下载。删除历史不会删除相册文件。"
                            )
                            .setPositiveButton("知道了", null)
                            .show()
                }
            }
            .show()
    }

    private fun showHistory() {
        val entries = history.read()
        val date = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault())
        val box =
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(12), 0, dp(12), 0)
            }
        val dialog =
            AlertDialog.Builder(this)
                .setTitle("下载历史 · ${entries.size}")
                .setView(box)
                .setPositiveButton("关闭", null)
                .setNegativeButton("清空记录") { _, _ ->
                    AlertDialog.Builder(this)
                        .setMessage("清空所有下载记录？相册文件会保留。")
                        .setPositiveButton("清空") { _, _ -> history.clear() }
                        .setNegativeButton("取消", null)
                        .show()
                }
                .create()
        for ((key, title) in listOf("failed_urls" to "重试失败项", "skipped" to "填入已取消项")) {
            val raw = prefs.getString(key, "").orEmpty()
            if (raw.isNotBlank())
                box.addView(
                    button(title) {
                        dialog.dismiss()
                        input.setText(raw)
                        if (key == "failed_urls" && start.isEnabled) {
                            render(State("准备重试", "retry"))
                            submit()
                        } else Toast.makeText(this, "链接已填入首页", Toast.LENGTH_SHORT).show()
                    }
                )
        }
        if (entries.isEmpty()) box.addView(label("暂无下载记录"))
        val list = ListView(this)
        list.adapter =
            ArrayAdapter(
                this,
                android.R.layout.simple_list_item_1,
                entries.map {
                    val size =
                        android.text.format.Formatter.formatFileSize(this, it.optLong("bytes"))
                    "${it.optString("title")}\n${it.optString("platform")} · ${it.optString("quality")} · $size\n${date.format(Date(it.optLong("time")))}"
                },
            )
        list.setOnItemClickListener { _, _, i, _ ->
            val item = entries[i]
            val uri = Uri.parse(item.getString("uri"))
            AlertDialog.Builder(this)
                .setTitle(item.optString("title"))
                .setItems(arrayOf("打开文件", "填入来源链接", "删除记录")) { _, choice ->
                    when (choice) {
                        0 ->
                            runCatching {
                                    startActivity(
                                        Intent(Intent.ACTION_VIEW)
                                            .setDataAndType(
                                                uri,
                                                contentResolver.getType(uri) ?: "*/*",
                                            )
                                            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                    )
                                }
                                .onFailure {
                                    Toast.makeText(this, "文件不存在或无法打开", Toast.LENGTH_SHORT).show()
                                }
                        1 -> {
                            dialog.dismiss()
                            input.setText(item.optString("url"))
                        }
                        else -> {
                            history.delete(uri.toString())
                            dialog.dismiss()
                            showHistory()
                        }
                    }
                }
                .show()
        }
        box.addView(list, LinearLayout.LayoutParams(-1, dp(350)))
        dialog.show()
    }
}

class GifMascotView(context: android.content.Context) : View(context) {
    private val movie: android.graphics.Movie? =
        try {
            context.resources
                .openRawResource(com.example.xvideodownloader.R.raw.mascot_animation)
                .use { android.graphics.Movie.decodeStream(it) }
        } catch (_: Exception) {
            null
        }
    private val paint =
        android.graphics.Paint(
            android.graphics.Paint.ANTI_ALIAS_FLAG or android.graphics.Paint.FILTER_BITMAP_FLAG
        )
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
        if (isShown) postInvalidateDelayed(40)
    }
}
