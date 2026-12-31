package com.example.xvideodownloader

import java.util.concurrent.CancellationException
import org.junit.Assert.*
import org.junit.Test

class UgoiraTest {
    private val base = "https://i.pximg.net/img-original/img/2025/01/02/03/04/05/"
    private val key = "123-0123456789abcdef0123456789abcdef"
    private val cover = "$base${key}_ugoira0.jpg"

    @Test fun publicLookupDistinguishesCoversAndPages() {
        for (image in listOf(cover, "${base}123_ugoira0.png")) {
            val result = publicPages("123", null) { PixivHead(200, image) }
            assertTrue(ugoiraCover(result.single(), "123"))
            assertTrue(validCover(image.replace("i.pximg.net","i.pixiv.cat")))
            assertTrue(runCatching { originalPath(image, "123", 0) }.isFailure)
        }
        val image = "$base${key}_p0.jpg"
        assertFalse(ugoiraCover(image,"123"))
        assertEquals(image,publicPages("123",1) { PixivHead(200,image) }.single())
    }

    @Test fun rejectsForeignCoversAndNonzeroFrames() {
        for (image in listOf(cover.replace("123-", "999-"), cover.replace("ugoira0", "ugoira1"),
            cover.replace("i.pximg.net","i.pximg.net.evil.org"),cover + "?q=123",cover.replace("https:","http:"))) {
            assertFalse(ugoiraCover(image,"123"))
            assertTrue(runCatching { publicPages("123", null) { PixivHead(200,image) } }.isFailure)
        }
    }

    @Test fun originalThenStandardZipThenVideo() {
        val zip = base.replace("img-original","img-zip-ugoira") + "${key}_ugoira1920x1080.zip"
        val standard = zip.replace("1920x1080","600x600")
        val sources = animationSources("123", listOf(zip, null, zip, standard, cover, zip.replace("123-", "999-")))
        assertEquals(listOf(zip, standard), sources)
        val chosen = animationFallback(true, {
            pixivTry(sources) { if (it == zip) error("404") else it }
        }, { error("unexpected fallback") })
        assertEquals(standard, chosen)
        assertEquals("video", animationFallback(true, { error("HTTP 404") }, { "video" }))
    }

    @Test fun noFallbackWhenDisabledCancelledOrExcluded() {
        var calls = 0
        for (ex in listOf(CancellationException(), InterruptedException(), ContentExcluded("excluded"), IllegalStateException("404"))) {
            val result = runCatching { animationFallback(ex.message != "404", { throw ex }, { calls++ }) }
            assertSame(ex,result.exceptionOrNull())
        }
        assertEquals(0,calls)
    }
}
