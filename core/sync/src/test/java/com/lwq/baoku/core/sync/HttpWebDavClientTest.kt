package com.lwq.baoku.core.sync

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.io.IOException
import java.net.InetSocketAddress
import java.net.SocketTimeoutException
import java.util.Base64
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test

/**
 * The transport, against a real local HTTP server.
 *
 * What is asserted here is the part the engine relies on and cannot test with a fake client: the
 * conditional headers that turn a concurrent sync into a 412 instead of an overwrite, the mapping
 * of 404 and of unexpected statuses, the UTF-8 body, and the two promises about failure text - a
 * user can read it, and it never carries the credential, not even when the server echoes it back.
 *
 * Plain JUnit on purpose - `HttpURLConnection` and `com.sun.net.httpserver` are JDK classes, so
 * this file needs no Android runtime. The URL is `http://` here even though the app only accepts
 * `https://`: validation lives in [WebDavConfig.validated], which the engine calls, and this
 * client deliberately uses the URL as given.
 */
class HttpWebDavClientTest {

    private lateinit var server: HttpServer
    private lateinit var url: String
    private val requests = mutableListOf<RecordedRequest>()

    /** Replaced per test; the default is a 200 with an empty body. */
    private var responder: (RecordedRequest, HttpExchange) -> Unit = { _, exchange -> exchange.respond(200) }

