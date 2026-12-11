package com.lwq.baoku.core.sync

import android.content.SharedPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.util.UUID

/**
 * What the settings store promises about persistence, asserted on a JVM.
 *
 * Three promises are load-bearing and none of them can be checked on a device by hand:
 *
 * - a `commit()` that returns false is a *failure*, not a save, because the page reports 已保存
 *   the moment this returns and then syncs with those values;
 * - a sealed password that cannot be opened comes back as an empty password, never as a crash on
 *   the way into settings, and never as the plaintext it used to be;
 * - the device id is minted once and persisted, because it is what stamps every upload.
 *
 * The store is constructed with a memory preferences file and a recording vault, so the test
 * states the failure it wants instead of hoping a real keystore or a full disk cooperates.
 * Plain JUnit: `SharedPreferences` is an interface here, and no Android method is called.
 */
class WebDavSettingsStoreTest {

    // ---- saving: a failed commit is not a save ------------------------------

    @Test
    fun aSavedConfigurationIsReadableAgain() {
        val prefs = MemoryPreferences()
        val vault = RecordingVault()
        val store = WebDavSettingsStore(prefs, vault)

        store.save(config())

        val loaded = store.load()
        assertEquals("https://dav.example.com/vault/tasks.json", loaded.url)
        assertEquals("vault-user", loaded.username)
        assertEquals(SyncConflictStrategy.LastWriteWins, loaded.conflictStrategy)
        assertEquals(
            "load() must go through the vault, never read the stored value as a password",
            "open:sealed:terces-tluav",
            loaded.password,
        )
        assertTrue("the write really went through commit()", prefs.commits > 0)
    }

    @Test
    fun aFailedCommitIsReportedAsAFailureInsteadOfLookingLikeASave() {
        val prefs = MemoryPreferences()
        val store = WebDavSettingsStore(prefs, RecordingVault())
        prefs.failCommit = true

        val failure = failureOf { store.save(config()) }

        assertTrue(failure is IllegalStateException)
        assertEquals("保存同步配置失败，请检查存储空间后重试", failure.message)
        assertEquals(
            "nothing may be reported as stored when the write did not reach disk",
            "",
            prefs.getString(WebDavSettingsStore.KEY_URL, ""),
        )
    }

    @Test
    fun aFailedCommitIsStillAFailureOnASecondSaveOverAnExistingConfiguration() {
        val prefs = MemoryPreferences()
        val store = WebDavSettingsStore(prefs, RecordingVault())
        store.save(config())
        prefs.failCommit = true

        val failure = failureOf { store.save(config(url = "https://dav.example.com/other.json")) }

        assertEquals("保存同步配置失败，请检查存储空间后重试", failure.message)
        assertEquals(
            "the previous address stays in place; a failed write changes nothing",
            "https://dav.example.com/vault/tasks.json",
            store.load().url,
        )
    }

    @Test
    fun aFailedCommitNeverLeaksThePassword() {
        val prefs = MemoryPreferences()
        val store = WebDavSettingsStore(prefs, RecordingVault())
        prefs.failCommit = true

        val failure = failureOf { store.save(config()) }

        assertFalse(failure.message!!.contains("vault-secret"))
    }

    @Test
    fun thePasswordIsNeverWrittenInClearText() {
        val prefs = MemoryPreferences()

        WebDavSettingsStore(prefs, RecordingVault()).save(config())

        assertEquals(
            "no stored value may be the password itself",
            emptyList<String>(),
            prefs.allValues().filter { it == "vault-secret" },
        )
        assertEquals("sealed:terces-tluav", prefs.getString(WebDavSettingsStore.KEY_PASSWORD, null))
    }

