package com.lwq.baoku.feature.vndb.auth

import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VndbTokenEnvelopeTest {
    private val token = "demo-demo0-demo0-demo-demo0-demo0-demo"
    private val key = SecretKeySpec(ByteArray(32) { (it + 1).toByte() }, "AES")

    private fun factory(secret: SecretKeySpec = key) = TokenCipherFactory { encrypt, iv ->
        Cipher.getInstance("AES/GCM/NoPadding").apply {
            if (encrypt) {
                init(Cipher.ENCRYPT_MODE, secret)
            } else {
                init(Cipher.DECRYPT_MODE, secret, GCMParameterSpec(128, iv ?: error("iv required")))
            }
        }
    }

    @Test
    fun roundTripsWithVersionIvAndFreshNonce() {
        val first = VndbTokenEnvelope.seal(token, factory())
        val second = VndbTokenEnvelope.seal(token, factory())

        assertEquals(token, VndbTokenEnvelope.open(first, factory()))
        assertEquals(token, VndbTokenEnvelope.open(second, factory()))
        assertNotEquals(first, second)
        assertFalse(first.contains(token))
        val bytes = Base64.getDecoder().decode(first)
        assertEquals(1, bytes[0].toInt())
        val ivLength = bytes[1].toInt() and 0xff
        assertTrue(ivLength in 12..16)
        assertTrue(bytes.size > 2 + ivLength + 16)
    }

    @Test
    fun tamperingWithIvOrCiphertextFailsAuthentication() {
        val bytes = Base64.getDecoder().decode(VndbTokenEnvelope.seal(token, factory()))
        val badTag = bytes.copyOf().also { it[it.lastIndex] = (it.last().toInt() xor 1).toByte() }
        val badIv = bytes.copyOf().also { it[2] = (it[2].toInt() xor 1).toByte() }

        assertNull(VndbTokenEnvelope.open(Base64.getEncoder().encodeToString(badTag), factory()))
        assertNull(VndbTokenEnvelope.open(Base64.getEncoder().encodeToString(badIv), factory()))
    }

    @Test
    fun wrongKeyTruncationEmptyAndWrongVersionAreRejected() {
        val other = SecretKeySpec(ByteArray(32) { 9 }, "AES")
        val blob = VndbTokenEnvelope.seal(token, factory())

        assertNull(VndbTokenEnvelope.open(blob, factory(other)))
        assertNull(VndbTokenEnvelope.open("", factory()))
        assertNull(VndbTokenEnvelope.open("AA==", factory()))
        val bytes = Base64.getDecoder().decode(blob)
        assertNull(
            VndbTokenEnvelope.open(
                Base64.getEncoder().encodeToString(bytes.copyOf(bytes.size - 3)),
                factory(),
            ),
        )
        val wrongVersion = bytes.copyOf().also { it[0] = 2 }
        assertNull(VndbTokenEnvelope.open(Base64.getEncoder().encodeToString(wrongVersion), factory()))
    }
}
