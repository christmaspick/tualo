package com.example.xvideodownloader

import java.io.File
import java.util.concurrent.CancellationException
import org.junit.Assert.*
import org.junit.Test

class PixivRoutesTest {
    private fun origin(page: Int) = "https://i.pximg.net/img-original/img/2020/07/16/00/00/17/82999138_p$page.png"

    @Test fun originalFormatAndPageOrder() {
        val pages = publicPages("82999138", null) {
            when (it) {
                "/82999138.jpg" -> PixivHead(301, location = "/82999138-1.jpg")
                "/82999138-1.jpg" -> PixivHead(200, origin(0))
                "/82999138-2.jpg" -> PixivHead(200, origin(1))
                "/82999138-3.jpg" -> PixivHead(404)
                else -> error(it)
            }
        }
        assertEquals(listOf(origin(0), origin(1)), pages)
        assertEquals(listOf(origin(0)), publicPages("82999138", 1) { PixivHead(200, origin(0)) })
    }

    @Test fun rejectsWrongOriginsAndPartialGalleries() {
        for (url in listOf(origin(1), origin(0).replace("pximg.net", "pximg.net.evil.org"),
            origin(0).replace("82999138", "1"), origin(0) + "?token=abc", origin(0).replace("original", "master"))) {
            assertTrue(runCatching { publicPages("82999138", null) { PixivHead(200, url) } }.isFailure)
        }
        assertTrue(runCatching { publicPages("82999138", 2) { PixivHead(200, origin(0)) } }.isFailure)
        assertTrue(runCatching { publicPages("82999138", null) { PixivHead(301, location = "https://evil.org") } }.isFailure)
    }

    @Test fun rankingAndExpiry() {
        var time = 0L
        val rank = PixivRanking { time }
        val hosts = listOf("a","b","c")
        rank.record("a", 125.0)
        assertEquals(listOf("b","a","c"), rank.ordered(hosts, samplePair = true))
        rank.record("b", 500.0)
        assertEquals(listOf("b","a","c"), rank.ordered(hosts))
        rank.record("a", -1.0)
        assertEquals(listOf("b","c","a"), rank.ordered(hosts))
        time += 301_000_000_000
        assertEquals(hosts, rank.ordered(hosts))
    }

    @Test fun retryNetworkButRespectCancellationAndFilters() {
        val calls = mutableListOf<String>()
        assertEquals("b", pixivTry(listOf("a","b","c")) {
            calls.add(it)
            if (it == "a") throw java.net.SocketTimeoutException()
            it
        })
        assertEquals(listOf("a", "b"), calls)
        for (failure in listOf(CancellationException(), InterruptedException(), ContentExcluded("blocked"))) {
            calls.clear()
            val result = runCatching { pixivTry<String>(listOf("a","b")) { calls.add(it); throw failure } }
            assertSame(failure, result.exceptionOrNull())
            assertEquals(listOf("a"), calls)
        }
    }

    @Test fun invalidPayloadTriggersNextChannel() {
        val file = File.createTempFile("pixiv", ".png")
        try {
            val host = pixivTry(listOf("a","b")) {
                if (it == "a") file.writeText("<html>Login</html>")
                else file.writeBytes(byteArrayOf(-119,80,78,71,13,10,26,10,0,0,0,13))
                verifyPixivImage(file)
                it
            }
            assertEquals("b",host)
        } finally { file.delete() }
    }

    @Test fun wrongPageResponseIsDiscardedBeforeSaving() {
        val server = com.sun.net.httpserver.HttpServer.create(java.net.InetSocketAddress("127.0.0.1", 0), 0)
        val dir = java.nio.file.Files.createTempDirectory("pixiv-switch").toFile()
        val target = File(dir, "result.png")
        val payload = byteArrayOf(-119,80,78,71,13,10,26,10,0,0,0,13)
        server.createContext("/") { exchange ->
            exchange.responseHeaders.add("X-Origin-Url", origin(if (exchange.requestURI.path == "/fast") 1 else 0))
            exchange.sendResponseHeaders(200, payload.size.toLong())
            exchange.responseBody.use { it.write(payload) }
        }
        server.start()
        try {
            val selected = pixivTry(listOf("fast", "backup")) {
                assertFalse(target.exists())
                val url = java.net.URL("http://127.0.0.1:${server.address.port}/$it")
                fetchFile(url, target, TransferControl(), origin(0)) {}
                verifyPixivImage(target)
                it
            }
            assertEquals("backup", selected)
            assertArrayEquals(payload, target.readBytes())
        } finally {
            server.stop(0)
            dir.deleteRecursively()
        }
    }
}
