package com.example.xvideodownloader

import android.app.*
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.lifecycle.MutableLiveData
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import java.io.File
import kotlin.concurrent.thread

data class State(
    val message: String,
    val icon: String = "idle",
    val busy: Boolean = false,
    val progress: Int = -1,
    val batch: Boolean = false,
)

class DownloadService : Service() {
    companion object {
        val state = MutableLiveData(State("粘贴链接或从其他应用分享，每行一条"))
        @Volatile var paused = false
        @Volatile var cancelled = false
        private const val CHANNEL = "downloads"
    }

    private var running = false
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
        paused = false
        cancelled = false
        if (Build.VERSION.SDK_INT >= 26)
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL, "下载进度", NotificationManager.IMPORTANCE_LOW)
            )
        val initial = State("准备下载", "downloading", true, batch = urls.size > 1)
        startForeground(42, notice(initial))
        state.value = initial
        val quality = intent.getStringExtra("quality") ?: "自动"
        val animation = intent.getStringExtra("animation") ?: "MP4"
        val interval = intent.getIntExtra("interval", 5).coerceIn(0, 3600)
        thread(name = "tualo-download") {
            val result =
                try {
                    runQueue(urls, quality, animation, interval)
                } catch (e: Exception) {
                    State("任务中断：${e.message}", "error")
                }
            android.os.Handler(mainLooper).post {
                running = false
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                state.value = result
            }
        }
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        cancelled = true
        stopSelf()
    }

    private fun runQueue(
        urls: List<String>,
        quality: String,
        animation: String,
        interval: Int,
    ): State {
        val batch = urls.size > 1
        val failed = mutableListOf<String>()
        var firstError = ""
        var completed = 0
        var last = ""
        val dir = File(cacheDir, "current_download")
        fun checkpoint(index: Int) {
            prefs
                .edit()
                .putString("pending", urls.drop(index).joinToString("\n"))
                .putString("active_failures", failed.joinToString("\n"))
                .commit()
        }
        checkpoint(0)
        for ((i, url) in urls.withIndex()) {
            var remaining = if (i > 0) interval * 1000 else 0
            while (!cancelled && (paused || remaining > 0)) {
                if (paused) {
                    update(State("已暂停 · 已处理 $i/${urls.size}", "paused", true, batch = true))
                    Thread.sleep(250)
                } else {
                    update(State("下一项将在 ${(remaining+999)/1000} 秒后开始", "batch", true, batch = true))
                    Thread.sleep(250)
                    remaining -= 250
                }
            }
            if (cancelled) break
            val prefix = if (batch) "${i+1}/${urls.size} · " else ""
            fun progress(text: String, p: Int = -1) {
                val suffix = if (cancelled) " · 本项结束后取消" else if (paused) " · 本项结束后暂停" else ""
                update(State(prefix + text + suffix, "downloading", true, p, batch))
            }
            try {
                check(dir.deleteRecursively() && dir.mkdirs()) { "无法创建临时目录" }
                progress("正在处理 ${detectPlatform(url).label}")
                FFmpeg.getInstance().init(application)
                val media =
                    if (detectPlatform(url) == Platform.PIXIV) {
                        PixivDownloader(this).download(url, dir, animation) { progress(it) }
                    } else video(url, dir, quality, ::progress)
                progress("正在保存到相册")
                publish(media, url)
                last = media.title + " · " + media.quality
            } catch (e: Exception) {
                failed += url
                if (firstError.isBlank())
                    firstError = "第 ${i+1} 项：${e.message?.takeLast(200) ?: "下载失败"}"
            } finally {
                dir.deleteRecursively()
            }
            completed = i + 1
            checkpoint(completed)
        }
        val result = queueResult(urls, completed, failed)
        val done = result.success
        val skipped = result.skipped.size
        val editor = prefs.edit().remove("pending").remove("active_failures")
        if (batch || failed.isNotEmpty() || prefs.getString("failed_urls", "") == urls.first())
            editor.putString("failed_urls", failed.joinToString("\n"))
        editor.putString("skipped", result.skipped.joinToString("\n")).commit()
        val summary =
            if (!batch && done == 1) "已保存到相册 · $last"
            else "成功 $done · 失败 ${failed.size} · 已取消 $skipped"
        return State(
            listOf(summary, firstError).filter { it.isNotBlank() }.joinToString("\n"),
            if (failed.isNotEmpty()) "error" else if (skipped > 0) "idle" else "success",
        )
    }

    private fun video(
        url: String,
        dir: File,
        quality: String,
        report: (String, Int) -> Unit,
    ): Media {
        val engine = YoutubeDL.getInstance()
        engine.init(application)
        val request =
            YoutubeDLRequest(url).apply {
                addOption("--no-playlist")
                addOption("--no-warnings")
                addOption("--newline")
                addOption("--progress")
                addOption("-f", formatFor(quality))
                addOption("--merge-output-format", "mp4")
                addOption("-o", File(dir, "%(title).55s_%(id)s.%(ext)s").absolutePath)
            }
        engine.execute(request, "tualo") { percent, eta, line ->
            val p = if (percent >= 0) percent.toInt().coerceAtMost(100) else -1
            val speed = Regex("""at\s+(\S+/s)""").find(line)?.groupValues?.get(1)
            val text =
                listOfNotNull(
                        if (p < 0) "正在处理视频" else "下载中 $p%",
                        speed,
                        if (eta > 0) "剩余约 $eta 秒" else null,
                    )
                    .joinToString(" · ")
            report(text, p)
        }
        val file =
            dir.listFiles()
                ?.filter { it.extension.lowercase() in listOf("mp4", "webm", "mkv", "m4v") }
                ?.singleOrNull() ?: error("未获得完整的视频文件")
        return Media(file, file.nameWithoutExtension, quality)
    }
}
