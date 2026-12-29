package com.example.xvideodownloader

import org.junit.Assert.*
import org.junit.Test

class QuickDownloadTest {
    @Test
    fun clipboardShare() {
        val url = "https://www.bilibili.com/video/BV1qW4y1a7fU/?p=2"
        assertEquals(listOf(url), clipboardLinks("分享 $url 复制 $url https://example.org/app"))
    }

    @Test
    fun multi() {
        assertEquals(
            listOf("https://b23.tv/abc", "https://v.douyin.com/123/"),
            clipboardLinks("https://b23.tv/abc\nhttps://v.douyin.com/123/"),
        )
    }

    @Test
    fun rejectEmptyAndUnrelated() {
        for (raw in
            listOf(
                "",
                "hello",
                "https://example.org",
                "http://www.bilibili.com/video/BV123",
            )) assertThrows(IllegalArgumentException::class.java) { clipboardLinks(raw) }
    }

    @Test
    fun batchLimit() {
        assertThrows(IllegalArgumentException::class.java) {
            clipboardLinks((1..101).joinToString("\n") { "https://b23.tv/$it" })
        }
    }

    @Test
    fun excludeUnmergedTracks() {
        for (name in
            listOf(
                "abc.f100023.mp4",
                "abc.f100047-cdn1.mp4",
                "abc.f30280.m4a",
                "abc.temp.mp4",
                "abc.mp4.part",
            )) assertFalse(isCompletedVideo(name))
        assertTrue(isCompletedVideo("标题_BV1qW4y1a7fU_p1.mp4"))
    }

    @Test
    fun fallbackOnlyOnBiliFailure() {
        val url = "https://www.bilibili.com/video/BV1qW4y1a7fU/?p=2"
        assertEquals(
            "mp4",
            withBiliFallback(url, TransferControl()) { if (!it) error("DASH") else "mp4" },
        )
        assertFalse(withBiliFallback(url, TransferControl()) { it })
        assertThrows(IllegalStateException::class.java) {
            withBiliFallback("https://x.com/a/status/1", TransferControl()) {
                if (!it) error("fail") else "no"
            }
        }
    }

    @Test
    fun qualityLimit() {
        assertEquals(80, biliQuality(BEST_QUALITY))
        assertEquals(64, biliQuality("720P"))
        assertEquals(32, biliQuality("480P"))
        assertEquals(16, biliQuality("360P"))
    }

    @Test
    fun retainsCauseBeforeBoilerplate() {
        val text =
            "WARNING: old\nERROR: [BiliBili] BV123: Unable to extract initial state; please report this issue on https://example.org/ " +
                "instructions ".repeat(20)
        assertEquals("[BiliBili] BV123: Unable to extract initial state", downloadError(text))
    }

    @Test
    fun cancellationStopsFallback() {
        val control = TransferControl()
        assertThrows(java.util.concurrent.CancellationException::class.java) {
            withBiliFallback("https://b23.tv/abc", control) {
                control.cancel()
                error("failed")
            }
        }
    }
}
