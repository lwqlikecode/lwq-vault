package com.lwq.baoku.feature.vndb.api

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.net.InetSocketAddress
import java.net.HttpURLConnection
import java.net.ProtocolException
import java.net.Proxy
import java.net.URL
import java.net.URLConnection
import java.net.URLStreamHandler
import java.net.URLStreamHandlerFactory
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.BeforeClass
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class VndbPersonalApiTest {
    private data class RecordedRequest(
        val method: String,
        val path: String,
        val query: String?,
        val authorization: String?,
        val contentType: String?,
        val body: String,
    )

    private lateinit var server: HttpServer
    private lateinit var executor: ExecutorService
    private lateinit var base: String
    private val requests = CopyOnWriteArrayList<RecordedRequest>()
    @Volatile
    private var responder: (RecordedRequest, HttpExchange) -> Unit = { _, exchange ->
        exchange.respond(200, "{}")
    }
    private val token = "demo-demo0-demo0-demo-demo0-demo0-demo"
    private val user = "u12345"

    companion object {
        @JvmStatic
        @BeforeClass
        fun installJdkPatchBridge() {
            JdkPatchHttpBridge.install()
        }
    }

    // ulist 条目与 Task1 的真实形状一致：vn 子对象没有 id，解析时复用顶层条目 id。
    private val oneEntry =
        """{"results":[{"id":"v17","vote":85,"labels":[{"id":2,"label":"Finished"}],"added":1700000000,"lastmod":1700000001,"voted":1700000002,"vn":{"title":"沙耶之歌","alttitle":"Saya no Uta","released":"2003-12-26","rating":8.5,"votecount":1234,"image":{"url":"https://t.vndb.org/cv/17.jpg","sexual":0.3,"violence":0.5}}}],"more":false}"""

    @Before
    fun startServer() {
        executor = Executors.newCachedThreadPool { runnable ->
            Thread(runnable, "vndb-personal-api-test-http").apply { isDaemon = true }
        }
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.executor = executor
        server.createContext("/kana") { exchange ->
            val recorded = RecordedRequest(
                method = exchange.requestMethod,
                path = exchange.requestURI.path,
                query = exchange.requestURI.rawQuery,
                authorization = exchange.requestHeaders.getFirst("Authorization"),
                contentType = exchange.requestHeaders.getFirst("Content-Type"),
                body = exchange.requestBody.use { it.readBytes().toString(Charsets.UTF_8) },
            )
            requests += recorded
            try {
                responder(recorded, exchange)
            } catch (_: IOException) {
                // 客户端提前断开时服务端写入失败无需让测试线程报错。
            } finally {
                runCatching { exchange.close() }
            }
        }
        server.start()
        base = "http://127.0.0.1:${server.address.port}/kana"
        System.setProperty(PATCH_BRIDGE_PORT_PROPERTY, server.address.port.toString())
    }

    @After
    fun stopServer() {
        System.clearProperty(PATCH_BRIDGE_PORT_PROPERTY)
        server.stop(0)
        executor.shutdownNow()
    }

    private fun HttpExchange.respond(status: Int, body: String) {
        val bytes = body.toByteArray(Charsets.UTF_8)
        sendResponseHeaders(status, if (bytes.isEmpty()) -1L else bytes.size.toLong())
        if (bytes.isNotEmpty()) responseBody.use { it.write(bytes) }
    }

    private fun client(tokenProvider: () -> String? = { token }): VndbApiClient =
        VndbApiClient(VndbTransport(base, readTimeoutMs = 2_000), tokenProvider)

    private fun RecordedRequest.json(): JSONObject = JSONObject(body)

    private suspend fun failureOf(block: suspend () -> Unit): VndbError {
        try {
            block()
        } catch (error: VndbError) {
            return error
        }
        throw AssertionError("预期抛出 VndbError")
    }

    @Test
    fun ulistPagesCarryExplicitUserAndNoCountForEveryPage() = runBlocking {
        responder = { _, exchange -> exchange.respond(200, oneEntry) }

        val first = client().ulistPage(user, 1)
        val second = client().ulistPage(user, 2)

        assertEquals(2, requests.size)
        for ((index, request) in requests.withIndex()) {
            assertEquals("POST", request.method)
            assertEquals("/kana/ulist", request.path)
            assertNull(request.query)
            assertEquals("Token $token", request.authorization)
            assertEquals("application/json", request.contentType)
            val body = request.json()
            assertEquals(user, body.getString("user"))
            assertEquals(100, body.getInt("results"))
            assertEquals(index + 1, body.getInt("page"))
            assertFalse(body.has("count"))
        }
        for (page in listOf(first, second)) {
            assertFalse(page.more)
            val entry = page.entries.single()
            assertEquals("v17", entry.id)
            assertEquals(85, entry.vote)
            assertEquals(listOf(2), entry.labels.map { it.id })
            assertEquals(listOf("Finished"), entry.labels.map { it.label })
            assertEquals(1_700_000_000L, entry.added)
            assertEquals(1_700_000_001L, entry.lastmod)
            assertEquals(1_700_000_002L, entry.voted)
            assertEquals("v17", entry.vn.id)
            assertEquals("沙耶之歌", entry.vn.title)
            assertEquals("Saya no Uta", entry.vn.alttitle)
            assertEquals("2003-12-26", entry.vn.released)
            assertEquals(8.5, entry.vn.rating!!, 0.0)
            assertEquals(1234, entry.vn.votecount)
            val cover = entry.vn.image!!
            assertEquals("https://t.vndb.org/cv/17.jpg", cover.url)
            assertEquals(0.3, cover.sexual!!, 0.0)
            assertEquals(0.5, cover.violence!!, 0.0)
        }
    }

    @Test
    fun baselineUsesFilterAndSingleResultShape() = runBlocking {
        responder = { _, exchange ->
            exchange.respond(
                200,
                """{"results":[{"id":"v17","vote":85,"labels":[{"id":2,"label":"Finished"},{"id":7,"label":"Voted"}],"lastmod":1700000001,"voted":1700000002}]}""",
            )
        }

        val baseline = client().baseline(user, "v17")!!

        assertEquals("v17", baseline.id)
        assertEquals(85, baseline.vote)
        assertEquals(listOf(2, 7), baseline.labels.map { it.id })
        assertEquals(listOf("Finished", "Voted"), baseline.labels.map { it.label })
        assertEquals(1_700_000_001L, baseline.lastmod)
        assertEquals(1_700_000_002L, baseline.voted)
        val request = requests.single()
        assertEquals("POST", request.method)
        assertEquals("/kana/ulist", request.path)
        assertNull(request.query)
        assertEquals("Token $token", request.authorization)
        assertEquals("application/json", request.contentType)
        val body = request.json()
        assertEquals(user, body.getString("user"))
        assertEquals(1, body.getInt("results"))
        assertEquals("id,vote,labels.id,labels.label,lastmod,voted", body.getString("fields"))
        val filters = body.getJSONArray("filters")
        assertEquals(3, filters.length())
        assertEquals("id", filters.getString(0))
        assertEquals("=", filters.getString(1))
        assertEquals("v17", filters.getString(2))
        assertFalse(body.has("count"))
    }

    @Test
    fun labelsGetHasAuthorizationAndNoUserOrCountQuery() = runBlocking {
        responder = { _, exchange ->
            exchange.respond(
                200,
                """{"labels":[{"id":1,"label":"Playing"},{"id":7,"label":"Voted"}]}""",
            )
        }

        val table = client().labels()

        assertEquals(listOf(1, 7), table.labels.map { it.id })
        assertEquals(listOf("Playing", "Voted"), table.labels.map { it.label })
        val request = requests.single()
        assertEquals("GET", request.method)
        assertEquals("/kana/ulist_labels", request.path)
        assertNull(request.query)
        assertFalse(request.path.contains("user"))
        assertFalse(request.path.contains("count"))
        assertEquals("Token $token", request.authorization)
        assertNull(request.contentType)
        assertEquals("", request.body)
    }

    @Test
    fun patchOnlySendsAllowedKeysAndRequires204() = runBlocking {
        responder = { _, exchange -> exchange.respond(204, "") }

        client().patchUlist(
            "v17",
            UlistPatch(labelsSet = listOf(2), labelsUnset = listOf(1), vote = 85, includeVote = true),
            token,
        )

        val request = requests.single()
        assertEquals("PATCH", request.method)
        assertEquals("/kana/ulist/v17", request.path)
        assertNull(request.query)
        assertEquals("Token $token", request.authorization)
        assertEquals("application/json", request.contentType)
        val body = request.json()
        assertEquals(
            listOf(2),
            body.getJSONArray("labels_set").let { array -> (0 until array.length()).map { array.getInt(it) } },
        )
        assertEquals(
            listOf(1),
            body.getJSONArray("labels_unset").let { array -> (0 until array.length()).map { array.getInt(it) } },
        )
        assertEquals(85, body.getInt("vote"))
        assertEquals(setOf("labels_set", "labels_unset", "vote"), body.keySet())
        for (forbidden in listOf("labels", "notes", "started", "finished")) {
            assertFalse(body.has(forbidden))
        }
        assertTrue(requests.none { it.method == "DELETE" })

        responder = { _, exchange -> exchange.respond(200, "{}") }
        val failure = failureOf {
            client().patchUlist("v17", UlistPatch(labelsSet = listOf(2), vote = 85, includeVote = true), token)
        }
        assertTrue(failure is VndbError.HttpFailure)
        assertEquals(200, (failure as VndbError.HttpFailure).status)
        assertEquals(listOf("PATCH", "PATCH"), requests.map { it.method })
        assertEquals("/kana/ulist/v17", requests.last().path)
        assertTrue(requests.none { it.method == "DELETE" })
    }

    @Test
    fun patch401And403DoNotTriggerAnyDeleteOrReread() = runBlocking {
        for ((status, expected) in listOf(401 to VndbError.Unauthorized, 403 to VndbError.Forbidden)) {
            requests.clear()
            responder = { _, exchange -> exchange.respond(status, "denied") }

            val failure = failureOf {
                client().patchUlist("v17", UlistPatch(vote = 85, includeVote = true), token)
            }

            assertEquals(expected, failure)
            assertEquals(1, requests.size)
            val request = requests.single()
            assertEquals("PATCH", request.method)
            assertEquals("/kana/ulist/v17", request.path)
            assertEquals("Token $token", request.authorization)
            assertTrue(requests.none { it.method == "DELETE" })
            assertTrue(requests.none { it.method == "POST" && it.path == "/kana/ulist" })
        }
    }

    @Test
    fun missingTokenFailsBeforeOpeningAConnection() = runBlocking {
        responder = { _, exchange -> exchange.respond(200, oneEntry) }

        val failure = failureOf { client { null }.ulistPage(user, 1) }

        assertEquals(VndbError.Unauthorized, failure)
        assertTrue(requests.isEmpty())
    }
}

