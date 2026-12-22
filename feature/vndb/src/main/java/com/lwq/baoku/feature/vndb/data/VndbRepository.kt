package com.lwq.baoku.feature.vndb.data

import android.content.Context
import com.lwq.baoku.feature.vndb.VndbRoutes
import com.lwq.baoku.feature.vndb.api.CoverLoader
import com.lwq.baoku.feature.vndb.api.CoverMemoryCache
import com.lwq.baoku.feature.vndb.api.LabelTable
import com.lwq.baoku.feature.vndb.api.ListBaseline
import com.lwq.baoku.feature.vndb.api.UlistEntry
import com.lwq.baoku.feature.vndb.api.UlistPage
import com.lwq.baoku.feature.vndb.api.UlistPatch
import com.lwq.baoku.feature.vndb.api.VnDetail
import com.lwq.baoku.feature.vndb.api.VnSummary
import com.lwq.baoku.feature.vndb.api.VndbApiClient
import com.lwq.baoku.feature.vndb.api.VndbError
import com.lwq.baoku.feature.vndb.api.VndbRemote
import com.lwq.baoku.feature.vndb.api.VndbTransport
import com.lwq.baoku.feature.vndb.auth.AccountSession
import com.lwq.baoku.feature.vndb.auth.AccountSnapshot
import com.lwq.baoku.feature.vndb.auth.VndbSessionStore
import com.lwq.baoku.feature.vndb.auth.VndbTokenPersistence
import com.lwq.baoku.feature.vndb.auth.VndbTokenStore
import com.lwq.baoku.feature.vndb.domain.FavoriteDraft
import com.lwq.baoku.feature.vndb.domain.PatchPlan
import com.lwq.baoku.feature.vndb.domain.buildPatch
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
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

sealed interface WriteResult {
    data class Committed(val baseline: ListBaseline) : WriteResult
    data object NoChange : WriteResult
    data class Unconfirmed(val error: VndbError) : WriteResult
    data object WrittenUnverified : WriteResult
    data object Busy : WriteResult
}

