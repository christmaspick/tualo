package com.example.xvideodownloader

import android.Manifest
import android.app.Activity
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.*
import android.os.*
import android.widget.RemoteViews
import androidx.core.content.ContextCompat
import java.util.Locale

class DownloadWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        WidgetDisplay.refresh(context)
    }
}

internal enum class Phase { IDLE, ACTIVE, PAUSED, SUCCESS, FAILURE }
internal data class Tile(
    val phase: Phase,
    val percent: Int = -1,
    val speed: String = "",
    val item: Int = 1,
    val count: Int = 1,
)

internal fun widgetSpeed(bytes: Long, millis: Long): String {
    if (bytes <= 0 || millis <= 0) return ""
    var rate = bytes * 1000.0 / millis
    for (unit in listOf("B/s", "KB/s", "MB/s", "GB/s")) {
        if (rate < 1024 || unit == "GB/s")
            return String.format(Locale.ROOT, if (rate >= 10 || unit == "B/s") "%.0f %s" else "%.1f %s", rate, unit)
        rate /= 1024
    }
    return ""
}

// All RemoteViews changes run on the main thread. No clipboard data is sent to the launcher.
internal object WidgetDisplay {
    private val handler = Handler(Looper.getMainLooper())
    private var current = Tile(Phase.IDLE)
    private var reset: Runnable? = null

    fun show(context: Context, tile: Tile) {
        if (tile == current) return
        reset?.let { handler.removeCallbacks(it) }
        reset = null
        current = tile
        refresh(context)
    }

    fun finish(context: Context, success: Boolean) {
        val app = context.applicationContext
        show(app, Tile(if (success) Phase.SUCCESS else Phase.FAILURE))
        reset?.let { handler.removeCallbacks(it) }
        reset = Runnable { show(app, Tile(Phase.IDLE)) }.also { handler.postDelayed(it, 3000) }
    }

    fun refresh(context: Context) {
        runCatching {
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, DownloadWidget::class.java))
            if (ids.isEmpty()) return
            val views = RemoteViews(context.packageName, R.layout.download_widget)
            val click = PendingIntent.getActivity(
                context, 0, Intent(context, WidgetDownloadActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            views.setOnClickPendingIntent(R.id.paste_download, click)
            if (current.phase == Phase.IDLE) views.setImageViewResource(R.id.paste_download, R.drawable.widget_download)
            else views.setImageViewBitmap(R.id.paste_download, drawTile(context, current))
            views.setContentDescription(R.id.paste_download, when (current.phase) {
                Phase.IDLE -> context.getString(R.string.widget_action)
                Phase.ACTIVE -> listOfNotNull(tr("Downloading", "下载中", "下載中"),
                    current.percent.takeIf { it >= 0 }?.let { "$it%" }, current.speed).joinToString(" ")
                Phase.PAUSED -> tr("Paused", "已暂停", "已暫停")
                Phase.SUCCESS -> tr("Saved", "已保存", "已儲存")
                Phase.FAILURE -> tr("Download failed", "下载失败", "下載失敗")
            })
            manager.updateAppWidget(ids, views)
        }.onFailure { android.util.Log.w("DownloadWidget", "Widget update failed", it) }
    }
}

