package com.example.xvideodownloader

import java.io.File
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class DownloadTest {
    @Test
    fun sharedText() {
        val url = "https://b23.tv/123"
        assertEquals(
            listOf(url, "https://x.com/u/status/1"),
            links("分享 $url，$url；https://x.com/u/status/1。"),
        )
    }

    @Test
    fun validateHosts() {
        listOf(
                "http://x.com/a",
                "https://x.com.invalid/",
                "https://x.com@x.com/a",
                "https://pixiv.net/users/1",
            )
            .forEach { assertEquals(Platform.INVALID, detectPlatform(it)) }
        assertEquals(Platform.PIXIV, detectPlatform("https://www.pixiv.net/en/artworks/123?x=1"))
    }

    @Test
    fun batchLimit() {
        val raw = (1..100).joinToString(" ") { "https://x.com/a/status/$it" }
        assertEquals(100, links(raw).size)
        assertThrows(IllegalArgumentException::class.java) { links("$raw https://b23.tv/1") }
    }

    @Test
    fun preserveLimit() {
        assertEquals("bestvideo[height<=720]+bestaudio/best[height<=720]", formatFor("720P"))
        assertEquals("bestvideo+bestaudio/best", formatFor("自动"))
    }

    @Test
    fun cancellationIsNotFailure() {
        val urls = listOf("first", "second", "third", "fourth")
        val result = queueResult(urls, 2, listOf("second"))
        assertEquals(1, result.success)
        assertEquals(listOf("second"), result.failed)
        assertEquals(listOf("third", "fourth"), result.skipped)
    }

    @Test
    fun timing() {
        val text = frameList(listOf("frame0.png" to 80, "frame1.png" to 140))
        assertTrue(text.contains("duration 0.08\nfile frame1.png"))
        assertTrue(text.contains("duration 0.14\nfile frame1.png"))
    }

    @Test
    fun rejectInvalidFrames() {
        assertThrows(IllegalArgumentException::class.java) {
            frameList(listOf("../frame1.jpg" to 100))
        }
        assertThrows(IllegalArgumentException::class.java) { frameList(listOf("frame1.jpg" to 0)) }
    }

    @Test
    fun encodeSample() {
        assumeTrue(File("/usr/bin/ffmpeg").canExecute() && File("/usr/bin/ffprobe").canExecute())
        val dir = Files.createTempDirectory("tualo").toFile()
        fun run(args: List<String>): String {
            val p = ProcessBuilder(args).directory(dir).redirectErrorStream(true).start()
            val log = p.inputStream.bufferedReader().readText()
            assertEquals(log, 0, p.waitFor())
            return log.trim()
        }
        try {
            val frames =
                listOf("red", "blue", "green").mapIndexed { i, c ->
                    val name = "frame$i.png"
                    run(
                        listOf(
                            "ffmpeg",
                            "-v",
                            "error",
                            "-f",
                            "lavfi",
                            "-i",
                            "color=$c:s=64x64",
                            "-frames:v",
                            "1",
                            "-threads",
                            "1",
                            name,
                        )
                    )
                    name to listOf(80, 140, 200)[i]
                }
            File(dir, "frames.txt").writeText(frameList(frames))
            for (name in listOf("out.gif", "out.mp4")) {
                run(listOf("ffmpeg") + encodeArgs(name))
                val duration =
                    run(
                        listOf(
                            "ffprobe",
                            "-v",
                            "error",
                            "-show_entries",
                            "format=duration",
                            "-of",
                            "csv=p=0",
                            name,
                        )
                    )
                assertEquals(name, 0.42, duration.toDouble(), 0.02)
                val times =
                    run(
                            listOf(
                                "ffprobe",
                                "-v",
                                "error",
                                "-show_entries",
                                "frame=pts_time",
                                "-of",
                                "csv=p=0",
                                name,
                            )
                        )
                        .lines()
                        .mapNotNull { it.substringBefore(',').toDoubleOrNull() }
                assertEquals(listOf(0.0, 0.08, 0.22), times.take(3))
            }
        } finally {
            dir.deleteRecursively()
        }
    }
}
