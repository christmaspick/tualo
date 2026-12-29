package com.example.xvideodownloader

import org.junit.Assert.*
import org.junit.Test

class MoreEnginesTest {
    @Test
    fun explicitOptIn() {
        for (source in MediaIndex.entries) {
            val key = source.credential
            if (key != null) {
                assertTrue(key in credentialLinks)
                assertFalse(source.enabled(mapOf(key to "token")))
                assertFalse(source.enabled(mapOf(source.setting to "1")))
                assertTrue(source.enabled(mapOf(source.setting to "1", key to "token")))
                assertThrows(IllegalArgumentException::class.java) { source.request("cat", "") }
            } else assertEquals(source != MediaIndex.DAN, source.enabled(emptyMap()))
            assertFalse(source.enabled(mapOf(source.setting to "0")))
        }
        assertTrue(Engine.entries.mapNotNull { it.credential }.all { it in credentialLinks })
    }

    @Test
    fun tokenHeaders() {
        val req = MediaIndex.X_VIDEO.request("猫", "secret")
        assertEquals("Bearer secret", req.headers["Authorization"])
        assertFalse("secret" in req.url)
        assertEquals(
            "token",
            MediaIndex.BRAVE.request("cat", "token").headers["X-Subscription-Token"],
        )
        assertThrows(IllegalArgumentException::class.java) {
            MediaIndex.VIMEO_VIDEO.request("cat", "bad\nheader")
        }
    }

    @Test
    fun vision() {
        val hits =
            parseResults(
                Engine.VISION,
                """{"responses":[{"webDetection":{"pagesWithMatchingImages":[{"url":"https://example.org/a","pageTitle":"<b>A</b>","fullMatchingImages":[{"url":"https://example.org/img"}]},{"url":"https://example.org/b"},{"url":"javascript:bad"}]}}]}""",
            )
        assertEquals(2, hits.size)
        assertEquals("A", hits.first().title)
        assertTrue(hits.first().exact)
        assertFalse(hits.last().exact)
        assertThrows(IllegalStateException::class.java) {
            parseResults(Engine.VISION, """{"responses":[{"error":{"code":403}}]}""")
        }
    }

    @Test
    fun providers() {
        for ((source, json) in
            mapOf(
                MediaIndex.PIXIV to
                    """{"images_results":[{"title":"cat","link":"https://www.pixiv.net/artworks/23"},{"title":"cat","link":"https://evilpixiv.net/artworks/23"}]}""",
                MediaIndex.FLICKR_API to
                    """{"stat":"ok","photos":{"photo":[{"title":"cat","owner":"123@N01","id":"42"}]}}""",
                MediaIndex.YANDEX to
                    """{"images_results":[{"title":"cat","link":"https://example.org"}]}""",
                MediaIndex.BRAVE_VIDEO to
                    """{"results":[{"title":"cat","url":"https://example.org"}]}""",
                MediaIndex.GIPHY to """{"data":[{"title":"cat","url":"https://giphy.com/a"}]}""",
                MediaIndex.VIMEO_VIDEO to
                    """{"data":[{"name":"cat","link":"https://vimeo.com/123"}]}""",
                MediaIndex.PEXELS_API to
                    """{"photos":[{"alt":"cat","url":"https://pexels.com/a"}]}""",
                MediaIndex.PIXABAY_VIDEO to
                    """{"hits":[{"tags":"cat","pageURL":"https://pixabay.com/a"}]}""",
                MediaIndex.YOUTUBE_VIDEO to
                    """{"items":[{"id":{"videoId":"abc_DEF-123"},"snippet":{"title":"cat"}}]}""",
                MediaIndex.X to
                    """{"data":[{"text":"cat","id":"128","attachments":{"media_keys":["a"]}}],"includes":{"media":[{"type":"photo","media_key":"a","url":"https://pbs.twimg.com/test"}]}}""",
                MediaIndex.DAN to
                    """[{"rating":"g","id":1,"tag_string_character":"cat"},{"rating":"s","id":2},{"rating":"g","id":3,"is_deleted":true}]""",
                MediaIndex.SO to
                    """{"list":[{"title":"<em>cat</em>","link":"http://example.org"}]}""",
            )) {
            val row = source.parse(json).single()
            assertEquals(source.name, "cat", row.title)
            assertEquals(source.video, row.video)
        }
    }

    @Test
    fun resultCap() {
        val rows =
            (1..36).map {
                MediaResult("cat $it", "https://example.org/$it", "", false, listOf("360"))
            }
        assertEquals(24, KeywordRanker("cat").rank(mapOf(MediaIndex.SO to rows)).size)
    }
}
