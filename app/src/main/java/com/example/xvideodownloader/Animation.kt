package com.example.xvideodownloader

fun frameList(frames: List<Pair<String, Int>>) = buildString {
    appendLine("ffconcat version 1.0")
    for ((name, ms) in frames) {
        require(ms > 0 && name.matches(Regex("""frame\d+\.(png|jpeg|jpg|webp)""")))
        appendLine("file $name")
        appendLine("option framerate 1000")
        appendLine("duration ${ms / 1000.0}")
    }
    // The concat demuxer needs a final timestamp to hold the last frame.
    appendLine("file ${frames.last().first}")
    appendLine("option framerate 1000")
}

fun encodeArgs(output: String): List<String> {
    val common =
        listOf(
            "-nostdin",
            "-v",
            "error",
            "-f",
            "concat",
            "-safe",
            "0",
            "-i",
            "frames.txt",
            "-vsync",
            "vfr",
        )
    val options =
        if (output.endsWith(".gif"))
            listOf(
                "-filter_complex",
                "split[a][b];[a]palettegen[p];[b][p]paletteuse",
                "-loop",
                "0",
                "-final_delay",
                "1",
            )
        else
            listOf(
                "-vf",
                "pad=ceil(iw/2)*2:ceil(ih/2)*2",
                "-c:v",
                "libx264",
                "-bf",
                "0",
                "-pix_fmt",
                "yuv420p",
                "-movflags",
                "+faststart",
            )
    return common + options + output
}

// Generate the palette per frame to avoid buffering the entire clip on mobile.
internal fun gifArgs(
    input: String,
    output: String,
    maxSide: Int = 0,
    local: Boolean = false,
): List<String> {
    require(maxSide in listOf(0, 320, 480, 640, 720, 1080))
    val scale =
        if (maxSide == 0) ""
        else
            "scale='min(iw,$maxSide)':'min(ih,$maxSide)':force_original_aspect_ratio=decrease:flags=lanczos,"
    val restrict =
        if (local)
            listOf(
                "-protocol_whitelist",
                "file",
                "-format_whitelist",
                "mov,matroska,webm,avi,flv,mpeg,mpegts,asf,ogg,m4v,h264,hevc",
            )
        else emptyList()
    return listOf("-nostdin", "-v", "error", "-filter_complex_threads", "1") +
        restrict +
        listOf(
            "-i",
            input,
            "-an",
            "-filter_complex",
            "[0:v:0]${scale}split[a][b];[a]palettegen=stats_mode=single:reserve_transparent=0[p];[b][p]paletteuse=new=1:dither=sierra2_4a",
            "-vsync",
            "vfr",
            "-loop",
            "0",
            output,
        )
}

internal fun checkGif(file: java.io.File) {
    val header =
        file.inputStream().use { stream ->
            val bytes = ByteArray(6)
            java.io.DataInputStream(stream).readFully(bytes)
            String(bytes, Charsets.US_ASCII)
        }
    check(header == "GIF87a" || header == "GIF89a") { tr("Invalid GIF from source", "源站未提供有效的 GIF 文件", "源站未提供有效的 GIF 檔案") }
}
