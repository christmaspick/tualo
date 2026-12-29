package com.example.xvideodownloader

import com.formdev.flatlaf.FlatLightLaf
import java.awt.*
import java.awt.datatransfer.*
import java.awt.image.BufferedImage
import java.io.*
import java.net.URI
import java.nio.file.Files
import java.time.LocalTime
import java.util.concurrent.*
import java.util.prefs.Preferences
import javax.imageio.ImageIO
import javax.swing.*
import javax.swing.border.EmptyBorder
import kotlin.concurrent.thread

private const val version = "1.0.0"
private const val repo = "https://github.com/christmaspick/tualo"
private val blue = Color(0x294eeb)
private val pale = Color(0xf3f6fc)
private val ink = Color(0x172544)
private val fontName =
    if (System.getProperty("os.name").startsWith("Windows")) "Microsoft YaHei UI"
    else "Noto Sans CJK SC"

private fun ui(block: () -> Unit) = SwingUtilities.invokeLater(block)

private fun label(s: String, n: Int = 14, c: Color = ink) =
    JLabel(s).apply {
        foreground = c
        font = Font(fontName, if (n >= 18) Font.BOLD else Font.PLAIN, n)
        putClientProperty("html.disable", true)
    }

private fun btn(s: String, primary: Boolean = false, click: () -> Unit) =
    JButton(s).apply {
        if (primary) {
            background = blue
            foreground = Color.WHITE
        }
        margin = Insets(8, 14, 8, 14)
        addActionListener { click() }
    }

private fun row(vararg items: Component) =
    JPanel(FlowLayout(FlowLayout.LEFT, 6, 4)).apply {
        isOpaque = false
        items.forEach { add(it) }
    }

private fun panel(center: Component, north: Component? = null, south: Component? = null) =
    JPanel(BorderLayout(10, 12)).apply {
        isOpaque = false
        add(center)
        if (north != null) add(north, BorderLayout.NORTH)
        if (south != null) add(south, BorderLayout.SOUTH)
    }

private fun stack(vararg parts: Component) =
    JPanel().apply {
        isOpaque = false
        layout = BoxLayout(this, BoxLayout.Y_AXIS)
        parts.forEach { add(it) }
    }

private fun card(body: Component) =
    panel(body).apply {
        background = Color.WHITE
        isOpaque = true
        border = EmptyBorder(22, 24, 22, 24)
    }

private fun jpeg(f: File): ByteArray {
    require(f.length() in 1..32L * 1024 * 1024) { "请选择 32 MB 内的图片" }
    val img =
        ImageIO.createImageInputStream(f).use { input ->
            val reader =
                ImageIO.getImageReaders(input).asSequence().firstOrNull()
                    ?: error("请选择 JPG、PNG 或 GIF")
            try {
                reader.input = input
                val size = maxOf(reader.getWidth(0), reader.getHeight(0))
                require(size <= 30000) { "图片尺寸过大" }
                val step = maxOf(1, size / 1280)
                reader.read(
                    0,
                    reader.defaultReadParam.apply { setSourceSubsampling(step, step, 0, 0) },
                )
            } finally {
                reader.dispose()
            }
        }
    for (edge in listOf(1280, 960, 640, 400)) {
        val k = minOf(1.0, edge.toDouble() / maxOf(img.width, img.height))
        val out =
            BufferedImage(
                maxOf(1, (img.width * k).toInt()),
                maxOf(1, (img.height * k).toInt()),
                BufferedImage.TYPE_INT_RGB,
            )
        val g = out.createGraphics()
        g.drawImage(img, 0, 0, out.width, out.height, Color.WHITE, null)
        g.dispose()
        val data = ByteArrayOutputStream()
        ImageIO.write(out, "jpg", data)
        if (data.size() < 490000) return data.toByteArray()
    }
    error("图片无法压缩")
}