class VndbRepository internal constructor(
    private val remote: VndbRemote,
    private val tokenStore: VndbTokenPersistence,
    private val sessionStore: VndbSessionStore = VndbSessionStore(),
    private val coverLoader: CoverLoader = CoverLoader.production(),
) {
    private data class MineContinuation(
        val generation: Long,
        val entries: List<UlistEntry>,
        val failedPage: Int,
    )

    private sealed interface MinePageResult {
        data class Page(val page: UlistPage) : MinePageResult
        data class Failed(val error: VndbError) : MinePageResult
        data object Stale : MinePageResult
    }

    // stateLock guards every check+commit of account state; storageMutex serializes disk writes and clears.
    private val stateLock = Any()
    private val storageMutex = Mutex()
    private val initMutex = Mutex()
    private val mineRequestMutex = Mutex()
    private var initializeCompleted = false
    private var epoch = 0L
    private var mineAttempt = 0L
    private var mineContinuation: MineContinuation? = null
    private val baselineRevisions = HashMap<String, Long>()
    private val tokenCache = AtomicReference<String?>(null)
    private val writeInFlight = AtomicBoolean(false)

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
        initMutex.withLock {
            if (initializeCompleted) return
            runInitialize()
            initializeCompleted = true
        }
    }

    private suspend fun runInitialize() {
        val (startEpoch, stored) = withContext(Dispatchers.IO) {
            storageMutex.withLock {
                val lockedEpoch = synchronized(stateLock) { epoch }
                lockedEpoch to tokenStore.read()
            }
        }
        val token = synchronized(stateLock) {
            if (epoch != startEpoch) return
            _hasStoredToken.value = stored != null
            tokenCache.set(stored)
            stored
        } ?: return
        val info = try {
            remote.authInfo(token)
        } catch (_: VndbError) {
            // 无效或暂时不可达的 token 保留在独立存储中，账号页可重新验证或显式清除。
            return
        }
        synchronized(stateLock) {
            if (epoch == startEpoch && tokenCache.get() == token) {
                sessionStore.establish(info)
                _hasStoredToken.value = true
            }
        }
    }

    suspend fun verifyAndSave(token: String): VndbOutcome<AccountSnapshot> {
        val startEpoch = synchronized(stateLock) { epoch }
        val info = try {
            remote.authInfo(token)
        } catch (error: VndbError) {
            return VndbOutcome.Failure(error)
        }
        // Once the write starts, cancellation must not leave a new token on disk with old in-memory state.
        return withContext(NonCancellable) {
            withContext(Dispatchers.IO) {
                storageMutex.withLock {
                    val result: VndbOutcome<AccountSnapshot> =
                        if (synchronized(stateLock) { epoch != startEpoch }) {
                            VndbOutcome.Stale
                        } else {
                            val written = tokenStore.write(token)
                            if (!written) {
                                VndbOutcome.Failure(VndbError.StorageFailure)
                            } else {
                                synchronized(stateLock) {
                                    if (epoch != startEpoch) {
                                        VndbOutcome.Stale
                                    } else {
                                        epoch += 1
                                        tokenCache.set(token)
                                        _hasStoredToken.value = true
                                        val account = sessionStore.establish(info)
                                        clearPersonalCachesLocked()
                                        VndbOutcome.Success(account)
                                    }
                                }
                            }
                        }
                    result
                }
            }
        }
    }

    suspend fun clearAccount(): Boolean {
        // Memory is cleared before the first suspension; a cancelled caller still finishes the disk clear.
        synchronized(stateLock) {
            clearAccountMemoryLocked()
        }
        return withContext(NonCancellable) {
            withContext(Dispatchers.IO) {
                storageMutex.withLock {
                    val cleared = tokenStore.clear()
                    synchronized(stateLock) {
                        clearAccountMemoryLocked(storedTokenMayRemain = !cleared)
                    }
                    cleared
                }
            }
        }
    }

    private fun clearAccountMemoryLocked(storedTokenMayRemain: Boolean = false) {
        epoch += 1
        tokenCache.set(null)
        _hasStoredToken.value = storedTokenMayRemain
        sessionStore.clear()
        clearPersonalCachesLocked()
    }

    private fun clearPersonalCachesLocked() {
        _labels.value = null
        _mine.value = emptyList()
        _mineStale.value = false
        _baselines.value = emptyMap()
        _staleVnIds.value = emptySet()
        mineContinuation = null
        mineAttempt += 1
        baselineRevisions.clear()
    }

    private fun loggedInLocked(): AccountSession.LoggedIn? =
        sessionStore.session.value as? AccountSession.LoggedIn

    private fun isLoggedGenerationCurrentLocked(generation: Long): Boolean =
        loggedInLocked()?.generation == generation

    private fun isMineAttemptCurrentLocked(generation: Long, attempt: Long): Boolean =
        mineAttempt == attempt && isLoggedGenerationCurrentLocked(generation)

    private fun baselineRevisionLocked(vnId: String): Long = baselineRevisions[vnId] ?: 0L

    private fun bumpBaselineRevisionLocked(vnId: String) {
        baselineRevisions[vnId] = baselineRevisionLocked(vnId) + 1
    }

    private suspend fun <T> publicCall(block: suspend () -> T): VndbOutcome<T> {
        return try {
            // 公开接口不携带 token，也不受账号代际影响；旧查询覆盖由调用方本地序号与取消负责。
            VndbOutcome.Success(block())
        } catch (error: VndbError) {
            VndbOutcome.Failure(error)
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
        lateinit var logged: AccountSession.LoggedIn
        synchronized(stateLock) {
            val current = loggedInLocked() ?: return VndbOutcome.Failure(VndbError.Unauthorized)
            if (!current.account.access.canRead) return VndbOutcome.Failure(VndbError.Forbidden)
            if (!force) _labels.value?.let { return VndbOutcome.Success(it) }
            logged = current
        }
        val generation = logged.generation
        val table = try {
            remote.labels()
        } catch (error: VndbError) {
            return synchronized(stateLock) {
                if (!isLoggedGenerationCurrentLocked(generation)) {
                    VndbOutcome.Stale
                } else {
                    VndbOutcome.Failure(error)
                }
            }
        }
        return synchronized(stateLock) {
            if (!isLoggedGenerationCurrentLocked(generation)) {
                VndbOutcome.Stale
            } else {
                _labels.value = table
                VndbOutcome.Success(table)
            }
        }
    }

    suspend fun loadMine(): VndbOutcome<MineLoad> {
        lateinit var logged: AccountSession.LoggedIn
        var generation = 0L
        var attempt = 0L
        synchronized(stateLock) {
            val current = loggedInLocked() ?: return VndbOutcome.Failure(VndbError.Unauthorized)
            if (!current.account.access.canRead) return VndbOutcome.Failure(VndbError.Forbidden)
            mineAttempt += 1
            attempt = mineAttempt
            mineContinuation = null
            logged = current
            generation = current.generation
        }
        return loadMineFrom(logged, generation, attempt, 1, emptyList(), isRetry = false)
    }

    suspend fun retryMine(entries: List<UlistEntry>, failedPage: Int): VndbOutcome<MineLoad> {
        if (failedPage < 2) return VndbOutcome.Failure(VndbError.InvalidInput)
        lateinit var logged: AccountSession.LoggedIn
        var generation = 0L
        var attempt = 0L
        var acceptedEntries: List<UlistEntry> = emptyList()
        synchronized(stateLock) {
            val current = loggedInLocked() ?: return VndbOutcome.Failure(VndbError.InvalidInput)
            val pending = mineContinuation
            if (pending == null ||
                pending.generation != current.generation ||
                pending.failedPage != failedPage ||
                pending.entries != entries
            ) {
                return VndbOutcome.Failure(VndbError.InvalidInput)
            }
            if (!current.account.access.canRead) return VndbOutcome.Failure(VndbError.Forbidden)
            mineAttempt += 1
            attempt = mineAttempt
            mineContinuation = null
            logged = current
            generation = current.generation
            acceptedEntries = pending.entries
        }
        return loadMineFrom(
            logged = logged,
            generation = generation,
            attempt = attempt,
            startPage = failedPage,
            initial = acceptedEntries,
            isRetry = true,
        )
    }

    private suspend fun loadMineFrom(
        logged: AccountSession.LoggedIn,
        generation: Long,
        attempt: Long,
        startPage: Int,
        initial: List<UlistEntry>,
        isRetry: Boolean,
    ): VndbOutcome<MineLoad> {
        val merged = LinkedHashMap<String, UlistEntry>()
        initial.forEach { merged[it.id] = it }
        var page = startPage
        while (true) {
            when (val fetched = fetchMinePage(logged, generation, attempt, page)) {
                MinePageResult.Stale -> return VndbOutcome.Stale
                is MinePageResult.Failed -> {
                    synchronized(stateLock) {
                        if (!isMineAttemptCurrentLocked(generation, attempt)) return VndbOutcome.Stale
                        if (!isRetry && page == startPage) return VndbOutcome.Failure(fetched.error)
                        val partial = merged.values.toList()
                        _mine.value = partial
                        mineContinuation = MineContinuation(generation, partial.toList(), page)
                        return VndbOutcome.Success(MineLoad.Partial(partial, page, fetched.error))
                    }
                }
                is MinePageResult.Page -> {
                    val result = fetched.page
                    synchronized(stateLock) {
                        if (!isMineAttemptCurrentLocked(generation, attempt)) return VndbOutcome.Stale
                        result.entries.forEach { merged[it.id] = it }
                        if (!result.more) {
                            val complete = merged.values.toList()
                            _mine.value = complete
                            _mineStale.value = false
                            mineContinuation = null
                            return VndbOutcome.Success(MineLoad.Complete(complete))
                        }
                    }
                    page += 1
                }
            }
        }
    }

    private suspend fun fetchMinePage(
        logged: AccountSession.LoggedIn,
        generation: Long,
        attempt: Long,
        page: Int,
    ): MinePageResult {
        // 跨 loadMine/retryMine/attempt 串行化真实页传输；等待锁可取消且尚未占用请求。
        mineRequestMutex.lock()
        try {
            currentCoroutineContext().ensureActive()
            val token = synchronized(stateLock) {
                // 获得锁后、真正发请求前复核：等待期间失效的旧 attempt 不得补发下一页。
                if (!isMineAttemptCurrentLocked(generation, attempt)) return MinePageResult.Stale
                // 与 Task8 相同：token 与 user 在同一临界区快照，避免旧 user 搭配换号后的新 token。
                tokenCache.get()
            } ?: return MinePageResult.Failed(VndbError.Unauthorized)
            val result = try {
                // 阻塞传输一旦发起，取消不得提前解锁；新 attempt 必须等旧 transport 实际返回。
                withContext(NonCancellable) {
                    remote.ulistPage(logged.account.auth.id, page, token)
                }
            } catch (error: VndbError) {
                // 调用方已取消时连失败/Partial 也不得发布。
                currentCoroutineContext().ensureActive()
                return MinePageResult.Failed(error)
            }
            currentCoroutineContext().ensureActive()
            return MinePageResult.Page(result)
        } finally {
            mineRequestMutex.unlock()
        }
    }

    suspend fun loadBaseline(vnId: String): VndbOutcome<ListBaseline?> {
        if (!VndbRoutes.isValidVnId(vnId)) return VndbOutcome.Failure(VndbError.InvalidInput)
        lateinit var logged: AccountSession.LoggedIn
        var revision = 0L
        synchronized(stateLock) {
            val current = loggedInLocked() ?: return VndbOutcome.Failure(VndbError.Unauthorized)
            if (!current.account.access.canRead) return VndbOutcome.Failure(VndbError.Forbidden)
            logged = current
            revision = baselineRevisionLocked(vnId)
        }
        val generation = logged.generation
        val baseline = try {
            remote.baseline(logged.account.auth.id, vnId)
        } catch (error: VndbError) {
            return synchronized(stateLock) {
                if (!isLoggedGenerationCurrentLocked(generation)) {
                    VndbOutcome.Stale
                } else {
                    VndbOutcome.Failure(error)
                }
            }
        }
        return synchronized(stateLock) {
            if (!isLoggedGenerationCurrentLocked(generation) || baselineRevisionLocked(vnId) != revision) {
                VndbOutcome.Stale
            } else {
                // 发布即推进 revision：更早发起、更晚返回的 load/confirmReread 结果不得覆盖本次发布。
                bumpBaselineRevisionLocked(vnId)
                _baselines.value = _baselines.value + (vnId to baseline)
                _staleVnIds.value = _staleVnIds.value - vnId
                VndbOutcome.Success(baseline)
            }
        }
    }

    suspend fun patchAndReread(vnId: String, draft: FavoriteDraft): VndbOutcome<WriteResult> {
        if (!VndbRoutes.isValidVnId(vnId)) return VndbOutcome.Failure(VndbError.InvalidInput)
        val logged: AccountSession.LoggedIn
        val token: String
        synchronized(stateLock) {
            val current = loggedInLocked() ?: return VndbOutcome.Failure(VndbError.Unauthorized)
            if (!current.account.access.canRead || !current.account.access.canWrite) {
                return VndbOutcome.Failure(VndbError.Forbidden)
            }
            logged = current
            token = tokenCache.get() ?: return VndbOutcome.Failure(VndbError.Unauthorized)
        }
        val generation = logged.generation
        if (!writeInFlight.compareAndSet(false, true)) return VndbOutcome.Success(WriteResult.Busy)
        try {
            val table = synchronized(stateLock) { _labels.value } ?: when (val loaded = loadLabels()) {
                is VndbOutcome.Success -> loaded.value
                VndbOutcome.Stale -> return VndbOutcome.Stale
                is VndbOutcome.Failure -> return VndbOutcome.Failure(loaded.error)
            }
            val baseline = synchronized(stateLock) {
                if (!isLoggedGenerationCurrentLocked(generation)) return VndbOutcome.Stale
                if (!_baselines.value.containsKey(vnId)) return VndbOutcome.Failure(VndbError.InvalidInput)
                _baselines.value[vnId]
            }
            val patch = when (val plan = buildPatch(baseline, draft, table)) {
                PatchPlan.Invalid -> return VndbOutcome.Failure(VndbError.InvalidInput)
                PatchPlan.NoChange -> return VndbOutcome.Success(WriteResult.NoChange)
                is PatchPlan.Ready -> plan.patch
            }
            try {
                // 阻塞传输一旦发起，取消不得让真实返回的 204 跳过重读与收尾。
                withContext(NonCancellable) {
                    remote.patchUlist(vnId, patch, token)
                }
            } catch (error: VndbError) {
                return synchronized(stateLock) {
                    if (!isLoggedGenerationCurrentLocked(generation)) {
                        VndbOutcome.Stale
                    } else {
                        VndbOutcome.Failure(error)
                    }
                }
            }
            // 204 已确认写入：重读与收尾不可取消，避免调用方取消后留下看似已确认的旧基线。
            return withContext(NonCancellable) {
                synchronized(stateLock) {
                    if (!isLoggedGenerationCurrentLocked(generation)) return@withContext VndbOutcome.Stale
                }
                val refreshed = try {
                    remote.baseline(logged.account.auth.id, vnId, token)
                } catch (error: VndbError) {
                    return@withContext synchronized(stateLock) {
                        if (!isLoggedGenerationCurrentLocked(generation)) {
                            VndbOutcome.Stale
                        } else {
                            bumpBaselineRevisionLocked(vnId)
                            _staleVnIds.value = _staleVnIds.value + vnId
                            VndbOutcome.Success(WriteResult.WrittenUnverified)
                        }
                    }
                }
                synchronized(stateLock) {
                    when {
                        !isLoggedGenerationCurrentLocked(generation) -> VndbOutcome.Stale
                        refreshed == null -> {
                            bumpBaselineRevisionLocked(vnId)
                            _staleVnIds.value = _staleVnIds.value + vnId
                            VndbOutcome.Success(WriteResult.WrittenUnverified)
                        }
                        else -> {
                            bumpBaselineRevisionLocked(vnId)
                            _baselines.value = _baselines.value + (vnId to refreshed)
                            _staleVnIds.value = _staleVnIds.value - vnId
                            _writeVersion.value = _writeVersion.value + 1
                            // 已提交的写回优先于任何写前发起的列表加载或续读。
                            mineAttempt += 1
                            mineContinuation = null
                            if (baseline == null) {
                                _mineStale.value = true
                            } else {
                                _mine.value = _mine.value.map { entry ->
                                    if (entry.id == vnId) {
                                        entry.copy(
                                            vote = refreshed.vote,
                                            labels = refreshed.labels,
                                            lastmod = refreshed.lastmod,
                                            voted = refreshed.voted,
                                        )
                                    } else {
                                        entry
                                    }
                                }
                            }
                            VndbOutcome.Success(WriteResult.Committed(refreshed))
                        }
                    }
                }
            }
        } finally {
            writeInFlight.set(false)
        }
    }

    fun markBaselineStale(vnId: String) {
        synchronized(stateLock) {
            bumpBaselineRevisionLocked(vnId)
            _staleVnIds.value = _staleVnIds.value + vnId
        }
    }

    /**
     * 写回已确认但重读失败后的“只重读”入口：不发送 PATCH，也不重复保存。
     *
     * 与 loadBaseline 共用 baselineRevision 栅栏：发起时记录 revision，发布结果（含远程 null
     * 标 stale）前在 stateLock 内复核 generation 与 revision 并推进 revision，使更早发起、
     * 更晚返回的读取或重读不得覆盖本次结果，也避免旧读取清掉本次标出的 stale。
     * 非 null 结果会就地更新 _mine 或把 _mineStale 置 true，因此在同一临界区按 patchAndReread
     * 既有约定推进 mineAttempt 并清空 mineContinuation，作废此前发起的 loadMine/retryMine；
     * 远程 null 只标 baseline stale，不触碰 mine 状态，不参与 mineAttempt 栅栏。
     * 失败路径未发布任何状态，沿用既有约定：仅代际变化返回 Stale，否则 Failure。
     */
    suspend fun confirmReread(vnId: String): VndbOutcome<ListBaseline?> {
        if (!VndbRoutes.isValidVnId(vnId)) return VndbOutcome.Failure(VndbError.InvalidInput)
        lateinit var logged: AccountSession.LoggedIn
        var generation = 0L
        var revision = 0L
        synchronized(stateLock) {
            val current = loggedInLocked() ?: return VndbOutcome.Failure(VndbError.Unauthorized)
            if (!current.account.access.canRead) return VndbOutcome.Failure(VndbError.Forbidden)
            logged = current
            generation = sessionStore.currentGeneration()
            revision = baselineRevisionLocked(vnId)
        }
        return try {
            val refreshed = remote.baseline(logged.account.auth.id, vnId)
            synchronized(stateLock) {
                when {
                    !isLoggedGenerationCurrentLocked(generation) ||
                        baselineRevisionLocked(vnId) != revision -> VndbOutcome.Stale
                    refreshed == null -> {
                        // 远程 null 同样是一次 fence：标 stale 并推进 revision，旧读取不得借此清掉 stale。
                        bumpBaselineRevisionLocked(vnId)
                        _staleVnIds.value = _staleVnIds.value + vnId
                        VndbOutcome.Success(null)
                    }
                    else -> {
                        val wasInList = _baselines.value[vnId] != null
                        // 同一把 stateLock 内原子完成 fence 与全部发布，避免部分提交被并发读取观察到。
                        bumpBaselineRevisionLocked(vnId)
                        _baselines.value = _baselines.value + (vnId to refreshed)
                        _staleVnIds.value = _staleVnIds.value - vnId
                        _writeVersion.value = _writeVersion.value + 1
                        // 只重读结果与已提交写回同等优先：作废此前发起的列表加载与续读。
                        mineAttempt += 1
                        mineContinuation = null
                        if (wasInList) {
                            _mine.value = _mine.value.map { entry ->
                                if (entry.id == vnId) {
                                    entry.copy(
                                        vote = refreshed.vote,
                                        labels = refreshed.labels,
                                        lastmod = refreshed.lastmod,
                                        voted = refreshed.voted,
                                    )
                                } else {
                                    entry
                                }
                            }
                        } else {
                            _mineStale.value = true
                        }
                        VndbOutcome.Success(refreshed)
                    }
                }
            }
        } catch (error: VndbError) {
            synchronized(stateLock) {
                if (!isLoggedGenerationCurrentLocked(generation)) {
                    VndbOutcome.Stale
                } else {
                    VndbOutcome.Failure(error)
                }
            }
        }
    }

    suspend fun loadCover(url: String): ByteArray? = withContext(Dispatchers.IO) {
        coverCache.get(url) ?: coverLoader.load(url)?.also { coverCache.put(url, it) }
    }

    companion object {
        fun create(context: Context): VndbRepository =
            assemble(VndbTokenStore.create(context.applicationContext), VndbApiClient::production)

        internal fun create(
            context: Context,
            transport: VndbTransport,
            tokenStore: VndbTokenPersistence = VndbTokenStore.create(context.applicationContext),
            ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
        ): VndbRepository = assemble(tokenStore) { provider ->
            VndbApiClient(transport, provider, ioDispatcher)
        }

        private fun assemble(
            tokenStore: VndbTokenPersistence,
            createRemote: (() -> String?) -> VndbRemote,
        ): VndbRepository {
            lateinit var created: VndbRepository
            val remote = createRemote { created.currentTokenForTest() }
            created = VndbRepository(remote, tokenStore)
            return created
        }
    }
}