    @Before
    fun startServer() {
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/vault/tasks.json") { exchange ->
            val recorded = RecordedRequest(
                method = exchange.requestMethod,
                authorization = exchange.requestHeaders.getFirst("Authorization"),
                ifMatch = exchange.requestHeaders.getFirst("If-Match"),
                ifNoneMatch = exchange.requestHeaders.getFirst("If-None-Match"),
                contentType = exchange.requestHeaders.getFirst("Content-Type"),
                body = exchange.requestBody.use { it.readBytes().toString(Charsets.UTF_8) },
            )
            requests += recorded
            try {
                responder(recorded, exchange)
            } catch (error: IOException) {
                // A test that makes the client give up first leaves nobody to answer.
            } finally {
                runCatching { exchange.close() }
            }
        }
        server.start()
        url = "http://127.0.0.1:${server.address.port}/vault/tasks.json"
    }

    @After
    fun stopServer() {
        server.stop(0)
    }

    @Test
    fun a200ReadReturnsTheBodyAndTheEtag() {
        responder = { _, exchange -> exchange.respond(200, body = "{\"tasks\":[]}", etag = "\"v1\"") }

        val file = runBlocking { client().get(config()) }

        assertEquals("{\"tasks\":[]}", file!!.body)
        assertEquals("\"v1\"", file.etag)
        assertEquals("GET", requests.single().method)
    }

    @Test
    fun aMissingFileIsReportedAsNullRatherThanAnEmptyBody() {
        responder = { _, exchange -> exchange.respond(404, body = "not found") }

        assertNull(runBlocking { client().get(config()) })
    }

    @Test
    fun aReadSendsBasicCredentials() {
        runBlocking { client().get(config()) }

        assertEquals(basicHeader(), requests.single().authorization)
    }

    @Test
    fun aRejectedReadCarriesTheStatusAndTheServerText() {
        responder = { _, exchange -> exchange.respond(401, body = "denied") }

        val failure = httpFailure(401) { runBlocking { client().get(config()) } }

        assertEquals(WebDavRequest.Get, failure.request)
        assertTrue(failure.message!!.contains("401"))
        assertTrue(failure.message!!.contains("denied"))
        assertFalse(failure.message!!.contains("vault-secret"))
    }

    @Test
    fun anErrorBodyThatEchoesThePasswordIsRedactedBeforeItIsShown() {
        responder = { request, exchange ->
            // A misconfigured server that dumps the request back is exactly the leak this guards.
            exchange.respond(400, body = "bad request: user=vault-user password=vault-secret")
        }

        val failure = httpFailure(400) { runBlocking { client().get(config()) } }

        assertFalse(failure.message!!.contains("vault-secret"))
        assertTrue(failure.message!!.contains(HttpWebDavClient.REDACTED))
    }

    @Test
    fun anErrorBodyThatEchoesTheAuthorizationHeaderIsRedacted() {
        responder = { _, exchange ->
            val header = basicHeader()
            exchange.respond(403, body = "forbidden ($header)")
        }

        val failure = httpFailure(403) { runBlocking { client().get(config()) } }

        val encoded = Base64.getEncoder()
            .encodeToString("vault-user:vault-secret".toByteArray(Charsets.UTF_8))
        assertFalse(failure.message!!.contains(encoded))
        assertTrue(failure.message!!.contains(HttpWebDavClient.REDACTED))
    }

    @Test
    fun anErrorBodyThatEchoesTheRawCredentialPairIsRedacted() {
        responder = { _, exchange ->
            exchange.respond(401, body = "auth failed for vault-user:vault-secret")
        }

        val failure = httpFailure(401) { runBlocking { client().get(config()) } }

        assertFalse(failure.message!!.contains("vault-secret"))
        assertFalse(failure.message!!.contains("vault-user:vault-secret"))
        assertTrue(failure.message!!.contains(HttpWebDavClient.REDACTED))
    }

    @Test
    fun aWriteRejectionThatEchoesThePasswordIsRedactedAsWell() {
        // The redaction has to hold on both directions: a WebDAV proxy that dumps the PUT it
        // refused is as likely as one that dumps the GET.
        responder = { _, exchange ->
            exchange.respond(500, body = "PUT rejected: user=vault-user password=vault-secret")
        }

        val failure = httpFailure(500) {
            runBlocking { client().put(config(), body = "{}", previous = null) }
        }

        assertTrue(failure.message!!.startsWith("上传远端同步文件失败"))
        assertFalse(failure.message!!.contains("vault-secret"))
        assertTrue(failure.message!!.contains(HttpWebDavClient.REDACTED))
    }

    @Test
    fun aVeryLongServerTextIsTruncatedAndStillRedacted() {
        // The server is allowed to contribute a diagnostic, but not an unbounded one, and the
        // password at its head must not survive the truncation either.
        responder = { _, exchange ->
            exchange.respond(400, body = "password=vault-secret " + "detail ".repeat(1_000))
        }

        val failure = httpFailure(400) { runBlocking { client().get(config()) } }
        val message = failure.message!!

        assertFalse(message.contains("vault-secret"))
        assertTrue(message.contains(HttpWebDavClient.REDACTED))
        assertTrue(
            "the server text must be capped, was ${message.length} chars",
            message.length < 600,
        )
    }

    @Test
    fun anUnreachableHostBecomesAReadableChineseFailure() {
        // `.invalid` is reserved by RFC 2606 precisely so that it never resolves.
        val error = failureOf {
            runBlocking { client().get(config().copy(url = "http://dav.invalid/vault/tasks.json")) }
        }

        assertTrue(error is IOException)
        assertFalse("a transport failure is not a status the server returned", error is WebDavHttpException)
        assertTrue(
            "message should name the action in Chinese, was: ${error.message}",
            error.message!!.startsWith("读取远端同步文件失败"),
        )
        assertFalse(
            "the platform's English text must never be the user-facing message, was: ${error.message}",
            error.message!!.contains("Temporary failure in name resolution"),
        )
    }

    @Test
    fun aRedirectIsReportedInsteadOfFollowed() {
        // Following it would hand the Authorization header to whatever host Location names.
        responder = { _, exchange ->
            exchange.responseHeaders.add("Location", "http://127.0.0.1/elsewhere")
            exchange.respond(302)
        }

        val failure = httpFailure(302) { runBlocking { client().get(config()) } }

        assertEquals(1, requests.size)
        assertEquals(WebDavRequest.Get, failure.request)
    }

    @Test
    fun aDeclaredOversizedResponseIsRefusedBeforeItIsBuffered() {
        responder = { _, exchange -> exchange.respond(200, body = "x".repeat(500)) }

        val error = failureOf { runBlocking { client(maxResponseBytes = 64).get(config()) } }

        assertTrue(error is IllegalStateException)
        assertTrue(error.message!!.contains("上限"))
    }

    @Test
    fun aChunkedOversizedResponseIsRefusedWhileReading() {
        responder = { _, exchange ->
            val bytes = "y".repeat(500).toByteArray(Charsets.UTF_8)
            // 0 = chunked, i.e. no Content-Length the client could check up front.
            exchange.sendResponseHeaders(200, 0)
            exchange.responseBody.use { it.write(bytes) }
        }

        val error = failureOf { runBlocking { client(maxResponseBytes = 64).get(config()) } }

        assertTrue(error is IllegalStateException)
        assertTrue(error.message!!.contains("上限"))
    }

    @Test
    fun aSlowServerBecomesAReadableChineseFailureThatKeepsTheCause() {
        responder = { _, exchange ->
            Thread.sleep(2_000)
            exchange.respond(200)
        }

        val error = failureOf { runBlocking { client(readTimeoutMillis = 200).get(config()) } }

        // Not a raw SocketTimeoutException: the page would have nothing to say about one.
        assertFalse(error is WebDavHttpException)
        assertTrue(error is IOException)
        assertTrue(
            "message should name the action in Chinese, was: ${error.message}",
            error.message!!.startsWith("读取远端同步文件失败"),
        )
        assertTrue(error.message!!.contains("连接超时"))
        // Coroutine stack-trace recovery may put a copy of the translated IOException first.
        val causes = generateSequence(error.cause) { it.cause }.take(8).toList()
        assertTrue(
            "timeout should remain in the cause chain, was: $causes",
            causes.any { it is SocketTimeoutException },
        )
    }

    @Test
    fun aWriteAfterAReadIsGuardedByIfMatch() {
        responder = { _, exchange -> exchange.respond(200, body = "{}", etag = "\"v7\"") }

        runBlocking {
            client().put(config(), body = "{\"tasks\":[]}", previous = RemoteFile(body = "{}", etag = "\"v7\""))
        }

        val put = requests.single()
        assertEquals("PUT", put.method)
        assertEquals("\"v7\"", put.ifMatch)
        assertNull(put.ifNoneMatch)
    }

    @Test
    fun creatingAFileSendsIfNoneMatchStar() {
        responder = { _, exchange -> exchange.respond(201) }

        runBlocking { client().put(config(), body = "{}", previous = null) }

        val put = requests.single()
        assertEquals("*", put.ifNoneMatch)
        assertNull(put.ifMatch)
    }

    @Test
    fun anExistingFileWithoutAnEtagIsWrittenWithoutAPrecondition() {
        // A server that sends no ETag offers no validator; guessing one would turn every sync on
        // such a server into a 412.
        responder = { _, exchange -> exchange.respond(200) }

        runBlocking { client().put(config(), body = "{}", previous = RemoteFile(body = "{}", etag = null)) }

        val put = requests.single()
        assertNull(put.ifMatch)
        assertNull(put.ifNoneMatch)
    }

    @Test
    fun everySuccessStatusIsAcceptedAndTheNewEtagIsReturned() {
        for (status in listOf(200, 201, 204)) {
            requests.clear()
            responder = { _, exchange -> exchange.respond(status, etag = "\"next\"") }

            val etag = runBlocking {
                client().put(config(), body = "{}", previous = RemoteFile(body = "{}", etag = "\"prev\""))
            }

            assertEquals("\"next\"", etag)
        }
    }

    @Test
    fun theUploadedBodyIsUtf8Json() {
        responder = { _, exchange -> exchange.respond(200) }
        val body = "{\"title\":\"买牛奶\"}"

        runBlocking { client().put(config(), body = body, previous = null) }

        val put = requests.single()
        assertEquals(body, put.body)
        assertTrue(put.contentType!!.startsWith("application/json"))
    }

    @Test
    fun aLostUpdateIsReportedAsAConflictAndNotRewrapped() {
        responder = { _, exchange -> exchange.respond(412, body = "precondition failed") }

        val error = failureOf {
            runBlocking { client().put(config(), body = "{}", previous = RemoteFile("{}", "\"v1\"")) }
        }

        assertTrue(error is WebDavConflictException)
        assertEquals("远端同步文件已被其他设备修改，请重新同步", error.message)
        // Not retried silently: the merge behind this body was computed against a file that moved.
        assertEquals(1, requests.size)
    }

    @Test
    fun aServerSideStateConflictIsReportedAsAConflict() {
        responder = { _, exchange -> exchange.respond(409) }

        val error = failureOf { runBlocking { client().put(config(), body = "{}", previous = null) } }

        assertTrue(error is WebDavConflictException)
    }

    @Test
    fun anUnexpectedWriteStatusKeepsTheStatusAndTheServerText() {
        responder = { _, exchange -> exchange.respond(507, body = "insufficient storage") }

        val failure = httpFailure(507) {
            runBlocking { client().put(config(), body = "{}", previous = null) }
        }

        assertEquals(WebDavRequest.Put, failure.request)
        assertTrue(failure.message!!.contains("insufficient storage"))
    }

    @Test
    fun aWriteToARefusingServerAlsoStaysReadable() {
        responder = { _, exchange -> exchange.respond(401, body = "no") }

        val failure = httpFailure(401) {
            runBlocking { client().put(config(), body = "{}", previous = null) }
        }

        assertEquals(WebDavRequest.Put, failure.request)
        assertTrue(failure.message!!.startsWith("上传远端同步文件"))
    }

    @Test
    fun anAddressThatIsNotHttpIsRejectedWithoutALeakingCredentials() {
        val error = failureOf {
            runBlocking { client().get(config().copy(url = "ftp://dav.example.com/tasks.json")) }
        }

        assertTrue(error is IllegalArgumentException)
        assertFalse(error.message!!.contains("vault-secret"))
        assertTrue(requests.isEmpty())
    }

    private fun basicHeader(): String =
        "Basic " + Base64.getEncoder().encodeToString("vault-user:vault-secret".toByteArray(Charsets.UTF_8))

    private fun config(password: String = "vault-secret") = WebDavConfig(
        url = url,
        username = "vault-user",
        password = password,
    )

    private fun client(
        maxResponseBytes: Int = HttpWebDavClient.DEFAULT_MAX_RESPONSE_BYTES,
        readTimeoutMillis: Int = 5_000,
    ) = HttpWebDavClient(
        connectTimeoutMillis = 5_000,
        readTimeoutMillis = readTimeoutMillis,
        maxResponseBytes = maxResponseBytes,
    )

    private fun HttpExchange.respond(status: Int, body: String = "", etag: String? = null) {
        val bytes = body.toByteArray(Charsets.UTF_8)
        if (etag != null) responseHeaders.add("ETag", etag)
        sendResponseHeaders(status, if (bytes.isEmpty()) -1L else bytes.size.toLong())
        if (bytes.isNotEmpty()) responseBody.use { it.write(bytes) }
    }

    private fun httpFailure(status: Int, block: () -> Unit): WebDavHttpException {
        val error = failureOf(block)
        assertTrue("expected WebDavHttpException but got $error", error is WebDavHttpException)
        val typed = error as WebDavHttpException
        assertEquals(status, typed.statusCode)
        return typed
    }

    private fun failureOf(block: () -> Unit): Exception {
        try {
            block()
        } catch (error: Exception) {
            return error
        }
        fail("expected the call to fail")
        throw AssertionError("unreachable")
    }

    private data class RecordedRequest(
        val method: String,
        val authorization: String?,
        val ifMatch: String?,
        val ifNoneMatch: String?,
        val contentType: String?,
        val body: String,
    )
}