internal fun drawTile(context: Context, tile: Tile): Bitmap {
    val bitmap = Bitmap.createBitmap(240, 240, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    canvas.scale(2.4f, 2.4f)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(22, 32, 65)
        textAlign = Paint.Align.CENTER
        typeface = Typeface.DEFAULT_BOLD
    }
    val bounds = Path().apply { addRoundRect(0f, 0f, 100f, 100f, 28f, 28f, Path.Direction.CW) }
    canvas.drawPath(bounds, paint)
    if (tile.phase == Phase.ACTIVE) {
        if (tile.percent > 0) {
            val y = 100f - tile.percent.coerceAtMost(100)
            val amp = minOf(9f, y, 100f - y)
            val wave = Path().apply {
                moveTo(0f, y)
                cubicTo(31f, y - amp, 66f, y + amp, 100f, y)
                lineTo(100f, 100f)
                lineTo(0f, 100f)
                close()
                op(bounds, Path.Op.INTERSECT)
            }
            paint.color = context.getColor(R.color.launcher_background_c)
            canvas.drawPath(wave, paint)
        }
        fun number(text: String, size: Float, baseline: Float) {
            paint.color = Color.WHITE
            paint.textSize = size
            if (paint.measureText(text) > 89f) paint.textSize *= 89f / paint.measureText(text)
            canvas.drawText(text, 50f, baseline, paint)
        }
        if (tile.count > 1) number("${tile.item}/${tile.count}", 15f, 22f)
        number(if (tile.percent < 0) "•••" else "${tile.percent}%", 29f, 59f)
        if (tile.speed.isNotBlank()) number(tile.speed, 16f, 80f)
    } else {
        paint.color = if (tile.phase == Phase.FAILURE) Color.rgb(255,189,128) else Color.WHITE
        paint.strokeWidth = 7f
        paint.strokeCap = Paint.Cap.ROUND
        paint.strokeJoin = Paint.Join.ROUND
        paint.style = Paint.Style.STROKE
        canvas.drawPath(Path().apply {
            when (tile.phase) {
                Phase.SUCCESS -> { moveTo(28f,51f); lineTo(44f,66f); lineTo(72f,35f) }
                Phase.PAUSED -> { moveTo(40f,32f); lineTo(40f,68f); moveTo(60f,32f); lineTo(60f,68f) }
                else -> { moveTo(34f,34f); lineTo(66f,66f); moveTo(66f,34f); lineTo(34f,66f) }
            }
        }, paint)
    }
    return bitmap
}

// Android 10+ requires window focus for the single user-initiated clipboard read.
class WidgetDownloadActivity : Activity() {
    private var consumed = false
    private var pending: Intent? = null

    override fun onCreate(saved: Bundle?) {
        super.onCreate(saved)
        if (saved != null || intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) finish()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus || consumed || isFinishing || isDestroyed) return
        consumed = true
        if (DownloadService.state.value?.busy == true) {
            WidgetDisplay.refresh(this)
            finish()
            return
        }
        try {
            val clip = getSystemService(ClipboardManager::class.java).primaryClip
            val urls = clipboardLinks(clip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.toString().orEmpty())
            val prefs = getSharedPreferences("download_history", MODE_PRIVATE)
            pending = Intent(this, DownloadService::class.java).apply {
                putStringArrayListExtra("urls", ArrayList(urls))
                putExtra("quality", BEST_QUALITY)
                putExtra("animation", if (prefs.getInt("anim135", 1) == 1) "GIF" else "MP4")
                putExtra("interval", prefs.getInt("interval", DownloadService.DEFAULT_INTERVAL_SECONDS))
            }
            if (Build.VERSION.SDK_INT <= 28 &&
                checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED
            ) requestPermissions(arrayOf(Manifest.permission.WRITE_EXTERNAL_STORAGE), 42)
            else launchDownload()
        } catch (e: Exception) {
            fail(e)
        }
    }

    override fun onRequestPermissionsResult(code: Int, permissions: Array<out String>, grants: IntArray) {
        super.onRequestPermissionsResult(code, permissions, grants)
        if (code == 42 && grants.firstOrNull() == PackageManager.PERMISSION_GRANTED) launchDownload()
        else fail(SecurityException(tr("Storage permission denied", "未获存储权限", "未獲儲存權限")))
    }

    private fun launchDownload() {
        try {
            if (DownloadService.state.value?.busy != true) {
                checkNotNull(ContextCompat.startForegroundService(this, checkNotNull(pending)))
                WidgetDisplay.show(this, Tile(Phase.ACTIVE))
            }
            finish()
        } catch (e: Exception) {
            fail(e)
        }
    }

    private fun fail(e: Exception) {
        ErrorLog.add(this, getString(R.string.widget_title), downloadError(e.message), e)
        WidgetDisplay.finish(this, false)
        finish()
    }
}
