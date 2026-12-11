package com.lwq.baoku.core.sync

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException
import java.util.Base64
import javax.net.ssl.SSLException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Which request produced a failed status, so the message says what failed and where. */
enum class WebDavRequest {
    Get,
    Put,
}

/**
 * A response the sync protocol does not expect: any status that is neither success nor the one
 * documented "not found" of a GET.
 *
 * The message is written for the person holding the phone and never contains the password, the
 * Authorization header or anything the server echoed back that looks like either. [statusCode] is
 * kept so a caller can branch without parsing text.
 */
class WebDavHttpException(
    val statusCode: Int,
    val request: WebDavRequest,
    message: String,
) : IOException(message)

/**
 * The remote copy moved between the GET and the PUT (412), or the server refused the write
 * because its own state disagrees with the headers we sent (409).
 *
 * Deliberately not retried here: the merge that produced the body was computed against a file
 * that no longer exists, so the only correct next step is a fresh round, which is the user's
 * decision to make. Never re-wrapped by the generic transport error either, so a caller can still
 * tell "retry the round" from "the network broke".
 */
class WebDavConflictException(message: String) : IOException(message)

/**
 * The blocking WebDAV transport: one JSON file, read with GET and replaced with PUT.
 *
 * No collection handling, no PROPFIND, no MKCOL: the user supplies the full URL of a file that
 * already exists or may be created, and this client only reads and writes that file.
 *
 * The URL is used as given and is *not* re-validated here: validation lives in
 * [WebDavConfig.validated] and the engine calls it before any request, which keeps this class
 * usable from a JVM test against a local `http://` server.
 *
 * Two rules hold for every failure this class raises:
 *
 * - the message is readable Chinese, and the platform exception (timeout, DNS, TLS) is attached as
 *   the cause instead of being thrown raw, because `SocketTimeoutException` says nothing a user
 *   can act on;
 * - no message contains the password, the Basic credential, or a server echo of either.
 *
 * All work hops to [Dispatchers.IO] itself, so a caller on the main thread cannot block on
 * socket IO even if it forgets to wrap the call.
 */
