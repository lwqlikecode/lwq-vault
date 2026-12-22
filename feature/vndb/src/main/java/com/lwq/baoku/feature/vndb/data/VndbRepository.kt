package com.lwq.baoku.feature.vndb.data

import android.content.Context
import com.lwq.baoku.feature.vndb.VndbRoutes
import com.lwq.baoku.feature.vndb.api.CoverLoader
import com.lwq.baoku.feature.vndb.api.CoverMemoryCache
import com.lwq.baoku.feature.vndb.api.LabelTable
import com.lwq.baoku.feature.vndb.api.ListBaseline
import com.lwq.baoku.feature.vndb.api.UlistEntry
import com.lwq.baoku.feature.vndb.api.VnDetail
import com.lwq.baoku.feature.vndb.api.VnSummary
import com.lwq.baoku.feature.vndb.api.VndbApiClient
import com.lwq.baoku.feature.vndb.api.VndbError
import com.lwq.baoku.feature.vndb.api.VndbRemote
import com.lwq.baoku.feature.vndb.auth.AccountSession
import com.lwq.baoku.feature.vndb.auth.AccountSnapshot
import com.lwq.baoku.feature.vndb.auth.VndbSessionStore
import com.lwq.baoku.feature.vndb.auth.VndbTokenPersistence
import com.lwq.baoku.feature.vndb.auth.VndbTokenStore
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext

sealed interface VndbOutcome<out T> {
    data class Success<T>(val value: T) : VndbOutcome<T>
    data object Stale : VndbOutcome<Nothing>
    data class Failure(val error: VndbError) : VndbOutcome<Nothing>
}

sealed interface MineLoad {
    data class Complete(val entries: List<UlistEntry>) : MineLoad
    data class Partial(
        val entries: List<UlistEntry>,
        val failedPage: Int,
        val error: VndbError,
    ) : MineLoad
}

