package com.example.xvideodownloader

import java.net.URI
import org.junit.Assert.*
import org.junit.Test

class VideoPlatformsTest {
    private fun target(url: String) = requireNotNull(videoTarget(URI(url)))

    @Test
    fun batchShares() {
        val input =
            """复制打开抖音 https://v.douyin.com/Ab-123_/  9.73
            https://www.tiktok.com/@demo.name/video/123456?lang=en
            https://www.reddit.com/r/aww/comments/90bu6w/title/
            https://bsky.app/profile/bsky.app/post/3l3vgf77uco2g
            https://v.douyin.com/Ab-123_/"""
        assertEquals(
            listOf(Platform.DOUYIN, Platform.TIKTOK, Platform.REDDIT, Platform.BLUESKY),
            links(input).map(::detectPlatform),
        )
    }

    @Test
    fun douyinTargets() {
        val video = "https://www.douyin.com/video/6961737553342991651"
        assertEquals(
            video,
            target("https://www.douyin.com/discover?x=1&modal_id=6961737553342991651").address,
        )
        val short = target("https://v.douyin.com/AbCD/")
        assertEquals(
            target(video),
            expandVideo(short) {
                "https://www.iesdouyin.com/share/video/6961737553342991651/?from=share"
            },
        )
        assertEquals("TualoDouyin", target(video).extractor)
    }

    @Test
    fun redditTargets() {
        assertEquals(
            "https://www.reddit.com/comments/abcd/",
            target("https://redd.it/abcd").address,
        )
        assertEquals(
            "https://v.redd.it/abcd",
            target("https://v.redd.it/abcd/DASH_720.mp4?source=x").address,
        )
        val share = target("https://www.reddit.com/r/demo/s/Abc123")
        assertEquals(
            "https://www.reddit.com/r/demo/comments/abc/",
            expandVideo(share) { "/r/demo/comments/abc/title/?utm_source=share" }.address,
        )
        assertEquals(
            "Reddit",
            target("https://old.reddit.com/user/test/comments/abc/title/").extractor,
        )
    }

    @Test
    fun tiktokAndBluesky() {
        listOf(
                "vm.tiktok.com/ABC/",
                "vt.tiktok.com/ABC",
                "www.tiktok.com/t/ABC/",
                "m.tiktok.com/@test/video/123",
            )
            .forEach { assertEquals(Platform.TIKTOK, detectPlatform("https://$it")) }
        assertEquals(
            "https://bsky.app/profile/did:plc:abc/post/xyz",
            target("https://bsky.app/profile/did%3Aplc%3Aabc/post/xyz?x=1").address,
        )
    }

    @Test
    fun rejectInvalidDomainsAndNonVideos() {
        for (url in
            listOf(
                "http://douyin.com/video/123",
                "https://v.douyin.com.evil.com/abc",
                "https://user@v.redd.it/abc",
                "https://reddit.com:8443/comments/abc",
                "https://tiktok.com/@name",
                "https://www.douyin.com/user/abc",
                "https://bsky.app/profile/someone",
                "https://v.redd.it/abc/../../other",
            )) {
            assertEquals(url, Platform.INVALID, detectPlatform(url))
        }
        val short = target("https://v.douyin.com/test")
        for (next in
            listOf("https://v.redd.it/abc", "https://example.org/video/123", short.address)) {
            assertThrows(IllegalStateException::class.java) { expandVideo(short) { next } }
        }
    }

    @Test
    fun shortTikTokRedirect() {
        val short = target("https://vt.tiktok.com/ABC/")
        assertEquals(
            "https://www.tiktok.com/@demo/video/123",
            expandVideo(short) { "https://www.tiktok.com/@demo/video/123?_r=1" }.address,
        )
        assertThrows(IllegalStateException::class.java) {
            expandVideo(short) { "https://www.tiktok.com/?_r=1" }
        }
    }

    @Test
    fun inspectSingleAndPlaylist() {
        val item = """{"title":"sample","formats":[{"height":720}]}"""
        assertEquals("sample", videoDetails(item).getString("title"))
        assertEquals("sample", videoDetails("""{"entries":[$item]}""").getString("title"))
        assertThrows(IllegalStateException::class.java) { videoDetails("""{"entries":[]}""") }
    }

    @Test
    fun coversAndErrors() {
        assertTrue(validCover("https://video.bsky.app/watch/id/thumbnail.jpg"))
        assertTrue(validCover("https://p5.douyinpic.com/a.jpg"))
        assertTrue(validCover("https://p16.tiktokcdn.com/c.jpg"))
        assertTrue(validCover("https://preview.redd.it/test.jpg"))
        assertFalse(validCover("https://preview.redd.it.example.org/test.jpg"))
        assertTrue(downloadError("ERROR: [Reddit] abc: login required").contains("v.redd.it"))
    }
}