    @Test
    fun savingAnEmptyPasswordKeepsTheStoredSecret() {
        // The page loads a config whose password could not be decrypted and only retypes it when
        // the user chooses to; writing the empty field through would erase a working secret.
        val prefs = MemoryPreferences()
        val vault = RecordingVault()
        val store = WebDavSettingsStore(prefs, vault)
        store.save(config(password = "vault-secret"))

        store.save(config(password = ""))

        assertEquals(listOf("vault-secret"), vault.sealedPasswords)
        assertEquals("sealed:terces-tluav", prefs.getString(WebDavSettingsStore.KEY_PASSWORD, null))
    }

    @Test
    fun aPasswordThatCannotBeSealedFailsTheSaveInChineseAndWritesNothing() {
        val prefs = MemoryPreferences()
        val vault = RecordingVault()
        val store = WebDavSettingsStore(prefs, vault)
        vault.sealFailure = IllegalStateException("AndroidKeyStore unavailable")

        val failure = failureOf { store.save(config()) }

        assertEquals("无法在本机加密保存密码（系统密钥库不可用），请稍后重试", failure.message)
        assertNotNull("the platform cause stays attached for a bug report", failure.cause)
        assertFalse(failure.message!!.contains("vault-secret"))
        assertEquals(
            "the half-saved configuration must not be left behind",
            "",
            prefs.getString(WebDavSettingsStore.KEY_URL, ""),
        )
    }

    // ---- loading: an unreadable secret is an empty password, not a crash ----

    @Test
    fun aPasswordThatCannotBeOpenedComesBackEmpty() {
        val prefs = MemoryPreferences()
        val vault = RecordingVault()
        val store = WebDavSettingsStore(prefs, vault)
        store.save(config())

        vault.openFailure = IllegalStateException("key invalidated by a lock-screen change")
        val loaded = store.load()

        assertEquals("the user retypes it; the page does not crash", "", loaded.password)
        assertEquals(
            "everything that is not a secret stays usable",
            "https://dav.example.com/vault/tasks.json",
            loaded.url,
        )
        assertEquals("vault-user", loaded.username)
    }

    @Test
    fun aPasswordThatCannotBeOpenedWithAPlatformExceptionAlsoComesBackEmpty() {
        val prefs = MemoryPreferences()
        val vault = RecordingVault()
        val store = WebDavSettingsStore(prefs, vault)
        store.save(config())

        // A tampered blob reaches a satellite provider as a GeneralSecurityException rather than
        // our own state exception; both must be answered with the same empty password.
        vault.openFailure = java.security.GeneralSecurityException("AEADBadTagException")
        assertEquals("", store.load().password)
    }

    @Test
    fun anUninitialisedStoreHasNoPasswordAndNoAddress() {
        val loaded = WebDavSettingsStore(MemoryPreferences(), RecordingVault()).load()

        assertEquals("", loaded.password)
        assertEquals("", loaded.url)
        assertEquals("", loaded.username)
        assertEquals(SyncConflictStrategy.LastWriteWins, loaded.conflictStrategy)
    }

    // ---- conflict strategy ---------------------------------------------------

    @Test
    fun everyConflictStrategySurvivesTheRoundTrip() {
        val prefs = MemoryPreferences()
        val store = WebDavSettingsStore(prefs, RecordingVault())

        for (strategy in SyncConflictStrategy.entries) {
            store.save(config(strategy = strategy))
            assertEquals(
                "the stored name is the contract, so an enum rename has to be a migration",
                strategy,
                WebDavSettingsStore(prefs, RecordingVault()).load().conflictStrategy,
            )
        }
    }

    @Test
    fun anUnreadableStoredStrategyFallsBackToLastWriteWins() {
        val prefs = MemoryPreferences(
            mapOf(WebDavSettingsStore.KEY_STRATEGY to "PreferTheNewerOne"),
        )

        val loaded = WebDavSettingsStore(prefs, RecordingVault()).load()

        assertEquals(SyncConflictStrategy.LastWriteWins, loaded.conflictStrategy)
    }

    // ---- device id -----------------------------------------------------------

