package com.example.xvideodownloader

import java.io.File
import java.nio.file.Files
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class MediaOptionsTest {
    private val link = XLink("42", null, "")
    val data =
        """{"tweet":{"id":"42","possibly_sensitive":true,"media":{"all":[
        {"type":"photo","url":"https://pbs.twimg.com/media/p.jpg?name=orig","width":3000,"height":2000},
        {"type":"video","formats":[{"url":"https://video.twimg.com/vid/1280x720/a.mp4"},{"url":"https://video.twimg.com/vid/640x360/b.mp4"}]},
        {"type":"gif","url":"https://video.twimg.com/vid/400x300/c.mp4"}]}}}"""

    @Test
    fun selectItems() {
        val post = publicPost(link, JSONObject(data), true)!!
        assertTrue(post.items.first().menu().getValue("orig").contains("3000"))
        val selected = post.selection("""{"1":"medium","2":"v:640 × 360","3":"skip"}""", "自动")
        assertEquals(2, selected.size)
        assertTrue(selected[0].second.url.query.endsWith("name=medium"))
        assertEquals(360, selected[1].second.height)
        assertEquals("动图", post.items.last().kind)
        assertThrows(IllegalStateException::class.java) { post.selection("""{"1":"skip"}""", "自动") }
        assertThrows(IllegalStateException::class.java) {
            post.selection("""{"1":"skip","2":"skip","3":"skip"}""", "自动")
        }
    }

    @Test
    fun guardSources() {
        assertThrows(IllegalStateException::class.java) {
            publicPost(link, JSONObject(data), false)
        }
        assertNull(publicPost(link, JSONObject(data.replace("pbs.twimg.com", "example.org")), true))
        assertNull(publicPost(link.copy(id = "43"), JSONObject(data), true))
    }

    @Test
    fun preserveGif() {
        val orig = "https://pbs.twimg.com/media/c.gif"
        val gif =
            publicPost(
                    link,
                    JSONObject(data.replace("https://video.twimg.com/vid/400x300/c.mp4", orig)),
                    true,
                )!!
                .items
                .last()
        assertEquals(orig, gif.choose("自动").url.toString())
        assertEquals("gif", gif.choose("自动").extension)
    }

    @Test
    fun convertGif() {
        org.junit.Assume.assumeTrue(File("/usr/bin/ffmpeg").canExecute())
        val dir = Files.createTempDirectory("gifcheck").toFile()
        fun run(args: List<String>): String {
            val p = ProcessBuilder(args).directory(dir).redirectErrorStream(true).start()
            val out = p.inputStream.bufferedReader().readText()
            assertEquals(out, 0, p.waitFor())
            return out.trim()
        }
        try {
            run(
                listOf(
                    "ffmpeg",
                    "-v",
                    "error",
                    "-f",
                    "lavfi",
                    "-i",
                    "testsrc2=size=320x180:rate=10:duration=1",
                    "-threads",
                    "1",
                    "in.mp4",
                )
            )
            run(listOf("ffmpeg") + gifArgs("in.mp4", "out.gif"))
            checkGif(File(dir, "out.gif"))
            assertEquals(
                "320,180,10",
                run(
                    listOf(
                        "ffprobe",
                        "-v",
                        "error",
                        "-show_entries",
                        "stream=width,height,nb_frames",
                        "-of",
                        "csv=p=0",
                        "out.gif",
                    )
                ),
            )
            assertThrows(IllegalStateException::class.java) { checkGif(File(dir, "in.mp4")) }
        } finally {
            dir.deleteRecursively()
        }
    }
}
