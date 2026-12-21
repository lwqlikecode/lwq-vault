package com.lwq.baoku.feature.vndb.api

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.io.IOException
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class CoverLoaderTest {
    private lateinit var server: HttpServer
    private lateinit var base: String
    private val authorizationHeaders = CopyOnWriteArrayList<String?>()
    private val coverRequests = AtomicInteger()
    private val targetHits = AtomicInteger()

    @Volatile
    private var responder: (HttpExchange) -> Unit = { exchange ->
        exchange.reply(200, "jpg-bytes".toByteArray(Charsets.UTF_8))
    }

    @Before
    fun startServer() {
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/cover") { exchange ->
            coverRequests.incrementAndGet()
            authorizationHeaders += exchange.requestHeaders.getFirst("Authorization")
            try {
                responder(exchange)
            } catch (_: IOException) {
                // The client closes early when rejecting an oversized response.
            } finally {
                runCatching { exchange.close() }
            }
        }
        server.createContext("/target") { exchange ->
            targetHits.incrementAndGet()
            runCatching { exchange.reply(200, "redirected".toByteArray(Charsets.UTF_8)) }
            runCatching { exchange.close() }
        }
        server.start()
        base = "http://127.0.0.1:${server.address.port}"
    }

    @After
    fun stopServer() {
        server.stop(0)
    }

    private fun HttpExchange.reply(
        status: Int,
        bytes: ByteArray,
        headers: Map<String, String> = emptyMap(),
    ) {
        headers.forEach { (key, value) -> responseHeaders.add(key, value) }
        sendResponseHeaders(status, if (bytes.isEmpty()) -1L else bytes.size.toLong())
        if (bytes.isNotEmpty()) responseBody.use { it.write(bytes) }
    }

    @Test
    fun loopbackHttpLoadsBytesWithoutAuthorization() {
        val bytes = CoverLoader(allowLoopbackHttp = true).load("$base/cover/1.jpg")

        assertArrayEquals("jpg-bytes".toByteArray(Charsets.UTF_8), bytes)
        assertEquals(listOf<String?>(null), authorizationHeaders.toList())
        assertEquals(1, coverRequests.get())
    }

    @Test
    fun productionPolicyRejectsPlainHttpAndNonLoopbackHosts() {
        val loader = CoverLoader()

        assertNull(loader.load("$base/cover/1.jpg"))
        assertNull(loader.load("http://example.invalid/cover.jpg"))
        assertEquals(0, coverRequests.get())
        assertTrue(authorizationHeaders.isEmpty())
        assertTrue(loader.isAllowed("https://t.vndb.org/c/1.jpg"))
        assertFalse(loader.isAllowed("http://t.vndb.org/c/1.jpg"))
    }

    @Test
    fun redirectIsFailureAndTargetReceivesNothing() {
        responder = { exchange ->
            exchange.reply(302, ByteArray(0), mapOf("Location" to "/target"))
        }

        assertNull(CoverLoader(allowLoopbackHttp = true).load("$base/cover/1.jpg"))
        assertEquals(0, targetHits.get())
        assertEquals(1, coverRequests.get())
        assertEquals(1, authorizationHeaders.size)
    }

    @Test
    fun oversizedBytesAreRejectedWithoutThrowing() {
        responder = { exchange -> exchange.reply(200, ByteArray(17) { 1 }) }

        assertNull(CoverLoader(allowLoopbackHttp = true, maxBytes = 16).load("$base/cover/1.jpg"))
        assertEquals(1, coverRequests.get())
    }

    @Test
    fun memoryCacheEvictsLeastRecentlyUsedAndHonoursLimit() {
        val cache = CoverMemoryCache(maxBytes = 10)
        cache.put("a", ByteArray(4) { 1 })
        cache.put("b", ByteArray(6) { 2 })
        assertArrayEquals(ByteArray(4) { 1 }, cache.get("a"))

        cache.put("c", ByteArray(6) { 3 })

        assertNull(cache.get("b"))
        assertArrayEquals(ByteArray(4) { 1 }, cache.get("a"))
        assertArrayEquals(ByteArray(6) { 3 }, cache.get("c"))
        assertEquals(10, cache.sizeBytes())
        cache.put("too-large", ByteArray(11))
        assertNull(cache.get("too-large"))
        assertEquals(10, cache.sizeBytes())
        cache.clear()
        assertEquals(0, cache.sizeBytes())
    }
}
