package com.lwq.baoku.core.sync

import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * The sealed-password envelope, on a real AES-GCM implementation.
 *
 * The Android Keystore cannot be exercised off-device, so this file tests exactly the part that
 * decides behaviour and does not depend on the provider: the blob layout, the round trip, the
 * fresh iv per save, and the fact that GCM authentication turns a silently corrupted ciphertext
 * into a failure instead of a wrong password. A plain JCE key stands in for the Keystore key,
 * because [SealedPassword] takes the cipher as an argument precisely so both callers share one
 * code path.
 *
 * Plain JUnit: nothing here touches an Android class.
 */
class SealedPasswordTest {

    private val key: SecretKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

    private fun encryptor(): Cipher = Cipher.getInstance(SealedPassword.TRANSFORMATION).apply {
        init(Cipher.ENCRYPT_MODE, key)
    }

    private fun decryptor(iv: ByteArray): Cipher =
        Cipher.getInstance(SealedPassword.TRANSFORMATION).apply {
            init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(SealedPassword.TAG_BITS, iv))
        }

    @Test
    fun aSealedPasswordOpensBackToTheSameText() {
        val password = "改过的应用密码·2026"

        val sealed = SealedPassword.seal(encryptor(), password)

        assertEquals(password, SealedPassword.open(sealed) { decryptor(it) })
    }

    @Test
    fun twoSavesOfTheSamePasswordProduceDifferentBytes() {
        // A random iv per save is the only reason two identical secrets look different on disk;
        // reusing one would repeat the keystream of a GCM key, which is a break, not a detail.
        val first = SealedPassword.seal(encryptor(), "vault-secret")
        val second = SealedPassword.seal(encryptor(), "vault-secret")

        assertNotEquals(first, second)
        assertEquals("vault-secret", SealedPassword.open(first) { decryptor(it) })
        assertEquals("vault-secret", SealedPassword.open(second) { decryptor(it) })
    }

    @Test
    fun theSealedBlobNeverContainsThePlaintext() {
        val sealed = SealedPassword.seal(encryptor(), "vault-secret")

        assertFalse(sealed.contains("vault-secret"))
        assertTrue(
            "the envelope is Base64, so it must decode to a non-empty blob",
            Base64.getDecoder().decode(sealed).isNotEmpty(),
        )
    }

    @Test
    fun theBlobStartsWithTheIvLengthAndTheCiphertextFollowsIt() {
        val cipher = encryptor()
        // Read the iv length from the cipher that produced the blob rather than hard-coding 12:
        // this asserts the prefix matches the iv, which is what the format promises.
        val expectedIvLength = cipher.iv.size
        val sealed = SealedPassword.seal(cipher, "x")

        val raw = Base64.getDecoder().decode(sealed)
        assertEquals(expectedIvLength, raw[0].toInt() and 0xFF)
        assertTrue(
            "1 byte length + iv + at least the 16-byte GCM tag",
            raw.size >= 1 + expectedIvLength + SealedPassword.TAG_BITS / 8,
        )
    }

    @Test
    fun aTamperedCiphertextIsRefusedInsteadOfDecryptingToSomethingElse() {
        val sealed = SealedPassword.seal(encryptor(), "vault-secret")
        val raw = Base64.getDecoder().decode(sealed)
        // Flip a bit in the last ciphertext byte: GCM's tag no longer authenticates.
        raw[raw.size - 1] = (raw[raw.size - 1].toInt() xor 0x01).toByte()
        val tampered = Base64.getEncoder().encodeToString(raw)

        val failure = failureOf { SealedPassword.open(tampered) { decryptor(it) } }

        assertTrue(
            "a tampered blob must not yield a password, was: ${failure.javaClass.name}",
            failure is javax.crypto.AEADBadTagException || failure is java.security.GeneralSecurityException,
        )
    }

    @Test
    fun aTamperedIvIsRefused() {
        val sealed = SealedPassword.seal(encryptor(), "vault-secret")
        val raw = Base64.getDecoder().decode(sealed)
        raw[1] = (raw[1].toInt() xor 0x01).toByte()

        val failure = failureOf { SealedPassword.open(Base64.getEncoder().encodeToString(raw)) { decryptor(it) } }

        assertTrue(failure is java.security.GeneralSecurityException)
    }

    @Test
    fun anEmptyOrUnreadableBlobIsRejectedWithoutReachingTheCipher() {
        for (blob in listOf("", "not base64 !!!", Base64.getEncoder().encodeToString(byteArrayOf()))) {
            val failure = failureOf { SealedPassword.open(blob) { decryptor(it) } }
            assertTrue(
                "blob '$blob' should be refused before any decryption, was ${failure.javaClass.name}",
                failure is IllegalArgumentException,
            )
        }
    }

    @Test
    fun anImpossibleIvLengthIsRejected() {
        // One byte claims a 200-byte iv inside a 5-byte blob: the length prefix must be checked
        // as an offset, not trusted as a count.
        val lying = Base64.getEncoder().encodeToString(byteArrayOf(200.toByte(), 1, 2, 3, 4))

        val failure = failureOf { SealedPassword.open(lying) { decryptor(it) } }

        assertTrue(failure is IllegalArgumentException)
    }

    @Test
    fun aBlobWithoutAnyCiphertextIsRejected() {
        // The iv is complete but there is not a single ciphertext byte, so not even the GCM tag
        // could be checked; this must fail as malformed rather than as a decrypt error.
        val headerOnly = Base64.getEncoder().encodeToString(byteArrayOf(4.toByte(), 9, 9, 9, 9))

        val failure = failureOf { SealedPassword.open(headerOnly) { decryptor(it) } }

        assertTrue(failure is IllegalArgumentException)
    }

    private fun failureOf(block: () -> Unit): Exception = try {
        block()
        fail("expected the blob to be refused")
        throw AssertionError("unreachable")
    } catch (error: AssertionError) {
        throw error
    } catch (error: Exception) {
        error
    }
}
