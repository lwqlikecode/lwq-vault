package com.lwq.baoku.feature.vndb.auth

import android.content.Context
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class VndbTokenStoreTest {
    private val token = "demo-demo0-demo0-demo-demo0-demo0-demo"
    private val key = SecretKeySpec(ByteArray(32) { (it + 7).toByte() }, "AES")
    private val factory = TokenCipherFactory { encrypt, iv ->
        Cipher.getInstance("AES/GCM/NoPadding").apply {
            if (encrypt) {
                init(Cipher.ENCRYPT_MODE, key)
            } else {
                init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv ?: error("iv required")))
            }
        }
    }
    private lateinit var context: Context

    @Before
    fun resetPrefs() {
        context = RuntimeEnvironment.getApplication()
        context.getSharedPreferences(VndbTokenStore.PREFS_NAME, Context.MODE_PRIVATE).edit().clear().commit()
    }

    private fun store(): VndbTokenStore =
        VndbTokenStore(context.getSharedPreferences(VndbTokenStore.PREFS_NAME, Context.MODE_PRIVATE), factory)

    @Test
    fun writePersistsOnlyCiphertextAndNewInstanceCanReadIt() {
        assertTrue(store().write(token))
        val raw = context.getSharedPreferences(VndbTokenStore.PREFS_NAME, Context.MODE_PRIVATE)
            .getString(VndbTokenStore.KEY_BLOB, null)!!

        assertNotEquals(token, raw)
        assertFalse(raw.contains(token))
        assertEquals(token, store().read())
        assertEquals("vndb_account", VndbTokenStore.PREFS_NAME)
        assertEquals("token_blob", VndbTokenStore.KEY_BLOB)
    }

    @Test
    fun clearRemovesCiphertextAndCorruptionReturnsNoToken() {
        assertTrue(store().write(token))
        assertTrue(store().clear())
        assertNull(store().read())
        assertFalse(
            context.getSharedPreferences(VndbTokenStore.PREFS_NAME, Context.MODE_PRIVATE)
                .contains(VndbTokenStore.KEY_BLOB),
        )
        context.getSharedPreferences(VndbTokenStore.PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putString(VndbTokenStore.KEY_BLOB, "not-a-valid-envelope").commit()
        assertNull(store().read())
    }

    @Test
    fun namesAndAliasStaySeparateFromWebDav() {
        assertEquals("lwq-vault.vndb.token", VndbTokenStore.KEYSTORE_ALIAS)
        assertNotEquals("webdav_sync", VndbTokenStore.PREFS_NAME)
        assertNotEquals("lwq-vault.webdav.password", VndbTokenStore.KEYSTORE_ALIAS)
        assertFalse(store().write("   "))
    }
}
