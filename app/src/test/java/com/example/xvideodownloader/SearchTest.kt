package com.example.xvideodownloader

import java.util.concurrent.*
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.*
import org.junit.Test

class SearchTest {
    private val google =
        """{"visual_matches":[{"title":"copy","link":"https://site.test/a","exact_matches":true,"thumbnail":"https://encrypted-tbn1.gstatic.com/u"},{"title":"other","link":"https://site.test/b"}]}"""
    private val bing =
        """{"pages_with_this_image":[{"title":"found","source":"https://site.test/a/","link":"https://www.bing.com/search","thumbnail":"https://tse2.mm.bing.net/c"}],"related_content":[{"source":"https://site.test/c","title":"a"}]}"""

    @Test
    fun duplicateSources() {
        val matches = rankHits(parseResults(Engine.LENS, google) + parseResults(Engine.BING, bing))
        assertEquals(3, matches.size)
        assertEquals(listOf(Engine.LENS, Engine.BING), matches.first().engines)
        assertTrue(matches.first().hit.exact)
        assertFalse(matches.last().hit.strong)
    }

    @Test
    fun traceScreenshot() {
        val hits =
            parseResults(
                Engine.TRACE,
                """{"error":"","result":[{"anilist":{"id":42,"title":{"native":"Scene"}},"episode":6,"from":73.45,"similarity":0.954,"image":"https://api.trace.moe/image/xyz"}]}""",
            )
        assertEquals(95, hits.single().percent)
        assertTrue(hits.single().title.contains("1分13秒"))
        assertEquals("https://anilist.co/anime/42", hits.single().page)
    }

    @Test
    fun iqdbRelativeImages() {
        val match =
            parseResults(
                    Engine.IQDB,
                    """<div id="pages"><table><tr><td><a href="//example.com/post/1"><img src="/preview/1.jpg"></a></td></tr><tr><td>94% similarity</td></tr></table></div>""",
                )
                .single()
        assertEquals("https://iqdb.org/preview/1.jpg", match.thumb)
        assertEquals(94, match.percent)
    }

    @Test
    fun sauceExternalLinks() {
        val matches =
            parseResults(
                Engine.SAUCE,
                """{"header":{"status":0},"results":[{"header":{"similarity":"97.32","thumbnail":"https://saucenao.com/t"},"data":{"title":"illustration","ext_urls":["https://www.pixiv.net/artworks/45","javascript:alert(1)"]}}]}""",
            )
        assertEquals(97, matches.single().percent)
    }

    @Test
    fun rejectUnexpectedUrls() {
        assertFalse(allowedPreview("https://bing.net.test/x"))
        assertFalse(allowedPreview("https://bing.net@evil.test/"))
        assertFalse(allowedPreview("https://127.0.0.1/abc"))
        assertNull(safeWeb("file:///sdcard/pic.jpg"))
        assertTrue(allowedPreview("https://tse2.mm.bing.net/th?id=123"))
    }

    @Test
    fun localRanking() {
        val black = IntArray(1024)
        val white = IntArray(1024) { 0xffffff }
        val near = IntArray(1024) { 0x070707 }
        assertTrue(visualScore(black, near, 32) > 85)
        assertTrue(visualScore(black, white, 32) < 10)
        assertEquals(99, visualScore(black, black, 32))
        val base = Hit(Engine.LENS, "x", "https://example.test/a", "", local = 99)
        val sorted =
            rankHits(
                listOf(
                    base.copy(page = "https://example.test/b", local = 67),
                    base,
                    base.copy(page = "https://example.test/d", local = 85),
                    base.copy(page = "https://example.test/c", exact = true, local = 40),
                )
            )
        assertEquals(listOf(40, 99, 85, 67), sorted.map { it.hit.local })
    }

    @Test
    fun oneUploadParallelQueries() {
        val count = AtomicInteger()
        val queries = CountDownLatch(2)
        val client =
            SearchClient(byteArrayOf(1, 2, 3), mapOf("SerpApi" to "test")) { req ->
                if (req.url == "https://serpapi.com/image") {
                    count.incrementAndGet()
                    assertTrue(String(req.body!!).contains("name=\"image\""))
                    """{"image_id":"shared"}""".toByteArray()
                } else {
                    assertTrue(req.url.contains("image_id=shared"))
                    queries.countDown()
                    assertTrue(queries.await(3, TimeUnit.SECONDS))
                    (if (req.url.contains("google_lens")) google else bing).toByteArray()
                }
            }
        val pool = Executors.newFixedThreadPool(2)
        try {
            val calls =
                listOf(Engine.LENS, Engine.BING).map { e ->
                    pool.submit(Callable { client.find(e) })
                }
            assertEquals(4, calls.sumOf { it.get(5, TimeUnit.SECONDS).size })
            assertEquals(1, count.get())
        } finally {
            pool.shutdownNow()
        }
    }

    @Test
    fun missingKeyDoesNotSend() {
        val client =
            SearchClient(byteArrayOf(), emptyMap()) {
                fail("unexpected request")
                byteArrayOf()
            }
        assertThrows(IllegalStateException::class.java) { client.find(Engine.LENS) }
        assertThrows(IllegalStateException::class.java) { client.find(Engine.SAUCE) }
    }

    @Test
    fun failedUploadIndependentOfTrace() {
        val calls = AtomicInteger()
        val client =
            SearchClient(byteArrayOf(1), mapOf("SerpApi" to "test")) {
                if (it.url.startsWith("https://api.trace.moe")) """{"result":[]}""".toByteArray()
                else {
                    calls.incrementAndGet()
                    error("test")
                }
            }
        for (e in listOf(Engine.BING, Engine.LENS)) assertThrows(
            IllegalStateException::class.java
        ) {
            client.find(e)
        }
        assertEquals(1, calls.get())
        assertTrue(client.find(Engine.TRACE).isEmpty())
    }
}
