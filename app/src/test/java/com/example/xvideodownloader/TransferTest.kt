package com.example.xvideodownloader

import com.sun.net.httpserver.HttpServer
import java.io.File
import java.net.InetSocketAddress
import java.net.URL
import java.nio.file.Files
import java.util.concurrent.*
import kotlin.concurrent.thread
import org.junit.Assert.*
import org.junit.Test

class TransferTest {
    @Test
    fun accessMessages() {
        assertTrue(downloadError("HTTP Error 403: Forbidden").contains("权限"))
        assertTrue(downloadError("HTTP Error 429").contains("间隔"))
        assertTrue(downloadError("This video is not available in your country").contains("地区"))
    }

    @Test
    fun pageNumbers() {
        assertEquals("Pixiv_15_p01.jpg", pageName("15", 0, 12, "jpg"))
        assertEquals("Pixiv_15_p12.png", pageName("15", 11, 12, "png"))
        assertEquals("Pixiv_15.webp", pageName("15", 0, 1, "webp"))
        assertThrows(IllegalArgumentException::class.java) { pageName("15", 12, 12, "jpg") }
    }

    @Test
    fun separateQualityCaches() {
        assertNotEquals(transferKey("a", "720P"), transferKey("a", "1080P"))
        assertEquals(transferKey("a", "720P"), transferKey("a", "720P"))
    }

    @Test
    fun pauseAbortsThenRestarts() {
        val control = TransferControl()
        val started = CountDownLatch(1)
        val stopped = CountDownLatch(1)
        val result = CompletableFuture<Int>()
        var calls = 0
        val t =
            thread(isDaemon = true) {
                result.complete(
                    control.interruptible({ stopped.countDown() }) {
                        calls++
                        if (calls == 1) {
                            started.countDown()
                            stopped.await()
                            error("interrupted")
                        }
                        calls
                    }
                )
            }
        assertTrue(started.await(3, TimeUnit.SECONDS))
        control.toggle()
        assertTrue(stopped.await(3, TimeUnit.SECONDS))
        assertFalse(result.isDone)
        control.toggle()
        assertEquals(2, result.get(3, TimeUnit.SECONDS))
        t.join(3000)
    }

    @Test
    fun cancelWhilePaused() {
        val control = TransferControl()
        control.toggle()
        control.cancel()
        assertThrows(CancellationException::class.java) { control.checkPoint() }
    }

    @Test fun resumePartial() = simulate("range")

    @Test fun serverIgnoresRange() = simulate("ignore")

    @Test fun resourceChanged() = simulate("changed")

    @Test fun invalidRange() = simulate("invalid")

    @Test fun noValidator() = simulate("untagged")

    private fun simulate(mode: String) {
        val dir = Files.createTempDirectory("network").toFile()
        val target = File(dir, "page.jpg")
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val requests = CopyOnWriteArrayList<String>()
        val data = ByteArray(16384) { (it % 239).toByte() }
        val old =
            if (mode == "changed" || mode == "ignore") ByteArray(4096) { 42 } else data.copyOf(4096)
        server.createContext("/file") { e ->
            val range = e.requestHeaders.getFirst("Range")
            requests += (range ?: "full") + "|" + e.requestHeaders.getFirst("If-Range")
            val first = requests.size == 1
            if (mode != "untagged")
                e.responseHeaders.add(
                    "ETag",
                    if (!first && mode == "changed") "\"v2\"" else "\"v1\"",
                )
            val partial = range != null && mode != "ignore"
            if (partial)
                e.responseHeaders.add(
                    "Content-Range",
                    "bytes ${if(mode=="invalid") 4000 else 4096}-16383/16384",
                )
            e.sendResponseHeaders(if (partial) 206 else 200, if (partial) 12288L else 16384L)
            try {
                e.responseBody.write(
                    if (first) old else if (partial) data.copyOfRange(4096, 16384) else data
                )
            } finally {
                e.close()
            }
        }
        server.start()
        try {
            val url = URL("http://127.0.0.1:${server.address.port}/file")
            assertTrue(runCatching { fetchFile(url, target, TransferControl()) {} }.isFailure)
            assertFalse(target.exists())
            assertEquals(4096L, File(target.path + ".part").length())
            fetchFile(url, target, TransferControl()) {}
            assertEquals(if (mode == "untagged") "full|null" else "bytes=4096-|\"v1\"", requests[1])
            assertArrayEquals(data, target.readBytes())
            assertFalse(File(target.path + ".part").exists())
        } finally {
            server.stop(0)
            dir.deleteRecursively()
        }
    }
}
