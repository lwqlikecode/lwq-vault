package com.lwq.baoku.feature.vndb.api

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URI
import java.net.URL
import java.net.UnknownHostException
import javax.net.ssl.SSLException

open class VndbTransport internal constructor(
    baseUrl: String,
    private val connectTimeoutMs: Int = 15_000,
    private val readTimeoutMs: Int = 20_000,
    private val maxJsonBytes: Int = 8 * 1024 * 1024,
) {
    private val base = baseUrl.trimEnd('/')

    init {
        val uri = URI(base)
        val scheme = uri.scheme?.lowercase()
        val host = uri.host?.lowercase()?.removeSurrounding("[", "]")
        val loopback = host == "127.0.0.1" || host == "::1" || host == "localhost"
        require(host != null && (scheme == "https" || (scheme == "http" && loopback))) {
            "VNDB 生产基址必须是 HTTPS；仅回环测试允许 HTTP"
        }
        require(uri.rawUserInfo == null && uri.rawQuery == null && uri.rawFragment == null) {
            "VNDB 基址不得包含凭据、查询或片段"
        }
    }

    open fun execute(
        method: String,
        path: String,
        body: String? = null,
        token: String? = null,
        expectedStatus: Int,
    ): String {
        var connection: HttpURLConnection? = null
        try {
            val active = URL(base + path).openConnection() as HttpURLConnection
            connection = active
            active.requestMethod = method
            active.connectTimeout = connectTimeoutMs
            active.readTimeout = readTimeoutMs
            active.instanceFollowRedirects = false
            active.useCaches = false
            if (!token.isNullOrEmpty()) {
                active.setRequestProperty("Authorization", "Token $token")
            }
            if (body != null) {
                val bytes = body.toByteArray(Charsets.UTF_8)
                active.doOutput = true
                active.setFixedLengthStreamingMode(bytes.size)
                active.setRequestProperty("Content-Type", "application/json")
                active.outputStream.use { it.write(bytes) }
            }
            val status = active.responseCode
            if (status != expectedStatus) {
                throw statusError(status, errorSnippet(active, token))
            }
            if (status == 204) return ""
            return readLimited(active.inputStream, maxJsonBytes).toString(Charsets.UTF_8)
        } catch (error: VndbError) {
            throw error
        } catch (error: SocketTimeoutException) {
            throw VndbError.NetworkFailure(NetworkFailureKind.Timeout, error)
        } catch (error: UnknownHostException) {
            throw VndbError.NetworkFailure(NetworkFailureKind.Dns, error)
        } catch (error: SSLException) {
            throw VndbError.NetworkFailure(NetworkFailureKind.Tls, error)
        } catch (error: IOException) {
            throw VndbError.NetworkFailure(NetworkFailureKind.Connection, error)
        } finally {
            connection?.disconnect()
        }
    }

    private fun statusError(status: Int, detail: String?): VndbError = when (status) {
        401 -> VndbError.Unauthorized
        403 -> VndbError.Forbidden
        429 -> VndbError.RateLimited
        else -> VndbError.HttpFailure(status, detail)
    }

    private fun errorSnippet(connection: HttpURLConnection, token: String?): String? {
        val raw = try {
            val stream = connection.errorStream ?: return null
            readAtMost(stream, ERROR_BODY_LIMIT).toString(Charsets.UTF_8)
        } catch (_: IOException) {
            return null
        }
        val redacted = if (token.isNullOrEmpty()) raw else raw.replace(token, REDACTED)
        return redacted.take(DETAIL_LIMIT)
    }

    private fun readLimited(stream: InputStream, limit: Int): ByteArray =
        stream.use { input ->
            val output = ByteArrayOutputStream()
            val buffer = ByteArray(8 * 1024)
            var total = 0
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                if (count == 0) continue
                total += count
                if (total > limit) throw VndbError.ParseFailure
                output.write(buffer, 0, count)
            }
            output.toByteArray()
        }

    internal companion object {
        const val ERROR_BODY_LIMIT = 16 * 1024
        private const val DETAIL_LIMIT = 300
        private const val REDACTED = "[已脱敏]"

        fun readAtMost(stream: InputStream, limit: Int): ByteArray =
            stream.use { input ->
                val output = ByteArrayOutputStream()
                val buffer = ByteArray(8 * 1024)
                var remaining = limit
                while (remaining > 0) {
                    val count = input.read(buffer, 0, minOf(buffer.size, remaining))
                    if (count < 0) break
                    if (count == 0) continue
                    output.write(buffer, 0, count)
                    remaining -= count
                }
                output.toByteArray()
            }
    }
}
