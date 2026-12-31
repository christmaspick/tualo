package com.example.xvideodownloader

import android.app.*
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.edit
import androidx.lifecycle.MutableLiveData
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import java.io.File
import kotlin.concurrent.thread

data class State(val message: String, val busy: Boolean = false, val progress: Int = -1, val downloadSucceeded: Boolean? = null)

class DownloadService : Service() {
    companion object {
        const val DEFAULT_INTERVAL_SECONDS = 1
        val preview = MutableLiveData<String?>()
        val state = MutableLiveData(State(""))
        @Volatile
        var control = TransferControl()
            private set

        private const val CHANNEL = "downloads"
    }

    private var running = false
    private val handler = android.os.Handler(android.os.Looper.getMainLooper())
    private var lastSample = 0L
    private var lastBytes = 0L
    private var queueSize = 1
    @Volatile private var item = 1
    @Volatile private var successful = false
    @Volatile private var videoSpeed: Pair<Long, String>? = null

    private val sampleWidget = object : Runnable {
        override fun run() {
            if (!running) return
            val now = android.os.SystemClock.elapsedRealtime()
            val bytes = control.receivedBytes
            val speed = videoSpeed?.takeIf { now - it.first < 2500 }?.second
                ?: widgetSpeed(bytes - lastBytes, now - lastSample)
            lastBytes = bytes
            lastSample = now
            WidgetDisplay.show(this@DownloadService, Tile(
                if (control.paused) Phase.PAUSED else Phase.ACTIVE,
                state.value?.progress ?: -1, speed, item, queueSize,
            ))
            handler.postDelayed(this, 800)
        }
    }

    override fun onDestroy() {
        handler.removeCallbacks(sampleWidget)
        if (running) WidgetDisplay.finish(this, false)
        super.onDestroy()
    }

    private val manager by lazy { getSystemService(NotificationManager::class.java) }
    private val prefs by lazy { getSharedPreferences("download_history", MODE_PRIVATE) }

    override fun onBind(intent: Intent?) = null

    private fun notice(s: State): Notification {
        val open =
            PendingIntent.getActivity(
                this,
                0,
                Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE,
            )
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("tualo")
            .setContentText(s.message)
            .setContentIntent(open)
            .setProgress(100, s.progress.coerceAtLeast(0), s.progress < 0)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()
    }

    private var lastNotice = 0L

