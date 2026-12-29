package com.example.xvideodownloader

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class PublicXTest {
    private val link = XLink("100", null, "")
    private val request = PublicRequest(link, include = true)
    private val data =
        """{"tweetID":"100","possibly_sensitive":true,"media_extended":[
        {"type":"video","url":"https://video.twimg.com/ext_tw_video/1/pu/vid/720x1280/a.mp4","thumbnail_url":"https://pbs.twimg.com/ext_tw_video_thumb/p.jpg"},
        {"type":"gif","url":"https://video.twimg.com/tweet_video/loop.mp4"},
        {"type":"image","url":"https://pbs.twimg.com/media/img.jpg","size":{"width":1024,"height":700}}]}"""

    @Test
    fun sensitiveAndMixed() {
        val post = vxPost(link, JSONObject(data), true)!!
        assertEquals(listOf("视频", "动图", "图片"), post.items.map { it.kind })
        assertEquals("720 × 1280", post.items.first().choose("自动").resolution)
        assertEquals(3, post.selection("", "自动").size)
        assertTrue(
            vxPost(link.copy(index = 2, kind = "photo"), JSONObject(data), true)!!
                .items
                .single()
                .animated
        )
        assertEquals("1024 × 700", post.items.last().dimensions)
        assertThrows(IllegalStateException::class.java) { vxPost(link, JSONObject(data), false) }
    }

    @Test
    fun publicFallback() {
        val calls = mutableListOf<PublicX>()
        val post =
            resolvePublic(
                request,
                { s ->
                    calls.add(s)
                    if (s == PublicX.FX) null else JSONObject(data)
                },
                { _, _ -> fail() },
            )
        assertEquals(listOf(PublicX.FX, PublicX.VX), calls)
        assertEquals("VxTwitter", post!!.provider)
        assertEquals(3, post.selection("", "自动").size)
    }

    @Test
    fun networkFailureAndOptOut() {
        assertNull(
            resolvePublic(
                request.copy(fx = false, vx = false),
                { error("不应发起网络请求") },
                { _, _ -> fail() },
            )
        )
        val result =
            resolvePublic(
                request,
                {
                    if (it == PublicX.FX) throw java.net.SocketTimeoutException()
                    else JSONObject(data)
                },
                { source, _ -> assertEquals(PublicX.FX, source) },
            )
        assertEquals("VxTwitter", result!!.provider)
        assertNull(
            resolvePublic(
                request.copy(vx = false),
                {
                    assertEquals(PublicX.FX, it)
                    null
                },
                { _, _ -> fail() },
            )
        )
    }

    @Test
    fun rejectUnsafeResponses() {
        assertNull(vxPost(link, JSONObject(data).put("protected", true), true))
        assertNull(vxPost(link, JSONObject(data).put("tweetID", "99"), true))
        assertNull(
            vxPost(
                link,
                JSONObject(data.replace("video.twimg.com", "video.twimg.com.evil.org")),
                true,
            )
        )
        assertNull(vxPost(link, JSONObject(data.replace("https://", "http://")), true))
    }

    @Test
    fun reuseOnce() {
        val cache = PostCache()
        val post = vxPost(link, JSONObject(data), true)!!
        cache.put(request, post, 100)
        assertNull(cache.take(request.copy(include = false), 110))
        assertNull(cache.take(request.copy(vx = false), 110))
        assertNull(cache.take(request.copy(link = link.copy(index = 1)), 110))
        assertSame(post, cache.take(request, 110))
        assertNull(cache.take(request, 120))
        cache.put(request, post, 200)
        assertNull(cache.take(request, 130000))
    }

    @Test
    fun highestByDefaultStopsAtFirstSuccess() {
        assertTrue(request.fx && request.vx)
        val data =
            JSONObject(
                """{"tweet":{"id":"100","media":{"all":[{"type":"video","formats":[
            {"url":"https://video.twimg.com/vid/1280x720/low.mp4","bitrate":6000},
            {"url":"https://video.twimg.com/vid/1920x1080/high.mp4","bitrate":5000},
            {"url":"https://video.twimg.com/vid/1920x1080/medium.mp4","bitrate":3000}
        ]}]}}}"""
            )
        val post =
            resolvePublic(
                request,
                {
                    assertEquals(PublicX.FX, it)
                    data
                },
                { _, _ -> fail() },
            )!!
        assertTrue(post.selection("", BEST_QUALITY).single().second.url.path.endsWith("high.mp4"))
        assertTrue(post.selection("", "720P").single().second.url.path.endsWith("low.mp4"))
        assertEquals("bestvideo+bestaudio/best", formatFor(BEST_QUALITY))
    }

    @Test
    fun malformedOrEmptyResponseSwitchesChannel() {
        for (first in listOf("{}", "invalid")) {
            val post =
                resolvePublic(
                    request,
                    { if (it == PublicX.FX) JSONObject(first) else JSONObject(data) },
                    { source, _ -> assertEquals(PublicX.FX, source) },
                )
            assertEquals("VxTwitter", post!!.provider)
        }
    }
}