private fun gifFilter(width: String, fps: String): String {
    val scale = if (width == "原尺寸") "" else "scale='min(iw,$width)':-1:flags=lanczos,"
    return "fps=$fps," + scale + "split[a][b];[a]palettegen[p];[b][p]paletteuse=dither=sierra2_4a"
}

private fun formatFor(q: String): String {
    val limit = if (q == "最高画质") "" else "[height<=" + q.removeSuffix("p") + "]"
    return "bv*$limit+ba/b$limit"
}

private fun extractLink(text: String): String {
    val link =
        Regex("https?://[^\\s，。；【】<>\\\"]+").find(text)?.value?.trimEnd(')', ']', '！', '、')
            ?: error("请粘贴包含网址的文本")
    val uri = URI(link)
    require(uri.host != null && uri.userInfo == null) { "链接无效" }
    return link
}

private data class Entry(val title: String, val info: String, val url: String, val thumb: String)

private class Window : JFrame("图捞  ·  Windows  $version") {
    private val prefs = Preferences.userRoot().node("tualo/desktop")
    private var folder =
        File(prefs.get("folder", File(System.getProperty("user.home"), "Downloads/Tualo").path))
    private val path = label(folder.path, 13)
    private val log =
        JTextArea().apply {
            isEditable = false
            lineWrap = true
            margin = Insets(10, 10, 10, 10)
        }
    private val activity = label("就绪", 14, blue)
    private val jobs = Executors.newFixedThreadPool(7)
    private val images = Executors.newFixedThreadPool(3)
    private var running: Process? = null
    private var stopped = false
    private val cancel =
        btn("停止任务") {
                stopped = true
                running?.let { p ->
                    p.descendants().forEach { it.destroyForcibly() }
                    p.destroyForcibly()
                }
            }
            .apply { isEnabled = false }
    private val keys = mutableMapOf<String, String>()
    private val reverse = mutableSetOf(Engine.IQDB, Engine.TRACE)
    private var current = SearchHttp()
    private val rows = DefaultListModel<Entry>()
    private val results = JList(rows)
    private val thumbs = mutableMapOf<String, ImageIcon?>()
    private val count = label("输入关键词，或选择本地图片查找来源", 13)
    private val tabs = JTabbedPane()

    private fun message(s: String) {
        JOptionPane.showMessageDialog(this, s, "图捞", JOptionPane.PLAIN_MESSAGE)
    }

    private fun report(s: String) {
        activity.text = s.take(84)
        log.append(LocalTime.now().toString().take(8) + "    " + s + "\n")
        log.caretPosition = log.document.length
    }

    private fun browse(s: String) {
        runCatching { Desktop.getDesktop().browse(URI(s)) }.onFailure { message("无法打开浏览器") }
    }

    private fun pick(dir: Boolean = false): File? {
        val chooser = JFileChooser()
        if (dir) chooser.fileSelectionMode = JFileChooser.DIRECTORIES_ONLY
        return if (chooser.showOpenDialog(this) == JFileChooser.APPROVE_OPTION) chooser.selectedFile
        else null
    }

    private fun openFolder() {
        folder.mkdirs()
        runCatching { Desktop.getDesktop().open(folder) }.onFailure { message("无法打开目录") }
    }

    private fun execute(name: String, cmd: List<String>, output: File? = null) {
        if (running != null) return message("请等待当前任务完成")
        if (!folder.isDirectory && !folder.mkdirs()) return message("请选择可写目录")
        if (output?.exists() == true) return message("目标文件已存在，请更换目录或重命名后重试")
        val p =
            runCatching { ProcessBuilder(cmd).redirectErrorStream(true).start() }
                .getOrElse {
                    return message("无法启动工具，请完整解压软件包")
                }
        running = p
        stopped = false
        cancel.isEnabled = true
        report("$name · 正在处理")
        thread(isDaemon = true) {
            val code =
                runCatching {
                        p.inputStream.bufferedReader().useLines { lines ->
                            lines.forEach { line ->
                                val safe = line.replace(Regex("https?://\\S+"), "[链接]").take(180)
                                ui {
                                    if (safe.startsWith("[download]")) activity.text = safe.take(80)
                                    else if (safe.isNotBlank()) report(safe)
                                }
                            }
                        }
                        p.waitFor()
                    }
                    .getOrDefault(-1)
            ui {
                report(
                    when {
                        stopped -> "$name · 已停止"
                        code == 0 && (output == null || output.length() > 0) -> "$name · 已完成"
                        else -> "$name · 失败，请查看日志"
                    }
                )
                running = null
                cancel.isEnabled = false
            }
        }
    }