    @Test
    fun theDeviceIdIsMintedOnceAndPersisted() {
        val prefs = MemoryPreferences()

        val firstStore = WebDavSettingsStore(prefs, RecordingVault())
        val first = firstStore.deviceId
        val second = WebDavSettingsStore(prefs, RecordingVault()).deviceId

        assertTrue("a freshly written id is durable", firstStore.deviceIdPersisted)
        assertEquals("a per-instance uuid would re-identify the phone on every launch", first, second)
        assertEquals("it is a real uuid", first, UUID.fromString(first).toString())
        assertEquals(first, prefs.getString(WebDavSettingsStore.KEY_DEVICE_ID, null))
    }

    @Test
    fun theWholeStoreCanBeBuiltWhileStorageIsUnwritable() {
        // The settings page builds this store inside `remember` while composing. A store that
        // throws here takes the screen down before it can show the reason, so the failure has to
        // stay inside the object - and it has to be visible as a fact, not swallowed.
        val prefs = MemoryPreferences().apply { failCommit = true }

        val store = WebDavSettingsStore(prefs, RecordingVault())

        assertFalse("a write that did not land may never be reported as durable", store.deviceIdPersisted)
        assertEquals(
            "the id is still usable for this process",
            store.deviceId,
            UUID.fromString(store.deviceId).toString(),
        )
        assertNull("nothing may be claimed to be on disk", prefs.getString(WebDavSettingsStore.KEY_DEVICE_ID, null))
    }

    @Test
    fun aTemporaryDeviceIdBecomesDurableOnceTheWriteSucceeds() {
        val prefs = MemoryPreferences().apply { failCommit = true }
        val store = WebDavSettingsStore(prefs, RecordingVault())
        val temporary = store.deviceId
        assertFalse(store.deviceIdPersisted)

        prefs.failCommit = false

        assertEquals(
            "the retry writes the same id, so a device never changes identity mid-flight",
            temporary,
            store.deviceId,
        )
        assertTrue(store.deviceIdPersisted)
        assertEquals(temporary, prefs.getString(WebDavSettingsStore.KEY_DEVICE_ID, null))
    }

    @Test
    fun aStoredDeviceIdIsUsedAsIsAndReportedAsDurable() {
        val prefs = MemoryPreferences(mapOf(WebDavSettingsStore.KEY_DEVICE_ID to "kept-from-a-previous-launch"))
        val commitsBefore = prefs.commits

        val store = WebDavSettingsStore(prefs, RecordingVault())
        val deviceId = store.deviceId

        assertEquals("kept-from-a-previous-launch", deviceId)
        assertTrue(store.deviceIdPersisted)
        assertEquals("an id that is already on disk is not rewritten", commitsBefore, prefs.commits)
    }

    @Test
    fun aBlankStoredDeviceIdIsReplaced() {
        val prefs = MemoryPreferences(mapOf(WebDavSettingsStore.KEY_DEVICE_ID to "   "))

        val deviceId = WebDavSettingsStore(prefs, RecordingVault()).deviceId

        assertTrue(deviceId.isNotBlank())
        assertNotEquals("   ", deviceId)
        assertEquals(deviceId, prefs.getString(WebDavSettingsStore.KEY_DEVICE_ID, null))
    }

    // ---- helpers -------------------------------------------------------------

    private fun config(
        url: String = "https://dav.example.com/vault/tasks.json",
        username: String = "vault-user",
        password: String = "vault-secret",
        strategy: SyncConflictStrategy = SyncConflictStrategy.LastWriteWins,
    ): WebDavConfig = WebDavConfig(
        url = url,
        username = username,
        password = password,
        conflictStrategy = strategy,
    )

    private fun failureOf(block: () -> Unit): Exception = try {
        block()
        fail("expected the store to refuse this call")
        throw AssertionError("unreachable")
    } catch (error: AssertionError) {
        throw error
    } catch (error: Exception) {
        error
    }