    private fun update(s: State) {
        state.postValue(s)
        val now = android.os.SystemClock.elapsedRealtime()
        if (now - lastNotice > 900) {
            lastNotice = now
            runCatching { manager.notify(42, notice(s)) }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (running) return START_NOT_STICKY
        val urls = intent?.getStringArrayListExtra("urls")
        if (urls.isNullOrEmpty()) {
            stopSelf()
            return START_NOT_STICKY
        }
        running = true
        control = TransferControl { update(State(it, true)) }
        if (Build.VERSION.SDK_INT >= 26)
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL, tr("Download progress", "下载进度", "下載進度"), NotificationManager.IMPORTANCE_LOW)
            )
        val initial = State(tr("Preparing download", "准备下载", "準備下載"), true)
        startForeground(42, notice(initial))
        state.value = initial
        queueSize = urls.size
        item = 1
        lastSample = android.os.SystemClock.elapsedRealtime()
        lastBytes = 0L
        videoSpeed = null
        successful = false
        sampleWidget.run()
        val quality = intent.getStringExtra("quality") ?: BEST_QUALITY
        val animation = intent.getStringExtra("animation") ?: "GIF"
        val choices = intent.getStringExtra("media").orEmpty()
        val interval = intent.getIntExtra("interval", DEFAULT_INTERVAL_SECONDS).coerceIn(0, 3600)
        thread(name = "tualo-download") {
            val result =
                try {
                    runQueue(urls, quality, animation, interval, choices)
                } catch (e: Exception) {
                    ErrorLog.add(this, tr("Download queue", "下载队列", "下載佇列"), downloadError(e.message), e)
                    State(when (language) { Language.EN -> "Task interrupted · ${e.message}"; Language.HANT -> "任務中斷：${e.message}"; else -> "任务中断：${e.message}" })
                }
            android.os.Handler(mainLooper).post {
                handler.removeCallbacks(sampleWidget)
                WidgetDisplay.finish(this, successful)
                running = false
                val cancelled = control.cancelled
                control = TransferControl()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                state.value = result.copy(downloadSucceeded = if (cancelled) null else successful)
            }
        }
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        ErrorLog.add(this, tr("Download queue", "下载队列", "下載佇列"), tr("Foreground service timed out", "系统前台服务超时", "系統前臺服務超時"))
        control.cancel()
        stopSelf()
    }

    private fun runQueue(
        urls: List<String>,
        quality: String,
        animation: String,
        interval: Int,
        choices: String,
    ): State {
        val batch = urls.size > 1
        val failed = mutableListOf<String>()
        var firstError = ""
        var completed = 0
        var last = ""
        val root = File(noBackupFilesDir, "transfers")
        check(root.isDirectory || root.mkdirs()) { tr("Cannot create download folder", "无法创建下载目录", "無法建立下載目錄") }
        // Only unfinished work survives a restart. Expire abandoned fragments after a week.
        root
            .listFiles()
            ?.filter { System.currentTimeMillis() - it.lastModified() > 7L * 86400000 }
            ?.forEach { it.deleteRecursively() }
        fun checkpoint(index: Int) {
            prefs.edit(commit = true) {
                putString("pending", urls.drop(index).joinToString("\n"))
                    .putString("active_failures", failed.joinToString("\n"))
                    .putString("resume_quality", quality)
                    .putString("resume_media", choices)
                    .putString("resume_animation", animation)
                    .putInt("resume_interval", interval)
            }
        }
        checkpoint(0)
        for ((i, url) in urls.withIndex()) {
            item = i + 1
            val pixiv = detectPlatform(url) == Platform.PIXIV
            val dir =
                File(
                    root,
                    if (detectPlatform(url) in listOf(Platform.DOUYIN, Platform.TIKTOK))
                        transferKey(
                            "playback-v2",
                            url,
                            if (choices.endsWith(":all")) "" else choices,
                            if (choices.isBlank() && videoTarget(java.net.URI(url))?.album != true)
                                quality
                            else BEST_QUALITY,
                        )
                    else if (detectPlatform(url) == Platform.BILIBILI)
                        transferKey("bili-v2", url, quality)
                    else if (choices.isNotBlank()) transferKey(url, quality, choices)
                    else transferKey(url, if (pixiv) animation else quality),
                )
            val prefix = if (batch) "${i+1}/${urls.size} · " else ""
            fun progress(text: String, p: Int = -1) {
                if (!control.paused && !control.cancelled) update(State(prefix + text, true, p))
            }
            try {
                if (i > 0)
                    for (tick in interval * 4 downTo 1) {
                        control.checkPoint()
                        if (tick % 4 == 0) progress(when (language) { Language.EN -> "Next item in ${tick/4} s"; Language.HANT -> "下一項將在 ${tick/4} 秒後開始"; else -> "下一项将在 ${tick/4} 秒后开始" })
                        Thread.sleep(250)
                    }
                control.checkPoint()
                check(dir.isDirectory || dir.mkdirs()) { tr("Cannot write temporary files", "无法写入临时目录", "無法寫入臨時目錄") }
                preview.postValue(null)
                progress(when (language) { Language.EN -> "Processing ${detectPlatform(url).label}"; Language.HANT -> "正在處理 ${detectPlatform(url).label}"; else -> "正在处理 ${detectPlatform(url).label}" })
                fun save(media: Media) {
                    control.checkPoint()
                    progress(when (language) { Language.EN -> "Saving to gallery · ${media.quality}"; Language.HANT -> "正在儲存到相簿 · ${media.quality}"; else -> "正在保存到相册 · ${media.quality}" })
                    publish(media, url, control)
                    last = media.title + " · " + media.quality
                }
                val post = lookupX(url, control, download = true)
                if (post != null) {
                    progress(post.summary)
                    post.download(
                        this,
                        dir,
                        quality,
                        choices,
                        control,
                        { label, percent -> progress("X · $label", percent) },
                        ::save,
                    )
                } else if (pixiv && choices.isBlank())
                    PixivDownloader(this, control).download(url, dir, animation, ::progress, ::save)
                else {
                    val resolved = resolveTarget(url, control)
                    val target =
                        if (choices.startsWith("album:")) resolved?.copy(album = true) else resolved
                    routeMedia(
                        target,
                        control,
                        { album ->
                            album.download(
                                dir,
                                choices,
                                control,
                                ::progress,
                                { preview.postValue(it) },
                                ::save,
                            )
                        },
                    ) {
                        check(choices.isBlank()) { tr("Media list unavailable. Analyze again to select quality.", "媒体列表不可用，请重新解析后选择画质", "媒體列表不可用，請重新解析後選擇畫質") }
                        val media =
                            withBiliFallback(url, control) { fallback ->
                                if (!fallback) FFmpeg.getInstance().init(application)
                                else progress(tr("Trying alternate Bilibili MP4 stream", "正在尝试 B 站备用 MP4 线路", "正在嘗試 B 站備用 MP4 線路"))
                                val output =
                                    if (fallback)
                                        File(dir, "html5").apply { check(isDirectory || mkdirs()) }
                                    else dir
                                try {
                                    video(url, target, output, quality, ::progress, fallback)
                                } finally {
                                    videoSpeed = null
                                }
                            }
                        save(media)
                    }
                }
                dir.deleteRecursively()
            } catch (e: Exception) {
                if (control.cancelled) {
                    dir.deleteRecursively()
                    break
                }
                ErrorLog.add(
                    this,
                    when (language) { Language.EN -> "Download · ${detectPlatform(url).label} · Item ${i+1}"; Language.HANT -> "下載 · ${detectPlatform(url).label} · 第 ${i+1} 項"; else -> "下载 · ${detectPlatform(url).label} · 第 ${i+1} 项" },
                    downloadError(e.message),
                    e,
                )
                failed += url
                if (firstError.isBlank()) firstError = when (language) { Language.EN -> "Item ${i+1} · ${downloadError(e.message)}"; Language.HANT -> "第 ${i+1} 項：${downloadError(e.message)}"; else -> "第 ${i+1} 项：${downloadError(e.message)}" }
            }
            completed = i + 1
            checkpoint(completed)
        }
        val result = queueResult(urls, completed, failed)
        val done = result.success
        val skipped = result.skipped.size
        prefs.edit(commit = true) {
            remove("pending").remove("active_failures")
            if (
                batch || failed.isNotEmpty() || prefs.getString("failed_urls", "") == urls.first()
            ) {
                putString("failed_urls", failed.joinToString("\n"))
                putString(
                    "failed_album",
                    choices.takeIf { failed.isNotEmpty() && it.startsWith("album:") }.orEmpty(),
                )
            }
            putString("skipped", result.skipped.joinToString("\n"))
        }
        val summary =
            if (!batch && done == 1) when (language) { Language.EN -> "Saved to gallery · $last"; Language.HANT -> "已儲存到相簿 · $last"; else -> "已保存到相册 · $last" }
            else when (language) { Language.EN -> "Saved $done · Failed ${failed.size} · Canceled $skipped"; Language.HANT -> "成功 $done · 失敗 ${failed.size} · 已取消 $skipped"; else -> "成功 $done · 失败 ${failed.size} · 已取消 $skipped" }
        successful = done == urls.size
        return State(listOf(summary, firstError).filter { it.isNotBlank() }.joinToString("\n"))
    }

    private fun video(
        url: String,
        target: VideoTarget?,
        dir: File,
        quality: String,
        report: (String, Int) -> Unit,
        fallback: Boolean,
    ): Media {
        val engine = YoutubeDL.getInstance()
        engine.init(application)
        return control.interruptible({ engine.destroyProcessById("tualo") }) {
            val request =
                application.videoRequest(url, target).apply {
                    addOption("--no-playlist")
                    if (target?.platform == Platform.TIKTOK) addOption("--check-formats")
                    if (detectPlatform(url) == Platform.BILIBILI) {
                        addOption("--check-formats")
                        if (fallback)
                            addOption(
                                "--extractor-args",
                                "bilibili:single_mp4=${biliQuality(quality)}",
                            )
                        addOption("--http-chunk-size", "1M")
                        addOption("--retries", "3")
                        addOption("--retry-sleep", "http:linear=1:3")
                    }
                    if (detectPlatform(url) == Platform.X && !application.includeSensitive)
                        addOption("--age-limit", "17")
                    addOption("--no-warnings")
                    addOption("--newline")
                    addOption("--no-simulate")
                    addOption("--print", "before_dl:cover=%(thumbnail)s")
                    addOption("--progress")
                    addOption("--continue")
                    addOption("--part")
                    addOption("--abort-on-unavailable-fragments")
                    addOption("-f", formatFor(quality))
                    addOption("--merge-output-format", "mp4")
                    addOption("-o", File(dir, "%(title).55s_%(id)s.%(ext)s").absolutePath)
                }
            engine.execute(request, "tualo") { percent, eta, line ->
                if (line.startsWith("cover="))
                    line.removePrefix("cover=").takeIf(::validCover)?.let { preview.postValue(it) }
                val p = if (percent >= 0) percent.toInt().coerceAtMost(100) else -1
                val speed = Regex("""at\s+(\S+/s)""").find(line)?.groupValues?.get(1)
                if (speed != null) videoSpeed = android.os.SystemClock.elapsedRealtime() to speed
                val text =
                    listOfNotNull(
                            if (p < 0) tr("Processing video", "正在处理视频", "正在處理影片") else when (language) { Language.EN -> "Downloading $p%"; Language.HANT -> "下載中 $p%"; else -> "下载中 $p%" },
                            speed,
                            if (eta > 0) when (language) { Language.EN -> "About $eta s left"; Language.HANT -> "剩餘約 $eta 秒"; else -> "剩余约 $eta 秒" } else null,
                        )
                        .joinToString(" · ")
                report(text, p)
            }
            val file =
                dir.listFiles()?.filter { isCompletedVideo(it.name) }?.singleOrNull()
                    ?: error(tr("Incomplete video file", "未获得完整的视频文件", "未獲得完整的影片檔案"))
            Media(file, file.nameWithoutExtension, videoSize(file) ?: quality)
        }
    }
}