private const val PATCH_BRIDGE_PORT_PROPERTY = "lwq.vndb.personalApiTest.patchPort"
private const val PATCH_BRIDGE_INSTALLED_PROPERTY = "lwq.vndb.personalApiTest.patchBridgeInstalled"

/**
 * JDK 17 的 HttpURLConnection 拒绝 PATCH，Android 的 HttpURLConnection 允许。
 * 生产传输保持不动；测试进程只对当前回环测试端口的连接加一层委托，
 * 让 PATCH 仍由真实 HttpURLConnection 发出并被 HttpServer 以 PATCH 接收。
 */
private object JdkPatchHttpBridge {
    fun install() {
        if (System.getProperty(PATCH_BRIDGE_INSTALLED_PROPERTY) == "true") return
        // 在安装工厂之前创建，让这个种子 URL 持有 JDK 默认 http handler。
        val seed = URL("http://127.0.0.1/")
        URL.setURLStreamHandlerFactory(URLStreamHandlerFactory { protocol ->
            if (!protocol.equals("http", ignoreCase = true)) {
                null
            } else {
                object : URLStreamHandler() {
                    override fun openConnection(url: URL): URLConnection {
                        val real = URL(seed, url.toExternalForm()).openConnection()
                        val bridgedPort = System.getProperty(PATCH_BRIDGE_PORT_PROPERTY)?.toIntOrNull()
                        return if (url.host == "127.0.0.1" && url.port == bridgedPort && real is HttpURLConnection) {
                            PatchFriendlyConnection(url, real)
                        } else {
                            real
                        }
                    }

                    override fun openConnection(url: URL, proxy: Proxy?): URLConnection {
                        if (proxy == null || proxy == Proxy.NO_PROXY) return openConnection(url)
                        return URL(seed, url.toExternalForm()).openConnection(proxy)
                    }
                }
            }
        })
        System.setProperty(PATCH_BRIDGE_INSTALLED_PROPERTY, "true")
    }
}

