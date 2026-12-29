package com.example.xvideodownloader

import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.*
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.core.net.toUri
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import androidx.drawerlayout.widget.DrawerLayout
import com.google.android.material.button.MaterialButton
import com.google.android.material.tabs.TabLayout
import com.yausername.youtubedl_android.YoutubeDL
import java.text.SimpleDateFormat
import java.util.*
import kotlin.concurrent.thread
import org.json.JSONObject

open class MainActivity : AppCompatActivity() {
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

    private lateinit var tabs: TabLayout
    private val activePreview by lazy { previewView(this, 180).apply { visibility = View.GONE } }
    private val input by lazy { EditText(this) }
    private val interval by lazy { EditText(this) }
    private val mediaPanel by lazy {
        LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    }
    private val mediaChoices = mutableMapOf<Int, Pair<Spinner, List<String>>>()
    private var restoredChoices = ""

    private fun showItems(post: XPost?) {
        mediaPanel.removeAllViews()
        mediaChoices.clear()
        restoredChoices = ""
        if (post == null) return
        post.items.forEach { item ->
            val menu = item.menu()
            val spinner = Spinner(this)
            options(spinner, menu.values.toList())
            item.previewUrl()?.let { address ->
                val image = previewView(this, 156)
                mediaPanel.addView(image)
                displayPreview(image, address)
            }
            val title = label("第 ${item.index} 项 · ${item.kind}")
            if (item.sources.any { it.extension == "mp4" }) {
                mediaPanel.addView(
                    row(
                        title,
                        button("▶ 预览") {
                            val selected =
                                menu.keys.elementAt(spinner.selectedItemPosition.coerceAtLeast(0))
                            val source =
                                runCatching {
                                        item.select(selected, quality.selectedItem.toString())
                                    }
                                    .getOrNull()
                            val video =
                                source?.takeIf { it.extension == "mp4" }
                                    ?: item.sources.first { it.extension == "mp4" }
                            playPreview(this, video.url.toString().toUri())
                        },
                    )
                )
            } else mediaPanel.addView(title)
            mediaPanel.addView(spinner)
            mediaChoices[item.index] = spinner to menu.keys.toList()
        }
        if (post.items.any { it.animated && it.sources.none { s -> s.extension == "gif" } })
            mediaPanel.addView(label("X 仅提供视频源，将按所选分辨率转换为 GIF。", 13, muted))
    }

    private fun showAlbum(album: Album) {
        mediaPanel.addView(label("按发布顺序保存平台提供的高清图片，不二次压缩。", 13, muted))
        mediaPanel.addView(
            button("一键下载全部原图（${album.photos.size} 张）", primary = true) {
                if (start.isEnabled) submit("album:${album.id}:all")
            }
        )
        album.photos.forEachIndexed { i, photo ->
            val address = photo.sources.firstOrNull()
            if (address == null) mediaPanel.addView(label("第 ${i+1} 张 · 暂不可用"))
            else {
                val view = previewView(this, 176)
                view.contentDescription = "图集第 ${i+1} 张"
                mediaPanel.addView(view)
                displayPreview(view, address)
                mediaPanel.addView(
                    button("下载第 ${i+1} 张  ${photo.size}") {
                        if (start.isEnabled) submit("album:${album.id}:$i")
                    }
                )
            }
        }
    }

    private fun selection(): String {
        if (mediaChoices.isEmpty()) return restoredChoices
        val json = JSONObject()
        mediaChoices.forEach { (index, pair) ->
            json.put(
                index.toString(),
                pair.second[pair.first.selectedItemPosition.coerceAtLeast(0)],
            )
        }
        return json.toString()
    }