    private fun download(): JPanel {
        val link =
            JTextField().apply { putClientProperty("JTextField.placeholderText", "粘贴视频链接或分享文本") }
        val quality = JComboBox(arrayOf("最高画质", "1080p", "720p", "480p", "360p"))
        fun start() {
            val url =
                runCatching { extractLink(link.text) }
                    .getOrElse {
                        return message("未找到有效链接")
                    }
            link.text = url
            execute(
                "下载",
                listOf(
                    File("yt-dlp.exe").absolutePath,
                    "--ignore-config",
                    "--no-playlist",
                    "--no-overwrites",
                    "--newline",
                    "--encoding",
                    "utf-8",
                    "--windows-filenames",
                    "--trim-filenames",
                    "150",
                    "--ffmpeg-location",
                    File(".").absolutePath,
                    "-P",
                    folder.absolutePath,
                    "-o",
                    "%(title).110s [%(id)s].%(ext)s",
                    "-f",
                    formatFor(quality.selectedItem.toString()),
                    "--",
                    url,
                ),
            )
        }
        link.addActionListener { start() }
        val paste =
            btn("粘贴并下载", true) {
                val text =
                    runCatching {
                            Toolkit.getDefaultToolkit()
                                .systemClipboard
                                .getData(DataFlavor.stringFlavor) as String
                        }
                        .getOrNull()
                if (text.isNullOrBlank()) message("剪贴板中没有文本")
                else {
                    link.text = text
                    start()
                }
            }
        val form =
            panel(
                link,
                label("下载视频", 24),
                row(quality, paste, btn("下载输入的链接") { start() }, btn("清空") { link.text = "" }),
            )
        return panel(
            JScrollPane(log),
            stack(card(form), row(label("任务日志", 16), btn("清空日志") { log.text = "" })),
        )
    }

    private fun convert(): JPanel {
        val width =
            JComboBox(arrayOf("原尺寸", "1280", "960", "720", "540", "480", "360", "240")).apply {
                selectedItem = "720"
            }
        val fps = JComboBox(arrayOf("10", "15", "20", "24", "30")).apply { selectedItem = "15" }
        val gif =
            btn("选择视频并转换", true) {
                val file = pick() ?: return@btn
                val target = File(folder, file.nameWithoutExtension + ".gif")
                execute(
                    "生成 GIF",
                    listOf(
                        File("ffmpeg.exe").absolutePath,
                        "-nostdin",
                        "-hide_banner",
                        "-loglevel",
                        "error",
                        "-n",
                        "-i",
                        file.absolutePath,
                        "-filter_complex",
                        gifFilter(width.selectedItem.toString(), fps.selectedItem.toString()),
                        "-loop",
                        "0",
                        target.absolutePath,
                    ),
                    target,
                )
            }
        val pdf =
            btn("选择 Word 文件", true) {
                val office =
                    listOfNotNull(System.getenv("ProgramFiles"), System.getenv("ProgramFiles(x86)"))
                        .map { File(it, "LibreOffice/program/soffice.com") }
                        .firstOrNull { it.isFile }
                if (office == null) {
                    message("未在默认目录找到 LibreOffice，请先安装 LibreOffice")
                    return@btn
                }
                val file = pick() ?: return@btn
                if (file.extension.lowercase() !in listOf("doc", "docx"))
                    return@btn message("只支持 DOC 和 DOCX")
                execute(
                    "生成 PDF",
                    listOf(
                        office.absolutePath,
                        "--headless",
                        "--convert-to",
                        "pdf",
                        "--outdir",
                        folder.absolutePath,
                        file.absolutePath,
                    ),
                    File(folder, file.nameWithoutExtension + ".pdf"),
                )
            }
        return panel(
            JPanel().apply { isOpaque = false },
            stack(
                card(
                    panel(
                        row(label("最大宽度"), width, label("帧率"), fps, gif),
                        label("视频转 GIF", 22),
                        label("支持 MP4、MOV、WebM 等格式。长视频建议降低尺寸和帧率。", 13),
                    )
                ),
                Box.createVerticalStrut(14),
                card(
                    panel(
                        row(
                            pdf,
                            btn("获取 LibreOffice") {
                                browse("https://www.libreoffice.org/download/download-libreoffice/")
                            },
                        ),
                        label("Word 转 PDF", 22),
                        label("支持 DOC 和 DOCX，需在默认路径安装 LibreOffice。", 13),
                    )
                ),
            ),
        )
    }

