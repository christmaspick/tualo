package com.example.xvideodownloader

import android.app.AlertDialog
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.*
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.ViewModelProvider
import com.google.android.material.button.MaterialButton
import java.net.URI

internal class SearchPane(private val host: AppCompatActivity) {
    private val model by lazy { ViewModelProvider(host)[SearchModel::class.java] }
    private val vault by lazy { SearchKeys(host) }
    private val dark
        get() =
            (host.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                Configuration.UI_MODE_NIGHT_YES

    private val ink
        get() = if (dark) Color.WHITE else Color.rgb(20, 36, 56)

    private val sub
        get() = if (dark) Color.LTGRAY else Color.rgb(77, 96, 117)

    private val blue
        get() = if (dark) Color.rgb(147, 196, 255) else Color.rgb(24, 91, 194)

    private val panel
        get() = if (dark) Color.rgb(34, 43, 57) else Color.WHITE

    private fun dp(n: Int) = (host.resources.displayMetrics.density * n).toInt()

    private fun label(value: String, size: Int = 14, color: Int = ink) =
        TextView(host).apply {
            text = value
            textSize = size.toFloat()
            setTextColor(color)
            setPadding(0, dp(4), 0, dp(4))
        }

    private fun action(value: String, primary: Boolean = false, onTap: () -> Unit) =
        MaterialButton(host).apply {
            text = value
            minWidth = 0
            cornerRadius = dp(12)
            setPadding(dp(8), 0, dp(8), 0)
            if (!primary) {
                setBackgroundColor(panel)
                setTextColor(blue)
            }
            setOnClickListener { onTap() }
        }

    private fun line(vararg children: View) =
        LinearLayout(host).apply {
            gravity = Gravity.CENTER_VERTICAL
            children.forEach {
                addView(it, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(4) })
            }
        }

