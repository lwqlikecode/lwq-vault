package com.lwq.baoku.feature.vndb.api

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.io.IOException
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

    private lateinit var server: HttpServer
    private lateinit var executor: ExecutorService
    private lateinit var base: String
    private val requests = CopyOnWriteArrayList<RecordedRequest>()
    private val redirectedHits = AtomicInteger()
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
    }

    @Test
    fun timeoutAndBadJsonAreClassified() = runBlocking {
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
