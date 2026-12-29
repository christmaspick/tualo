package com.example.xvideodownloader

import android.app.AlertDialog
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.*
import androidx.lifecycle.ViewModelProvider
import com.google.android.material.button.MaterialButton
import java.net.URI

class ImageSearchActivity : AppCompatActivity() {
    private val model by lazy { ViewModelProvider(this)[SearchModel::class.java] }
    private val vault by lazy { SearchKeys(this) }
    private val dark
        get() =
            (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                Configuration.UI_MODE_NIGHT_YES

    private val ink
        get() = if (dark) Color.WHITE else Color.rgb(20, 36, 56)

    private val sub
        get() = if (dark) Color.LTGRAY else Color.rgb(77, 96, 117)

    private val blue
        get() = if (dark) Color.rgb(147, 196, 255) else Color.rgb(24, 91, 194)

    private val panel
        get() = if (dark) Color.rgb(34, 43, 57) else Color.WHITE

    private fun dp(n: Int) = (resources.displayMetrics.density * n).toInt()

    private fun label(value: String, size: Int = 14, color: Int = ink) =
        TextView(this).apply {
            text = value
            textSize = size.toFloat()
            setTextColor(color)
            setPadding(0, dp(4), 0, dp(4))
        }

    private fun action(value: String, primary: Boolean = false, onTap: () -> Unit) =
        MaterialButton(this).apply {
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
        LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            children.forEach {
                addView(it, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(4) })
            }
        }

    private val pick =
        registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
            if (uri != null) model.select(applicationContext.contentResolver, uri)
        }
    private val preview by lazy {
        ImageView(this).apply {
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
        ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            isIndeterminate = true
        }
    }
    private val engines = mutableMapOf<Engine, CheckBox>()
    private val results = Results()
    private var keys = emptyMap<String, String>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        keys =
            runCatching { vault.read() }
                .onFailure { ErrorLog.add(this, "搜图 · 密钥", "无法读取已保存的密钥", it) }
                .getOrDefault(emptyMap())
        val list =
            ListView(this).apply {
                setBackgroundColor(if (dark) Color.rgb(19, 26, 37) else Color.rgb(244, 248, 253))
                dividerHeight = dp(8)
            }
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowCompat.getInsetsController(window, window.decorView).isAppearanceLightStatusBars =
            !dark
        ViewCompat.setOnApplyWindowInsetsListener(list) { v, w ->
            val pad =
                w.getInsets(
                    WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
                )
            v.setPadding(pad.left + dp(16), pad.top, pad.right + dp(16), pad.bottom)
            w
        }
        val header =
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, dp(8), 0, dp(8))
            }
        header.addView(
            line(
                action("返回") { finish() },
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
                CheckBox(this).apply {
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
        setContentView(list)
        model.state.observe(this, ::render)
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
                startActivity(
                    Intent(Intent.ACTION_VIEW, Uri.parse(page))
                        .addCategory(Intent.CATEGORY_BROWSABLE)
                )
            }
            .onFailure { toast("没有可打开此链接的应用") }
    }

    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_LONG).show()

    private fun configure() {
        val content =
            LinearLayout(this).apply {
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
                    EditText(this).apply {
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
        AlertDialog.Builder(this)
            .setTitle("搜索服务密钥")
            .setView(ScrollView(this).apply { addView(content) })
            .setPositiveButton("保存") { _, _ ->
                val updated = fields.mapValues { it.value.text.toString().trim() }
                runCatching { vault.save(updated) }
                    .onSuccess {
                        keys = updated
                        engines.forEach { (e, b) ->
                            if (e.credential != null)
                                b.isChecked = !keys[e.credential].isNullOrBlank()
                        }
                        refreshLabels()
                    }
                    .onFailure {
                        ErrorLog.add(this, "搜图 · 密钥", "无法安全保存密钥", it)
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
        AlertDialog.Builder(this)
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
        val strong = sorted.filter { it.hit.strong }
        val hidden = sorted.size - strong.size
        note.text = s.note.ifBlank { if (s.busy) "正在搜索并比对缩略图…" else "" }
        note.isVisible = note.text.isNotBlank()
        summary.isVisible = s.statuses.isNotEmpty()
        summary.text =
            when {
                s.busy && sorted.isEmpty() -> ""
                sorted.isEmpty() -> "暂无可用来源，请查看各引擎状态"
                else -> "同图或高相似 ${strong.size} 条 · 共 ${sorted.size} 个来源"
            }
        other.isVisible = hidden > 0
        other.text = if (model.showAll) "仅显示同图和高相似" else "显示其他候选（$hidden）"
        results.items = if (model.showAll) sorted else strong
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
                LinearLayout(this@ImageSearchActivity).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    setBackgroundColor(panel)
                    setPadding(dp(10), dp(8), dp(10), dp(8))
                }
            val thumb = state.previews[hit.thumb]
            if (thumb != null)
                row.addView(
                    ImageView(this@ImageSearchActivity).apply {
                        scaleType = ImageView.ScaleType.FIT_CENTER
                        setImageBitmap(thumb)
                    },
                    LinearLayout.LayoutParams(dp(94), dp(102)).apply { marginEnd = dp(12) },
                )
            val info =
                LinearLayout(this@ImageSearchActivity).apply { orientation = LinearLayout.VERTICAL }
            val score =
                when {
                    hit.exact -> "引擎标记同图"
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
