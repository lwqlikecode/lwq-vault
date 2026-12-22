package com.lwq.baoku.feature.vndb.auth

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

interface VndbTokenPersistence {
    fun read(): String?
    fun write(token: String): Boolean
    fun clear(): Boolean
}

class VndbTokenStore internal constructor(
    private val prefs: SharedPreferences,
    private val cipherFactory: TokenCipherFactory,
) : VndbTokenPersistence {
    override fun read(): String? = try {
        val blob = prefs.getString(KEY_BLOB, null) ?: return null
        VndbTokenEnvelope.open(blob, cipherFactory)
    } catch (_: Exception) {
        null
    }

    override fun write(token: String): Boolean {
        if (token.isBlank()) return false
        return try {
            val blob = VndbTokenEnvelope.seal(token, cipherFactory)
            prefs.edit().putString(KEY_BLOB, blob).commit()
        } catch (_: Exception) {
            false
        }
    }

    override fun clear(): Boolean = try {
        prefs.edit().remove(KEY_BLOB).commit()
    } catch (_: Exception) {
        false
    }

    companion object {
        const val PREFS_NAME = "vndb_account"
        const val KEY_BLOB = "token_blob"
        const val KEYSTORE_ALIAS = "lwq-vault.vndb.token"
        private const val KEYSTORE = "AndroidKeyStore"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"

        fun create(context: Context): VndbTokenStore = VndbTokenStore(
            prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE),
            cipherFactory = AndroidKeystoreCipherFactory,
        )
    }
}

private object AndroidKeystoreCipherFactory : TokenCipherFactory {
    override fun create(encrypt: Boolean, iv: ByteArray?): Cipher {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val key = keyStore.getKey(VndbTokenStore.KEYSTORE_ALIAS, null) as? SecretKey ?: generateKey()
        return Cipher.getInstance("AES/GCM/NoPadding").apply {
            if (encrypt) {
                init(Cipher.ENCRYPT_MODE, key)
            } else {
                init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv ?: error("iv required")))
            }
        }
    }

    private fun generateKey(): SecretKey {
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        val spec = KeyGenParameterSpec.Builder(
            VndbTokenStore.KEYSTORE_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setRandomizedEncryptionRequired(true)
            .build()
        generator.init(spec)
        return generator.generateKey()
    }
}