private class PatchFriendlyConnection(
    url: URL,
    private val real: HttpURLConnection,
) : HttpURLConnection(url) {
    override fun setRequestMethod(method: String) {
        if (method == "PATCH") {
            try {
                PatchMethodField.forcePatch(real)
            } catch (error: ReflectiveOperationException) {
                throw ProtocolException("PATCH bridge failed: ${error.message}")
            }
        } else {
            real.requestMethod = method
        }
    }

    override fun getRequestMethod(): String = real.requestMethod
    override fun connect() { real.connect() }
    override fun disconnect() { real.disconnect() }
    override fun usingProxy(): Boolean = real.usingProxy()
    override fun getInputStream(): InputStream = real.inputStream
    override fun getErrorStream(): InputStream? = real.errorStream
    override fun getOutputStream(): OutputStream = real.outputStream
    override fun getResponseCode(): Int = real.responseCode
    override fun getResponseMessage(): String? = real.responseMessage
    override fun getHeaderField(name: String): String? = real.getHeaderField(name)
    override fun setConnectTimeout(timeout: Int) { real.connectTimeout = timeout }
    override fun getConnectTimeout(): Int = real.connectTimeout
    override fun setReadTimeout(timeout: Int) { real.readTimeout = timeout }
    override fun getReadTimeout(): Int = real.readTimeout
    override fun setDoOutput(doOutput: Boolean) { real.doOutput = doOutput }
    override fun getDoOutput(): Boolean = real.doOutput
    override fun setRequestProperty(key: String, value: String) { real.setRequestProperty(key, value) }
    override fun getRequestProperty(key: String): String? = real.getRequestProperty(key)
    override fun setFixedLengthStreamingMode(contentLength: Int) {
        real.setFixedLengthStreamingMode(contentLength)
    }
    override fun setFixedLengthStreamingMode(contentLength: Long) {
        real.setFixedLengthStreamingMode(contentLength)
    }
    override fun setChunkedStreamingMode(chunkLength: Int) { real.setChunkedStreamingMode(chunkLength) }
    override fun setInstanceFollowRedirects(followRedirects: Boolean) {
        real.instanceFollowRedirects = followRedirects
    }
    override fun getInstanceFollowRedirects(): Boolean = real.instanceFollowRedirects
    override fun setUseCaches(useCaches: Boolean) { real.useCaches = useCaches }
    override fun getUseCaches(): Boolean = real.useCaches
}

private object PatchMethodField {
    private val unsafe: Any
    private val methodOffset: Long
    private val putObject: Method

    init {
        val unsafeClass = Class.forName("sun.misc.Unsafe")
        unsafe = unsafeClass.getDeclaredField("theUnsafe").apply { isAccessible = true }.get(unsafeClass) as Any
        val methodField: Field = HttpURLConnection::class.java.getDeclaredField("method")
        methodOffset =
            unsafeClass.getMethod("objectFieldOffset", Field::class.java).invoke(unsafe, methodField) as Long
        putObject = unsafeClass.getMethod(
            "putObject",
            Any::class.java,
            Long::class.javaPrimitiveType!!,
            Any::class.java,
        )
    }

    fun forcePatch(connection: HttpURLConnection) {
        putObject.invoke(unsafe, connection, methodOffset, "PATCH")
    }
}
