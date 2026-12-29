package com.example.xvideodownloader

import org.junit.Assert.*
import org.junit.Test

class ErrorLogTest {
    @Test
    fun removesPrivateValuesBeforeStorage() {
        val message = """
            HTTP 403 https://host.test/user?api_key=abc
            Authorization: Bearer personal
            Cookie: sensitive
            api_key=private
            content://gallery/23
            /storage/emulated/0/private.jpg
        """.trimIndent()
        val json = appendEntry("[]", LogEntry(23, "搜图", message, "1.3.1"))
        for (value in listOf("host.test", "abc", "personal", "sensitive", "private", "gallery")) {
            assertFalse(json.contains(value))
        }
        assertTrue(readEntries(json).single().detail.contains("HTTP 403"))
    }

    @Test
    fun retainsNewestTwoHundred() {
        var json = "[]"
        for (i in 1L..205L) json = appendEntry(json, LogEntry(i, "下载", "连接失败", "1.3.1"))
        assertEquals((205L downTo 6L).toList(), readEntries(json).map { it.time })
    }

    @Test
    fun recoversFromInvalidData() {
        assertTrue(readEntries("bad json").isEmpty())
        val row = LogEntry(12, "链接检查", "缺少链接", "1.3.1")
        assertEquals(row, readEntries(appendEntry("broken", row)).single())
    }

    @Test
    fun keepsUsefulTailOfLongMessages() {
        val detail = sanitizeLog("WARN ".repeat(300) + "网络超时")
        assertTrue(detail.endsWith("网络超时"))
        assertTrue(detail.length <= 600)
        assertTrue(sanitizeLog("  ").isNotBlank())
    }
}