class VndbRepository internal constructor(
    private val remote: VndbRemote,
    private val tokenStore: VndbTokenPersistence,
    private val sessionStore: VndbSessionStore = VndbSessionStore(),
    private val coverLoader: CoverLoader = CoverLoader.production(),
) {
    private val tokenCache = AtomicReference<String?>(null)
    private val initialized = AtomicBoolean(false)
    val session: StateFlow<AccountSession> = sessionStore.session
    private val _labels = MutableStateFlow<LabelTable?>(null)
    val labels: StateFlow<LabelTable?> = _labels
    private val _mine = MutableStateFlow<List<UlistEntry>>(emptyList())
    val mine: StateFlow<List<UlistEntry>> = _mine
    private val _mineStale = MutableStateFlow(false)
    val mineStale: StateFlow<Boolean> = _mineStale
    private val _baselines = MutableStateFlow<Map<String, ListBaseline?>>(emptyMap())
    val baselines: StateFlow<Map<String, ListBaseline?>> = _baselines
    private val _staleVnIds = MutableStateFlow<Set<String>>(emptySet())
    val staleVnIds: StateFlow<Set<String>> = _staleVnIds
    private val _writeVersion = MutableStateFlow(0L)
    val writeVersion: StateFlow<Long> = _writeVersion
    private val _hasStoredToken = MutableStateFlow(false)
    val hasStoredToken: StateFlow<Boolean> = _hasStoredToken
    private val coverCache = CoverMemoryCache()

    internal fun currentTokenForTest(): String? = tokenCache.get()

    suspend fun initialize() {
        if (!initialized.compareAndSet(false, true)) return
        val stored = withContext(Dispatchers.IO) { tokenStore.read() }
        _hasStoredToken.value = stored != null
        tokenCache.set(stored)
        if (stored == null) return
        try {
            val info = remote.authInfo(stored)
            if (tokenCache.get() == stored) {
                sessionStore.establish(info)
                _hasStoredToken.value = true
            }
        } catch (_: VndbError) {
            // 无效或暂时不可达的 token 保留在独立存储中，账号页可重新验证或显式清除。
        }
    }

    suspend fun verifyAndSave(token: String): VndbOutcome<AccountSnapshot> {
        val info = try {
            remote.authInfo(token)
        } catch (error: VndbError) {
            return VndbOutcome.Failure(error)
        }
        val written = withContext(Dispatchers.IO) { tokenStore.write(token) }
        if (!written) return VndbOutcome.Failure(VndbError.StorageFailure)
        tokenCache.set(token)
        _hasStoredToken.value = true
        val account = sessionStore.establish(info)
        clearPersonalCaches()
        return VndbOutcome.Success(account)
    }

    suspend fun clearAccount(): Boolean {
        tokenCache.set(null)
        val removed = withContext(Dispatchers.IO) { tokenStore.clear() }
        _hasStoredToken.value = false
        sessionStore.clear()
        clearPersonalCaches()
        return removed
    }

    private fun clearPersonalCaches() {
        _labels.value = null
        _mine.value = emptyList()
        _mineStale.value = false
        _baselines.value = emptyMap()
        _staleVnIds.value = emptySet()
    }

    private fun loggedIn(): AccountSession.LoggedIn? =
        sessionStore.session.value as? AccountSession.LoggedIn

    private suspend fun <T> publicCall(block: suspend () -> T): VndbOutcome<T> {
        val generation = sessionStore.currentGeneration()
        return try {
            val value = block()
            if (generation != sessionStore.currentGeneration()) {
                VndbOutcome.Stale
            } else {
                VndbOutcome.Success(value)
            }
        } catch (error: VndbError) {
            if (generation != sessionStore.currentGeneration()) {
                VndbOutcome.Stale
            } else {
                VndbOutcome.Failure(error)
            }
        }
    }

    suspend fun search(query: String): VndbOutcome<List<VnSummary>> {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return VndbOutcome.Failure(VndbError.InvalidInput)
        return publicCall { remote.searchVn(trimmed) }
    }

    suspend fun detail(vnId: String): VndbOutcome<VnDetail?> {
        if (!VndbRoutes.isValidVnId(vnId)) return VndbOutcome.Failure(VndbError.InvalidInput)
        return publicCall { remote.vnDetail(vnId) }
    }

    suspend fun loadLabels(force: Boolean = false): VndbOutcome<LabelTable> {
        val logged = loggedIn() ?: return VndbOutcome.Failure(VndbError.Unauthorized)
        if (!logged.account.access.canRead) return VndbOutcome.Failure(VndbError.Forbidden)
        if (!force) _labels.value?.let { return VndbOutcome.Success(it) }
        val generation = sessionStore.currentGeneration()
        return try {
            val table = remote.labels()
            if (generation != sessionStore.currentGeneration()) {
                VndbOutcome.Stale
            } else {
                _labels.value = table
                VndbOutcome.Success(table)
            }
        } catch (error: VndbError) {
            if (generation != sessionStore.currentGeneration()) {
                VndbOutcome.Stale
            } else {
                VndbOutcome.Failure(error)
            }
        }
    }

    suspend fun loadMine(): VndbOutcome<MineLoad> =
        loadMineFrom(startPage = 1, initial = emptyList())

    suspend fun retryMine(entries: List<UlistEntry>, failedPage: Int): VndbOutcome<MineLoad> =
        loadMineFrom(startPage = failedPage, initial = entries)

    private suspend fun loadMineFrom(startPage: Int, initial: List<UlistEntry>): VndbOutcome<MineLoad> {
        val logged = loggedIn() ?: return VndbOutcome.Failure(VndbError.Unauthorized)
        if (!logged.account.access.canRead) return VndbOutcome.Failure(VndbError.Forbidden)
        val generation = sessionStore.currentGeneration()
        val merged = LinkedHashMap<String, UlistEntry>()
        initial.forEach { merged[it.id] = it }
        var page = startPage
        while (true) {
            val result = try {
                remote.ulistPage(logged.account.auth.id, page)
            } catch (error: VndbError) {
                if (generation != sessionStore.currentGeneration()) return VndbOutcome.Stale
                if (page == startPage && initial.isEmpty()) return VndbOutcome.Failure(error)
                val partial = merged.values.toList()
                _mine.value = partial
                return VndbOutcome.Success(MineLoad.Partial(partial, page, error))
            }
            if (generation != sessionStore.currentGeneration()) return VndbOutcome.Stale
            result.entries.forEach { merged[it.id] = it }
            if (!result.more) break
            page += 1
        }
        val complete = merged.values.toList()
        _mine.value = complete
        _mineStale.value = false
        return VndbOutcome.Success(MineLoad.Complete(complete))
    }

    suspend fun loadBaseline(vnId: String): VndbOutcome<ListBaseline?> {
        if (!VndbRoutes.isValidVnId(vnId)) return VndbOutcome.Failure(VndbError.InvalidInput)
        val logged = loggedIn() ?: return VndbOutcome.Failure(VndbError.Unauthorized)
        if (!logged.account.access.canRead) return VndbOutcome.Failure(VndbError.Forbidden)
        val generation = sessionStore.currentGeneration()
        return try {
            val baseline = remote.baseline(logged.account.auth.id, vnId)
            if (generation != sessionStore.currentGeneration()) {
                VndbOutcome.Stale
            } else {
                _baselines.update { it + (vnId to baseline) }
                _staleVnIds.update { it - vnId }
                VndbOutcome.Success(baseline)
            }
        } catch (error: VndbError) {
            if (generation != sessionStore.currentGeneration()) {
                VndbOutcome.Stale
            } else {
                VndbOutcome.Failure(error)
            }
        }
    }

    suspend fun loadCover(url: String): ByteArray? = withContext(Dispatchers.IO) {
        coverCache.get(url) ?: coverLoader.load(url)?.also { coverCache.put(url, it) }
    }

    companion object {
        fun create(context: Context): VndbRepository {
            lateinit var created: VndbRepository
            val remote = VndbApiClient.production { created.currentTokenForTest() }
            created = VndbRepository(remote, VndbTokenStore.create(context.applicationContext))
            return created
        }
    }
}
