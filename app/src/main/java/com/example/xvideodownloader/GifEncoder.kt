package com.example.xvideodownloader

import android.content.Context
import java.io.File

internal fun encodeMedia(
    context: Context,
    control: TransferControl,
    output: File,
    args: List<String>,
) {
    val dir = output.parentFile!!
    com.yausername.ffmpeg.FFmpeg.getInstance().init(context.applicationContext)
    val bin = File(context.applicationInfo.nativeLibraryDir, "libffmpeg.so")
    var running: Process? = null
    control.interruptible({ running?.destroy() }) {
        output.delete()
        val process =
            ProcessBuilder(listOf(bin.path) + args)
                .directory(dir)
                .apply {
                    environment()["LD_LIBRARY_PATH"] =
                        listOf("ffmpeg", "python").joinToString(":") {
                            File(context.noBackupFilesDir, "youtubedl-android/packages/$it/usr/lib")
                                .path
                        } + ":" + context.applicationInfo.nativeLibraryDir
                    redirectErrorStream(true)
                }
                .start()
        running = process
        val log = process.inputStream.bufferedReader().use { it.readText() }
        check(process.waitFor() == 0 && output.length() > 0) { when (language) { Language.EN -> "Encoding failed ${log.takeLast(180)}"; Language.HANT -> "媒體編碼失敗 ${log.takeLast(180)}"; else -> "媒体编码失败 ${log.takeLast(180)}" } }
    }

    if (output.extension == "gif") checkGif(output)
}
