package com.lwq.baoku.core.sync

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Log
import java.security.KeyStore
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * How a WebDAV password is put on disk and read back.
 *
 * The interface exists for one reason: the two promises of the settings store - "the plaintext
 * never reaches the preferences file" and "an unreadable secret degrades to an empty password
 * instead of a crash" - have to be assertable on a JVM, where the Android Keystore does not
 * exist. Splitting the blob format (pure JCE, tested for real) from the key provider (platform,
 * untestable off-device) keeps every line that decides behaviour verifiable.
 */
internal interface PasswordVault {

    /** Seals a non-empty [password]; throws instead of ever falling back to plaintext. */
    fun seal(password: String): String

    /**
     * Opens a stored blob. Implementations must answer an unreadable blob with the empty string,
     * because the settings page reads that as "type the password again".
     */
    fun open(stored: String): String
}

/**
 * The sealed-password envelope: Base64 of `iv length (1 byte) || iv || ciphertext`.
 *
 * The length prefix is what makes the iv self-describing, so a later keystore that returns a
 * different iv size does not need a format change. Only the ciphertext is authenticated by GCM,
 * which is why the prefix is validated as a range before it is used as an offset: a corrupt
 * length must fail, never slice the blob into something plausible.
 *
 * [seal] takes an initialised encryption cipher and [open] takes a factory, so the same code
 * serves the Keystore cipher in production and a plain `AES/GCM/NoPadding` cipher in tests.
 */
internal object SealedPassword {

    const val TRANSFORMATION = "AES/GCM/NoPadding"

    /** 128-bit tag: the default GCM strength, and what the Keystore key is created for. */
    const val TAG_BITS = 128

    private const val MAX_IV_LENGTH = 255

    /** Seals [plaintext] with an encryption [cipher] that has already been initialised. */
    fun seal(cipher: Cipher, plaintext: String): String {
        val ciphertext = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))
        val iv = cipher.iv
        require(iv.size in 1..MAX_IV_LENGTH) { "unexpected GCM iv length: ${iv.size}" }
        val blob = ByteArray(1 + iv.size + ciphertext.size)
        blob[0] = iv.size.toByte()
        iv.copyInto(blob, destinationOffset = 1)
        ciphertext.copyInto(blob, destinationOffset = 1 + iv.size)
        return Base64.getEncoder().encodeToString(blob)
    }

    /**
     * Opens [blob], asking [decryptor] for a decryption cipher bound to the iv stored in it.
     *
     * Every rejection is a plain exception: an empty blob, a Base64 that is not Base64, an iv
     * length that does not fit the blob, and - from the cipher itself - a tag that does not
     * authenticate. The caller decides whether that becomes an empty password.
     */
    fun open(blob: String, decryptor: (iv: ByteArray) -> Cipher): String {
        val raw = Base64.getDecoder().decode(blob)
        require(raw.isNotEmpty()) { "empty sealed password" }
        val ivLength = raw[0].toInt() and 0xFF
        require(ivLength > 0 && raw.size > 1 + ivLength) { "malformed sealed password" }
        val iv = raw.copyOfRange(1, 1 + ivLength)
        val ciphertext = raw.copyOfRange(1 + ivLength, raw.size)
        return String(decryptor(iv).doFinal(ciphertext), Charsets.UTF_8)
    }

    /** The GCM spec for a stored [iv]; one place so seal and open cannot disagree on tag size. */
    fun gcmSpec(iv: ByteArray): GCMParameterSpec = GCMParameterSpec(TAG_BITS, iv)
}

/**
 * The production vault: an AES-256 GCM key that lives in the Android Keystore and never leaves it.
 *
 * A sealed password that can no longer be opened - keystore reset, restore onto another install,
 * key invalidated by a lock-screen change - is reported as an empty password, which the page
 * reads as "type it again". Losing the password is recoverable; crashing on the way into settings
 * is not. Neither branch logs the secret.
 */
internal class KeystorePasswordVault(
    private val keyAlias: String = DEFAULT_KEY_ALIAS,
) : PasswordVault {

    override fun seal(password: String): String = try {
        val cipher = Cipher.getInstance(SealedPassword.TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey(create = true))
        SealedPassword.seal(cipher, password)
    } catch (error: Exception) {
        Log.w(TAG, "WebDAV 密码加密失败", error)
        throw error
    }

    override fun open(stored: String): String = try {
        SealedPassword.open(stored) { iv ->
            Cipher.getInstance(SealedPassword.TRANSFORMATION).apply {
                init(Cipher.DECRYPT_MODE, secretKey(create = false), SealedPassword.gcmSpec(iv))
            }
        }
    } catch (error: Exception) {
        // Never fatal and never silent in the log: the page asks for the password again, and the
        // only trace of the cause is a line without the secret in it.
        Log.w(TAG, "已保存的 WebDAV 密码无法解密，需要重新填写", error)
        ""
    }

    private fun secretKey(create: Boolean): SecretKey {
        val keyStore = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
        (keyStore.getEntry(keyAlias, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        if (!create) throw IllegalStateException("同步密码的加密密钥不存在")

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER)
        generator.init(
            KeyGenParameterSpec.Builder(
                keyAlias,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(KEY_BITS)
                // A random iv per save is what makes two saves of the same password different
                // bytes; the spec below is the one that keeps the platform from accepting a
                // caller-chosen iv.
                .setRandomizedEncryptionRequired(true)
                .build(),
        )
        return generator.generateKey()
    }

    companion object {
        /** Kept as the settings store's tag so an existing logcat filter still finds these lines. */
        private const val TAG = "WebDavSettingsStore"

        internal const val DEFAULT_KEY_ALIAS = "lwq-vault.webdav.password"

        private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
        private const val KEY_BITS = 256
    }
}
