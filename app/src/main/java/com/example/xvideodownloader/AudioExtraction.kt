package com.example.xvideodownloader

internal enum class ConversionMode { GIF, PDF, AUDIO }

internal enum class AudioFormat(val extension: String, val mime: String, private val codec: String) {
    MP3("mp3", "audio/mpeg", "libmp3lame"),
    M4A("m4a", "audio/mp4", "aac"),
    WAV("wav", "audio/wav", "pcm_s16le");

    fun arguments(input: String, output: String): List<String> = buildList {
        addAll(listOf("-nostdin", "-v", "error", "-y", "-protocol_whitelist", "file", "-format_whitelist", "mov,matroska,webm,avi,flv,mpeg,mpegts,asf,ogg,m4v,h264,hevc", "-i", input))
        addAll(listOf("-map", "0:a:0", "-vn", "-sn", "-dn", "-map_metadata", "-1", "-map_chapters", "-1"))
        addAll(listOf("-c:a", codec))
        if (this@AudioFormat != WAV) addAll(listOf("-ac", "2", "-b:a", "192k"))
        add(output)
    }
}
