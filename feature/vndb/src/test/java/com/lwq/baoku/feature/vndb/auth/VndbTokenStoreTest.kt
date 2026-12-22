package com.lwq.baoku.feature.vndb.auth

import android.content.Context
import android.content.SharedPreferences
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

    @Test
    fun wronglyTypedStoredBlobReturnsNullInsteadOfThrowing() {
        val prefs = context.getSharedPreferences(VndbTokenStore.PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putInt(VndbTokenStore.KEY_BLOB, 7).commit()
        assertNull(store().read())

        prefs.edit().putBoolean(VndbTokenStore.KEY_BLOB, true).commit()
        assertNull(store().read())
    }

    @Test
    fun writeReturnsFalseWhenCommitReportsFailure() {
        assertFalse(VndbTokenStore(prefsWithCommit { false }, factory).write(token))
    }

    @Test
    fun writeReturnsFalseWhenCommitThrows() {
        val prefs = prefsWithCommit { throw IllegalStateException("commit failed") }

        assertFalse(VndbTokenStore(prefs, factory).write(token))
    }

    @Test
    fun clearReturnsFalseWhenCommitReportsFailure() {
        assertTrue(store().write(token))

        assertFalse(VndbTokenStore(prefsWithCommit { false }, factory).clear())
    }

    @Test
    fun clearReturnsFalseWhenCommitThrows() {
        assertTrue(store().write(token))
        val prefs = prefsWithCommit { throw IllegalStateException("commit failed") }

        assertFalse(VndbTokenStore(prefs, factory).clear())
    }

    @Test
    fun cipherFactoryFailureMakesWriteReturnFalse() {
        val prefs = context.getSharedPreferences(VndbTokenStore.PREFS_NAME, Context.MODE_PRIVATE)

        assertFalse(VndbTokenStore(prefs, failingFactory()).write(token))
        assertFalse(prefs.contains(VndbTokenStore.KEY_BLOB))
    }

    @Test
    fun cipherFactoryFailureMakesReadReturnNull() {
        assertTrue(store().write(token))
        val prefs = context.getSharedPreferences(VndbTokenStore.PREFS_NAME, Context.MODE_PRIVATE)

        assertNull(VndbTokenStore(prefs, failingFactory()).read())
    }

    private fun failingFactory() = TokenCipherFactory { _, _ ->
        throw IllegalStateException("cipher unavailable")
    }

    private fun prefsWithCommit(onCommit: () -> Boolean): SharedPreferences =
        ScriptedCommitPreferences(
            context.getSharedPreferences(VndbTokenStore.PREFS_NAME, Context.MODE_PRIVATE),
            onCommit,
        )

    private class ScriptedCommitPreferences(
        private val delegate: SharedPreferences,
        private val onCommit: () -> Boolean,
    ) : SharedPreferences by delegate {
        override fun edit(): SharedPreferences.Editor = ScriptedCommitEditor(delegate.edit(), onCommit)
    }

    private class ScriptedCommitEditor(
        private val delegate: SharedPreferences.Editor,
        private val onCommit: () -> Boolean,
    ) : SharedPreferences.Editor by delegate {
        override fun putString(key: String?, value: String?): SharedPreferences.Editor =
            apply { delegate.putString(key, value) }

        override fun putStringSet(key: String?, values: MutableSet<String>?): SharedPreferences.Editor =
            apply { delegate.putStringSet(key, values) }

        override fun putInt(key: String?, value: Int): SharedPreferences.Editor =
            apply { delegate.putInt(key, value) }

        override fun putLong(key: String?, value: Long): SharedPreferences.Editor =
            apply { delegate.putLong(key, value) }

        override fun putFloat(key: String?, value: Float): SharedPreferences.Editor =
            apply { delegate.putFloat(key, value) }

        override fun putBoolean(key: String?, value: Boolean): SharedPreferences.Editor =
            apply { delegate.putBoolean(key, value) }

        override fun remove(key: String?): SharedPreferences.Editor =
            apply { delegate.remove(key) }

        override fun clear(): SharedPreferences.Editor =
            apply { delegate.clear() }

        override fun commit(): Boolean = onCommit()
    }
}
