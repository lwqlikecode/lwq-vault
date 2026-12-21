package com.lwq.baoku.feature.vndb.auth

import java.io.ByteArrayOutputStream
import java.util.Base64
import javax.crypto.Cipher

fun interface TokenCipherFactory {
    fun create(encrypt: Boolean, iv: ByteArray?): Cipher
}

object VndbTokenEnvelope {
    private const val VERSION: Byte = 1
    private const val GCM_TAG_BYTES = 16

    fun seal(token: String, factory: TokenCipherFactory): String {
        val cipher = factory.create(encrypt = true, iv = null)
        val ciphertext = cipher.doFinal(token.toByteArray(Charsets.UTF_8))
        val iv = cipher.iv
        require(iv.isNotEmpty() && iv.size <= 255) { "invalid GCM IV length" }
        val envelope = ByteArrayOutputStream()
        envelope.write(VERSION.toInt())
        envelope.write(iv.size)
        envelope.write(iv)
        envelope.write(ciphertext)
        return Base64.getEncoder().encodeToString(envelope.toByteArray())
    }

    fun open(blob: String, factory: TokenCipherFactory): String? {
        return try {
            val bytes = Base64.getDecoder().decode(blob)
            if (bytes.size < 2 + 12 + GCM_TAG_BYTES) return null
            if (bytes[0] != VERSION) return null
            val ivLength = bytes[1].toInt() and 0xff
            if (ivLength !in 12..16) return null
            if (bytes.size < 2 + ivLength + GCM_TAG_BYTES) return null
            val iv = bytes.copyOfRange(2, 2 + ivLength)
            val ciphertext = bytes.copyOfRange(2 + ivLength, bytes.size)
            val cipher = factory.create(encrypt = false, iv = iv)
            val plain = cipher.doFinal(ciphertext).toString(Charsets.UTF_8)
            plain.takeIf { it.isNotBlank() }
        } catch (_: Exception) {
            null
        }
    }
}
