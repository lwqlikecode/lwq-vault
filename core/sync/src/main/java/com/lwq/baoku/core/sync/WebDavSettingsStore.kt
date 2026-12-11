package com.lwq.baoku.core.sync

import android.content.Context
import android.content.SharedPreferences
import java.util.UUID

/**
 * The WebDAV settings that survive an app restart: address, account, conflict strategy and the
 * per-installation device id.
 *
 * The password is the one value with a storage requirement of its own. It is sealed by a
 * [PasswordVault] - in production an AES-GCM key that lives in the Android Keystore and never
 * leaves it - so the preferences file only ever holds `iv || ciphertext` in Base64. A sealed
 * password that can no longer be opened (keystore reset, restore onto another install, key
 * invalidated by a lock-screen change) is reported as an empty password, which the page reads as
 * "type it again". Losing the password is recoverable; crashing on the way into settings is not.
 *
 * Everything except the password is ordinary private preferences: it is not a secret, and keeping
 * it readable means a failed decrypt still leaves the page with a usable URL and account.
 *
 * @param prefs the private preferences file; injected so the storage promises - a failed
 *   `commit()` is not a save, a broken secret is not a crash - can be asserted without a device.
 * @param vault the password vault; injected so the same assertions need no Android Keystore.
 */
class WebDavSettingsStore internal constructor(
    private val prefs: SharedPreferences,
    private val vault: PasswordVault,
) {

    /** Production entry point: the app's private preferences and the Keystore-backed vault. */
    constructor(context: Context) : this(
        context.applicationContext.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE),
        KeystorePasswordVault(),
    )

    /**
     * Stable id of this installation, written into every snapshot as `deviceId`.
     *
     * Persisted rather than generated per round, because it is compared across rounds and
     * devices: a per-round uuid would make every upload look like it came from somewhere new.
     *
     * Reading it may write it, but it never throws: the page builds this store inside `remember`
     * while composing, and a store that fails to construct takes the settings screen down before
     * any error could be shown. A write that cannot happen is reported through
     * [deviceIdPersisted] instead, which is the honest version of the same fact.
     */
    val deviceId: String get() = resolveDeviceId()

    /**
     * Whether [deviceId] is really on disk. False means "this launch only": the id still
     * identifies the device for this process, so a sync may run with it, but it is *not* reported
     * as durable - storage was full or read-only when it was minted.
     */
    var deviceIdPersisted: Boolean = false
        private set

    /** The stored configuration, always readable; [WebDavConfig.password] may be empty. */
    fun load(): WebDavConfig = WebDavConfig(
        url = prefs.getString(KEY_URL, null).orEmpty(),
        username = prefs.getString(KEY_USERNAME, null).orEmpty(),
        password = openPassword(),
        conflictStrategy = readStrategy(),
    )

    /**
     * Stores the configuration as given.
     *
     * An empty password means "keep the one already stored": the page loads a config whose
     * password could not be decrypted and the user only retypes it when they choose to, so
     * writing the empty field through would erase the working secret instead of preserving it.
     *
     * @throws IllegalStateException when the password cannot be sealed or the preferences cannot
     *   be written. The plaintext is never written anywhere, and no message contains it.
     */
    fun save(config: WebDavConfig) {
        val sealedPassword = if (config.password.isEmpty()) {
            null
        } else {
            try {
                vault.seal(config.password)
            } catch (error: Exception) {
                // The vault already logged the platform cause without the secret; the page needs
                // a sentence it can show, and the original stays attached for a bug report.
                throw IllegalStateException("无法在本机加密保存密码（系统密钥库不可用），请稍后重试", error)
            }
        }

        val editor = prefs.edit()
            .putString(KEY_URL, config.url)
            .putString(KEY_USERNAME, config.username)
            .putString(KEY_STRATEGY, config.conflictStrategy.name)
        if (sealedPassword != null) editor.putString(KEY_PASSWORD, sealedPassword)
        // commit(), not apply(): the caller saves and then immediately syncs with the same
        // values, and a pending async write would let a crash lose the address that was used.
        // Its result is checked because false means the write did not reach disk - reporting
        // "已保存" for it would leave the page describing a configuration that is not there.
        // A storage failure that throws is folded into the same answer, so the page never shows
        // the platform's English exception instead of the sentence above.
        val committed = runCatching { editor.commit() }.getOrDefault(false)
        if (!committed) {
            throw IllegalStateException("保存同步配置失败，请检查存储空间后重试")
        }
    }

    private fun readStrategy(): SyncConflictStrategy {
        val stored = prefs.getString(KEY_STRATEGY, null) ?: return SyncConflictStrategy.LastWriteWins
        return SyncConflictStrategy.entries.firstOrNull { it.name == stored }
            ?: SyncConflictStrategy.LastWriteWins
    }

    /**
     * The stored password, or the empty string when it cannot be opened.
     *
     * The vault contract already answers a broken blob that way; the second guard is here because
     * this is the call the settings page makes on open, and a page that cannot render its own
     * config is worse than a page that asks for the password once more.
     */
    private fun openPassword(): String {
        val stored = prefs.getString(KEY_PASSWORD, null) ?: return ""
        return try {
            vault.open(stored)
        } catch (error: Exception) {
            ""
        }
    }

    /**
     * The installation id: the stored one when there is one, otherwise a new uuid that is written
     * before it is handed out.
     *
     * A failure to persist is *not* raised and *not* hidden. Raising it would break the settings
     * page, which builds this store inside `remember` while composing and would crash before it
     * could render the very error being thrown; hiding it would let every snapshot claim to come
     * from somewhere new. So the id stays usable for this process and [deviceIdPersisted] records
     * that it is not durable - the caller can say so, and the next read retries the write (a
     * device that frees up space gets a stable id from then on).
     */
    private fun resolveDeviceId(): String {
        cachedDeviceId?.let { cached ->
            if (deviceIdPersisted) return cached
            // Retried on every read while it is not on disk: storage can free up, and an id that
            // stayed temporary for the whole launch is the worse failure.
            val stored = persistDeviceId(cached)
            if (stored != null) {
                cachedDeviceId = stored
                deviceIdPersisted = true
                return stored
            }
            return cached
        }
        storedDeviceId()?.let { stored ->
            cachedDeviceId = stored
            deviceIdPersisted = true
            return stored
        }
        val created = UUID.randomUUID().toString()
        cachedDeviceId = created
        val stored = persistDeviceId(created)
        if (stored != null) {
            cachedDeviceId = stored
            deviceIdPersisted = true
        }
        return stored ?: created
    }

    /** The id on disk, or null when there is none (or when even reading it fails). */
    private fun storedDeviceId(): String? = runCatching { prefs.getString(KEY_DEVICE_ID, null) }
        .getOrNull()
        ?.takeIf { it.isNotBlank() }

    /**
     * Writes [value] and returns what the file now holds, or null when the write did not land.
     *
     * The read-back is deliberate: two stores can be built in one process, and the value that
     * reached disk first has to win so both report the same device.
     */
    private fun persistDeviceId(value: String): String? {
        val written = runCatching { prefs.edit().putString(KEY_DEVICE_ID, value).commit() }
            .getOrDefault(false)
        if (!written) return null
        return storedDeviceId() ?: value
    }

    /** In-process answer, so a temporary id does not change between two reads. */
    private var cachedDeviceId: String? = null

    internal companion object {
        private const val PREFERENCES_NAME = "webdav_sync"

        // The stored keys are internal because they are the on-disk contract: a test that proves
        // "an unknown strategy falls back" or "a blank device id is replaced" has to write the
        // same key a previous version of the app wrote.
        const val KEY_URL = "url"
        const val KEY_USERNAME = "username"
        const val KEY_PASSWORD = "password"
        const val KEY_STRATEGY = "conflict_strategy"
        const val KEY_DEVICE_ID = "device_id"
    }
}
