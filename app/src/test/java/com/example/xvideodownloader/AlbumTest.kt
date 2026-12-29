package com.example.xvideodownloader

import java.net.URI
import org.junit.Assert.*
import org.junit.Test

class AlbumTest {
    private fun target(url: String) = requireNotNull(videoTarget(URI(url)))

    private val dy = target("https://www.douyin.com/note/123")
    private val tk = target("https://www.tiktok.com/@foo/photo/123")
    private val original = "https://p3.douyinpic.com/large"
    private val image = "https://p16.tiktokcdn-us.com/photo"

    private fun douyin(images: String) =
        parseAlbum(
            """<script>window._ROUTER_DATA = {"loaderData":{"note_(id)/page":{"videoInfoRes":{"item_list":[{"aweme_id":"999"},{"aweme_id":"123","desc":"sample","images":[$images]}]}}}};</script>""",
            dy,
        )

    @Test
    fun routes() {
        assertTrue(dy.album && tk.album)
        assertEquals(
            dy,
            expandVideo(target("https://v.douyin.com/abcd/")) {
                "https://www.iesdouyin.com/share/slides/123/?a=b"
            },
        )
        assertEquals(
            tk,
            expandVideo(target("https://vm.tiktok.com/abc/")) {
                "https://www.tiktok.com/@foo/photo/123?lang=en"
            },
        )
        assertFalse(target("https://www.douyin.com/video/123").album)
        assertEquals("TualoTikTok", target("https://www.tiktok.com/@foo/video/123").extractor)
    }

    @Test
    fun preservesOrderAndSkipsMarkedCopies() {
        val a =
            douyin(
                """{"width":1200,"height":1800,"origin_image":{"url_list":["$original"]},"url_list":["$original-small"],"download_url_list":["$original-wm"]},{"url_list":["$original-2"]}"""
            )
        assertEquals("sample", a.title)
        assertEquals(listOf(original, "$original-small"), a.photos.first().sources)
        assertEquals("1200 × 1800", a.photos.first().size)
        assertEquals("$original-2", a.photos.last().sources.single())
    }

    @Test
    fun choices() {
        val a = douyin("""{"url_list":["$original"]},{"url_list":["$original-2"]}""")
        assertEquals(listOf(0, 1), a.indices(""))
        assertEquals(listOf(0, 1), a.indices("album:123:all"))
        assertEquals(listOf(1), a.indices("album:123:1"))
        for (k in
            listOf(
                "album:123:-1",
                "album:123:2",
                "album:345:0",
                "album:999:all",
                "invalid",
            )) assertThrows(IllegalStateException::class.java) { a.indices(k) }
    }

    @Test
    fun tiktokPublicFields() {
        val item =
            """{"id":"123","imagePost":{"images":[{"imageURL":{"urlList":["$image"]},"displayImage":{"urlList":["$image-alt"]},"ownerWatermarkImage":{"urlList":["$image-mark"]}}]}}"""
        val script =
            """<script type="application/json" id="__UNIVERSAL_DATA_FOR_REHYDRATION__">{"__DEFAULT_SCOPE__":{"webapp.video-detail":{"itemInfo":{"itemStruct":$item}}}}</script>"""
        val legacy = """<script id="SIGI_STATE">{"ItemModule":{"123":$item}}</script>"""
        for (html in listOf(script, legacy)) assertEquals(
            listOf(image, "$image-alt"),
            parseAlbum(html, tk).photos.single().sources,
        )
        assertThrows(IllegalStateException::class.java) {
            parseAlbum(script.replace("123", "456"), tk)
        }
    }

    @Test
    fun untrustedImagesCannotChangeIndex() {
        val a =
            douyin(
                """{"url_list":["https://p3.douyinpic.com.evil.com/a","https://p3.douyinpic.com@evil.com/","http://p3.douyinpic.com/a","https://i.redd.it/a.jpg"]},{"url_list":["$original"]}"""
            )
        assertTrue(a.photos[0].sources.isEmpty())
        assertEquals(original, a.photos[1].sources.single())
        assertThrows(IllegalStateException::class.java) {
            douyin("""{"url_list":["https://evil.com/x"]}""")
        }
    }

    @Test
    fun headerDetection() {
        assertEquals("webp", photoExtension("RIFFabcdWEBP".toByteArray()))
        assertEquals("jpg", photoExtension(byteArrayOf(-1, -40, -1)))
        assertEquals(
            "png",
            photoExtension("\u0089PNG\r\n\u001a\n".toByteArray(Charsets.ISO_8859_1)),
        )
        assertThrows(IllegalStateException::class.java) {
            photoExtension("<html>blocked".toByteArray())
        }
    }

    @Test
    fun failureMessages() {
        assertTrue(downloadError("ERROR: Clean playback unavailable").contains("无水印"))
    }

    @Test
    fun savesBytesAndRetriesOnlyMissingPhotos() {
        val a =
            Album(
                "123",
                "test",
                listOf(Photo(listOf("$image-a", "$image-b"), ""), Photo(listOf("$image-c"), "")),
            )
        val saved = mutableListOf<String>()
        val dir = java.nio.file.Files.createTempDirectory("album").toFile()
        val bytes = "RIFFabcdWEBPcontent".toByteArray()
        fun run(choice: String, offline: Boolean) {
            a.download(
                dir,
                choice,
                TransferControl(),
                { _, _ -> },
                {},
                { media ->
                    assertArrayEquals(bytes, media.file.readBytes())
                    saved.add(media.file.name)
                },
            ) { url, file, _, _ ->
                if (url.path.endsWith("-a")) file.writeText("<html>blocked</html>")
                else if (offline && url.path.endsWith("-c")) error("unavailable")
                else file.writeBytes(bytes)
            }
        }
        try {
            assertThrows(IllegalStateException::class.java) { run("album:123:all", true) }
            assertEquals(listOf("Album_123_001.webp"), saved)
            run("album:123:all", false)
            assertEquals(listOf("Album_123_001.webp", "Album_123_002.webp"), saved)
            dir.listFiles()!!.forEach { it.delete() }
            saved.clear()
            run("album:123:1", false)
            assertEquals(listOf("Album_123_002.webp"), saved)
        } finally {
            dir.deleteRecursively()
        }
    }
}
