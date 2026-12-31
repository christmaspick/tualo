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
import androidx.drawerlayout.widget.DrawerLayout
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.core.net.toUri
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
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

    private val palette: Palette by lazy { Palette.current(this@MainActivity) }
    private val accent: Int get() = if (dark) palette.night else palette.light
    private var refreshTheme = false
    private val ink
        get() = if (dark) Color.WHITE else Color.rgb(29, 29, 33)

    private val muted
        get() = if (dark) Color.LTGRAY else Color.rgb(85, 86, 96)

    private val panel
        get() = if (dark) Color.rgb(36, 36, 40) else Color.WHITE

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
            val title = label(when (language) { Language.EN -> "Item ${item.index} · ${item.displayKind}"; Language.HANT -> "第 ${item.index} 項 · ${item.displayKind}"; else -> "第 ${item.index} 项 · ${item.displayKind}" })
            if (item.sources.any { it.extension == "mp4" }) {
                mediaPanel.addView(
                    row(
                        title,
                        button(tr("▶ Preview", "▶ 预览", "▶ 預覽")) {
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

    }

    private fun showAlbum(album: Album) {

        mediaPanel.addView(
            button(when (language) { Language.EN -> "Download all originals (${album.photos.size})"; Language.HANT -> "一鍵下載全部原圖（${album.photos.size} 張）"; else -> "一键下载全部原图（${album.photos.size} 张）" }, primary = true) {
                if (start.isEnabled) submit("album:${album.id}:all")
            }
        )
        album.photos.forEachIndexed { i, photo ->
            val address = photo.sources.firstOrNull()
            if (address == null) mediaPanel.addView(label(when (language) { Language.EN -> "Image ${i+1} unavailable"; Language.HANT -> "第 ${i+1} 張 · 暫不可用"; else -> "第 ${i+1} 张 · 暂不可用" }))
            else {
                val view = previewView(this, 176)
                view.contentDescription = when (language) { Language.EN -> "Album image ${i+1}"; Language.HANT -> "圖集第 ${i+1} 張"; else -> "图集第 ${i+1} 张" }
                mediaPanel.addView(view)
                displayPreview(view, address)
                mediaPanel.addView(
                    button(when (language) { Language.EN -> "Download image ${i+1}  ${photo.size}"; Language.HANT -> "下載第 ${i+1} 張  ${photo.size}"; else -> "下载第 ${i+1} 张  ${photo.size}" }) {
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
    private val quickDiameter get() = dp(80)
    private fun icon(drawable:Int, name:String, primary:Boolean=false, click:()->Unit)=
        androidx.appcompat.widget.AppCompatImageButton(this).apply{
          setImageResource(drawable)
          contentDescription=name
          androidx.appcompat.widget.TooltipCompat.setTooltipText(this,name)
          minimumWidth=dp(48)
          minimumHeight=dp(if(primary)60 else 52)
          setPadding(dp(11),dp(11),dp(11),dp(11))
          imageTintList=android.content.res.ColorStateList.valueOf(if(primary) Color.WHITE else accent)
          fun surface(color: Int) = android.graphics.drawable.GradientDrawable().apply {
              if (primary) shape = android.graphics.drawable.GradientDrawable.OVAL
              else cornerRadius = dp(18).toFloat()
              setColor(color)
          }
          val face = surface(if (primary) palette.light else Color.TRANSPARENT)
          if (primary && dark) face.setStroke(dp(1), Color.DKGRAY)
          background = android.graphics.drawable.RippleDrawable(
              android.content.res.ColorStateList.valueOf(if (primary || dark) 0x40ffffff else 0x20000000),
              face, surface(Color.WHITE)
          )
          if (primary) {
              val pad = (quickDiameter - dp(32)) / 2
              setPadding(pad, pad, pad, pad)
              scaleType = ImageView.ScaleType.FIT_CENTER
              elevation = dp(3).toFloat()
              stateListAnimator = android.animation.AnimatorInflater.loadStateListAnimator(
                  context, R.animator.quick_press
              )
          }
          setOnClickListener {
             if (!primary) {
                 animate().cancel()
                 scaleX=.91f;scaleY=.91f
                 animate().scaleX(1f).scaleY(1f).setDuration(155).start()
             }
             click()
          }
        }
    private val start by lazy { icon(R.drawable.ic_quick,tr("Paste and download", "粘贴并下载", "貼上並下載"), primary = true) { pasteAndDownload() } }
    private val current by lazy { icon(R.drawable.ic_download,tr("Download entered links", "下载输入栏中的链接", "下載輸入欄中的連結")) { if (start.isEnabled) submit() } }
    private val parse by lazy { icon(R.drawable.ic_parse,tr("Analyze link", "解析作品", "解析作品")) { inspect() } }
    private val pause by lazy {
        icon(R.drawable.ic_pause,tr("Pause", "暂停", "暫停")) {
            DownloadService.control.toggle()
            refreshButtons()
        }
    }
    private val cancel by lazy {
        icon(R.drawable.ic_stop,tr("Cancel download", "取消下载", "取消下載")) {
            DownloadService.control.cancel()
            refreshButtons()
        }
    }
    private val controls by lazy { row(pause, cancel) }
    private val restore by lazy {
        icon(R.drawable.ic_history,tr("Resume interrupted task", "恢复中断任务", "恢復中斷任務")) {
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
            interval.setText(String.format(Locale.ROOT, "%d", prefs.getInt("resume_interval", DownloadService.DEFAULT_INTERVAL_SECONDS)))
            submit()
        }
    }
    private var advancedPanel: View? = null
    private var inspecting = false
    private var pending: Intent? = null
    private val defaults get() = listOf(tr("Best quality", BEST_QUALITY, "最高畫質"), "1080P", "720P", "480P", "360P")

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
            isAllCaps=false
            if(primary){backgroundTintList=android.content.res.ColorStateList.valueOf(palette.light);setTextColor(Color.WHITE)}
            if (!primary) {
                backgroundTintList = android.content.res.ColorStateList.valueOf(panel)
                setTextColor(
                    android.content.res.ColorStateList(
                        arrayOf(intArrayOf(-android.R.attr.state_enabled), intArrayOf()),
                        intArrayOf(muted, accent),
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
        updateLanguage(resources.configuration)
        androidx.core.view.WindowCompat.setDecorFitsSystemWindows(window, false)
        androidx.core.view.WindowCompat.getInsetsController(window, window.decorView)
            .isAppearanceLightStatusBars = !dark
        androidx.core.view.WindowCompat.getInsetsController(window, window.decorView).isAppearanceLightNavigationBars = !dark
        val scroll =
            ScrollView(this).apply {
                isFillViewport = true
                setBackgroundColor(if (dark) Color.rgb(19,19,22) else Color.rgb(250,248,251))
            }
        val shell =
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundColor(if (dark) Color.rgb(19,19,22) else Color.rgb(250,248,251))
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
                setPadding(dp(12), dp(12), dp(12), dp(24))
            }
        scroll.addView(body)
        val top=LinearLayout(this).apply{
            gravity=Gravity.CENTER_VERTICAL
            setPadding(dp(8),dp(4),dp(8),dp(4))
        }
        top.addView(icon(R.drawable.ic_menu,tr("Settings", "设置", "設定")){settings()})
        val pages = listOf<View>(scroll, ConversionPane(this).create())
        val frame = FrameLayout(this)
        pages.forEachIndexed { i, v ->
            v.isVisible = i == 0
            frame.addView(v, FrameLayout.LayoutParams(-1, -1))
        }
        tabs =
            TabLayout(this).apply {
                tabMode = TabLayout.MODE_FIXED
                setBackgroundColor(Color.TRANSPARENT)
                setSelectedTabIndicatorColor(accent)
                setSelectedTabIndicatorHeight(dp(2))
                tabIconTint=android.content.res.ColorStateList(arrayOf(intArrayOf(android.R.attr.state_selected),intArrayOf()),intArrayOf(accent,androidx.core.graphics.ColorUtils.setAlphaComponent(accent, 180)))
                addTab(newTab().setIcon(R.drawable.ic_download).setContentDescription(tr("Download", "下载", "下載")))
                addTab(newTab().setIcon(R.drawable.ic_convert).setContentDescription(tr("Convert files", "文件转换", "檔案轉換")))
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
        top.addView(icon(R.drawable.ic_logs,tr("Logs", "日志", "日誌")){ErrorLog.show(this)})
        top.addView(icon(R.drawable.ic_history,tr("History", "下载历史", "下載歷史")){showHistory()})
        shell.addView(top)
        shell.addView(frame, LinearLayout.LayoutParams(-1, 0, 1f))
        installDrawer(shell)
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
        val cat = CatView(this, accent).apply {
            translationZ = dp(1).toFloat()
        }
        val catParams = LinearLayout.LayoutParams(0, 0).apply { gravity = Gravity.CENTER_HORIZONTAL }
        body.addView(cat, catParams)
        body.addView(
            input.apply {
                contentDescription=tr("Link or shared text", "作品链接或分享文本", "作品連結或分享文字")
                setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ic_link,0,0,0)
                compoundDrawablesRelative[0]?.setTint(accent)
                compoundDrawablePadding=dp(12)
                minLines = 1
                minimumHeight = dp(84)
                maxLines = 6
                gravity = Gravity.CENTER_VERTICAL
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
                            accent,
                        )
                    }
                doAfterTextChanged { text ->
                    current.isVisible = !text.isNullOrBlank()
                    activePreview.isVisible = false
                    showItems(null)
                    options(quality, defaults)
                    quality.setSelection(0)
                    refreshButtons()
                }
            }
        )
        val actionRow=row(
                icon(R.drawable.ic_paste,tr("Paste", "粘贴", "貼上")) {
                    val value = clipboardText()
                    if (value.isNotBlank()) input.setText(value)
                    else render(State(tr("Clipboard empty. Copy a link first.", "剪贴板为空，请先复制作品链接", "剪貼簿為空，請先複製作品連結")))
                },
                icon(R.drawable.ic_clear,tr("Clear", "清空", "清空")) { input.text.clear()
                    if (DownloadService.state.value?.busy!=true) render(State(""))
                },
                parse,
            )
        val rowParams = LinearLayout.LayoutParams(-1, dp(48)).apply {
            setMargins(dp(6), dp(12), dp(6), dp(12))
        }
        body.addView(actionRow, rowParams)
        // Reserve room for the field, toolbar, round action and bottom padding.
        val fixedHeight = dp(84 + 48 + 20 + 24) + quickDiameter
        shell.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            val available = frame.height
            val origin = shell.paddingTop + top.height
            val fieldTop = (shell.height * 0.36f).toInt() - origin - dp(42)
            val inset = fieldTop.coerceIn(dp(12), maxOf(dp(12), available - fixedHeight - dp(12)))
            val keysTop = (shell.height * 0.40f).toInt() - origin + dp(42)
            val gap = (keysTop - inset - dp(84)).coerceIn(dp(12), maxOf(dp(12), available - inset - fixedHeight))
            // Keep the paws on the field border without moving the controls.
            val catHeight = minOf(dp(114), inset * 10 / 9).takeIf { it >= dp(44) } ?: 0
            if (catParams.height != catHeight) {
                catParams.height = catHeight
                catParams.width = catHeight * 4 / 3
                catParams.bottomMargin = -(catHeight / 10)
                cat.layoutParams = catParams
            }
            val padding = inset - catHeight - catParams.bottomMargin
            if (body.paddingTop != padding) body.setPadding(dp(12), padding, dp(12), dp(24))
            if (rowParams.topMargin != gap) {
                rowParams.topMargin = gap
                actionRow.layoutParams = rowParams
            }
        }
        val advanced =
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                visibility = View.GONE
            }
        val expand=icon(R.drawable.ic_tune,tr("Download options", "下载选项", "下載選項")){
            android.transition.TransitionManager.beginDelayedTransition(body,android.transition.AutoTransition().setDuration(160))
            advanced.isVisible=!advanced.isVisible
        }
        actionRow.addView(expand, LinearLayout.LayoutParams(0, dp(48), 1f))
        body.addView(start, LinearLayout.LayoutParams(quickDiameter, quickDiameter).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            topMargin = dp(8)
        })
        body.addView(current,LinearLayout.LayoutParams(-1,dp(52)))
        body.addView(advanced)
        advancedPanel = advanced
        advanced.addView(row(label(tr("Max video quality", "视频画质上限", "影片畫質上限")), label(tr("Pixiv animation format", "Pixiv 动图格式", "Pixiv 動圖格式"))))
        options(quality, defaults)
        options(animation, listOf("MP4", "GIF"))
        advanced.addView(row(quality, animation))
        advanced.addView(
            row(
                label(tr("Batch delay (seconds)", "批量间隔（秒）", "批次間隔（秒）")),
                interval.apply {
                    inputType = InputType.TYPE_CLASS_NUMBER
                    hint = "0–3600"
                    setText(saved?.getString("delay") ?: prefs.getInt("interval", DownloadService.DEFAULT_INTERVAL_SECONDS).toString())
                },
            )
        )
        body.addView(activePreview)
        body.addView(status.apply { gravity = Gravity.START })
        body.addView(bar.apply{progressTintList=android.content.res.ColorStateList.valueOf(accent);indeterminateTintList=progressTintList})
        body.addView(controls)
        body.addView(restore)
        body.addView(mediaPanel)
        input.setText(saved?.getString("input") ?: shared(intent))
        restoredChoices = saved?.getString("media").orEmpty()
        if (restoredChoices.isNotBlank()) mediaPanel.addView(label(tr("Selection saved. Analyze again to change it.", "已保留媒体选择，重新解析可修改。", "已保留媒體選擇，重新解析可修改。")))
        animation.setSelection(saved?.getInt("anim") ?: prefs.getInt("anim135", 1))
        quality.setSelection(defaults.indexOf(saved?.getString("quality")).coerceAtLeast(0))
        pending =
            saved?.let {
                androidx.core.os.BundleCompat.getParcelable(it, "pending", Intent::class.java)
            }
        // Ignore the old completion retained by LiveData after a theme change.
        val previous = DownloadService.state.value
        DownloadService.state.observe(this) { state ->
            render(state)
            if (state !== previous) state.downloadSucceeded?.let {
                cat.react(if (it) Mood.SUCCESS else Mood.FAILURE)
            }
        }
        if (saved?.getBoolean("settings_open") == true) settings()
        AppUpdates.status.observe(this) { update ->
            if (
                (update.ready != null || update.offer!=null) &&
                    update != lastPrompt &&
                    aboutDialog?.isShowing != true &&
                    !isFinishing
            ) {
                lastPrompt = update
                showUpdate(false)
            }
        }
        if (
            saved == null &&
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
        out.putBoolean("settings_open", drawer.isDrawerVisible(Gravity.LEFT))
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
        listOf(start,current,parse).forEach{it.alpha=if(it.isEnabled)1f else .42f}
        val paused=DownloadService.control.paused
        pause.setImageResource(if(paused)R.drawable.ic_resume else R.drawable.ic_pause)
        pause.contentDescription=if(paused)tr("Resume", "继续", "繼續") else tr("Pause", "暂停", "暫停")
        androidx.appcompat.widget.TooltipCompat.setTooltipText(pause,pause.contentDescription)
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
        status.isVisible=s.message.isNotBlank()
        status.text = s.message
        bar.isVisible = s.busy && !DownloadService.control.paused
        bar.isIndeterminate = s.progress < 0
        if (s.progress >= 0) bar.setProgress(s.progress,true)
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

    private fun pasteAndDownload() {
        tabs.getTabAt(0)?.select()
        if (!start.isEnabled || DownloadService.state.value?.busy == true) {
            Toast.makeText(this, tr("A task is running. Please wait.", "当前任务进行中，请稍后再试", "當前任務進行中，請稍後再試"), Toast.LENGTH_SHORT).show()
            return
        }
        val raw = clipboardText()
        val urls =
            runCatching { clipboardLinks(raw) }
                .getOrElse {
                    render(State(it.message ?: tr("Copy a post link first", "请先复制作品链接", "請先複製作品連結")))
                    return
                }
        input.setText(urls.joinToString("\n"))
        submit()
    }

    private fun valid(): List<String>? =
        runCatching { links(input.text.toString()) }
            .getOrElse {
                ErrorLog.add(this, tr("Check link", "链接检查", "連結檢查"), it.message.orEmpty())
                render(State(it.message.orEmpty()))
                null
            }

    private fun inspect() {
        val urls = valid() ?: return
        if (urls.size > 1) {
            render(State(getString(R.string.batch_count, urls.size)))
            return
        }
        val url = urls.first()
        inspecting = true
        render(State(tr("Loading post…", "正在读取作品…", "正在讀取作品…"), true))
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
                        val type = if (work.animated) tr("Animation", "动图", "動圖") else when (language) { Language.EN -> "Illustration · ${work.count} pages"; Language.HANT -> "插畫 · 共 ${work.count} 頁"; else -> "插画 · 共 ${work.count} 页" }
                        State("${work.title} · $type")
                    } else {
                        val target = resolveTarget(url)
                        routeMedia(
                            target,
                            TransferControl(),
                            { a ->
                                album = a
                                State(when (language) { Language.EN -> "${a.title} · Album · ${a.photos.size} images"; Language.HANT -> "${a.title} · 圖集 · 共 ${a.photos.size} 張"; else -> "${a.title} · 图集 · 共 ${a.photos.size} 张" })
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
                                "${detectPlatform(url).label} · ${data.optString("title", tr("Ready", "解析成功", "解析成功"))}"
                            )
                        }
                    }
                } catch (e: Exception) {
                    ErrorLog.add(
                        application,
                        when (language) { Language.EN -> "Analyze · ${detectPlatform(url).label}"; Language.HANT -> "解析 · ${detectPlatform(url).label}"; else -> "解析 · ${detectPlatform(url).label}" },
                        downloadError(e.message),
                        e,
                    )
                    State(when (language) { Language.EN -> "Analysis failed · ${downloadError(e.message)}"; Language.HANT -> "解析失敗：${downloadError(e.message)}"; else -> "解析失败：${downloadError(e.message)}" })
                }
            runOnUiThread {
                if (isDestroyed || isFinishing) return@runOnUiThread
                inspecting = false
                if (runCatching { links(input.text.toString()) }.getOrNull() != urls)
                    render(State(tr("Link changed. Analyze again.", "链接已改变，请重新解析", "連結已改變，請重新解析")))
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
                    if (heights.isNotEmpty()){
                        options(quality, listOf(defaults.first()) + heights.map { "${it}P" })
                        advancedPanel?.isVisible=true
                    }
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
            render(State(tr("Select at least one item", "请至少选择一项媒体", "請至少選擇一項媒體")))
            return
        }
        val seconds = interval.text.toString().toIntOrNull()
        if (seconds == null || seconds !in 0..3600) {
            if (advancedPanel?.isVisible == false) advancedPanel?.isVisible = true
            ErrorLog.add(this, tr("Batch settings", "批量设置", "批次設定"), tr("Delay must be between 0 and 3600 seconds", "下载间隔应在 0 到 3600 秒之间", "下載間隔應在 0 到 3600 秒之間"))
            interval.error = tr("Enter 0 to 3600", "请输入 0 到 3600", "請輸入 0 到 3600")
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
            ErrorLog.add(this, tr("Storage permission", "相册权限", "相簿許可權"), tr("Storage permission denied", "系统未授予存储权限，无法保存文件", "系統未授予儲存許可權，無法儲存檔案"))
            render(State(tr("Storage permission required to save to gallery", "此系统需要存储权限才能保存到相册", "此係統需要儲存許可權才能儲存到相簿")))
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
            ErrorLog.add(this, tr("Start download", "启动下载", "啟動下載"), e.message.orEmpty(), e)
            render(State(when (language) { Language.EN -> "Cannot start download · ${e.message}"; Language.HANT -> "無法啟動下載：${e.message}"; else -> "无法启动下载：${e.message}" }))
        }
    }

    private var aboutDialog: android.app.Dialog? = null
    private var lastPrompt: UpdateStatus? = null

    private fun installUpdate(file: java.io.File) {
        try {
            if (Build.VERSION.SDK_INT >= 26 && !packageManager.canRequestPackageInstalls()) {
                Toast.makeText(this, tr("Allow installs from this app, then return and tap Install update.", "请允许来自此应用的安装，然后返回点「安装新版」。", "請允許來自此應用的安裝，然後返回點「安裝新版」。"), Toast.LENGTH_LONG).show()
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
            ErrorLog.add(this, tr("Update", "版本更新", "版本更新"), tr("Cannot open system installer", "无法打开系统安装程序", "無法開啟系統安裝程式"), e)
            Toast.makeText(this, tr("Cannot open system installer", "无法打开系统安装程序", "無法開啟系統安裝程式"), Toast.LENGTH_LONG).show()
        }
    }

    private fun showUpdate(check:Boolean) {
        if (aboutDialog?.isShowing == true) return
        val edition = if (BuildConfig.DEBUG) tr("Debug", "调试版", "除錯版") else tr("Release", "发布版", "釋出版")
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
                text = tr("Check on startup", "每次启动时检查更新", "每次啟動時檢查更新")
                setTextColor(ink)
                isChecked = prefs.getBoolean("check_on_start", false)
                setOnCheckedChangeListener { _, value ->
                    prefs.edit { putBoolean("check_on_start", value) }
                }
            }
        )
        box.addView(label(tr("Checking only retrieves version details. The package downloads when you tap Download update.", "检查仅获取版本和更新说明。点击下载后才会获取安装包。", "檢查僅獲取版本和更新說明。點選下載後才會獲取安裝包。"), 13, muted))
        val message = label("")
        val checkButton = button(tr("Check again", "检查更新", "檢查更新"), primary = true) { AppUpdates.checkNow(this) }
        val install = button(tr("Install update", "安装新版", "安裝新版")) { AppUpdates.status.value?.ready?.let(::installUpdate) }
        box.addView(message)
        box.addView(install)
        box.addView(checkButton)
        val download=button(tr("Download update", "下载更新", "下載更新"),true){AppUpdates.download(this)}
        box.addView(download)
        val observer =
            androidx.lifecycle.Observer<UpdateStatus> { state ->
                val offer=state.offer
                download.isVisible=offer!=null && !state.busy
                message.text=if(offer==null)state.text else listOf(
                    state.text+"   "+offer.version+"   ·   "+android.text.format.Formatter.formatFileSize(this,offer.bytes),
                    offer.details(language.tag)?:tr("No release notes provided", "此版本未提供更新说明", "此版本未提供更新說明")
                ).joinToString("\n\n")
                checkButton.isEnabled = !state.busy
                install.isVisible = state.ready != null
                if (state.ready != null || state.offer!=null) lastPrompt = state
            }
        aboutDialog = page(tr("Software update", "软件更新", "軟體更新")) { body, _ ->
            body.addView(box)
        }.apply {
            setOnDismissListener {
                AppUpdates.status.removeObserver(observer)
                if (aboutDialog === this) aboutDialog = null
            }
        }
        if(check && AppUpdates.status.value?.ready==null) AppUpdates.checkNow(this)
        AppUpdates.status.observe(this, observer)
    }

    private lateinit var drawer: DrawerLayout

    private fun installDrawer(shell: View) {
        drawer = DrawerLayout(this)
        drawer.addView(shell, DrawerLayout.LayoutParams(-1, -1))
        drawer.setScrimColor(0x55091636)
        val title = tr("Settings", "设置", "設定")
        drawer.setDrawerTitle(Gravity.LEFT, title)
        val sheet = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(if (dark) Color.rgb(19,19,22) else Color.rgb(250,248,251))
            isClickable = true
        }
        ViewCompat.setOnApplyWindowInsetsListener(sheet) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            view.setPadding(bars.left, bars.top, 0, bars.bottom)
            insets
        }
        sheet.addView(LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(4), dp(12), dp(4))
            addView(icon(R.drawable.ic_back, tr("Back", "返回", "返回")) { closeSettings() })
            addView(label(title, 22))
        })
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8), dp(4), dp(8), dp(24))
        }
        sheet.addView(ScrollView(this).apply { addView(body) }, LinearLayout.LayoutParams(-1, 0, 1f))
        populateSettings(body)
        drawer.addView(sheet, DrawerLayout.LayoutParams(dp(minOf(340, resources.configuration.screenWidthDp - 64)), -1, Gravity.LEFT))
        val back = object : androidx.activity.OnBackPressedCallback(false) {
            override fun handleOnBackPressed() = closeSettings()
        }
        onBackPressedDispatcher.addCallback(this, back)
        drawer.addDrawerListener(object : DrawerLayout.SimpleDrawerListener() {
            override fun onDrawerSlide(drawerView: View, slideOffset: Float) {
                back.isEnabled = slideOffset > 0f
                // Follow the same fraction on a gesture, a back press and a scrim tap.
                shell.alpha = 1f - slideOffset * .12f
            }
            override fun onDrawerOpened(drawerView: View) { back.isEnabled = true }
            override fun onDrawerClosed(drawerView: View) {
                back.isEnabled = false
                shell.alpha = 1f
                if (refreshTheme) {
                    refreshTheme = false
                    drawer.post {
                        if (!isFinishing && !isDestroyed) {
                            applyTheme()
                            if (Palette.current(this@MainActivity) != palette) recreate()
                        }
                    }
                }
            }
        })
        setContentView(drawer)
    }

    private fun settings() {
        androidx.core.view.WindowCompat.getInsetsController(window, drawer).hide(WindowInsetsCompat.Type.ime())
        drawer.openDrawer(Gravity.LEFT)
    }

    private fun closeSettings() = drawer.closeDrawer(Gravity.LEFT, true)


    private fun page(title:String,build:(LinearLayout,android.app.Dialog)->Unit):android.app.Dialog {
        val dialog=android.app.Dialog(this,com.google.android.material.R.style.Theme_MaterialComponents_DayNight_NoActionBar)
        val win=dialog.window!!
        val root=LinearLayout(this).apply{
            orientation=LinearLayout.VERTICAL
            setBackgroundColor(if(dark)Color.rgb(19,19,22) else Color.rgb(250,248,251))
        }
        androidx.core.view.WindowCompat.setDecorFitsSystemWindows(win,false)
        ViewCompat.setOnApplyWindowInsetsListener(root){v,w->
            val b=w.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout() or WindowInsetsCompat.Type.ime())
            v.setPadding(b.left,b.top,b.right,b.bottom)
            w
        }
        root.addView(LinearLayout(this).apply{
            gravity=Gravity.CENTER_VERTICAL
            setBackgroundColor(if(dark)panel else Color.rgb(240,238,242))
            setPadding(dp(6),dp(6),dp(12),dp(6))
            addView(icon(R.drawable.ic_back,tr("Back", "返回", "返回")){dialog.dismiss()})
            addView(label(title,22).apply{setPadding(dp(10),0,0,0)})
        })
        val body=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setPadding(dp(12),dp(8),dp(12),dp(24))}
        root.addView(ScrollView(this).apply{addView(body)},LinearLayout.LayoutParams(-1,0,1f))
        build(body,dialog)
        win.setWindowAnimations(R.style.SettingsTransition)
        dialog.setContentView(root)
        dialog.show()
        win.setLayout(-1,-1)
        androidx.core.view.WindowCompat.getInsetsController(win,root).apply{
            isAppearanceLightStatusBars=!dark
            isAppearanceLightNavigationBars=!dark
        }
        return dialog
    }
    private fun LinearLayout.entry(id:Int,title:String,summary:String? = null,tint:Boolean=true,action:()->Unit){
        val item = LinearLayout(this@MainActivity).apply {
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(76)
            setPadding(dp(10), dp(9), dp(10), dp(9))
            fun shape(color: Int, radius: Int) = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = dp(radius).toFloat()
                setColor(color)
            }
            val tintColor = androidx.core.graphics.ColorUtils.setAlphaComponent(accent, if (dark) 32 else 18)
            background = android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(tintColor), shape(panel, 20), shape(Color.WHITE, 20))
            addView(ImageView(context).apply {
                setImageResource(id)
                if (tint) {
                    setColorFilter(accent)
                    background = shape(tintColor, 14)
                    setPadding(dp(9),dp(9),dp(9),dp(9))
                }
            }, LinearLayout.LayoutParams(dp(42),dp(42)).apply { marginEnd = dp(13) })
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                addView(label(title, 17).apply {
                    setPadding(0, 0, 0, if (summary == null) 0 else dp(3))
                })
                if (summary != null) addView(label(summary,13,muted).apply { setPadding(0,0,0,0) })
            },LinearLayout.LayoutParams(0,-2,1f))
            addView(ImageView(context).apply {
                setImageResource(R.drawable.ic_next)
                setColorFilter(muted)
            }, LinearLayout.LayoutParams(dp(16),dp(16)).apply { marginStart = dp(4) })
            isFocusable = true
            setOnClickListener { action() }
        }
        addView(item, LinearLayout.LayoutParams(-1,-2).apply { bottomMargin = dp(8) })
    }

    private fun populateSettings(body: LinearLayout) {
        val general = tr("General", "一般", "一般")
        body.entry(R.drawable.ic_settings, general) {
            page(general) { box, dialog -> generalRows(box, dialog) }
        }
        body.entry(R.drawable.ic_folder,tr("Download folders", "下载目录", "下載目錄")) {
            page(tr("Download folders", "下载目录", "下載目錄")){box,_->
                box.entry(R.drawable.ic_folder,tr("Open gallery", "打开系统相册", "開啟系統相簿"),"Movies/tualo   ·   Pictures/tualo"){
                    runCatching{startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_GALLERY))}.onFailure{showHistory()}
                }
                box.entry(R.drawable.ic_download,tr("System downloads", "系统下载列表", "系統下載列表"),"Downloads"){
                    runCatching{startActivity(Intent(android.app.DownloadManager.ACTION_VIEW_DOWNLOADS))}.onFailure{showHistory()}
                }
            }
        }
        body.entry(R.drawable.ic_account,tr("Content", "内容", "內容")) {startActivity(Intent(this,AccountsActivity::class.java))}
        val theme = tr("Theme", "主题", "主題")
        body.entry(R.drawable.ic_appearance, theme) {
            page(theme) { box, dialog -> themeRows(box, dialog) }
        }
        body.entry(R.drawable.ic_info,tr("About", "关于", "關於")) {about()}
    }

    private fun choicePage(
        title: String,
        labels: List<String>,
        selected: Int,
        colors: List<Int>? = null,
        icons: List<Int>? = null,
        immediate: Boolean = false,
        commit: (Int) -> Unit,
    ) {
        page(title) { body, screen ->
            val group = RadioGroup(this).apply { orientation = LinearLayout.VERTICAL }
            labels.forEachIndexed { i, name ->
                group.addView(RadioButton(this).apply {
                    id = View.generateViewId()
                    text = name
                    textSize = 17f
                    setTextColor(ink)
                    buttonTintList = android.content.res.ColorStateList.valueOf(colors?.get(i) ?: accent)
                    minHeight = dp(if (icons == null) 62 else 74)
                    setPadding(dp(12), dp(8), dp(12), dp(8))
                    background = android.graphics.drawable.GradientDrawable().apply {
                        setColor(panel)
                        cornerRadius = dp(18).toFloat()
                    }
                    icons?.let {
                        val preview = context.getDrawable(it[i])?.apply { setBounds(0, 0, dp(42), dp(42)) }
                        compoundDrawablePadding = dp(14)
                        setCompoundDrawablesRelative(preview, null, null, null)
                    }
                    if (immediate) setOnClickListener {
                        screen.dismiss()
                        if (i != selected) commit(i)
                    }
                }, RadioGroup.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
            }
            group.check(group.getChildAt(selected).id)
            body.addView(group)
            if (!immediate) {
                body.addView(button(getString(android.R.string.ok), true) {
                    val next = group.indexOfChild(group.findViewById<View>(group.checkedRadioButtonId))
                    screen.dismiss()
                    if (next in labels.indices && next != selected) commit(next)
                })
            }
        }
    }

    private fun generalRows(box: LinearLayout, dialog: android.app.Dialog) {
        val languages=arrayOf(tr("System default", "跟随系统", "跟隨系統"),"简体中文","繁體中文","English")
        val tags=listOf("","zh-Hans","zh-Hant","en")
        val tag=AppCompatDelegate.getApplicationLocales().toLanguageTags().substringBefore(',')
        val index=tags.indexOf(tag).coerceAtLeast(0)
        val title = tr("Language", "语言", "語言")
        box.entry(R.drawable.ic_language, title, languages[index]) {
            choicePage(title, languages.toList(), index, immediate = true) { i ->
                dialog.dismiss()
                closeSettings()
                AppCompatDelegate.setApplicationLocales(androidx.core.os.LocaleListCompat.forLanguageTags(tags[i]))
            }
        }
        val details = Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, "package:$packageName".toUri())
        box.entry(R.drawable.ic_bell, tr("Notifications","通知","通知"), tr("Download progress and results","下载进度与结果提醒","下載進度與結果提醒")) {
            val target = if (Build.VERSION.SDK_INT >= 26)
                Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, packageName)
            else details
            runCatching { startActivity(target) }.onFailure { startActivity(details) }
        }
        box.entry(R.drawable.ic_shield, tr("App permissions","应用权限","應用程式權限"), tr("Manage in system settings","前往系统设置管理","前往系統設定管理")) {
            startActivity(details)
        }
    }

    private fun themeRows(box: LinearLayout, dialog: android.app.Dialog) {
        val modes = listOf("system","light","dark")
        val names = listOf(tr("System default","跟随系统","跟隨系統"),tr("Light","浅色","淺色"),tr("Dark","深色","深色"))
        val selected = modes.indexOf(appearance.getString("mode","system")).coerceAtLeast(0)
        fun picker(title: String, labels: List<String>, index: Int, colors: List<Int>? = null, save: (Int) -> Unit) {
            choicePage(title, labels, index, colors) { next ->
                save(next)
                dialog.dismiss()
                refreshTheme = true
                closeSettings()
            }
        }
        val colorTitle = tr("Accent color", "主题颜色", "主題顏色")
        box.entry(R.drawable.ic_appearance, colorTitle, palette.title) {
            picker(colorTitle, Palette.entries.map { it.title }, palette.ordinal,
                Palette.entries.map { if (dark) it.night else it.light }) { i ->
                appearance.edit { putString("palette", Palette.entries[i].name) }
            }
        }
        val modeTitle = tr("Display mode", "显示模式", "顯示模式")
        box.entry(R.drawable.ic_mode, modeTitle, names[selected]) {
            picker(modeTitle, names, selected) { i -> appearance.edit { putString("mode", modes[i]) } }
        }
        val iconTitle = tr("App icon", "图标", "圖示")
        val currentIcon = LauncherIcon.current(this)
        box.entry(currentIcon.image, iconTitle, currentIcon.title, tint = false) {
            choicePage(iconTitle, LauncherIcon.entries.map { it.title }, currentIcon.ordinal,
                icons = LauncherIcon.entries.map { it.image }) { index ->
                runCatching { LauncherIcon.entries[index].select(this) }.onSuccess {
                    box.removeAllViews()
                    themeRows(box, dialog)
                }.onFailure {
                    Toast.makeText(this, tr("Could not change app icon", "图标切换失败", "圖示切換失敗"), Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun about(){
        page(tr("About", "关于", "關於")){body,_->
            body.addView(label("tualo   "+BuildConfig.VERSION_NAME,24).apply{setPadding(dp(12),dp(18),0,dp(8))})
            body.entry(R.drawable.ic_book,tr("Details", "详细", "詳細"),tr("User guide", "使用说明", "使用說明")){
                page(tr("User guide", "使用说明", "使用說明")){guide,_->
                    val names=resources.getStringArray(R.array.guide_titles)
                    val texts=resources.getStringArray(R.array.guide_texts)
                    guide.setPadding(dp(22),dp(14),dp(22),dp(36))
                    names.forEachIndexed{i,title->
                        guide.addView(label(title,19).apply{setPadding(0,dp(16),0,dp(6))})
                        guide.addView(label(texts[i],15,muted).apply{setLineSpacing(0f,1.25f)})
                    }
                }
            }
            body.entry(R.drawable.ic_download,tr("Software update", "软件更新", "軟體更新"),tr("Current version", "当前版本", "當前版本")+"   "+BuildConfig.VERSION_NAME+" ("+BuildConfig.VERSION_CODE+")"){showUpdate(true)}
            val url=getString(R.string.project_url)
            body.entry(R.drawable.ic_link,"GitHub",url){
                runCatching{startActivity(Intent(Intent.ACTION_VIEW,url.toUri()).addCategory(Intent.CATEGORY_BROWSABLE))}.onFailure{
                    getSystemService(android.content.ClipboardManager::class.java).setPrimaryClip(android.content.ClipData.newPlainText("GitHub",url))
                    Toast.makeText(this,tr("No browser available. Repository link copied.", "没有可用的浏览器，已复制仓库地址", "沒有可用的瀏覽器，已複製倉庫地址"),Toast.LENGTH_LONG).show()
                }
            }
        }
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
                .setTitle(when (language) { Language.EN -> "History · ${entries.size}"; Language.HANT -> "下載歷史 · ${entries.size}"; else -> "下载历史 · ${entries.size}" })
                .setView(box)
                .setPositiveButton(tr("Close", "关闭", "關閉"), null)
                .setNegativeButton(tr("Clear history", "清空记录", "清空記錄")) { _, _ ->
                    AlertDialog.Builder(this)
                        .setMessage(tr("Clear all history? Saved files will remain.", "清空所有下载记录？相册文件会保留。", "清空所有下載記錄？相簿檔案會保留。"))
                        .setPositiveButton(tr("Clear", "清空", "清空")) { _, _ -> history.clear() }
                        .setNegativeButton(tr("Cancel", "取消", "取消"), null)
                        .show()
                }
                .create()
        for ((key, title) in listOf("failed_urls" to tr("Retry failed items", "重试失败项", "重試失敗項"), "skipped" to tr("Load canceled items", "填入已取消项", "填入已取消項"))) {
            val raw = prefs.getString(key, "").orEmpty()
            if (raw.isNotBlank())
                box.addView(
                    button(title) {
                        dialog.dismiss()
                        tabs.getTabAt(0)?.select()
                        input.setText(raw)
                        if (key == "failed_urls" && start.isEnabled) {
                            render(State(tr("Ready to retry", "准备重试", "準備重試")))
                            submit(
                                prefs.getString("failed_album", "")?.takeIf {
                                    it.startsWith("album:")
                                }
                            )
                        } else Toast.makeText(this, tr("Links loaded into the download tab", "链接已填入首页", "連結已填入首頁"), Toast.LENGTH_SHORT).show()
                    }
                )
        }
        if (entries.isEmpty()) box.addView(label(tr("No download history", "暂无下载记录", "暫無下載記錄")))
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
            val actions = mutableListOf("打开文件", tr("Load source link", "填入来源链接", "填入來源連結"), tr("Remove from history", "删除记录", "刪除記錄"))
            if (video) actions.add(0, tr("▶ Play preview", "▶ 播放预览", "▶ 播放預覽"))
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
                                    ErrorLog.add(this, "打开文件", tr("File missing or cannot be opened", "文件不存在或无法打开", "檔案不存在或無法開啟"), it)
                                    Toast.makeText(this, tr("File missing or cannot be opened", "文件不存在或无法打开", "檔案不存在或無法開啟"), Toast.LENGTH_SHORT).show()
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
