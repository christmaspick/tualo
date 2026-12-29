package com.example.xvideodownloader

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class XMediaTest {
    private val link = XLink.parse("https://x.com/u/status/123?s=20")!!
    private val mixed =
        """{"id_str":"123","possibly_sensitive":true,"mediaDetails":[
      {"type":"photo","media_url_https":"https://pbs.twimg.com/media/abc.jpg"},
      {"type":"video","video_info":{"variants":[
        {"url":"https://video.twimg.com/vid/1280x720/a.mp4?tag=1","bitrate":10},
        {"url":"https://video.twimg.com/vid/640x360/b.mp4","bitrate":5},
        {"url":"https://video.twimg.com/stream.m3u8"}]}},
      {"type":"animated_gif","video_info":{"variants":[{"url":"https://video.twimg.com/vid/640x360/c.mp4"}]}}
    ]}"""

    @Test
    fun digits() {
        assertEquals("2zqic77uqyk", embedDigits("1234567890123456789"))
        assertEquals("6dq1a2xwd93", embedDigits("20"))
        assertEquals("4kxzxd41ho7", embedDigits("1890123456789123456"))
    }

    @Test
    fun mixedMedia() {
        val post = parseX(link, JSONObject(mixed))!!
        assertEquals(3, post.items.size)
        assertEquals(listOf(720, 360), post.heights)
        assertEquals(
            "https://pbs.twimg.com/media/abc?format=jpg&name=orig",
            post.items.first().choose("自动").url.toString(),
        )
        val video = post.items[1]
        assertEquals("tag=1", video.choose("自动").url.query)
        assertEquals(360, video.choose("480P").height)
        assertThrows(IllegalStateException::class.java) { video.choose("240P") }
    }

    @Test
    fun selectOne() {
        val chosen = XLink.parse("https://mobile.twitter.com/i/web/status/123/video/2?foo=1")!!
        assertEquals(2, parseX(chosen, JSONObject(mixed))!!.items.single().index)
        assertNull(parseX(chosen.copy(index = 4), JSONObject(mixed)))
        assertNull(parseX(chosen.copy(kind = "photo"), JSONObject(mixed)))
        assertNull(XLink.parse("https://x.com.evil.test/u/status/123"))
    }

    @Test
    fun photoOnly() {
        val data =
            JSONObject(
                """{"photos":[{"url":"https://pbs.twimg.com/media/abc?format=png&name=small"}]}"""
            )
        assertEquals("png", parseX(link, data)!!.items.single().choose("自动").extension)
    }

    @Test
    fun refuseWrongSources() {
        for (bad in listOf("video.twimg.com.evil.org", "video.twimg.com@evil.org", "localhost")) {
            assertNull(parseX(link, JSONObject(mixed.replace("video.twimg.com", bad))))
        }
        assertNull(parseX(link.copy(id = "1"), JSONObject(mixed)))
        assertNull(parseX(link, JSONObject(mixed.replace(".mp4", ".m3u8"))))
        assertNull(parseX(link, JSONObject("""{"__typename":"TweetTombstone"}""")))
    }

    @Test
    fun restricted() {
        assertTrue(
            downloadError("NSFW tweet requires authentication. Use --cookies").contains("年龄验证")
        )
    }
}