class HttpWebDavClient(
    private val connectTimeoutMillis: Int = DEFAULT_CONNECT_TIMEOUT_MILLIS,
    private val readTimeoutMillis: Int = DEFAULT_READ_TIMEOUT_MILLIS,
    private val maxResponseBytes: Int = DEFAULT_MAX_RESPONSE_BYTES,
) : WebDavClient {

    /** Returns the file, or null when the server answers 404 (nothing has synced yet). */
    override suspend fun get(config: WebDavConfig): RemoteFile? = withContext(Dispatchers.IO) {
        val connection = open(config, method = "GET")
        try {
            connection.setRequestProperty("Accept", JSON_ACCEPT)
            val status = connection.responseCode
            when (status) {
                HttpURLConnection.HTTP_OK ->
                    RemoteFile(body = readBody(connection), etag = etagOf(connection))
                // 404 is the documented "this file does not exist yet", not a failure: the
                // engine answers it by creating the file.
                HttpURLConnection.HTTP_NOT_FOUND -> null
                else -> throw failure(config, connection, status, WebDavRequest.Get)
            }
        } catch (error: Exception) {
            throw translate(WebDavRequest.Get, error)
        } finally {
            connection.disconnect()
        }
    }

    /**
     * Replaces the file with [body] and returns the new ETag when the server sends one.
     *
     * The write is conditional whenever a condition is expressible: an existing file with an
     * ETag is guarded by `If-Match`, a new one by `If-None-Match: *`. That is what turns "two
     * devices synced at once" into a 412 the engine can report instead of a silent overwrite of
     * the other device's tasks.
     */
    override suspend fun put(config: WebDavConfig, body: String, previous: RemoteFile?): String? =
        withContext(Dispatchers.IO) {
            val connection = open(config, method = "PUT")
            try {
                val validator = previous?.etag
                when {
                    validator != null -> connection.setRequestProperty("If-Match", validator)
                    previous == null -> connection.setRequestProperty("If-None-Match", "*")
                    // Existing file without an ETag: the server offers no validator, so the
                    // write is unconditional. Sending If-Match with a guessed value would turn
                    // every sync on such a server into a 412.
                }

                val bytes = body.toByteArray(Charsets.UTF_8)
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", JSON_CONTENT_TYPE)
                connection.setFixedLengthStreamingMode(bytes.size)
                connection.outputStream.use { it.write(bytes) }

                when (val status = connection.responseCode) {
                    HttpURLConnection.HTTP_OK,
                    HttpURLConnection.HTTP_CREATED,
                    HttpURLConnection.HTTP_NO_CONTENT -> etagOf(connection)
                    // HTTP_PRECON_FAILED is 412 in java.net.HttpURLConnection.
                    HttpURLConnection.HTTP_PRECON_FAILED ->
                        throw WebDavConflictException(CONFLICT_MOVED)
                    HttpURLConnection.HTTP_CONFLICT ->
                        throw WebDavConflictException(CONFLICT_SERVER_STATE)
                    else -> throw failure(config, connection, status, WebDavRequest.Put)
                }
            } catch (error: Exception) {
                throw translate(WebDavRequest.Put, error)
            } finally {
                connection.disconnect()
            }
        }

    private fun open(config: WebDavConfig, method: String): HttpURLConnection {
        val connection = try {
            URL(config.url).openConnection()
        } catch (error: Exception) {
            throw IllegalArgumentException("同步文件地址不是合法 URL")
        }
        if (connection !is HttpURLConnection) {
            throw IllegalArgumentException("同步文件地址只支持 HTTP 或 HTTPS")
        }
        connection.requestMethod = method
        connection.connectTimeout = connectTimeoutMillis
        connection.readTimeout = readTimeoutMillis
        // A redirect would carry the Authorization header to whatever host Location names, so
        // a 3xx is reported as an unexpected status instead of being followed.
        connection.instanceFollowRedirects = false
        connection.useCaches = false
        connection.setRequestProperty("Authorization", basicAuthorization(config))
        return connection
    }

    /** Basic credentials for one request only; nothing caches or logs this value. */
    private fun basicAuthorization(config: WebDavConfig): String {
        val raw = "${config.username}:${config.password}".toByteArray(Charsets.UTF_8)
        return "Basic " + Base64.getEncoder().encodeToString(raw)
    }

    private fun etagOf(connection: HttpURLConnection): String? =
        connection.getHeaderField("ETag")?.takeIf { it.isNotBlank() }

    /** Reads the body, refusing to buffer more than [maxResponseBytes]. */
    private fun readBody(connection: HttpURLConnection): String {
        val declared = connection.contentLengthLong
        if (declared > maxResponseBytes) throw tooLarge()
        return connection.inputStream.use { readCapped(it) }
    }

    private fun readCapped(stream: InputStream): String {
        val buffer = ByteArray(READ_BUFFER_BYTES)
        val sink = ByteArrayOutputStream()
        var total = 0
        while (true) {
            val read = stream.read(buffer)
            if (read < 0) break
            total += read
            if (total > maxResponseBytes) throw tooLarge()
            sink.write(buffer, 0, read)
        }
        return String(sink.toByteArray(), Charsets.UTF_8)
    }

    private fun tooLarge(): IllegalStateException =
        IllegalStateException("远端同步文件超过 ${maxResponseBytes / 1024} KB 上限，已停止读取")

    /**
     * Builds the exception for an unexpected status.
     *
     * The server's own text is included because it is usually the only clue (wrong path, WebDAV
     * not enabled, quota exceeded), but it is truncated and passed through [redact] first: a
     * server that echoes the request back would otherwise print the password into the page and
     * into logcat.
     */
    private fun failure(
        config: WebDavConfig,
        connection: HttpURLConnection,
        status: Int,
        request: WebDavRequest,
    ): WebDavHttpException = WebDavHttpException(
        statusCode = status,
        request = request,
        message = "${actionOf(request)}失败（HTTP $status）${errorText(connection, config)}",
    )

    private fun actionOf(request: WebDavRequest): String = when (request) {
        WebDavRequest.Get -> "读取远端同步文件"
        WebDavRequest.Put -> "上传远端同步文件"
    }

    private fun errorText(connection: HttpURLConnection, config: WebDavConfig): String {
        val raw = try {
            val stream = connection.errorStream ?: return ""
            stream.use { readCapped(it) }
        } catch (error: Exception) {
            // A body we cannot read must not replace the status code the caller needs.
            return ""
        }
        val text = redact(raw, config).trim()
        return if (text.isEmpty()) "" else "：" + text.take(ERROR_TEXT_LIMIT)
    }

    /** Removes every spelling of the credential a server might have echoed back. */
    private fun redact(text: String, config: WebDavConfig): String {
        var result = text
        if (config.password.isEmpty()) return result
        result = result.replace(config.password, REDACTED)
        if (config.username.isEmpty()) return result

        val cleartext = "${config.username}:${config.password}"
        result = result.replace(cleartext, REDACTED)
        // The Authorization header value is this same pair in Base64; a server that logs headers
        // into its error page would leak exactly that.
        val encoded = Base64.getEncoder().encodeToString(cleartext.toByteArray(Charsets.UTF_8))
        if (encoded.isNotEmpty()) result = result.replace(encoded, REDACTED)
        return result
    }

    /**
     * Turns one failure into something the page can show, without losing what a caller branches on.
     *
     * Our own exception types and the two argument/limit rejections pass through untouched: a
     * 412 must stay a [WebDavConflictException] and an oversized file must stay the same
     * [IllegalStateException] that says so. Everything else is a platform IO failure whose English
     * text means nothing to the user, so it becomes a Chinese [IOException] with the original as
     * its cause.
     */
    private fun translate(request: WebDavRequest, error: Exception): Throwable = when (error) {
        is WebDavHttpException,
        is WebDavConflictException,
        is IllegalArgumentException,
        is IllegalStateException,
        is CancellationException -> error
        is SocketTimeoutException -> networkFailure(request, "连接超时", error)
        is UnknownHostException -> networkFailure(request, "找不到服务器", error)
        is SSLException -> networkFailure(request, "安全连接失败", error)
        else -> networkFailure(request, "网络错误", error)
    }

    private fun networkFailure(request: WebDavRequest, reason: String, error: Throwable): IOException =
        IOException("${actionOf(request)}失败：$reason", error)

    companion object {
        /** Short enough that a dead server fails a sync instead of hanging the page. */
        const val DEFAULT_CONNECT_TIMEOUT_MILLIS = 15_000
        const val DEFAULT_READ_TIMEOUT_MILLIS = 20_000

        /** A task file is text; 8 MB is far above any plausible list and still bounds memory. */
        const val DEFAULT_MAX_RESPONSE_BYTES = 8 * 1024 * 1024

        /** Visible placeholder, so a redacted echo is not mistaken for an empty server reply. */
        const val REDACTED = "[已隐藏]"

        private const val CONFLICT_MOVED = "远端同步文件已被其他设备修改，请重新同步"
        private const val CONFLICT_SERVER_STATE = "远端同步文件状态冲突，请重新同步"

        private const val JSON_CONTENT_TYPE = "application/json; charset=utf-8"
        private const val JSON_ACCEPT = "application/json"
        private const val READ_BUFFER_BYTES = 16 * 1024
        private const val ERROR_TEXT_LIMIT = 400
    }
}