    private fun configure() {
        val switches =
            MediaIndex.entries.associateWith {
                JCheckBox(it.label + if (it.video) " · 视频" else " · 图片", it.enabled(keys))
            }
        val choices = Engine.entries.associateWith { JCheckBox(it.label, it in reverse) }
        val fields = credentialLinks.keys.associateWith { JPasswordField(keys[it].orEmpty(), 16) }
        val options = JTabbedPane()
        fun grid(n: Int) = JPanel(GridLayout(0, n, 6, 4))
        options.addTab("关键词", JScrollPane(grid(2).apply { switches.values.forEach { add(it) } }))
        options.addTab(
            "以图搜图",
            JPanel(BorderLayout()).apply {
                add(
                    grid(2).apply {
                        choices.forEach { (e, b) ->
                            b.text = e.label + " · " + (e.credential ?: "免密钥")
                            add(b)
                        }
                    },
                    BorderLayout.NORTH,
                )
            },
        )
        options.addTab(
            "授权",
            JScrollPane(
                grid(1).apply {
                    fields.forEach { (id, f) ->
                        add(
                            panel(f).apply {
                                add(
                                    label(id).apply { preferredSize = Dimension(90, 28) },
                                    BorderLayout.WEST,
                                )
                                add(
                                    btn("申请") { browse(credentialLinks.getValue(id)) },
                                    BorderLayout.EAST,
                                )
                            }
                        )
                    }
                }
            ),
        )
        options.preferredSize = Dimension(520, 390)
        val box = panel(options, label("授权密钥仅在本次运行期间保留。勾选的接口可能收费。", 13))
        if (
            JOptionPane.showConfirmDialog(
                this,
                box,
                "引擎设置",
                JOptionPane.OK_CANCEL_OPTION,
                JOptionPane.PLAIN_MESSAGE,
            ) != JOptionPane.OK_OPTION
        )
            return
        keys.clear()
        fields.forEach { (id, f) -> keys[id] = String(f.password).trim() }
        switches.forEach { (idx, b) -> keys[idx.setting] = if (b.isSelected) "1" else "0" }
        reverse.clear()
        choices.filterValues { it.isSelected }.keys.forEach { reverse.add(it) }
        if (switches.any { (idx, b) -> b.isSelected && !idx.enabled(keys) })
            message("未填写密钥的关键词引擎将跳过")
    }

    private fun resetSearch(): SearchHttp {
        current.cancel()
        current = SearchHttp()
        rows.clear()
        thumbs.clear()
        count.text = "正在搜索…"
        return current
    }

