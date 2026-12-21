package com.lwq.baoku.feature.vndb.api

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL

class CoverLoader internal constructor(
    private val connectTimeoutMs: Int = 15_000,
    private val readTimeoutMs: Int = 20_000,
    private val allowLoopbackHttp: Boolean = false,
    private val maxBytes: Int = MAX_BYTES,
) {
    fun isAllowed(url: String): Boolean {
        val uri = try {
            URI(url)
        } catch (_: Exception) {
            return false
        }
        return when (uri.scheme?.lowercase()) {
            "https" -> true
            "http" -> allowLoopbackHttp && isLoopbackHost(uri.host)
            else -> false
        }
    }

    fun load(url: String): ByteArray? {
        if (!isAllowed(url)) return null
        val connection = try {
            URL(url).openConnection() as HttpURLConnection
        } catch (_: Exception) {
            return null
        }
        try {
            connection.requestMethod = "GET"
            connection.connectTimeout = connectTimeoutMs
            connection.readTimeout = readTimeoutMs
            connection.instanceFollowRedirects = false
            connection.useCaches = false
            if (connection.responseCode != HttpURLConnection.HTTP_OK) return null
            return readLimited(connection.inputStream, maxBytes)
        } catch (_: IOException) {
            return null
        } finally {
            connection.disconnect()
        }
    }

    private fun isLoopbackHost(host: String?): Boolean {
        val normalized = host?.removeSurrounding("[", "]") ?: return false
        return normalized.equals("127.0.0.1", ignoreCase = true) ||
            normalized.equals("::1", ignoreCase = true) ||
            normalized.equals("localhost", ignoreCase = true)
    }

    private fun readLimited(stream: InputStream, limit: Int): ByteArray? {
        stream.use { input ->
            val output = ByteArrayOutputStream()
            val buffer = ByteArray(8 * 1024)
            var total = 0
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                total += count
                if (total > limit) return null
                output.write(buffer, 0, count)
            }
            return output.toByteArray()
        }
    }

    companion object {
        const val MAX_BYTES = 5 * 1024 * 1024

        fun production(): CoverLoader = CoverLoader()
    }
}

class CoverMemoryCache(private val maxBytes: Int = 32 * 1024 * 1024) {
    private val entries = LinkedHashMap<String, ByteArray>(16, 0.75f, true)
    private var bytes = 0

    @Synchronized
    fun get(key: String): ByteArray? = entries[key]

    @Synchronized
    fun put(key: String, value: ByteArray) {
        if (value.size > maxBytes) return
        entries.remove(key)?.let { bytes -= it.size }
        entries[key] = value
        bytes += value.size
        while (bytes > maxBytes && entries.isNotEmpty()) {
            val iterator = entries.entries.iterator()
            val eldest = iterator.next()
            iterator.remove()
            bytes -= eldest.value.size
        }
    }

    @Synchronized
    fun clear() {
        entries.clear()
        bytes = 0
    }

    @Synchronized
    fun sizeBytes(): Int = bytes
}
