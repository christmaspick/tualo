package com.example.xvideodownloader

import android.app.Application
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.provider.OpenableColumns
import android.view.View
import android.widget.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.isVisible
import androidx.lifecycle.*
import com.google.android.material.button.MaterialButton
import java.io.File
import kotlin.concurrent.thread

internal data class ConvertState(
    val message: String = "",
    val busy: Boolean = false,
    val output: File? = null,
    val saved: Uri? = null,
)

internal class ConversionModel(private val app: Application) : AndroidViewModel(app) {
    val state = MutableLiveData(ConvertState())
    var doc = false
    var input: Uri? = null
    var name = ""
    var choice = 0
    private var control = TransferControl()
    private val dir = File(app.cacheDir, "convert-" + java.util.UUID.randomUUID())
    @Volatile private var closed = false

    fun reset() {
        input = null
        name = ""
        state.value?.output?.delete()
        state.value = ConvertState()
    }

    fun select(uri: Uri) {
        reset()
        input = uri
        name =
            runCatching {
                    app.contentResolver
                        .query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                        ?.use { if (it.moveToFirst()) it.getString(0) else null }
                }
                .getOrNull() ?: if (doc) "文档" else "视频"
        state.value = ConvertState("文件已就绪")
    }

    fun cancel() {
        control.cancel()
    }

    fun convert() {
        val uri = input ?: return
        if (state.value?.busy == true) return
        val word = doc
        val side = sizes[choice]
        control = TransferControl()
        state.value = ConvertState("正在读取文件…", true)
        thread {
            val original = File(dir, "source.bin")
            val result = File(dir, if (word) "result.pdf" else "result.gif")
            try {
                check(dir.isDirectory || dir.mkdirs())
                app.contentResolver.openInputStream(uri)?.use { src ->
                    original.outputStream().use { out ->
                        val buffer = ByteArray(65536)
                        var total = 0L
                        while (true) {
                            control.checkPoint()
                            val n = src.read(buffer)
                            if (n < 0) break
                            total += n
                            check(!word || total <= 32L * 1024 * 1024) { "Word 文件请控制在 32 MB 以内" }
                            out.write(buffer, 0, n)
                        }
                    }
                } ?: error("无法读取文件")
                if (word) {
                    state.postValue(ConvertState("正在排版 PDF…", true))
                    writeWordPdf(original, result, control)
                } else {
                    state.postValue(ConvertState("正在生成 GIF，较长的视频需要更多时间…", true))
                    encodeAnimation(
                        app,
                        control,
                        result,
                        gifArgs(original.name, result.name, side, true),
                    )
                }
                control.checkPoint()
                val size = android.text.format.Formatter.formatFileSize(app, result.length())
                state.postValue(ConvertState("转换完成 · $size，请选择保存位置", output = result))
            } catch (e: Exception) {
                result.delete()
                if (!control.cancelled) ErrorLog.add(app, "文件转换", e.message.orEmpty(), e)
                state.postValue(
                    ConvertState(
                        if (control.cancelled) "已取消转换"
                        else if (word) "转换失败，请检查文件格式、加密状态和大小。" + e.message.orEmpty().take(60)
                        else "无法转换，请检查视频格式与剩余空间。"
                    )
                )
            } finally {
                original.delete()
                if (closed) dir.deleteRecursively()
            }
        }
    }

    fun save(uri: Uri) {
        val output = state.value?.output ?: return
        if (uri == input) {
            state.value = ConvertState("请另选位置，避免覆盖源文件", output = output)
            return
        }
        state.value = ConvertState("正在保存…", true)
        thread {
            try {
                app.contentResolver.openOutputStream(uri, "wt")?.use { out ->
                    output.inputStream().use { it.copyTo(out) }
                } ?: error("无法写入所选位置")
                state.postValue(ConvertState("已保存，可打开查看", output = output, saved = uri))
            } catch (e: Exception) {
                ErrorLog.add(app, "保存转换文件", "保存失败", e)
                state.postValue(ConvertState("保存失败，请另选位置", output = output))
            } finally {
                if (closed) dir.deleteRecursively()
            }
        }
    }

    override fun onCleared() {
        closed = true
        control.cancel()
        if (state.value?.busy != true) dir.deleteRecursively()
    }

    companion object {
        val sizes = listOf(0, 1080, 720, 640, 480, 320)
    }
}

