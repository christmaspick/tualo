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
    var mode = ConversionMode.GIF
    val doc get() = mode == ConversionMode.PDF
    var audioFormat = AudioFormat.MP3
    val mime get() = when (mode) {
        ConversionMode.GIF -> "image/gif"
        ConversionMode.PDF -> "application/pdf"
        ConversionMode.AUDIO -> audioFormat.mime
    }
    fun changeAudioFormat(format:AudioFormat){
        if (audioFormat == format || state.value?.busy == true) return
        audioFormat = format
        state.value?.output?.delete()
        state.value=ConvertState()
    }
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
                .getOrNull() ?: if (doc) tr("Document", "文档", "文件") else "视频"
        state.value = ConvertState(tr("File ready","文件已就绪","檔案已就緒"))
    }

    fun cancel() {
        control.cancel()
    }

    fun convert() {
        val uri = input ?: return
        if (state.value?.busy == true) return
        val word = doc
        val audio = audioFormat.takeIf { mode == ConversionMode.AUDIO }
        val side = sizes[choice]
        control = TransferControl()
        state.value = ConvertState(tr("Reading file…","正在读取文件…","正在讀取檔案…"), true)
        thread {
            val original = File(dir, "source.bin")
            val result = File(dir, if (word) "result.pdf" else if(audio!=null) "result.${audio.extension}" else "result.gif")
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
                            check(!word || total <= 32L * 1024 * 1024) { tr("Select a Word file up to 32 MB", "Word 文件请控制在 32 MB 以内", "Word 檔案請控制在 32 MB 以內") }
                            out.write(buffer, 0, n)
                        }
                    }
                } ?: error(tr("Cannot read file", "无法读取文件", "無法讀取檔案"))
                if (word) {
                    state.postValue(ConvertState(tr("Preparing PDF…", "正在排版 PDF…", "正在排版 PDF…"), true))
                    writeWordPdf(original, result, control)
                } else if(audio!=null) {
                    state.postValue(ConvertState(tr("Extracting audio…","正在提取音频…","正在擷取音訊…"),true))
                    encodeMedia(app,control,result,audio.arguments(original.name,result.name))
                } else {
                    state.postValue(ConvertState(tr("Creating GIF. Longer clips take more time…", "正在生成 GIF，较长的视频需要更多时间…", "正在生成 GIF，較長的影片需要更多時間…"), true))
                    encodeMedia(
                        app,
                        control,
                        result,
                        gifArgs(original.name, result.name, side, true),
                    )
                }
                control.checkPoint()
                val size = android.text.format.Formatter.formatFileSize(app, result.length())
                state.postValue(ConvertState(tr("Converted · $size. Choose where to save.","转换完成 · $size，请选择保存位置","轉換完成 · $size，請選擇儲存位置"), output = result))
            } catch (e: Exception) {
                result.delete()
                if (!control.cancelled) ErrorLog.add(app, tr("Convert files", "文件转换", "檔案轉換"), e.message.orEmpty(), e)
                state.postValue(
                    ConvertState(
                        if (control.cancelled) tr("Conversion canceled","已取消转换","已取消轉換")
                        else if(audio!=null && e.message.orEmpty().contains("matches no streams",true)) tr("No audio track found","视频中没有音轨","影片中沒有音軌")
                        else if(audio!=null) tr("Could not extract audio. Check the video and free space.","音频提取失败，请检查视频和剩余空间。","音訊擷取失敗，請檢查影片和剩餘空間。")
                        else if (word) tr("Conversion failed. Check the format, encryption and size.", "转换失败，请检查文件格式、加密状态和大小。", "轉換失敗，請檢查檔案格式、加密狀態和大小。") + e.message.orEmpty().take(60)
                        else tr("Cannot convert. Check the video format and free space.", "无法转换，请检查视频格式与剩余空间。", "無法轉換，請檢查影片格式與剩餘空間。")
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
            state.value = ConvertState(tr("Choose a different location to protect the source file", "请另选位置，避免覆盖源文件", "請另選位置，避免覆蓋原始檔"), output = output)
            return
        }
        state.value = ConvertState(tr("Saving…","正在保存…","正在儲存…"), true)
        thread {
            try {
                app.contentResolver.openOutputStream(uri, "wt")?.use { out ->
                    output.inputStream().use { it.copyTo(out) }
                } ?: error(tr("Cannot write to this location", "无法写入所选位置", "無法寫入所選位置"))
                state.postValue(ConvertState(tr("Saved. You can now open the file.","已保存，可打开查看","已儲存，可開啟查看"), output = output, saved = uri))
            } catch (e: Exception) {
                ErrorLog.add(app, tr("Save converted file", "保存转换文件", "儲存轉換檔案"), tr("Save failed", "保存失败", "儲存失敗"), e)
                state.postValue(ConvertState(tr("Save failed. Choose another location.", "保存失败，请另选位置", "儲存失敗，請另選位置"), output = output))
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

    private val audioSavers = AudioFormat.entries.associateWith { format ->
        host.registerForActivityResult(ActivityResultContracts.CreateDocument(format.mime)) {
            it?.let(model::save)
        }
    }

    private fun dp(n: Int) = (n * host.resources.displayMetrics.density).toInt()

    private val dark =
        host.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK ==
            Configuration.UI_MODE_NIGHT_YES
    private val palette = Palette.current(host)
    private val accent = if (dark) palette.night else palette.light

    private fun label(title: String, sz: Int) =
        TextView(host).apply {
            text = title
            textSize = sz.toFloat()
            setPadding(0, dp(10), 0, dp(10))
        }

    private fun button(title: String, fn: () -> Unit) =
        MaterialButton(host).apply {
            text = title
            backgroundTintList=android.content.res.ColorStateList.valueOf(palette.light)
            setTextColor(Color.WHITE)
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
        body.addView(label(tr("File conversion","本机转换","本機轉換"), 22).apply { paint.isFakeBoldText = true })
        val type = RadioGroup(host).apply { orientation = RadioGroup.HORIZONTAL }
        host.resources.getStringArray(R.array.conversion_modes).forEachIndexed { index, title ->
            type.addView(
                RadioButton(host).apply {
                    id = View.generateViewId()
                    text = title
                    isChecked = model.mode.ordinal == index
                    textSize=13f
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

        val selected =
            label("", 16).apply {
                setTextColor(accent)
                maxLines = 3
            }
        val preview =
            previewView(host, 148).apply {
                contentDescription = tr("Play selected video", "播放所选视频", "播放所選影片")
                setOnClickListener { model.input?.let { video -> playPreview(host, video) } }
            }
        val pickFile =
            button(tr("Choose file","选择文件","選擇檔案")) {
                pick.launch(
                    if (model.doc)
                        arrayOf(
                            "application/msword",
                            "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                        )
                    else arrayOf("video/*")
                )
            }
        val resolution = label(tr("GIF size · preserve aspect ratio", "GIF 分辨率 · 按比例缩小，不放大", "GIF 解析度 · 按比例縮小，不放大"), 14)
        val spinner =
            Spinner(host).apply {
                adapter =
                    ArrayAdapter(
                        host,
                        android.R.layout.simple_spinner_dropdown_item,
                        ConversionModel.sizes.map { if (it == 0) tr("Original size", "原始分辨率", "原始解析度") else tr("Long edge $it px", "最长边 $it px", "最長邊 $it px") },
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
        val audioLabel=label(host.getString(R.string.audio_format),14)
        val formatPicker=Spinner(host).apply{
            adapter=ArrayAdapter(host,android.R.layout.simple_spinner_dropdown_item,AudioFormat.entries.map{it.name})
            minimumHeight=dp(50)
            contentDescription=audioLabel.text
            setSelection(model.audioFormat.ordinal)
            onItemSelectedListener=object:AdapterView.OnItemSelectedListener{
                override fun onNothingSelected(parent:AdapterView<*>){}
                override fun onItemSelected(parent:AdapterView<*>,view:View?,position:Int,id:Long){
                    model.changeAudioFormat(AudioFormat.entries[position])
                }
            }
        }
        val message = label("", 14)
        val progress =
            ProgressBar(host, null, android.R.attr.progressBarStyleHorizontal).apply {
                isIndeterminate = true
            }
        val run =
            button(tr("Convert","开始转换","開始轉換")) {
                val current = model.state.value!!
                when {
                    current.busy -> model.cancel()
                    current.output != null -> {
                        val base = model.name.substringBeforeLast('.').take(96).ifBlank{"tualo"}
                        when(model.mode){
                            ConversionMode.PDF->pdf.launch("$base.pdf")
                            ConversionMode.GIF->gif.launch("$base.gif")
                            ConversionMode.AUDIO->audioSavers.getValue(model.audioFormat).launch("$base.${model.audioFormat.extension}")
                        }
                    }
                    else -> model.convert()
                }
            }
        val open =
            button(tr("Open file","打开文件","開啟檔案")) {
                runCatching {
                        host.startActivity(
                            Intent(Intent.ACTION_VIEW)
                                .setDataAndType(
                                    model.state.value?.saved,
                                    model.mime,
                                )
                                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        )
                    }
                    .onFailure { Toast.makeText(host, tr("No app can open this file", "没有可打开此文件的应用", "沒有可開啟此檔案的應用"), Toast.LENGTH_SHORT).show() }
            }
        listOf(preview, selected, pickFile, resolution, spinner, audioLabel,formatPicker, progress, message, run, open)
            .forEach { box.addView(it) }
        type.setOnCheckedChangeListener { _, id ->
            model.mode=ConversionMode.entries[type.indexOfChild(type.findViewById<View>(id))]
            model.reset()
            box.alpha = 0.4f
            box.animate().alpha(1f).setDuration(200).start()
        }
        model.state.observe(host) { s ->
            for (i in 0 until type.childCount) type.getChildAt(i).isEnabled = !s.busy
            selected.text = model.name
            selected.isVisible = model.input != null
            preview.isVisible = !model.doc && model.input != null
            if (preview.isVisible && preview.tag != model.input.toString())
                displayPreview(preview, model.input.toString())
            pickFile.text = if (model.input == null) tr("Choose file","选择文件","選擇檔案") else tr("Change file","更换文件","更換檔案")
            pickFile.isEnabled = !s.busy
            resolution.isVisible = model.mode==ConversionMode.GIF
            spinner.isVisible = resolution.isVisible
            audioLabel.isVisible = model.mode==ConversionMode.AUDIO
            formatPicker.isVisible = audioLabel.isVisible
            formatPicker.isEnabled = !s.busy
            spinner.isEnabled = !s.busy
            message.text = s.message
            message.isVisible = s.message.isNotBlank()
            progress.isVisible = s.busy
            run.isVisible = model.input != null
            run.isEnabled = s.message != tr("Saving…","正在保存…","正在儲存…")
            run.text =
                when {
                    s.busy -> if (run.isEnabled) tr("Cancel conversion","取消转换","取消轉換") else tr("Saving","正在保存","正在儲存")
                    s.output != null -> tr("Save as ","另存为 ","另存為 ") + s.output.extension.uppercase(java.util.Locale.ROOT)
                    else -> tr("Convert","开始转换","開始轉換")
                }
            open.isVisible = s.saved != null
        }

        return ScrollView(host).apply { addView(body) }
    }
}