    private fun keyword(term: String) {
        if (term.isBlank()) return message("请输入关键词")
        val config = keys.toMap()
        val sources =
            MediaIndex.entries.filter {
                it.enabled(config) &&
                    when (it) {
                        MediaIndex.CARDS -> term.length in 2..60
                        MediaIndex.ENCYCLOPEDIA -> hasHan(term) && term.length <= 40 && '/' !in term
                        else -> true
                    }
            }
        if (sources.isEmpty()) return message("请先启用搜索引擎")
        val session = resetSearch()
        val groups = mutableMapOf<MediaIndex, List<MediaResult>>()
        val ranker = KeywordRanker(term)
        val failures = mutableListOf<String>()
        for (idx in sources) jobs.execute {
            if (session !== current) return@execute
            val batch = runCatching {
                val raw = session.fetch(idx.request(term, config[idx.credential].orEmpty()))
                idx.parse(String(raw, Charsets.UTF_8), 36)
            }
            ui {
                if (session !== current) return@ui
                if (batch.isFailure) failures.add(idx.label)
                groups[idx] = batch.getOrDefault(emptyList())
                val items = ranker.rank(groups)
                rows.clear()
                rows.addAll(
                    items.map { h ->
                        Entry(
                            h.title,
                            (if (h.video) "视频" else "图片") +
                                "   ·   " +
                                h.providers.joinToString(" / ") +
                                (if (ranker.primary(h)) "" else "   ·   扩展结果"),
                            h.page,
                            h.thumb,
                        )
                    }
                )
                count.text =
                    "「$term」  ${rows.size()} 条结果     已返回 ${groups.size} / ${sources.size}     失败 ${failures.size}"
                if (groups.size == sources.size && failures.isNotEmpty())
                    report("未能访问  " + failures.distinct().joinToString("、"))
            }
        }
    }

    private fun byImage() {
        val selected = reverse.toList()
        if (
            selected.isEmpty() ||
                selected.any { it.credential != null && keys[it.credential].isNullOrBlank() }
        )
            return message("请在引擎设置中勾选引擎并填写所需密钥")
        val file = pick() ?: return
        val names = selected.joinToString("、") { it.label }
        if (
            JOptionPane.showConfirmDialog(
                this,
                "将图片的 JPEG 副本上传到 $names 搜索？\n授权接口可能消耗额度。",
                "确认上传",
                JOptionPane.YES_NO_OPTION,
            ) != 0
        )
            return
        val session = resetSearch()
        val config = keys.toMap()
        jobs.execute {
            val bytes =
                runCatching { jpeg(file) }
                    .getOrElse {
                        ui {
                            if (session === current)
                                count.text = "无法读取图片，请选择 32 MB 内的 JPG、PNG 或 GIF"
                        }
                        return@execute
                    }
            val client = SearchClient(bytes, config) { session.fetch(it) }
            val hits = mutableListOf<Hit>()
            var n = 0
            for (engine in selected) jobs.execute {
                val batch = runCatching { client.find(engine) }
                ui {
                    if (session !== current) return@ui
                    if (batch.isFailure) report(engine.label + " 搜图失败，请检查网络及授权")
                    hits.addAll(batch.getOrDefault(emptyList()))
                    rows.clear()
                    rows.addAll(
                        rankHits(hits).map { match ->
                            val h = match.hit
                            val tag = if (h.exact) "同图" else h.percent?.let { "$it%" } ?: "候选"
                            Entry(
                                h.title,
                                tag + "   ·   " + match.engines.joinToString(" / ") { it.label },
                                h.page,
                                h.thumb,
                            )
                        }
                    )
                    count.text = "${rows.size()} 条候选来源     已返回 ${++n} / ${selected.size}"
                }
            }
        }
    }