    private val quality by lazy { Spinner(this) }
    private val animation by lazy { Spinner(this) }
    private val status by lazy { label("", 14) }
    private val bar by lazy { ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal) }
    private val start by lazy { button("粘贴并下载", primary = true) { pasteAndDownload() } }
    private val current by lazy { button("下载输入栏中的链接") { if (start.isEnabled) submit() } }
    private val parse by lazy { button("解析作品") { inspect() } }
    private val pause by lazy {
        button("暂停") {
            DownloadService.control.toggle()
            refreshButtons()
        }
    }
    private val cancel by lazy {
        button("取消下载") {
            DownloadService.control.cancel()
            refreshButtons()
        }
    }
    private val controls by lazy { row(pause, cancel) }
    private val restore by lazy {
        button("恢复中断任务") {
            val raw =
                listOf("active_failures", "pending").joinToString("\n") {
                    prefs.getString(it, "").orEmpty()
                }
            input.setText(raw.trim())
            restoredChoices = prefs.getString("resume_media", "").orEmpty()
            val q =
                prefs.getString("resume_quality", null)?.takeUnless { it == "自动" } ?: BEST_QUALITY
            val choices = (defaults + q).distinct()
            options(quality, choices)
            quality.setSelection(choices.indexOf(q))
            animation.setSelection(
                if (prefs.getString("resume_animation", "MP4") == "GIF") 1 else 0
            )
            interval.setText(String.format(Locale.ROOT, "%d", prefs.getInt("resume_interval", 5)))
            submit()
        }
    }
    private var advancedPanel: View? = null
    private var inspecting = false
    private var pending: Intent? = null
    private val defaults = listOf(BEST_QUALITY, "1080P", "720P", "480P", "360P")

    private fun dp(n: Int) = (n * resources.displayMetrics.density).toInt()

    private fun label(value: String, size: Int = 15, color: Int = ink) =
        TextView(this).apply {
            text = value
            textSize = size.toFloat()
            setTextColor(color)
            setPadding(0, dp(6), 0, dp(6))
        }

    private fun button(value: String, primary: Boolean = false, action: () -> Unit) =
        MaterialButton(this).apply {
            text = value
            if (!primary) {
                backgroundTintList = android.content.res.ColorStateList.valueOf(panel)
                setTextColor(
                    android.content.res.ColorStateList(
                        arrayOf(intArrayOf(-android.R.attr.state_enabled), intArrayOf()),
                        intArrayOf(muted, ink),
                    )
                )
            }
            cornerRadius = dp(12)
            elevation = 0f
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
        // The three tools share one activity so switching tabs preserves their state.
        val scroll =
            ScrollView(this).apply {
                setBackgroundColor(if (dark) Color.rgb(19, 26, 37) else Color.rgb(244, 248, 253))
            }
        val shell =
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundColor(if (dark) Color.rgb(19, 26, 37) else Color.rgb(244, 248, 253))
            }
        ViewCompat.setOnApplyWindowInsetsListener(shell) { view, windows ->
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
        val drawer = DrawerLayout(this)
        drawer.addView(shell, DrawerLayout.LayoutParams(-1, -1))
        val menu = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        val side =
            ScrollView(this).apply {
                setBackgroundColor(panel)
                addView(menu)
            }
        ViewCompat.setOnApplyWindowInsetsListener(side) { v, w ->
            val pad =
                w.getInsets(
                    WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
                )
            v.setPadding(
                dp(16) + pad.left,
                dp(20) + pad.top,
                dp(16) + pad.right,
                dp(16) + pad.bottom,
            )
            w
        }
        drawer.addView(side, DrawerLayout.LayoutParams(dp(284), -1, Gravity.START))
        fun item(name: String, action: () -> Unit) {
            menu.addView(
                button(name) {
                        drawer.closeDrawer(side)
                        action()
                    }
                    .apply { gravity = Gravity.START or Gravity.CENTER_VERTICAL }
            )
        }
        item("日志") { ErrorLog.show(this) }
        item("下载历史") { showHistory() }
        item("设置") { settings() }
        item("软件更新") { showAbout() }
        val back =
            object : OnBackPressedCallback(false) {
                override fun handleOnBackPressed() {
                    drawer.closeDrawer(side)
                }
            }
        onBackPressedDispatcher.addCallback(this, back)
        drawer.addDrawerListener(
            object : DrawerLayout.SimpleDrawerListener() {
                override fun onDrawerOpened(drawerView: View) {
                    back.isEnabled = true
                }

                override fun onDrawerClosed(drawerView: View) {
                    back.isEnabled = false
                }
            }
        )
        val top =
            LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                setBackgroundColor(panel)
                elevation = dp(2).toFloat()
            }
        top.addView(
            button("☰") {
                    androidx.core.view.WindowCompat.getInsetsController(window, scroll)
                        .hide(WindowInsetsCompat.Type.ime())
                    drawer.openDrawer(side)
                }
                .apply {
                    setPadding(0, 0, 0, 0)
                    contentDescription = "打开侧边栏"
                    textSize = 23f
                },
            LinearLayout.LayoutParams(dp(52), dp(56)),
        )
        val pages = listOf<View>(scroll, SearchPane(this).create(), ConversionPane(this).create())
        val frame = FrameLayout(this)
        pages.forEachIndexed { i, v ->
            v.isVisible = i == 0
            frame.addView(v, FrameLayout.LayoutParams(-1, -1))
        }
        tabs =
            TabLayout(this).apply {
                tabMode = TabLayout.MODE_FIXED
                setBackgroundColor(panel)
                val accent = if (dark) Color.rgb(130, 191, 255) else Color.rgb(31, 103, 215)
                setSelectedTabIndicatorColor(accent)
                setTabTextColors(muted, accent)
                listOf("下载", "搜图", "文件转换").forEach { addTab(newTab().setText(it)) }
                addOnTabSelectedListener(
                    object : TabLayout.OnTabSelectedListener {
                        override fun onTabSelected(tab: TabLayout.Tab) {
                            androidx.core.view.WindowCompat.getInsetsController(window, scroll)
                                .hide(WindowInsetsCompat.Type.ime())
                            pages.forEachIndexed { i, page ->
                                page.animate().cancel()
                                page.isVisible = i == tab.position
                                if (page.isVisible) {
                                    page.alpha = 0.35f
                                    page.translationY = dp(9).toFloat()
                                    page
                                        .animate()
                                        .alpha(1f)
                                        .translationY(0f)
                                        .setDuration(180)
                                        .start()
                                }
                            }
                        }

                        override fun onTabUnselected(tab: TabLayout.Tab) {}

                        override fun onTabReselected(tab: TabLayout.Tab) {
                            when (val page = pages[tab.position]) {
                                is ScrollView -> page.smoothScrollTo(0, 0)
                                is ListView -> page.smoothScrollToPosition(0)
                            }
                        }
                    }
                )
                getTabAt(saved?.getInt("tab") ?: 0)?.select()
            }
        top.addView(tabs, LinearLayout.LayoutParams(0, dp(56), 1f))
        shell.addView(top)
        shell.addView(frame, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(drawer)
        body.addView(activePreview)
        DownloadService.preview.observe(this) { source ->
            activePreview.isVisible = source != null
            activePreview.setOnClickListener(null)
            activePreview.isClickable = false
            if (source != null) {
                displayPreview(activePreview, source)
                if (source.startsWith("content://") && source.contains("/video/")) {
                    activePreview.setOnClickListener { playPreview(this, source.toUri()) }
                }
            }
        }
        body.addView(status.apply { gravity = Gravity.START })
        body.addView(bar)
        body.addView(controls)
        body.addView(restore)

        val supported = label("支持 $PLATFORMS", 13, muted)
        body.addView(
            input.apply {
                hint = "粘贴作品链接或分享文本，可批量下载"
                minLines = 3
                maxLines = 6
                gravity = Gravity.TOP
                inputType =
                    InputType.TYPE_CLASS_TEXT or
                        InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                        InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                setPadding(dp(12), dp(12), dp(12), dp(12))
                background =
                    android.graphics.drawable.GradientDrawable().apply {
                        setColor(panel)
                        cornerRadius = dp(16).toFloat()
                        setStroke(
                            dp(1),
                            if (dark) Color.rgb(56, 73, 92) else Color.rgb(212, 225, 242),
                        )
                    }
                doAfterTextChanged { text ->
                    current.isVisible = !text.isNullOrBlank()
                    val first = sharedUrls(text ?: "").firstOrNull()
                    val platform = first?.let(::detectPlatform)
                    supported.text =
                        if (platform != null && platform != Platform.INVALID)
                            "已识别首条链接 · ${platform.label}"
                        else "支持 $PLATFORMS"
                    activePreview.isVisible = false
                    showItems(null)
                    options(quality, defaults)
                    quality.setSelection(0)
                    refreshButtons()
                }
            }
        )
        body.addView(
            row(
                button("粘贴") {
                    val value = clipboardText()
                    if (value.isNotBlank()) input.setText(value)
                    else render(State("剪贴板为空，请先复制作品链接"))
                },
                parse,
                button("清空") { input.text.clear() },
            )
        )
        body.addView(start, LinearLayout.LayoutParams(-1, dp(60)))
        body.addView(supported)
        body.addView(mediaPanel)
        val advanced =
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                visibility = View.GONE
            }
        lateinit var expand: MaterialButton
        expand =
            button("下载选项  ＋") {
                android.transition.TransitionManager.beginDelayedTransition(
                    body,
                    android.transition.AutoTransition().setDuration(165),
                )
                advanced.isVisible = !advanced.isVisible
                expand.text = if (advanced.isVisible) "下载选项  －" else "下载选项  ＋"
            }
        body.addView(expand)
        body.addView(advanced)
        advancedPanel = advanced
        advanced.addView(row(label("视频画质上限"), label("Pixiv 动图格式")))
        options(quality, defaults)
        options(animation, listOf("MP4", "GIF"))
        advanced.addView(row(quality, animation))
        advanced.addView(
            row(
                label("批量间隔（秒）"),
                interval.apply {
                    inputType = InputType.TYPE_CLASS_NUMBER
                    hint = "0–3600"
                    setText(saved?.getString("delay") ?: prefs.getInt("interval", 5).toString())
                },
            )
        )
        body.addView(current)
        body.addView(label("视频保存至 Movies/tualo，图片及 GIF 保存至 Pictures/tualo。", 13, muted))
        input.setText(saved?.getString("input") ?: shared(intent))
        restoredChoices = saved?.getString("media").orEmpty()
        if (restoredChoices.isNotBlank()) mediaPanel.addView(label("已保留媒体选择，重新解析可修改。"))
        animation.setSelection(saved?.getInt("anim") ?: prefs.getInt("anim135", 1))
        quality.setSelection(defaults.indexOf(saved?.getString("quality")).coerceAtLeast(0))
        pending =
            saved?.let {
                androidx.core.os.BundleCompat.getParcelable(it, "pending", Intent::class.java)
            }
        DownloadService.state.observe(this) { render(it) }
        if (saved?.getBoolean("settings_open") == true) settings()
        AppUpdates.status.observe(this) { update ->
            if (
                update.ready != null &&
                    update != lastPrompt &&
                    aboutDialog?.isShowing != true &&
                    !isFinishing
            ) {
                lastPrompt = update
                showAbout()
            }
        }
        if (
            saved == null &&
                this !is WidgetDownloadActivity &&
                prefs.getBoolean("check_on_start", false)
        )
            AppUpdates.checkNow(this)
    }

    private fun shared(i: Intent) =
        when (i.action) {
            Intent.ACTION_VIEW -> i.dataString
            Intent.ACTION_SEND -> i.getStringExtra(Intent.EXTRA_TEXT)
            else -> null
        }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        shared(intent)?.let {
            tabs.getTabAt(0)?.select()
            input.setText(it)
        }
    }

    override fun onSaveInstanceState(out: Bundle) {
        out.putBoolean("settings_open", settingsDialog?.isShowing == true)
        out.putInt("tab", tabs.selectedTabPosition)
        out.putString("input", input.text.toString())
        out.putString("delay", interval.text.toString())
        out.putString("media", selection())
        out.putString("quality", quality.selectedItem?.toString())
        out.putInt("anim", animation.selectedItemPosition)
        out.putParcelable("pending", pending)
        super.onSaveInstanceState(out)
    }

    private fun refreshButtons() {
        val state = DownloadService.state.value ?: return
        start.isEnabled = !state.busy && !inspecting && pending == null
        current.isEnabled = start.isEnabled
        parse.isEnabled = start.isEnabled
        start.text = if (state.busy) "正在下载…" else "粘贴并下载"
        pause.text = if (DownloadService.control.paused) "继续" else "暂停"
        pause.isEnabled = !DownloadService.control.cancelled
        cancel.isEnabled = !DownloadService.control.cancelled
        controls.visibility = if (state.busy) View.VISIBLE else View.GONE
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
        bar.isVisible = s.busy && !DownloadService.control.paused
        bar.isIndeterminate = s.progress < 0
        if (s.progress >= 0) bar.progress = s.progress
        refreshButtons()
    }

    private fun clipboardText(): String =
        runCatching {
                val clip =
                    getSystemService(android.content.ClipboardManager::class.java).primaryClip
                if (clip == null || clip.itemCount == 0) ""
                else clip.getItemAt(0).text?.toString().orEmpty()
            }
            .getOrDefault("")

    protected fun pasteAndDownload() {
        tabs.getTabAt(0)?.select()
        if (!start.isEnabled || DownloadService.state.value?.busy == true) {
            Toast.makeText(this, "当前任务进行中，请稍后再试", Toast.LENGTH_SHORT).show()
            return
        }
        val raw = clipboardText()
        val urls =
            runCatching { clipboardLinks(raw) }
                .getOrElse {
                    render(State(it.message ?: "请先复制作品链接"))
                    return
                }
        input.setText(urls.joinToString("\n"))
        submit()
    }

    private fun valid(): List<String>? =
        runCatching { links(input.text.toString()) }
            .getOrElse {
                ErrorLog.add(this, "链接检查", it.message.orEmpty())
                render(State(it.message.orEmpty()))
                null
            }

    private fun inspect() {
        val urls = valid() ?: return
        if (urls.size > 1) {
            status.text = getString(R.string.batch_count, urls.size)
            return
        }
        val url = urls.first()
        inspecting = true
        render(State("正在读取作品…", true))
        thread {
            var heights = listOf<Int>()
            var album: Album? = null
            var xPost: XPost? = null
            var cover: String? = null
            val result =
                try {
                    val post = lookupX(url)
                    if (post != null) {
                        xPost = post
                        heights = post.heights
                        State(post.summary)
                    } else if (detectPlatform(url) == Platform.PIXIV) {
                        val work = PixivDownloader(application).inspect(url)
                        cover = work.preview
                        val type = if (work.animated) "动图" else "插画 · 共 ${work.count} 页"
                        State("${work.title} · $type")
                    } else {
                        val target = resolveTarget(url)
                        routeMedia(
                            target,
                            TransferControl(),
                            { a ->
                                album = a
                                State("${a.title} · 图集 · 共 ${a.photos.size} 张")
                            },
                        ) {
                            val engine = YoutubeDL.getInstance()
                            engine.init(application)
                            val data =
                                withBiliFallback(url, TransferControl()) { fallback ->
                                    val request =
                                        application.videoRequest(url, target).apply {
                                            if (fallback)
                                                addOption(
                                                    "--extractor-args",
                                                    "bilibili:single_mp4=80",
                                                )
                                            addOption("--dump-single-json")
                                            addOption("--no-playlist")
                                            if (
                                                detectPlatform(url) == Platform.X &&
                                                    !application.includeSensitive
                                            )
                                                addOption("--age-limit", "17")
                                            addOption("--no-warnings")
                                        }
                                    videoDetails(engine.execute(request).out)
                                }
                            cover = data.optString("thumbnail")
                            val formats = data.getJSONArray("formats")
                            heights =
                                (0 until formats.length())
                                    .map { formats.getJSONObject(it).optInt("height") }
                                    .filter { it > 0 }
                                    .distinct()
                                    .sortedDescending()
                            State(
                                "${detectPlatform(url).label} · ${data.optString("title", "解析成功")}"
                            )
                        }
                    }
                } catch (e: Exception) {
                    ErrorLog.add(
                        application,
                        "解析 · ${detectPlatform(url).label}",
                        downloadError(e.message),
                        e,
                    )
                    State("解析失败：${downloadError(e.message)}")
                }
            runOnUiThread {
                if (isDestroyed || isFinishing) return@runOnUiThread
                inspecting = false
                if (runCatching { links(input.text.toString()) }.getOrNull() != urls)
                    render(State("链接已改变，请重新解析"))
                else {
                    showItems(xPost)
                    album?.let(::showAlbum)
                    cover
                        ?.takeIf { validCover(it) }
                        ?.let {
                            val img = previewView(this, 180)
                            mediaPanel.addView(img)
                            displayPreview(img, it)
                        }
                    mediaPanel.alpha = 0f
                    mediaPanel.animate().alpha(1f).setDuration(220).start()
                    if (heights.isNotEmpty())
                        options(quality, listOf(BEST_QUALITY) + heights.map { "${it}P" })
                    render(result)
                }
            }
        }
    }

    private fun submit(albumChoice: String? = null) {
        val urls = valid() ?: return
        if (
            mediaChoices.isNotEmpty() &&
                mediaChoices.values.all { (spinner, keys) ->
                    keys.getOrNull(spinner.selectedItemPosition) == "skip"
                }
        ) {
            render(State("请至少选择一项媒体"))
            return
        }
        val seconds = interval.text.toString().toIntOrNull()
        if (seconds == null || seconds !in 0..3600) {
            if (advancedPanel?.isVisible == false) advancedPanel?.isVisible = true
            ErrorLog.add(this, "批量设置", "下载间隔应在 0 到 3600 秒之间")
            interval.error = "请输入 0 到 3600"
            return
        }
        prefs
            .edit()
            .putInt("interval", seconds)
            .putInt("anim135", animation.selectedItemPosition)
            .apply()
        pending =
            Intent(this, DownloadService::class.java).apply {
                putStringArrayListExtra("urls", ArrayList(urls))
                putExtra("quality", quality.selectedItem.toString())
                putExtra("media", albumChoice ?: selection())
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
            if (Build.VERSION.SDK_INT >= 33) prefs.edit { putBoolean("asked", true) }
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
            ErrorLog.add(this, "相册权限", "系统未授予存储权限，无法保存文件")
            render(State("此系统需要存储权限才能保存到相册"))
        } else launch()
    }

    private fun launch() {
        val task = pending ?: return
        pending = null
        try {
            start.isEnabled = false
            current.isEnabled = false
            parse.isEnabled = false
            ContextCompat.startForegroundService(this, task)
        } catch (e: Exception) {
            ErrorLog.add(this, "启动下载", e.message.orEmpty(), e)
            render(State("无法启动下载：${e.message}"))
        }
    }

    private var aboutDialog: AlertDialog? = null
    private var lastPrompt: UpdateStatus? = null

    private fun installUpdate(file: java.io.File) {
        try {
            if (Build.VERSION.SDK_INT >= 26 && !packageManager.canRequestPackageInstalls()) {
                Toast.makeText(this, "请允许来自此应用的安装，然后返回点「安装新版」。", Toast.LENGTH_LONG).show()
                startActivity(
                    Intent(
                        android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        "package:$packageName".toUri(),
                    )
                )
                return
            }
            val uri =
                androidx.core.content.FileProvider.getUriForFile(this, "$packageName.updates", file)
            startActivity(
                Intent(Intent.ACTION_VIEW)
                    .setDataAndType(uri, "application/vnd.android.package-archive")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            )
        } catch (e: Exception) {
            ErrorLog.add(this, "版本更新", "无法打开系统安装程序", e)
            Toast.makeText(this, "无法打开系统安装程序", Toast.LENGTH_LONG).show()
        }
    }

    private fun showAbout() {
        if (aboutDialog?.isShowing == true) return
        val edition = if (BuildConfig.DEBUG) "调试版" else "发布版"
        val box =
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(22), dp(8), dp(22), 0)
            }
        box.addView(
            label(
                getString(
                    R.string.about_version,
                    BuildConfig.VERSION_NAME,
                    BuildConfig.VERSION_CODE,
                    edition,
                )
            )
        )
        box.addView(
            androidx.appcompat.widget.SwitchCompat(this).apply {
                text = "每次启动时检查更新"
                setTextColor(ink)
                isChecked = prefs.getBoolean("check_on_start", false)
                setOnCheckedChangeListener { _, value ->
                    prefs.edit { putBoolean("check_on_start", value) }
                }
            }
        )
        box.addView(label("默认手动检查。发现新版会自动下载安装包，可能使用移动数据。", 13, muted))
        val message = label("")
        val checkButton = button("检查更新", primary = true) { AppUpdates.checkNow(this) }
        val install = button("安装新版") { AppUpdates.status.value?.ready?.let(::installUpdate) }
        box.addView(message)
        box.addView(install)
        box.addView(checkButton)
        val repository = getString(R.string.project_url)
        box.addView(label("GitHub 项目仓库", 14, muted))
        box.addView(
            button(repository) {
                    try {
                        startActivity(
                            Intent(Intent.ACTION_VIEW, repository.toUri())
                                .addCategory(Intent.CATEGORY_BROWSABLE)
                        )
                    } catch (_: android.content.ActivityNotFoundException) {
                        getSystemService(android.content.ClipboardManager::class.java)
                            .setPrimaryClip(
                                android.content.ClipData.newPlainText("GitHub", repository)
                            )
                        Toast.makeText(this, "没有可用的浏览器，已复制仓库地址", Toast.LENGTH_LONG).show()
                    }
                }
                .apply {
                    isAllCaps = false
                    textSize = 14f
                    minimumHeight = dp(48)
                    setSingleLine(false)
                    setTextColor(if (dark) Color.rgb(139, 193, 255) else Color.rgb(19, 83, 175))
                    paintFlags = paintFlags or android.graphics.Paint.UNDERLINE_TEXT_FLAG
                }
        )
        val observer =
            androidx.lifecycle.Observer<UpdateStatus> { state ->
                message.text = state.text
                checkButton.isEnabled = !state.busy
                install.isVisible = state.ready != null
                if (state.ready != null) lastPrompt = state
            }
        aboutDialog =
            AlertDialog.Builder(this)
                .setTitle("软件更新")
                .setView(ScrollView(this).apply { addView(box) })
                .setPositiveButton("关闭", null)
                .setOnDismissListener {
                    AppUpdates.status.removeObserver(observer)
                    aboutDialog = null
                }
                .show()
        AppUpdates.status.observe(this, observer)
    }

    private var settingsDialog: android.app.Dialog? = null

    private fun settings() {
        val dialog =
            android.app.Dialog(
                this,
                com.google.android.material.R.style.Theme_MaterialComponents_DayNight_NoActionBar,
            )
        settingsDialog = dialog
        val root =
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundColor(if (dark) Color.rgb(19, 26, 37) else Color.rgb(244, 248, 253))
            }
        val win = dialog.window!!
        androidx.core.view.WindowCompat.setDecorFitsSystemWindows(win, false)
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, w ->
            val b =
                w.getInsets(
                    WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
                )
            v.setPadding(dp(18) + b.left, dp(8) + b.top, dp(18) + b.right, b.bottom)
            w
        }
        root.addView(
            LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(button("‹  返回") { dialog.dismiss() })
                addView(
                    label("   设置", 23).apply {
                        setTypeface(typeface, android.graphics.Typeface.BOLD)
                    }
                )
            }
        )
        val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(ScrollView(this).apply { addView(body) }, LinearLayout.LayoutParams(-1, 0, 1f))
        fun section(name: String) {
            body.addView(label(name, 14, muted).apply { setPadding(dp(4), dp(20), 0, dp(6)) })
        }
        fun entry(name: String, action: () -> Unit) {
            body.addView(
                button(name, action = action).apply {
                    gravity = Gravity.START or Gravity.CENTER_VERTICAL
                    minHeight = dp(56)
                }
            )
        }
        section("外观")
        val modes = listOf("system", "light", "dark")
        val names = arrayOf("跟随系统", "浅色", "深色")
        val selected = modes.indexOf(appearance.getString("mode", "system")).coerceAtLeast(0)
        entry("外观主题    ·    ${names[selected]}") {
            AlertDialog.Builder(this)
                .setTitle("外观主题")
                .setSingleChoiceItems(names, selected) { choice, index ->
                    choice.dismiss()
                    appearance.edit { putString("mode", modes[index]) }
                    dialog.dismiss()
                    applyTheme()
                }
                .show()
        }
        section("内容与账号")
        entry("内容    ·    账号授权与解析选项") { startActivity(Intent(this, AccountsActivity::class.java)) }
        section("文件与存储")
        entry("打开系统相册") {
            runCatching {
                    startActivity(
                        Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_GALLERY)
                    )
                }
                .onFailure { showHistory() }
        }
        entry("系统下载列表") {
            runCatching { startActivity(Intent(android.app.DownloadManager.ACTION_VIEW_DOWNLOADS)) }
                .onFailure { showHistory() }
        }
        body.addView(label("视频保存在 Movies/tualo，图片和 GIF 保存在 Pictures/tualo。", 13, muted))
        section("使用说明")
        body.addView(
            label(
                "支持 $PLATFORMS。复制分享文本后点「粘贴并下载」，默认选择最高可用画质。每批最多 100 条。需要选择画质时，先粘贴并解析，再下载输入栏中的链接。",
                14,
            )
        )
        body.addView(label("长按桌面，在小组件中添加「图捞 · 粘贴并下载」。点击组件会打开应用并读取本次复制的链接。", 14))
        body.addView(label("暂停会保留进度，取消会清除临时文件。删除历史不会删除相册文件。仅保存有权下载的内容。", 14))
        section("版本")
        entry("软件更新    ·    ${BuildConfig.VERSION_NAME}") { showAbout() }
        dialog.setContentView(root)
        dialog.setOnDismissListener { settingsDialog = null }
        dialog.show()
        win.setLayout(-1, -1)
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
                        tabs.getTabAt(0)?.select()
                        input.setText(raw)
                        if (key == "failed_urls" && start.isEnabled) {
                            render(State("准备重试"))
                            submit(
                                prefs.getString("failed_album", "")?.takeIf {
                                    it.startsWith("album:")
                                }
                            )
                        } else Toast.makeText(this, "链接已填入首页", Toast.LENGTH_SHORT).show()
                    }
                )
        }
        if (entries.isEmpty()) box.addView(label("暂无下载记录"))
        val list = ListView(this)
        list.adapter =
            object : BaseAdapter() {
                override fun getCount() = entries.size

                override fun getItem(position: Int) = entries[position]

                override fun getItemId(position: Int) = position.toLong()

                override fun getView(
                    position: Int,
                    convertView: View?,
                    parent: android.view.ViewGroup,
                ): View {
                    val entry = entries[position]
                    val row =
                        convertView as? LinearLayout
                            ?: LinearLayout(this@MainActivity).apply {
                                gravity = Gravity.CENTER_VERTICAL
                                setPadding(0, dp(9), 0, dp(9))
                                addView(
                                    previewView(this@MainActivity, 72),
                                    LinearLayout.LayoutParams(dp(88), dp(72)),
                                )
                                addView(
                                    label("", 13).apply {
                                        maxLines = 5
                                        ellipsize = android.text.TextUtils.TruncateAt.END
                                    },
                                    LinearLayout.LayoutParams(0, -2, 1f).apply {
                                        marginStart = dp(10)
                                    },
                                )
                            }
                    displayPreview(row.getChildAt(0) as ImageView, entry.optString("uri"))
                    val size =
                        android.text.format.Formatter.formatFileSize(
                            this@MainActivity,
                            entry.optLong("bytes"),
                        )
                    (row.getChildAt(1) as TextView).text =
                        "${entry.optString("title")}\n${entry.optString("platform")} · ${entry.optString("quality")} · $size\n${date.format(Date(entry.optLong("time")))}"
                    return row
                }
            }
        list.setOnItemClickListener { _, _, i, _ ->
            val item = entries[i]
            val uri = item.getString("uri").toUri()
            val video =
                runCatching { contentResolver.getType(uri)?.startsWith("video/") == true }
                    .getOrDefault(false)
            val actions = mutableListOf("打开文件", "填入来源链接", "删除记录")
            if (video) actions.add(0, "▶ 播放预览")
            AlertDialog.Builder(this)
                .setTitle(item.optString("title"))
                .setItems(actions.toTypedArray()) { _, choice ->
                    when (choice - if (video) 1 else 0) {
                        -1 -> playPreview(this, uri)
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
                                    ErrorLog.add(this, "打开文件", "文件不存在或无法打开", it)
                                    Toast.makeText(this, "文件不存在或无法打开", Toast.LENGTH_SHORT).show()
                                }
                        1 -> {
                            dialog.dismiss()
                            tabs.getTabAt(0)?.select()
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