    private val pick =
        host.registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
            if (uri != null) model.select(host.contentResolver, uri)
        }
    private val preview by lazy {
        ImageView(host).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            contentDescription = "待搜索的图片"
        }
    }
    private val choose by lazy { action("选择图片") { pick.launch("image/*") } }
    private val search by lazy {
        action("开始搜图", true) { if (model.state.value!!.busy) model.cancel() else confirm() }
    }
    private val note by lazy { label("", 13, sub) }
    private val summary by lazy { label("", 15) }
    private val other by lazy {
        action("全部结果") {
            model.showAll = !model.showAll
            render(model.state.value!!)
        }
    }
    private val progress by lazy {
        ProgressBar(host, null, android.R.attr.progressBarStyleHorizontal).apply {
            isIndeterminate = true
        }
    }
    private val engines = mutableMapOf<Engine, CheckBox>()
    private val results = Results()
    private var keys = emptyMap<String, String>()

    fun create(): View {
        keys =
            runCatching { vault.read() }
                .onFailure { ErrorLog.add(host, "搜图 · 密钥", "无法读取已保存的密钥", it) }
                .getOrDefault(emptyMap())
        val list =
            ListView(host).apply {
                setBackgroundColor(if (dark) Color.rgb(19, 26, 37) else Color.rgb(244, 248, 253))
                dividerHeight = dp(8)
            }
        list.setPadding(dp(16), 0, dp(16), dp(18))
        list.clipToPadding = false
        val header =
            LinearLayout(host).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, dp(8), 0, dp(8))
            }
        header.addView(
            line(
                label("以图搜源", 18).apply {
                    gravity = Gravity.CENTER
                    setTypeface(null, Typeface.BOLD)
                },
                action("设置密钥") { configure() },
            )
        )
        header.addView(preview, LinearLayout.LayoutParams(-1, dp(166)))
        header.addView(line(choose, search))
        header.addView(label("搜索引擎", 16))
        Engine.entries.forEach { e ->
            val check =
                CheckBox(host).apply {
                    isChecked = e in model.selected
                    setTextColor(ink)
                    setOnCheckedChangeListener { _, on ->
                        if (on) model.selected.add(e) else model.selected.remove(e)
                    }
                }
            engines[e] = check
            header.addView(check)
        }
        refreshLabels()
        header.addView(label("选图只在本机预览。确认搜索后才会上传去除元数据的压缩副本。结果为候选来源，转载页也可能匹配。", 13, sub))
        header.addView(progress)
        header.addView(note)
        header.addView(summary)
        header.addView(other)
        list.addHeaderView(header, null, false)
        list.adapter = results
        list.setOnItemClickListener { _, _, position, _ ->
            results.items.getOrNull(position - list.headerViewsCount)?.let { open(it.hit.page) }
        }
        model.state.observe(host, ::render)
        return combined(list)
    }

    private val words by lazy { ViewModelProvider(host)[KeywordModel::class.java] }
    private val google by lazy {
        CheckBox(host).apply {
            text = "同时搜索 Google 图片和视频（使用 2 次 SerpApi 请求）"
            isChecked = words.google
            setTextColor(ink)
            setOnCheckedChangeListener { _, on -> words.google = on }
        }
    }

    private fun combined(reverse: ListView): View {
        val textList = keywordList()
        val modes =
            com.google.android.material.tabs.TabLayout(host).apply {
                addTab(newTab().setText("以图搜图"))
                addTab(newTab().setText("关键词搜索"))
                setTabTextColors(sub, blue)
                setSelectedTabIndicatorColor(blue)
                setBackgroundColor(panel)
            }
        fun select(index: Int) {
            words.useText = index == 1
            reverse.isVisible = !words.useText
            textList.isVisible = words.useText
        }
        modes.addOnTabSelectedListener(
            object : com.google.android.material.tabs.TabLayout.OnTabSelectedListener {
                override fun onTabSelected(tab: com.google.android.material.tabs.TabLayout.Tab) {
                    select(tab.position)
                }

                override fun onTabUnselected(tab: com.google.android.material.tabs.TabLayout.Tab) {}

                override fun onTabReselected(tab: com.google.android.material.tabs.TabLayout.Tab) {
                    (if (words.useText) textList else reverse).smoothScrollToPosition(0)
                }
            }
        )
        val index = if (words.useText) 1 else 0
        modes.getTabAt(index)?.select()
        select(index)
        return LinearLayout(host).apply {
            orientation = LinearLayout.VERTICAL
            addView(modes)
            addView(reverse, LinearLayout.LayoutParams(-1, 0, 1f))
            addView(textList, LinearLayout.LayoutParams(-1, 0, 1f))
        }
    }

    private fun keywordList(): ListView {
        val list =
            ListView(host).apply {
                setBackgroundColor(if (dark) Color.rgb(19, 26, 37) else Color.rgb(244, 248, 253))
                dividerHeight = dp(8)
                setPadding(dp(16), 0, dp(16), dp(18))
                clipToPadding = false
            }
        val header =
            LinearLayout(host).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, dp(10), 0, dp(6))
            }
        val field =
            EditText(host).apply {
                hint = "输入关键词，如 雪山、星空"
                setSingleLine()
                filters = arrayOf(android.text.InputFilter.LengthFilter(120))
                imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH
                setTextColor(ink)
                setText(words.query)
                doAfterTextChanged { words.query = it.toString() }
            }
        val adapter = MediaRows()
        val submit =
            action("搜索", true) {
                if (words.state.value!!.busy) words.cancel()
                else if (words.query.isBlank()) field.error = "请输入关键词"
                else {
                    androidx.core.view.WindowCompat.getInsetsController(host.window, field)
                        .hide(WindowInsetsCompat.Type.ime())
                    words.filter = 0
                    words.search(keys["SerpApi"].orEmpty())
                }
            }
        field.setOnEditorActionListener { _, action, _ ->
            if (action != android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH) false
            else {
                if (!words.state.value!!.busy) submit.performClick()
                true
            }
        }
        header.addView(
            LinearLayout(host).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(field, LinearLayout.LayoutParams(0, -2, 1f))
                addView(submit, LinearLayout.LayoutParams(dp(80), dp(54)))
            }
        )
        header.addView(
            label(
                "仅显示标题或标签匹配全部关键词的结果。搜索来源包括哔哩哔哩、萌娘百科、百鸽、Bing、Pexels、Flickr 和 Internet Archive。点结果打开来源，长按复制网址。",
                12,
                sub,
            )
        )
        google.isVisible = !keys["SerpApi"].isNullOrBlank()
        header.addView(google)
        val status = label("", 13, sub)
        header.addView(status)
        val expand =
            action("显示扩展结果") {
                words.expanded = !words.expanded
                adapter.filter(words.state.value!!)
            }
        adapter.expand = expand
        header.addView(expand)
        val filters =
            listOf("全部", "图片", "视频").mapIndexed { i, title ->
                action(title) {
                    words.filter = i
                    adapter.filter(words.state.value!!)
                }
            }
        header.addView(line(*filters.toTypedArray()))
        list.addHeaderView(header, null, false)
        list.adapter = adapter
        adapter.buttons = filters
        list.setOnItemClickListener { _, _, i, _ ->
            adapter.rows.getOrNull(i - list.headerViewsCount)?.let { open(it.page) }
        }
        list.setOnItemLongClickListener { _, _, i, _ ->
            val hit =
                adapter.rows.getOrNull(i - list.headerViewsCount)
                    ?: return@setOnItemLongClickListener false
            host
                .getSystemService(android.content.ClipboardManager::class.java)
                .setPrimaryClip(android.content.ClipData.newPlainText("来源", hit.page))
            toast("已复制来源网址")
            true
        }
        words.state.observe(host) { s ->
            submit.text = if (s.busy) "停止" else "搜索"
            google.isEnabled = !s.busy
            status.text = s.status
            status.isVisible = s.status.isNotEmpty()
            adapter.filter(s)
        }
        return list
    }

    private inner class MediaRows : BaseAdapter() {
        var rows = listOf<MediaResult>()
        var buttons = listOf<MaterialButton>()
        lateinit var expand: MaterialButton

        fun filter(state: MediaSearchState) {
            expand.isVisible = state.more.isNotEmpty()
            expand.text = if (words.expanded) "收起扩展结果" else "显示标签和档案馆扩展结果（${state.more.size}）"
            val visible = if (words.expanded) state.rows + state.more else state.rows
            val videos = visible.count { it.video }
            val counts = listOf(visible.size, visible.size - videos, videos)
            buttons.forEachIndexed { i, b ->
                b.text = listOf("全部", "图片", "视频")[i] + " " + counts[i]
                b.setBackgroundColor(if (i == words.filter) blue else panel)
                b.setTextColor(if (i == words.filter) panel else blue)
            }
            rows = visible.filter { words.filter == 0 || it.video == (words.filter == 2) }
            notifyDataSetChanged()
        }

        override fun getCount() = rows.size

        override fun getItem(position: Int) = rows[position]

        override fun getItemId(position: Int) = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val hit = rows[position]
            val thumb = words.state.value!!.images[hit.thumb]
            val row =
                LinearLayout(host).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    setBackgroundColor(panel)
                    setPadding(dp(10), dp(8), dp(10), dp(8))
                }
            val preview =
                if (thumb != null)
                    ImageView(host).apply {
                        scaleType = ImageView.ScaleType.CENTER_CROP
                        setImageBitmap(thumb)
                    }
                else
                    label(if (hit.video) "▶" else "图片", 15, blue).apply { gravity = Gravity.CENTER }
            row.addView(
                preview,
                LinearLayout.LayoutParams(dp(92), dp(88)).apply { marginEnd = dp(12) },
            )
            row.addView(
                LinearLayout(host).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(
                        label(
                            (if (hit.video) "视频" else "图片") +
                                " · " +
                                hit.providers.joinToString(" · "),
                            13,
                            blue,
                        )
                    )
                    addView(label(hit.title, 15).apply { maxLines = 2 })
                    addView(
                        label(hit.page, 12, sub).apply {
                            maxLines = 3
                            ellipsize = android.text.TextUtils.TruncateAt.END
                        }
                    )
                },
                LinearLayout.LayoutParams(0, -2, 1f),
            )
            return row
        }
    }

    private fun refreshLabels() {
        engines.forEach { (e, box) ->
            val info =
                when {
                    e == Engine.IQDB -> "插画 · 免密钥"
                    e == Engine.TRACE -> "动画截图 · 免密钥"
                    keys[e.credential].isNullOrBlank() -> "需 ${e.credential} 密钥"
                    else -> "${e.credential} 已配置"
                }
            box.text = "${e.label}  ·  $info"
        }
    }

    private fun open(url: String) {
        val page = safeWeb(url) ?: return
        runCatching {
                host.startActivity(
                    Intent(Intent.ACTION_VIEW, Uri.parse(page))
                        .addCategory(Intent.CATEGORY_BROWSABLE)
                )
            }
            .onFailure { toast("没有可打开此链接的应用") }
    }

    private fun toast(text: String) = Toast.makeText(host, text, Toast.LENGTH_LONG).show()

    private fun configure() {
        val content =
            LinearLayout(host).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(20), 0, dp(20), 0)
            }
        content.addView(
            label("Google Lens 和 Bing 共用 SerpApi。每个引擎单独消耗额度，服务可能收费。密钥加密保存在本机，清空输入并保存可删除。", 14, sub)
        )
        val fields =
            listOf("SerpApi", "SauceNAO").associateWith { name ->
                content.addView(label(name, 15))
                val field =
                    EditText(host).apply {
                        inputType =
                            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                        isSaveEnabled = false
                        hint = "API Key"
                        setSingleLine(true)
                        setText(keys[name].orEmpty())
                    }
                content.addView(field)
                content.addView(
                    action("前往 $name 获取密钥") {
                        open(
                            if (name == "SerpApi") "https://serpapi.com/manage-api-key"
                            else "https://saucenao.com/user.php?page=search-api"
                        )
                    }
                )
                field
            }
        AlertDialog.Builder(host)
            .setTitle("搜索服务密钥")
            .setView(ScrollView(host).apply { addView(content) })
            .setPositiveButton("保存") { _, _ ->
                val updated = fields.mapValues { it.value.text.toString().trim() }
                runCatching { vault.save(updated) }
                    .onSuccess {
                        keys = updated
                        google.isVisible = !keys["SerpApi"].isNullOrBlank()
                        engines.forEach { (e, b) ->
                            if (e.credential != null)
                                b.isChecked = !keys[e.credential].isNullOrBlank()
                        }
                        refreshLabels()
                    }
                    .onFailure {
                        ErrorLog.add(host, "搜图 · 密钥", "无法安全保存密钥", it)
                        toast("无法安全保存密钥，请检查设备密钥库")
                    }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun confirm() {
        val selected = model.selected.toList()
        if (selected.isEmpty()) {
            toast("请勾选至少一个引擎")
            return
        }
        if (selected.any { it.credential != null && keys[it.credential].isNullOrBlank() }) {
            configure()
            return
        }
        val count = selected.count { it.credential == "SerpApi" }
        val fee =
            if (count > 0) "\n\nGoogle Lens / Bing 通过 SerpApi 上传一次图片，发起 $count 次查询，可能消耗付费额度。"
            else ""
        val names = selected.joinToString("、") { it.label }
        AlertDialog.Builder(host)
            .setTitle("上传并搜索？")
            .setMessage("将向 $names 提交图片的 JPEG 副本。仅选择可分享的图片，第三方将按各自政策处理图片及网络信息。$fee")
            .setPositiveButton("确认搜索") { _, _ -> model.search(keys) }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun render(s: SearchState) {
        preview.isVisible = s.image != null
        preview.setImageBitmap(s.image)
        choose.text = if (s.image == null) "选择图片" else "更换图片"
        choose.isEnabled = !s.busy && !s.loading
        search.isEnabled = s.image != null
        search.text = if (s.busy) "停止搜索" else "开始搜图"
        progress.isVisible = s.loading || s.busy
        engines.forEach { (e, box) ->
            box.isEnabled = !s.busy
            box.text =
                if (s.statuses.containsKey(e)) "${e.label}  ·  ${s.statuses[e]}" else box.text
        }
        if (s.statuses.isEmpty()) refreshLabels()
        val sorted = rankHits(s.hits)
        val strong =
            sorted.filter {
                it.hit.strong &&
                    (!s.busy ||
                        it.hit.exact ||
                        it.hit.local != null ||
                        !allowedPreview(it.hit.thumb))
            }
        val hidden = sorted.size - strong.size
        note.text = s.note.ifBlank { if (s.busy) "正在搜索并比对缩略图…" else "" }
        note.isVisible = note.text.isNotBlank()
        summary.isVisible = s.statuses.isNotEmpty()
        summary.text =
            when {
                s.busy -> "正在核对缩略图 · 已匹配 ${strong.size} 条"
                sorted.isEmpty() -> "暂无可用来源，请查看各引擎状态"
                strong.isEmpty() -> "未找到可信的同图或高相似结果。普通照片可尝试启用 Google Lens 或 Bing。"
                else -> "同图或高相似 ${strong.size} 条"
            }
        other.isVisible = !s.busy && hidden > 0
        other.text = if (model.showAll) "仅显示同图和高相似" else "展开低置信度候选（$hidden）"
        results.items = if (model.showAll) strong + sorted.filterNot { it in strong } else strong
        results.state = s
        results.notifyDataSetChanged()
    }

    private inner class Results : BaseAdapter() {
        var items = listOf<Match>()
        var state = SearchState()

        override fun getCount() = items.size

        override fun getItem(position: Int) = items[position]

        override fun getItemId(position: Int) = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val match = items[position]
            val hit = match.hit
            val row =
                LinearLayout(host).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    setBackgroundColor(panel)
                    setPadding(dp(10), dp(8), dp(10), dp(8))
                }
            val thumb = state.previews[hit.thumb]
            if (thumb != null)
                row.addView(
                    ImageView(host).apply {
                        scaleType = ImageView.ScaleType.FIT_CENTER
                        setImageBitmap(thumb)
                    },
                    LinearLayout.LayoutParams(dp(94), dp(102)).apply { marginEnd = dp(12) },
                )
            val info = LinearLayout(host).apply { orientation = LinearLayout.VERTICAL }
            val score =
                when {
                    hit.exact -> "引擎标记同图"
                    !hit.strong -> "未确认匹配"
                    hit.local != null && hit.local >= 94 -> "缩略图高度相似"
                    hit.percent != null -> "引擎相似度 ${hit.percent}%"
                    hit.local != null -> "缩略图估算 ${hit.local}%"
                    else -> "相似度未知"
                }
            info.addView(label(score, 14, blue).apply { setTypeface(null, Typeface.BOLD) })
            info.addView(label(hit.title.take(160), 15).apply { maxLines = 2 })
            info.addView(label(URI(hit.page).host + " ↗", 13, sub))
            info.addView(label(match.engines.joinToString(" · ") { it.label }, 12, blue))
            row.addView(info, LinearLayout.LayoutParams(0, -2, 1f))
            return row
        }
    }
}
