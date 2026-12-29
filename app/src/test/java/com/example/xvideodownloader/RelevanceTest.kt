package com.example.xvideodownloader

import org.junit.Assert.*
import org.junit.Test

class RelevanceTest {
    private fun row(title: String, path: String = "a", tags: String = "") =
        MediaResult(title, "https://example.org/$path", "", false, listOf("demo"), tags)

    @Test
    fun rejectUnrelated() {
        val ranker = KeywordRanker("雪山 星空")
        assertEquals(0, ranker.score(row("雪山和日落", "星空")))
        assertTrue(ranker.score(row("星空下的雪山")) > 0)
        assertTrue(ranker.score(row("雪山", "1", "星空")) > 0)
    }

    @Test
    fun normalize() {
        val r = KeywordRanker("BLACK cat")
        assertTrue(r.score(row("Black-cats")) > 0)
        assertTrue(r.score(row("ＢＬＡＣＫ Cat")) > 0)
        assertEquals(0, r.score(row("black catalog")))
        assertEquals(0, r.score(row("white cat")))
    }

    @Test
    fun noEmptyMatches() {
        assertEquals(0, KeywordRanker("!!!").score(row("anything")))
        assertTrue(
            KeywordRanker("未知主题").rank(mapOf(MediaIndex.FLICKR to listOf(row("风景")))).isEmpty()
        )
    }

    @Test
    fun exactFirstAndDedupe() {
        val r = KeywordRanker("雪山")
        val rows =
            r.rank(
                mapOf(
                    MediaIndex.BING_IMAGES to
                        listOf(
                            row("雪山日落").copy(thumb = "https://a.com/1"),
                            row("雪山", "b"),
                            row("雪山景色", "c").copy(thumb = "https://a.com/1"),
                        )
                )
            )
        assertEquals(2, rows.size)
        assertEquals("雪山", rows.first().title)
    }

    @Test
    fun localized() {
        val raw =
            """<article><a href="/zh-cn/photo/123/"><img src="https://images.pexels.com/a" alt="雪山"></a></article>"""
        assertTrue(MediaIndex.PEXELS.request("雪山", "").url.contains("/zh-cn/"))
        assertEquals("雪山", MediaIndex.PEXELS.parse(raw).single().title)
    }

    @Test
    fun cardNameIsRequired() {
        val cards =
            MediaIndex.CARDS.parse(
                """{"result":[{"id":123,"en_name":"Starlight","sc_name":"星光"},{"id":124,"sc_name":"星光之夜"}]}"""
            )
        val g = mapOf(MediaIndex.CARDS to cards)
        assertEquals(2, KeywordRanker("星光").rank(g).size)
        assertTrue(KeywordRanker("星").rank(g).isEmpty())
        assertEquals(1, KeywordRanker("Starlight").rank(g).size)
    }

    @Test
    fun chineseVideo() {
        val items =
            MediaIndex.BILI.parse(
                """{"code":0,"data":{"result":[{"title":"<em>星空</em>摄影","bvid":"BV155SEzJEHH","pic":"//i1.hdslb.com/a.jpg"}]}}"""
            )
        assertEquals("星空摄影", items.single().title)
        assertTrue(items.single().video)
        assertEquals("https://i1.hdslb.com/a.jpg", items.single().thumb)
    }

    @Test
    fun differentShapesOnSameBackground() {
        val a = IntArray(1024) { if (it % 32 in 6..9 && it / 32 in 5..20) 0 else 0xffffff }
        val b = IntArray(1024) { if (it % 32 in 19..22 && it / 32 in 5..20) 0 else 0xffffff }
        assertTrue(visualEvidence(a, b, 32) < 60)
        assertTrue(visualEvidence(a, IntArray(1024) { a[it] xor 0x020202 }, 32) >= 94)
        assertEquals(0, visualEvidence(IntArray(1024), IntArray(1024), 32))
    }

    @Test
    fun localMismatchOverridesHighPercentage() {
        val h = Hit(Engine.TRACE, "test", "https://example.com", "", percent = 98, local = 20)
        assertFalse(h.strong)
        assertFalse(h.copy(percent = 91, local = null).strong)
        assertTrue(h.copy(local = 90).strong)
        assertTrue(h.copy(exact = true).strong)
    }

    @Test
    fun ambiguousArchiveAndTagsAreSecondary() {
        val ranker = KeywordRanker("black cat")
        val venue = row("Live at the Black Cat").copy(providers = listOf("Internet Archive"))
        assertFalse(ranker.primary(venue))
        assertFalse(ranker.primary(row("portrait", tags = "black cat")))
        assertTrue(ranker.primary(venue.copy(title = "Black Cat")))
        assertTrue(ranker.primary(row("A black cat sleeping")))
    }
}