internal class ConversionPane(private val host: AppCompatActivity) {
    private val model = ViewModelProvider(host)[ConversionModel::class.java]
    private val pick =
        host.registerForActivityResult(ActivityResultContracts.OpenDocument()) {
            it?.let(model::select)
        }
    private val pdf =
        host.registerForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) {
            it?.let(model::save)
        }
    private val gif =
        host.registerForActivityResult(ActivityResultContracts.CreateDocument("image/gif")) {
            it?.let(model::save)
        }

    private fun dp(n: Int) = (n * host.resources.displayMetrics.density).toInt()

    private val dark =
        host.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK ==
            Configuration.UI_MODE_NIGHT_YES
    private val accent = if (dark) Color.rgb(145, 195, 255) else Color.rgb(29, 97, 201)

    private fun label(title: String, sz: Int) =
        TextView(host).apply {
            text = title
            textSize = sz.toFloat()
            setPadding(0, dp(10), 0, dp(10))
        }

    private fun button(title: String, fn: () -> Unit) =
        MaterialButton(host).apply {
            text = title
            isAllCaps = false
            cornerRadius = dp(14)
            minimumHeight = dp(56)
            setOnClickListener { fn() }
        }

    fun create(): View {
        val body =
            LinearLayout(host).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(18), dp(16), dp(18), dp(28))
            }
        body.addView(label("本机转换", 22).apply { paint.isFakeBoldText = true })
        val type = RadioGroup(host).apply { orientation = RadioGroup.HORIZONTAL }
        listOf("视频转 GIF", "Word 转 PDF").forEachIndexed { index, title ->
            type.addView(
                RadioButton(host).apply {
                    id = View.generateViewId()
                    text = title
                    isChecked = model.doc == (index == 1)
                    minHeight = dp(50)
                },
                LinearLayout.LayoutParams(0, -2, 1f),
            )
        }
        body.addView(type)
        val box =
            LinearLayout(host).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(16), dp(12), dp(16), dp(16))
                background =
                    GradientDrawable().apply {
                        cornerRadius = dp(20).toFloat()
                        setColor(if (dark) Color.rgb(34, 43, 57) else Color.WHITE)
                    }
            }
        body.addView(box)
        val note = label("", 14)
        val selected =
            label("", 16).apply {
                setTextColor(accent)
                maxLines = 3
            }
        val preview =
            previewView(host, 148).apply {
                contentDescription = "播放所选视频"
                setOnClickListener { model.input?.let { video -> playPreview(host, video) } }
            }
        val pickFile =
            button("选择文件") {
                pick.launch(
                    if (model.doc)
                        arrayOf(
                            "application/msword",
                            "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                        )
                    else arrayOf("video/*")
                )
            }
        val resolution = label("GIF 分辨率 · 按比例缩小，不放大", 14)
        val spinner =
            Spinner(host).apply {
                adapter =
                    ArrayAdapter(
                        host,
                        android.R.layout.simple_spinner_dropdown_item,
                        ConversionModel.sizes.map { if (it == 0) "原始分辨率" else "最长边 $it px" },
                    )
                minimumHeight = dp(50)
                setSelection(model.choice)
                onItemSelectedListener =
                    object : AdapterView.OnItemSelectedListener {
                        override fun onNothingSelected(parent: AdapterView<*>) {}

                        override fun onItemSelected(
                            parent: AdapterView<*>,
                            view: View?,
                            position: Int,
                            id: Long,
                        ) {
                            if (model.choice != position && model.state.value?.busy != true) {
                                model.choice = position
                                model.state.value?.output?.delete()
                                model.state.value = ConvertState()
                            }
                        }
                    }
            }
        val message = label("", 14)
        val progress =
            ProgressBar(host, null, android.R.attr.progressBarStyleHorizontal).apply {
                isIndeterminate = true
            }
        val run =
            button("开始转换") {
                val current = model.state.value!!
                when {
                    current.busy -> model.cancel()
                    current.output != null -> {
                        val base = model.name.substringBeforeLast('.').take(96)
                        if (model.doc) pdf.launch("$base.pdf") else gif.launch("$base.gif")
                    }
                    else -> model.convert()
                }
            }
        val open =
            button("打开文件") {
                runCatching {
                        host.startActivity(
                            Intent(Intent.ACTION_VIEW)
                                .setDataAndType(
                                    model.state.value?.saved,
                                    if (model.doc) "application/pdf" else "image/gif",
                                )
                                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        )
                    }
                    .onFailure { Toast.makeText(host, "没有可打开此文件的应用", Toast.LENGTH_SHORT).show() }
            }
        listOf(note, preview, selected, pickFile, resolution, spinner, progress, message, run, open)
            .forEach { box.addView(it) }
        type.setOnCheckedChangeListener { _, id ->
            model.doc = id == type.getChildAt(1).id
            model.reset()
            box.alpha = 0.4f
            box.animate().alpha(1f).setDuration(200).start()
        }
        model.state.observe(host) { s ->
            for (i in 0..1) type.getChildAt(i).isEnabled = !s.busy
            note.text =
                if (model.doc) "支持 DOCX 正文、标题、常见插图及简表，旧版 DOC 提取正文。复杂排版可能变化。限 32 MB。"
                else "支持 MP4、MOV、WebM、MKV 等视频。GIF 不含声音，建议使用短片。"
            selected.text = model.name
            selected.isVisible = model.input != null
            preview.isVisible = !model.doc && model.input != null
            if (preview.isVisible && preview.tag != model.input.toString())
                displayPreview(preview, model.input.toString())
            pickFile.text = if (model.input == null) "选择文件" else "更换文件"
            pickFile.isEnabled = !s.busy
            resolution.isVisible = !model.doc
            spinner.isVisible = !model.doc
            spinner.isEnabled = !s.busy
            message.text = s.message
            message.isVisible = s.message.isNotBlank()
            progress.isVisible = s.busy
            run.isVisible = model.input != null
            run.isEnabled = s.message != "正在保存…"
            run.text =
                when {
                    s.busy -> if (run.isEnabled) "取消转换" else "正在保存"
                    s.output != null -> "另存为 " + if (model.doc) "PDF" else "GIF"
                    else -> "开始转换"
                }
            open.isVisible = s.saved != null
        }
        body.addView(label("处理过程在本机完成，源文件保留。", 13))
        return ScrollView(host).apply { addView(body) }
    }
}
