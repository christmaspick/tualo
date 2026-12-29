package com.example.xvideodownloader

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews

class DownloadWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        val click =
            PendingIntent.getActivity(
                context,
                0,
                Intent(context, WidgetDownloadActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        val view = RemoteViews(context.packageName, R.layout.download_widget)
        view.setOnClickPendingIntent(R.id.paste_download, click)
        manager.updateAppWidget(ids, view)
    }
}

// Only the widget's immutable PendingIntent can open this private entry point.
class WidgetDownloadActivity : MainActivity() {
    private var requested = false

    override fun onCreate(saved: android.os.Bundle?) {
        super.onCreate(saved)
        requested =
            saved?.getBoolean("widget_pending")
                ?: (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY == 0)
    }

    override fun onSaveInstanceState(out: android.os.Bundle) {
        out.putBoolean("widget_pending", requested)
        super.onSaveInstanceState(out)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        requested = true
        window.decorView.post { consumeClick() }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) consumeClick()
    }

    private fun consumeClick() {
        if (!requested || !hasWindowFocus() || isFinishing || isDestroyed) return
        requested = false
        pasteAndDownload()
    }
}
