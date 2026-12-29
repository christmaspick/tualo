package com.example.xvideodownloader

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class AccountMediaTest {
    private val link = XLink("123", null, "")
    private val response =
        JSONObject(
            """{
      "data":{"id":"123","possibly_sensitive":true,"attachments":{"media_keys":["a","b"]}},
      "includes":{"media":[
       {"media_key":"b","type":"video","variants":[{"url":"https://video.twimg.com/vid/640x360/a.mp4","bit_rate":123}]},
       {"media_key":"a","type":"photo","url":"https://pbs.twimg.com/media/a.jpg"}
      ]}}"""
        )

    @Test
    fun labels() {
        checkLabel(true, true)
        checkLabel(false, false)
        assertThrows(IllegalStateException::class.java) { xApiPost(link, response, false) }
    }

    @Test
    fun orderedMedia() {
        val post = xApiPost(link, response, true)!!
        assertFalse(post.items.first().video)
        assertEquals(123L, post.items.last().choose("自动").rate)
        assertEquals(
            2,
            xApiPost(link.copy(index = 2, kind = "video"), response, true)!!.items.single().index,
        )
    }

    @Test
    fun missingMedia() {
        assertNull(xApiPost(link.copy(id = "1"), response, true))
        response.getJSONObject("includes").getJSONArray("media").remove(0)
        assertNull(xApiPost(link, response, true))
    }

    @Test
    fun sessionScope() {
        assertTrue(pixivPage("https://accounts.pixiv.net/login"))
        for (suffix in listOf("", "/pages", "/ugoira_meta")) assertTrue(
            pixivApi("https://www.pixiv.net/ajax/illust/1$suffix")
        )
        for (host in
            listOf(
                "www.pixiv.net.evil.org",
                "www.pixiv.net@evil.org",
                "i.pximg.net",
                "accounts.pixiv.net",
                "www.pixiv.net:444",
            )) assertFalse(pixivApi("https://$host/ajax/illust/1"))
        assertFalse(pixivApi("http://www.pixiv.net/ajax/illust/1"))
        assertFalse(pixivApi("https://www.pixiv.net/ajax/illust/1/../2"))
    }
}
