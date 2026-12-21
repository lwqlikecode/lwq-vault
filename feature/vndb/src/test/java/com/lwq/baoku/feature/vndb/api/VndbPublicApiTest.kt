package com.lwq.baoku.feature.vndb.api

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import java.net.InetSocketAddress
import java.net.SocketTimeoutException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class VndbPublicApiTest {
    private data class RecordedRequest(
        val method: String,
        val path: String,
        val authorization: String?,
        val contentType: String?,
        val body: String,
    )

    private class CountingInputStream(private val delegate: InputStream) : InputStream() {
        var bytesRead = 0
            private set

        override fun read(): Int = delegate.read().also { if (it >= 0) bytesRead += 1 }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
            delegate.read(buffer, offset, length).also { if (it > 0) bytesRead += it }

        override fun close() = delegate.close()
    }

    private lateinit var server: HttpServer
    private lateinit var executor: ExecutorService
    private lateinit var base: String
    private val requests = CopyOnWriteArrayList<RecordedRequest>()
    private val redirectedHits = AtomicInteger()
    private val droppedPostHits = AtomicInteger()
    @Volatile
    private var responder: (RecordedRequest, HttpExchange) -> Unit = { _, exchange ->
        exchange.respond(200, "{}")
    }
    private val token = "demo-demo0-demo0-demo-demo0-demo0-demo"

    @Before
    fun startServer() {
        executor = Executors.newCachedThreadPool { runnable ->
            Thread(runnable, "vndb-public-api-test-http").apply { isDaemon = true }
        }
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.executor = executor
        server.createContext("/kana") { exchange ->
            val recorded = RecordedRequest(
                method = exchange.requestMethod,
                path = exchange.requestURI.path,
                authorization = exchange.requestHeaders.getFirst("Authorization"),
                contentType = exchange.requestHeaders.getFirst("Content-Type"),
                body = exchange.requestBody.use { it.readBytes().toString(Charsets.UTF_8) },
            )
            requests += recorded
            try {
                responder(recorded, exchange)
            } catch (_: IOException) {
                // 超时测试里客户端先放弃，服务端随后写失败是预期现象。
            } finally {
                runCatching { exchange.close() }
            }
        }
        server.createContext("/redirected") { exchange ->
            redirectedHits.incrementAndGet()
            runCatching { exchange.respond(200, "{}") }
            runCatching { exchange.close() }
        }
        server.start()
        base = "http://127.0.0.1:${server.address.port}/kana/"
    }

    @After
    fun stopServer() {
        server.stop(0)
        executor.shutdownNow()
    }

    private fun HttpExchange.respond(
        status: Int,
        body: String,
        headers: Map<String, String> = emptyMap(),
    ) {
        headers.forEach { (name, value) -> responseHeaders.add(name, value) }
        val bytes = body.toByteArray(Charsets.UTF_8)
        sendResponseHeaders(status, if (bytes.isEmpty()) -1L else bytes.size.toLong())
        if (bytes.isNotEmpty()) responseBody.use { it.write(bytes) }
    }

    private fun client(readTimeoutMs: Int = 2_000): VndbApiClient = VndbApiClient(
        VndbTransport(base, readTimeoutMs = readTimeoutMs),
        tokenProvider = { throw AssertionError("公开请求不得读取 tokenProvider") },
    )

    private suspend fun failureOf(block: suspend () -> Unit): VndbError {
        try {
            block()
        } catch (error: VndbError) {
            return error
        }
        throw AssertionError("预期抛出 VndbError")
    }

    @Test
    fun authInfoUsesGetAndTokenHeaderOnly() = runBlocking {
        responder = { _, exchange ->
            exchange.respond(
                200,
                """{"id":"u12345","username":"example_user","permissions":["listread"]}""",
            )
        }

        val info = client().authInfo(token)

        assertEquals("u12345", info.id)
        assertEquals("example_user", info.username)
        assertEquals(listOf("listread"), info.permissions)
        val request = requests.single()
        assertEquals("GET", request.method)
        assertEquals("/kana/authinfo", request.path)
        assertEquals("Token $token", request.authorization)
        assertEquals("", request.body)
        assertNull(request.contentType)
    }

    @Test
    fun searchPostsJsonWithoutAuthorizationAndWithoutCount() = runBlocking {
        responder = { _, exchange ->
            exchange.respond(200, """{"results":[{"id":"v17","title":"沙耶之歌"}],"more":false}""")
        }

        val result = client().searchVn("沙耶")

        assertEquals("沙耶之歌", result.single().title)
        val request = requests.single()
        assertEquals("POST", request.method)
        assertEquals("/kana/vn", request.path)
        assertNull(request.authorization)
        assertEquals("application/json", request.contentType)
        assertTrue(request.body.contains("\"search\""))
        assertFalse(JSONObject(request.body).has("count"))

        val boundaryBody = """{"results":[{"id":"v17","title":"边界"}]}"""
        val limit = boundaryBody.toByteArray(Charsets.UTF_8).size
        responder = { _, exchange -> exchange.respond(200, boundaryBody) }
        val limited = VndbTransport(base, maxJsonBytes = limit)
        assertEquals(
            boundaryBody,
            limited.execute(
                "POST",
                "/vn",
                body = VndbJson.searchRequest("边界"),
                expectedStatus = 200,
            ),
        )

        responder = { _, exchange -> exchange.respond(200, boundaryBody + " ") }
        assertEquals(
            VndbError.ParseFailure,
            failureOf {
                limited.execute(
                    "POST",
                    "/vn",
                    body = VndbJson.searchRequest("边界"),
                    expectedStatus = 200,
                )
            },
        )
    }

    @Test
    fun detailPostsIdFilterAndReturnsNullWhenMissing() = runBlocking {
        responder = { _, exchange ->
            exchange.respond(200, """{"results":[{"id":"v17","title":"沙耶之歌","tags":[]}]}""")
        }

        val detail = client().vnDetail("v17")!!

        assertEquals("v17", detail.id)
        val request = requests.single()
        assertEquals("POST", request.method)
        assertEquals("/kana/vn", request.path)
        assertNull(request.authorization)
        assertEquals("application/json", request.contentType)
        val body = JSONObject(request.body)
        val filters = body.getJSONArray("filters")
        assertEquals("id", filters.getString(0))
        assertEquals("=", filters.getString(1))
        assertEquals("v17", filters.getString(2))

        responder = { _, exchange -> exchange.respond(200, """{"results":[]}""") }
        assertNull(client().vnDetail("v404"))
    }

    @Test
    fun nonSuccessStatusesMapToExplicitErrors() = runBlocking {
        val expected = listOf(
            401 to VndbError.Unauthorized,
            403 to VndbError.Forbidden,
            429 to VndbError.RateLimited,
        )
        for ((status, expectedError) in expected) {
            responder = { _, exchange -> exchange.respond(status, "denied") }
            assertEquals(expectedError, failureOf { client().searchVn("x") })
        }

        responder = { _, exchange -> exchange.respond(500, "server exploded") }
        val failure = failureOf { client().searchVn("x") }
        assertTrue(failure is VndbError.HttpFailure)
        failure as VndbError.HttpFailure
        assertEquals(500, failure.status)
        assertTrue(failure.detail!!.contains("server exploded"))

        val unexpected = listOf(
            200 to 201,
            200 to 204,
            201 to 204,
            204 to 200,
        )
        for ((expectedStatus, actualStatus) in unexpected) {
            responder = { _, exchange ->
                exchange.respond(actualStatus, if (actualStatus == 204) "" else "unexpected")
            }
            val failure = failureOf {
                VndbTransport(base).execute("GET", "/authinfo", expectedStatus = expectedStatus)
            }
            assertTrue(failure is VndbError.HttpFailure)
            assertEquals(actualStatus, (failure as VndbError.HttpFailure).status)
        }

        VndbTransport("http://[::1]:8080/kana")
        assertThrows(IllegalArgumentException::class.java) {
            VndbTransport("http://example.invalid/kana")
        }
        Unit
    }

    @Test
    fun redirectsAreNotFollowedAndAuthorizationNeverLeavesTheApiHost() = runBlocking {
        responder = { _, exchange ->
            exchange.respond(
                302,
                "",
                mapOf("Location" to "http://127.0.0.1:${server.address.port}/redirected"),
            )
        }

        val failure = failureOf { client().authInfo(token) }

        assertTrue(failure is VndbError.HttpFailure)
        assertEquals(302, (failure as VndbError.HttpFailure).status)
        assertEquals(0, redirectedHits.get())
        assertEquals(1, requests.size)
        val request = requests.single()
        assertEquals("/kana/authinfo", request.path)
        assertEquals("Token $token", request.authorization)
    }

    @Test
    fun errorDetailRedactsEchoedTokenAndIsTruncated() = runBlocking {
        responder = { _, exchange -> exchange.respond(500, "echo $token " + "x".repeat(600)) }

        val failure = failureOf { client().authInfo(token) }

        assertTrue(failure is VndbError.HttpFailure)
        failure as VndbError.HttpFailure
        val detail = failure.detail!!
        assertFalse(detail.contains(token))
        assertTrue(detail.contains("[已脱敏]"))
        assertTrue(detail.length <= 300)
        assertFalse(failure.userMessage().contains(token))

        assertEquals(16 * 1024, VndbTransport.ERROR_BODY_LIMIT)
        val limit = VndbTransport.ERROR_BODY_LIMIT
        val exactStream = CountingInputStream(ByteArrayInputStream(ByteArray(limit) { 'a'.code.toByte() }))
        val exact = VndbTransport.readAtMost(exactStream, limit)
        assertEquals(limit, exact.size)
        assertEquals(limit, exactStream.bytesRead)

        val overStream = CountingInputStream(ByteArrayInputStream(ByteArray(limit + 1) { 'b'.code.toByte() }))
        val capped = VndbTransport.readAtMost(overStream, limit)
        assertEquals(limit, capped.size)
        assertEquals(limit, overStream.bytesRead)
    }

    @Test
    fun timeoutDroppedConnectionAndBadJsonAreClassified() = runBlocking {
        responder = { _, exchange ->
            droppedPostHits.incrementAndGet()
            exchange.close()
        }

        val dropped = failureOf { client().searchVn("drop") }

        assertEquals(1, droppedPostHits.get())
        assertTrue(dropped is VndbError.NetworkFailure)
        assertEquals(NetworkFailureKind.Connection, (dropped as VndbError.NetworkFailure).kind)

        responder = { _, exchange ->
            try {
                Thread.sleep(300)
                exchange.respond(200, "{}")
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }
        }

        val timeout = failureOf { client(readTimeoutMs = 80).searchVn("x") }

        assertTrue(timeout is VndbError.NetworkFailure)
        timeout as VndbError.NetworkFailure
        assertEquals(NetworkFailureKind.Timeout, timeout.kind)
        assertTrue(timeout.cause is SocketTimeoutException)

        responder = { _, exchange -> exchange.respond(200, "not json") }
        assertEquals(VndbError.ParseFailure, failureOf { client().searchVn("x") })
    }
}