    private fun thumbnail(url: String): ImageIcon? {
        if (!allowedPreview(url)) return null
        if (url !in thumbs) {
            thumbs[url] = null
            val session = current
            images.execute {
                val icon =
                    runCatching {
                            val bytes = session.fetch(SearchRequest(url), true)
                            ImageIO.createImageInputStream(bytes.inputStream()).use { input ->
                                val r = ImageIO.getImageReaders(input).next()
                                try {
                                    r.input = input
                                    val edge = maxOf(r.getWidth(0), r.getHeight(0))
                                    require(edge in 1..12000)
                                    val step = maxOf(1, edge / 140)
                                    val img =
                                        r.read(
                                            0,
                                            r.defaultReadParam.apply {
                                                setSourceSubsampling(step, step, 0, 0)
                                            },
                                        )
                                    val ratio = minOf(96.0 / img.width, 64.0 / img.height)
                                    ImageIcon(
                                        img.getScaledInstance(
                                            maxOf(1, (img.width * ratio).toInt()),
                                            maxOf(1, (img.height * ratio).toInt()),
                                            Image.SCALE_SMOOTH,
                                        )
                                    )
                                } finally {
                                    r.dispose()
                                }
                            }
                        }
                        .getOrNull()
                ui {
                    if (session === current) {
                        thumbs[url] = icon
                        results.repaint()
                    }
                }
            }
        }
        return thumbs[url]
    }

    private fun search(): JPanel {
        val input = JTextField()
        input.putClientProperty("JTextField.placeholderText", "输入图片或视频关键词")
        input.addActionListener { keyword(input.text.trim().take(120)) }
        val bar =
            panel(input).apply {
                add(
                    row(
                        btn("搜索", true) { input.postActionEvent() },
                        btn("以图搜图") { byImage() },
                        btn("引擎设置") { configure() },
                        btn("停止") {
                            current.cancel()
                            current = SearchHttp()
                            count.text = "已停止"
                        },
                    ),
                    BorderLayout.EAST,
                )
            }
        results.fixedCellHeight = 88
        results.fixedCellWidth = 700
        results.selectionMode = ListSelectionModel.SINGLE_SELECTION
        results.cellRenderer = ListCellRenderer { _, h, _, active, _ ->
            val entry =
                panel(
                    label(h.info, 13, blue),
                    label(h.title.take(90), 15),
                    label(h.url.take(110), 12, Color.GRAY),
                )
            val image = JLabel(thumbnail(h.thumb)).apply { preferredSize = Dimension(104, 68) }
            JPanel(BorderLayout(16, 0)).apply {
                background = if (active) Color(0xe5edff) else Color.WHITE
                border = EmptyBorder(8, 12, 8, 12)
                add(image, BorderLayout.WEST)
                add(entry)
            }
        }
        results.addMouseListener(
            object : java.awt.event.MouseAdapter() {
                override fun mouseClicked(e: java.awt.event.MouseEvent) {
                    if (e.clickCount == 2) results.selectedValue?.let { browse(it.url) }
                }
            }
        )
        return panel(
            JScrollPane(results),
            stack(bar, row(count)),
            row(
                btn("打开来源", true) { results.selectedValue?.let { browse(it.url) } },
                btn("复制链接") {
                    results.selectedValue?.let {
                        Toolkit.getDefaultToolkit()
                            .systemClipboard
                            .setContents(StringSelection(it.url), null)
                    }
                },
            ),
        )
    }

    init {
        iconImage = ImageIcon("icon.png").image
        defaultCloseOperation = DO_NOTHING_ON_CLOSE
        addWindowListener(
            object : java.awt.event.WindowAdapter() {
                override fun windowClosing(e: java.awt.event.WindowEvent) {
                    if (running != null) {
                        if (
                            JOptionPane.showConfirmDialog(
                                this@Window,
                                "停止任务并退出？",
                                "图捞",
                                JOptionPane.YES_NO_OPTION,
                            ) != 0
                        )
                            return
                        cancel.doClick()
                    }
                    current.cancel()
                    kotlin.system.exitProcess(0)
                }
            }
        )
        tabs.addTab("   下载   ", download())
        tabs.addTab("   搜图   ", search())
        tabs.addTab("   文件转换   ", convert())
        val title =
            panel(label("图捞", 26)).apply {
                add(
                    row(
                        label("Windows    v$version", 13),
                        btn("项目主页") { browse(repo) },
                        btn("查看新版") { browse("$repo/releases") },
                    ),
                    BorderLayout.EAST,
                )
            }
        val output =
            panel(path).apply {
                add(label("保存至", 13, Color.GRAY), BorderLayout.WEST)
                add(
                    row(
                        btn("更改位置") {
                            pick(true)?.let {
                                folder = it
                                path.text = it.path
                                prefs.put("folder", it.absolutePath)
                            }
                        },
                        btn("打开文件夹") { openFolder() },
                    ),
                    BorderLayout.EAST,
                )
            }
        val status = panel(activity).apply { add(cancel, BorderLayout.EAST) }
        contentPane =
            panel(tabs, title, stack(output, status)).apply {
                isOpaque = true
                background = pale
                border = EmptyBorder(18, 26, 16, 26)
            }
        minimumSize = Dimension(800, 570)
        setSize(1020, 720)
        setLocationRelativeTo(null)
    }

