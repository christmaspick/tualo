package com.example.xvideodownloader

import java.net.URI
import org.junit.Assert.*
import org.junit.Test

class KeywordTest {
    @Test
    fun userBiliShortLink() {
        val short = videoTarget(URI("https://b23.tv/ehJB4R7"))!!
        assertTrue(short.short)
        val result =
            expandVideo(short) {
                "https://www.bilibili.com/zh-Hant/video/BV155SEzJEHH?from_spmid=feed&p=1&share_source=copy"
            }
        assertEquals("https://www.bilibili.com/video/BV155SEzJEHH/", result.address)
        assertEquals(Platform.BILIBILI, result.platform)
        assertFalse(result.short)
    }

    @Test
    fun mobilePartsAndSafeRedirects() {
        assertEquals(
            "https://www.bilibili.com/video/BV155SEzJEHH/?p=3",
            videoTarget(URI("https://m.bilibili.com/zh-Hans/video/BV155SEzJEHH?foo=1&p=3"))!!
                .address,
        )
        val short = videoTarget(URI("https://b23.tv/ehJB4R7"))!!
        for (address in
            listOf(
                "https://evil.com/video/BV155SEzJEHH",
                "https://www.bilibili.com.evil.com/",
                "https://v.douyin.com/test/",
                "http://www.bilibili.com/video/av123",
            )) {
            assertThrows(IllegalStateException::class.java) { expandVideo(short) { address } }
        }
    }

    @Test
    fun encodingAndPrivateKey() {
        for (index in MediaIndex.entries) {
            val request = index.request("猫 & 花", "private_value")
            val url = request.url
            assertTrue(url.contains("%E7%8C%AB%20%26%20%E8%8A%B1"))
            assertEquals(
                index.credential != null,
                url.contains("private_value") ||
                    request.headers.values.any { "private_value" in it },
            )
        }
    }

    @Test
    fun bingResults() {
        val v =
            MediaIndex.BING_VIDEO.parse(
                    """<div mmeta='{"pgurl":"https://example.org/watch","turl":"https://www.bing.com/thumb"}'><div class="mc_vtvc_title">cat</div></div>"""
                )
                .single()
        assertTrue(v.video)
        assertEquals("cat", v.title)
        val i =
            MediaIndex.BING_IMAGES.parse(
                    """<a class="iusc" m='{"purl":"https://example.org/art","murl":"https://example.org/original","turl":"https://bad.example/image"}'></a>"""
                )
                .single()
        assertEquals("https://example.org/art", i.page)
        assertEquals("", i.thumb)
    }

    @Test
    fun pexelsTypes() {
        assertTrue(
            MediaIndex.PEXELS_VIDEO.request("皮尔莉", "").url.contains("/zh-cn/search/videos/?q=")
        )
        val raw =
            """<article><a href="/photo/cat-1/"><img src="https://images.pexels.com/a" alt="cat"></a><a href="/video/dog-2/"><img src="https://images.pexels.com/b" alt="dog"></a></article>"""
        assertEquals("cat", MediaIndex.PEXELS.parse(raw).single().title)
        assertEquals(
            "https://www.pexels.com/video/dog-2/",
            MediaIndex.PEXELS_VIDEO.parse(raw).single().page,
        )
    }

    @Test
    fun jsonSources() {
        val f =
            MediaIndex.FLICKR.parse(
                """{"items":[{"title":"test","link":"https://www.flickr.com/photos/1/","media":{"m":"https://live.staticflickr.com/test.jpg"}},{"link":"javascript:alert(1)"}]}"""
            )
        assertEquals("test", f.single().title)
        assertEquals(
            "https://archive.org/details/demo",
            MediaIndex.ARCHIVE_VIDEO.parse(
                    """{"response":{"docs":[{"identifier":"demo","title":"movie"},{"identifier":"../test"}]}}"""
                )
                .single()
                .page,
        )
        assertEquals(
            "https://a.org/x",
            MediaIndex.GOOGLE.parse("""{"images_results":[{"link":"https://a.org/x"}]}""")
                .single()
                .page,
        )
        assertTrue(
            MediaIndex.GOOGLE_VIDEO.parse("""{"video_results":[{"link":"https://a.org/y"}]}""")
                .single()
                .video
        )
    }

    @Test
    fun mergeDuplicatesWithoutLosingSources() {
        val i = MediaResult("cat", "https://a.org/1", "", false, listOf("Bing"))
        val rows =
            mergeMedia(
                mapOf(
                    MediaIndex.BING_IMAGES to listOf(i, i.copy(page = "https://a.org/2")),
                    MediaIndex.GOOGLE to
                        listOf(i.copy(page = "https://a.org/1/", providers = listOf("Google"))),
                    MediaIndex.BING_VIDEO to listOf(i.copy(video = true)),
                )
            )
        assertEquals(3, rows.size)
        assertEquals(listOf("Bing", "Google"), rows.first().providers)
        assertTrue(rows[1].video)
    }
}
