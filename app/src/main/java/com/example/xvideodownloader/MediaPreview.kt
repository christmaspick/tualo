package com.example.xvideodownloader

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.drawable.GradientDrawable
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.util.LruCache
import android.util.Size
import android.view.ViewGroup
import android.widget.ImageView
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.util.concurrent.Executors

internal fun validCover(raw: String): Boolean {
    val uri = runCatching { URI(raw) }.getOrNull() ?: return false
    val host = uri.host ?: return false
    return uri.scheme == "https" &&
        uri.userInfo == null &&
        uri.port in listOf(-1, 443) &&
        (host == "pbs.twimg.com" ||
            host == "video.bsky.app" ||
            host == "cdn.bsky.app" ||
            host in
                setOf(
                    "preview.redd.it",
                    "i.redd.it",
                    "external-preview.redd.it",
                    "a.thumbs.redditmedia.com",
                    "b.thumbs.redditmedia.com",
                ) ||
            host.endsWith(".douyinpic.com") ||
            host.endsWith(".byteimg.com") ||
            host.endsWith(".tiktokcdn.com") ||
            host.endsWith(".tiktokcdn-us.com") ||
            host.endsWith(".tiktokcdn-eu.com") ||
            host.endsWith(".hdslb.com") ||
            host.endsWith(".biliimg.com") ||
            host.endsWith(".pximg.net") ||
            (host == "i.pixiv.cat" && (uri.rawPath.startsWith("/img-master/img/") ||
                ugoiraCover("https://i.pximg.net" + uri.rawPath, uri.rawPath.substringAfterLast('/').takeWhile { it.isDigit() }))))
}

internal fun XItem.previewUrl(): String? {
    val raw = cover.ifBlank { if (!video) sources.first().url.toString() else "" }
    if (!validCover(raw)) return null
    return if (URI(raw).host == "pbs.twimg.com")
        raw.substringBefore("?") +
            "?name=small" +
            (Regex("[?&]format=([a-z]+)").find(raw)?.let { "&format=" + it.groupValues[1] } ?: "")
    else raw
}

internal fun previewView(context: Context, height: Int) =
    ImageView(context).apply {
        val density = resources.displayMetrics.density
        layoutParams = ViewGroup.LayoutParams(-1, (height * density).toInt())
        background =
            GradientDrawable().apply {
                setColor(0x15809abb)
                cornerRadius = 14 * density
            }
        clipToOutline = true
        contentDescription = tr("Media preview", "媒体预览", "媒體預覽")
        scaleType = ImageView.ScaleType.FIT_CENTER
    }

private val pool = Executors.newFixedThreadPool(3)
private val thumbnails =
    object : LruCache<String, Bitmap>(12 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }

private fun sampled(open: () -> java.io.InputStream?): Bitmap? {
    val opt =
        BitmapFactory.Options().apply {
            inJustDecodeBounds = true
            inSampleSize = 1
        }
    open()?.use { BitmapFactory.decodeStream(it, null, opt) }
    if (opt.outWidth < 1 || opt.outHeight < 1) return null
    while (maxOf(opt.outWidth, opt.outHeight) / opt.inSampleSize > 960) opt.inSampleSize *= 2
    opt.inJustDecodeBounds = false
    return open()?.use { BitmapFactory.decodeStream(it, null, opt) }
}

private fun thumbnail(context: Context, raw: String): Bitmap? {
    if (validCover(raw)) {
        val c = URL(raw).openConnection() as HttpURLConnection
        try {
            c.instanceFollowRedirects = false
            c.connectTimeout = 7000
            c.readTimeout = 8000
            albumReferrer(c.url.host)?.let { c.setRequestProperty("Referer", it) }
            if (c.url.host.endsWith(".pximg.net"))
                c.setRequestProperty("Referer", "https://www.pixiv.net/")
            if (c.responseCode != 200 || c.contentLength > 6_000_000) return null
            val buf = java.io.ByteArrayOutputStream()
            c.inputStream.use { stream ->
                val block = ByteArray(16384)
                while (true) {
                    val n = stream.read(block)
                    if (n < 0) break
                    if (buf.size() + n > 6_000_000) return null
                    buf.write(block, 0, n)
                }
            }
            val bytes = buf.toByteArray()
            return sampled { bytes.inputStream() }
        } finally {
            c.disconnect()
        }
    }
    val uri = Uri.parse(raw)
    if (uri.scheme != "content") return null
    val resolver = context.contentResolver
    if (Build.VERSION.SDK_INT >= 29)
        runCatching { resolver.loadThumbnail(uri, Size(640, 360), null) }
            .getOrNull()
            ?.let {
                return it
            }
    if (resolver.getType(uri)?.startsWith("video/") == true) {
        val reader = MediaMetadataRetriever()
        try {
            reader.setDataSource(context, uri)
            val frame = reader.frameAtTime ?: return null
            val scale = minOf(1f, 640f / maxOf(frame.width, frame.height))
            return Bitmap.createScaledBitmap(
                frame,
                (frame.width * scale).toInt().coerceAtLeast(1),
                (frame.height * scale).toInt().coerceAtLeast(1),
                true,
            )
        } finally {
            reader.release()
        }
    }
    return sampled { resolver.openInputStream(uri) }
}

internal fun displayPreview(view: ImageView, raw: String) {
    view.tag = raw
    view.animate().cancel()
    view.alpha = 1f
    thumbnails.get(raw)?.let {
        view.setImageBitmap(it)
        return
    }
    view.setImageResource(android.R.drawable.ic_menu_gallery)
    val context = view.context.applicationContext
    val weak = java.lang.ref.WeakReference(view)
    pool.execute {
        if (weak.get()?.tag != raw) return@execute
        val result =
            thumbnails.get(raw)
                ?: runCatching { thumbnail(context, raw) }.getOrNull()
                ?: return@execute
        thumbnails.put(raw, result)
        val image = weak.get() ?: return@execute
        image.post {
            if (image.tag == raw) {
                image.setImageBitmap(result)
                image.alpha = 0.2f
                image.animate().alpha(1f).setDuration(180).start()
            }
        }
    }
}

internal fun playPreview(host: android.app.Activity, uri: Uri) {
    if (uri.scheme != "content" && !(uri.scheme == "https" && uri.authority == "video.twimg.com"))
        return
    val frame =
        android.widget.FrameLayout(host).apply { setBackgroundColor(android.graphics.Color.BLACK) }
    val player = android.widget.VideoView(host)
    val loader = android.widget.ProgressBar(host)
    val height = (host.resources.displayMetrics.heightPixels * 0.52f).toInt()
    frame.addView(
        player,
        android.widget.FrameLayout.LayoutParams(-1, height, android.view.Gravity.CENTER),
    )
    frame.addView(
        loader,
        android.widget.FrameLayout.LayoutParams(-2, -2, android.view.Gravity.CENTER),
    )
    val dialog =
        android.app.AlertDialog.Builder(host).setView(frame).setNegativeButton(tr("Close", "关闭", "關閉"), null).create()
    dialog.setOnDismissListener { player.stopPlayback() }
    player.setOnPreparedListener {
        loader.visibility = android.view.View.GONE
        player.start()
    }
    player.setOnErrorListener { _, _, _ ->
        dialog.dismiss()
        android.widget.Toast.makeText(host, tr("Cannot play preview. Check file or connection.", "无法播放预览，请检查文件或网络", "無法播放預覽，請檢查檔案或網路"), android.widget.Toast.LENGTH_SHORT)
            .show()
        true
    }
    dialog.show()
    player.setMediaController(android.widget.MediaController(host))
    player.setVideoURI(uri)
    player.requestFocus()
}