    fun smoke() {
        tabs.selectedIndex = 1
        keyword("皮尔莉")
        javax.swing
            .Timer(15000) {
                println("UI OK: " + count.text)
                kotlin.system.exitProcess(0)
            }
            .apply {
                isRepeats = false
                start()
            }
    }
}

// GitHub source archives cap individual files at 100 MiB. Expand only our two
// pinned media tools, verifying each before making it executable.
private fun prepareTools() {
    val files =
        mapOf(
            "ffmpeg.exe" to "ed8f66cb877087a96f5bbb40a2944f0e764f2ad8870d5cb647360d912e62bc07",
            "ffprobe.exe" to "df0199f606faa88e9ad192732a7c3987acfb647663534c297772e17730611a08",
        )
    for ((name, expected) in files) {
        val target = File(name)
        if (target.isFile) continue
        val temp = Files.createTempFile(target.absoluteFile.parentFile.toPath(), "tool", ".tmp")
        try {
            val digest = java.security.MessageDigest.getInstance("SHA-256")
            java.util.zip.GZIPInputStream(File("$name.gz").inputStream().buffered()).use { input ->
                java.security.DigestOutputStream(Files.newOutputStream(temp), digest).use { output
                    ->
                    val buf = ByteArray(65536)
                    var total = 0
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        total += n
                        check(total < 120000000)
                        output.write(buf, 0, n)
                    }
                }
            }
            check(java.util.HexFormat.of().formatHex(digest.digest()) == expected)
            Files.move(temp, target.toPath())
        } finally {
            Files.deleteIfExists(temp)
        }
    }
}

fun main(args: Array<String>) {
    if ("--unpack-test" in args) {
        prepareTools()
        return
    }
    if (System.getProperty("os.name").startsWith("Windows")) {
        runCatching { prepareTools() }
            .onFailure {
                JOptionPane.showMessageDialog(
                    null,
                    "请将完整压缩包解压到可写目录，并保留至少 250 MB 空间。",
                    "图捞",
                    JOptionPane.ERROR_MESSAGE,
                )
                return
            }
    }
    if ("--test" in args) {
        check(extractLink("分享 https://x.com/a/status/1 文本") == "https://x.com/a/status/1")
        check(runCatching { extractLink("file:///tmp/test") }.isFailure)
        check(formatFor("720p") == "bv*[height<=720]+ba/b[height<=720]")
        check(jpeg(File("icon.png")).size in 1..490000)
        println(gifFilter("480", "15"))
        return
    }
    FlatLightLaf.setup()
    UIManager.put("defaultFont", Font(fontName, Font.PLAIN, 14))
    UIManager.put("Button.arc", 14)
    UIManager.put("Component.arc", 12)
    UIManager.put("TextComponent.arc", 12)
    UIManager.put("TextField.margin", Insets(10, 12, 10, 12))
    UIManager.put("TabbedPane.underlineColor", blue)
    ui {
        Window().apply {
            isVisible = true
            if ("--smoke" in args) smoke()
        }
    }
}
