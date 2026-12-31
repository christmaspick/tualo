package com.example.xvideodownloader

import android.media.MediaExtractor
import android.media.MediaFormat
import java.io.File
import java.net.URI
import java.util.concurrent.CancellationException

internal val animationHosts = listOf("www.phixiv.net", "phixiv.net")

// A public image lookup can return the cover of an animation, not a static page.
internal fun ugoiraCover(raw: String, id: String): Boolean {
    if (!id.matches(Regex("[0-9]+"))) return false
    val uri = runCatching { URI(raw) }.getOrNull() ?: return false
    return uri.scheme == "https" && uri.rawAuthority == "i.pximg.net" &&
        uri.rawQuery == null && uri.rawFragment == null &&
        uri.rawPath.matches(Regex("""/img-original/img/\d{4}(?:/\d{2}){5}/${id}(?:-[a-fA-F0-9]{32})?_ugoira0\.(?:jpe?g|png|gif|webp)"""))
}

internal fun animationSources(id: String, candidates: List<String?>): List<String> {
    require(id.matches(Regex("[0-9]+")))
    return candidates.filterNotNull().distinct().filter { raw ->
        val uri = runCatching { URI(raw) }.getOrNull() ?: return@filter false
        uri.scheme == "https" && uri.host?.endsWith(".pximg.net") == true &&
            uri.rawAuthority == uri.host && uri.rawPath.startsWith("/img-zip-ugoira/") &&
            uri.rawPath.substringAfterLast('/').matches(Regex("""${id}(?:-[a-fA-F0-9]{32})?_ugoira\d+x\d+\.zip"""))
    }
}

internal fun <T> animationFallback(enabled: Boolean, frames: () -> T, video: () -> T): T {
    try {
        return frames()
    } catch (e: Exception) {
        if (!enabled || e is CancellationException || e is ContentExcluded || e is InterruptedException) throw e
        try {
            return video()
        } catch (failure: Exception) {
            if (failure is CancellationException || failure is InterruptedException || failure is ContentExcluded) throw failure
            throw IllegalStateException(tr("Pixiv frames and video unavailable", "Pixiv 动图帧包和备用视频均无法获取", "Pixiv 動圖幀包和備用影片均無法取得") +
                " · ${e.message?.take(100)} · ${failure.message?.take(100)}", failure)
        }
    }
}

internal fun checkAnimationVideo(file: File) {
    val extractor = MediaExtractor()
    try {
        extractor.setDataSource(file.absolutePath)
        val track = (0 until extractor.trackCount).firstOrNull {
            extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true
        } ?: error("Invalid Pixiv MP4")
        extractor.selectTrack(track)
        check(extractor.sampleTime >= 0 && extractor.advance()) { "Incomplete Pixiv MP4" }
    } finally {
        extractor.release()
    }
}