    /**
     * `SharedPreferences`, in a map.
     *
     * [failCommit] is the whole point: the platform's real implementation refuses a write when
     * storage is full, and that refusal is the case the store has to report instead of claiming a
     * save. A refused commit leaves the map exactly as it was, like the real one.
     */
    private class MemoryPreferences(initial: Map<String, Any?> = emptyMap()) : SharedPreferences {

        private val values = LinkedHashMap<String, Any?>(initial)

        var failCommit = false
        var commits = 0

        fun allValues(): List<Any?> = values.values.toList()

        override fun getAll(): MutableMap<String, *> = LinkedHashMap(values)

        override fun getString(key: String, defValue: String?): String? {
            val value = values[key]
            return if (value is String) value else defValue
        }

        @Suppress("UNCHECKED_CAST")
        override fun getStringSet(key: String, defValues: MutableSet<String>?): MutableSet<String>? {
            val value = values[key]
            return if (value is MutableSet<*>) value as MutableSet<String> else defValues
        }

        override fun getInt(key: String, defValue: Int): Int = values[key] as? Int ?: defValue

        override fun getLong(key: String, defValue: Long): Long = values[key] as? Long ?: defValue

        override fun getFloat(key: String, defValue: Float): Float = values[key] as? Float ?: defValue

        override fun getBoolean(key: String, defValue: Boolean): Boolean =
            values[key] as? Boolean ?: defValue

        override fun contains(key: String): Boolean = values.containsKey(key)

        override fun edit(): SharedPreferences.Editor = MemoryEditor()

        override fun registerOnSharedPreferenceChangeListener(
            listener: SharedPreferences.OnSharedPreferenceChangeListener?,
        ) = Unit

        override fun unregisterOnSharedPreferenceChangeListener(
            listener: SharedPreferences.OnSharedPreferenceChangeListener?,
        ) = Unit

        private inner class MemoryEditor : SharedPreferences.Editor {

            private val pending = LinkedHashMap<String, Any?>()
            private val removed = HashSet<String>()
            private var cleared = false

            override fun putString(key: String, value: String?): SharedPreferences.Editor =
                apply { pending[key] = value }

            override fun putStringSet(
                key: String,
                values: MutableSet<String>?,
            ): SharedPreferences.Editor = apply { pending[key] = values }

            override fun putInt(key: String, value: Int): SharedPreferences.Editor =
                apply { pending[key] = value }

            override fun putLong(key: String, value: Long): SharedPreferences.Editor =
                apply { pending[key] = value }

            override fun putFloat(key: String, value: Float): SharedPreferences.Editor =
                apply { pending[key] = value }

            override fun putBoolean(key: String, value: Boolean): SharedPreferences.Editor =
                apply { pending[key] = value }

            override fun remove(key: String): SharedPreferences.Editor = apply {
                pending.remove(key)
                removed += key
            }

            override fun clear(): SharedPreferences.Editor = apply { cleared = true }

            override fun commit(): Boolean {
                commits++
                // The real editor drops everything when it cannot write; a partial apply here
                // would let a test pass on a state the device can never produce.
                if (failCommit) return false
                if (cleared) values.clear()
                removed.forEach { values.remove(it) }
                values.putAll(pending)
                return true
            }

            override fun apply() {
                commit()
            }
        }
    }

    /** Stands in for the Keystore: records what it was asked, and fails when the test says so. */
    private class RecordingVault : PasswordVault {

        val sealedPasswords = mutableListOf<String>()
        val openedBlobs = mutableListOf<String>()

        var sealFailure: Exception? = null
        var openFailure: Exception? = null

        override fun seal(password: String): String {
            sealedPasswords += password
            sealFailure?.let { throw it }
            return "sealed:" + password.reversed()
        }

        override fun open(stored: String): String {
            openedBlobs += stored
            openFailure?.let { throw it }
            return "open:$stored"
        }
    }
}
