package com.lwq.baoku.feature.vndb.data

import com.lwq.baoku.feature.vndb.api.AuthInfo
import com.lwq.baoku.feature.vndb.api.LabelTable
import com.lwq.baoku.feature.vndb.api.ListBaseline
import com.lwq.baoku.feature.vndb.api.ListLabel
import com.lwq.baoku.feature.vndb.api.NetworkFailureKind
import com.lwq.baoku.feature.vndb.api.UlistEntry
import com.lwq.baoku.feature.vndb.api.UlistPage
import com.lwq.baoku.feature.vndb.api.UlistPatch
import com.lwq.baoku.feature.vndb.api.UserLabel
import com.lwq.baoku.feature.vndb.api.VnDetail
import com.lwq.baoku.feature.vndb.api.VnSummary
import com.lwq.baoku.feature.vndb.api.VndbError
import com.lwq.baoku.feature.vndb.api.VndbRemote
import com.lwq.baoku.feature.vndb.auth.AccountSession
import com.lwq.baoku.feature.vndb.auth.VndbSessionStore
import com.lwq.baoku.feature.vndb.auth.VndbTokenPersistence
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VndbRepositoryReadTest {
    private class FakeStore(value: String?) : VndbTokenPersistence {
        @Volatile
        var value: String? = value

        @Volatile
        var writeResult = true

        @Volatile
        var clearResult = true

        @Volatile
        var readGate: CountDownLatch? = null

        @Volatile
        var writeGate: CountDownLatch? = null

        @Volatile
        var clearGate: CountDownLatch? = null

        private val readFailureOnce = AtomicReference<Throwable?>(null)
        val readCalls = AtomicInteger()
        val writeCalls = AtomicInteger()
        val clearCalls = AtomicInteger()
        val readEntered = CompletableDeferred<Unit>()
        val writeEntered = CompletableDeferred<Unit>()
        val gatedWriteEntered = CompletableDeferred<Unit>()
        val clearEntered = CompletableDeferred<Unit>()

        fun failNextRead(error: Throwable) {
            readFailureOnce.set(error)
        }

        override fun read(): String? {
            readCalls.incrementAndGet()
            val snapshot = value
            readEntered.complete(Unit)
            readGate?.await()
            readFailureOnce.getAndSet(null)?.let { throw it }
            return snapshot
        }

        override fun write(token: String): Boolean {
            writeCalls.incrementAndGet()
            writeEntered.complete(Unit)
            writeGate?.let { gate ->
                gatedWriteEntered.complete(Unit)
                gate.await()
            }
            if (!writeResult) return false
            value = token
            return true
        }

        override fun clear(): Boolean {
            clearCalls.incrementAndGet()
            clearEntered.complete(Unit)
            clearGate?.await()
            if (!clearResult) return false
            value = null
            return true
        }
    }

    private class FakeRemote : VndbRemote {
        var authHandler: suspend (String) -> AuthInfo = {
            AuthInfo("u12345", "example_user", listOf("listread", "listwrite"))
        }
        var searchHandler: suspend (String) -> List<VnSummary> = { emptyList() }
        var detailHandler: suspend (String) -> VnDetail? = { null }
        var pageHandler: suspend (String, Int) -> UlistPage = { _, _ -> UlistPage(emptyList(), false) }
        var baselineHandler: suspend (String, String) -> ListBaseline? = { _, _ -> null }
        var labelsHandler: suspend () -> LabelTable = { LabelTable(emptyList()) }
        var patchHandler: suspend (String, UlistPatch) -> Unit = { _, _ -> }
        val calls = mutableListOf<String>()
        val pages = mutableListOf<Pair<String, Int>>()

        override suspend fun authInfo(token: String): AuthInfo {
            calls += "authInfo"
            return authHandler(token)
        }
        override suspend fun searchVn(query: String): List<VnSummary> {
            calls += "search:$query"
            return searchHandler(query)
        }
        override suspend fun vnDetail(vnId: String): VnDetail? {
            calls += "detail:$vnId"
            return detailHandler(vnId)
        }
        override suspend fun ulistPage(user: String, page: Int, token: String?): UlistPage {
            calls += "page:$page"
            pages += user to page
            return pageHandler(user, page)
        }
        override suspend fun baseline(user: String, vnId: String, token: String?): ListBaseline? {
            calls += "baseline:$vnId"
            return baselineHandler(user, vnId)
        }
        override suspend fun labels(): LabelTable {
            calls += "labels"
            return labelsHandler()
        }
        override suspend fun patchUlist(vnId: String, patch: UlistPatch, token: String) {
            calls += "patch:$vnId"
            patchHandler(vnId, patch)
        }
    }

    private val summary = VnSummary("v17", "沙耶之歌", null, null, null, null, null)
    private val detail = VnDetail(
        id = "v17",
        title = "沙耶之歌",
        alttitle = "Saya no Uta",
        released = "2003-01-01",
        rating = 8.5,
        votecount = 100,
        lengthMinutes = 120,
        description = "简介",
        image = null,
        developers = listOf("Nitro+"),
        tags = emptyList(),
    )
    private fun entry(id: String) = UlistEntry(id, null, emptyList(), null, null, null, summary.copy(id = id))

    @Test
    fun initializeReadsStoredTokenAndEstablishesAccount() = runBlocking {
        val remote = FakeRemote()
        val store = FakeStore("old-token")
        val repo = VndbRepository(remote, store)
        repo.initialize()
        val session = repo.session.value as AccountSession.LoggedIn
        assertEquals("u12345", session.account.auth.id)
        assertTrue(session.account.access.canRead)
        assertTrue(session.account.access.canWrite)
        assertEquals(1L, session.generation)
        assertTrue(repo.hasStoredToken.value)
    }

    @Test
    fun failedVerificationDoesNotOverwriteOldTokenOrSession() = runBlocking {
        val remote = FakeRemote()
        val store = FakeStore("old-token")
        val repo = VndbRepository(remote, store)
        repo.initialize()
        remote.authHandler = { throw VndbError.Unauthorized }
        val outcome = repo.verifyAndSave("bad-token")
        assertEquals(VndbOutcome.Failure(VndbError.Unauthorized), outcome)
        assertEquals("old-token", store.value)
        val session = repo.session.value as AccountSession.LoggedIn
        assertEquals("u12345", session.account.auth.id)
        assertEquals(1L, session.generation)
        assertEquals("old-token", repo.currentTokenForTest())
        assertTrue(repo.hasStoredToken.value)
    }

    @Test
    fun successfulVerificationWritesOnlyAfterAuthAndClearsOldPersonalCaches() = runBlocking {
        val remote = FakeRemote()
        val store = FakeStore("old-token")
        val repo = VndbRepository(remote, store)
        repo.initialize()
        repo.loadLabels()
        remote.authHandler = { AuthInfo("u999", "new_user", listOf("listread")) }
        val outcome = repo.verifyAndSave("new-token")
        assertTrue(outcome is VndbOutcome.Success)
        assertEquals("new-token", store.value)
        assertNull(repo.labels.value)
        val session = repo.session.value as AccountSession.LoggedIn
        assertEquals("u999", session.account.auth.id)
        assertEquals(2L, session.generation)

        remote.authHandler = { AuthInfo("u1000", "another", listOf("listread")) }
        store.writeResult = false
        assertEquals(
            VndbOutcome.Failure(VndbError.StorageFailure),
            repo.verifyAndSave("another-token"),
        )
        assertEquals("new-token", store.value)
        assertEquals("new-token", repo.currentTokenForTest())
        assertTrue(repo.hasStoredToken.value)
        val unchanged = repo.session.value as AccountSession.LoggedIn
        assertEquals("u999", unchanged.account.auth.id)
        assertEquals(2L, unchanged.generation)
    }

    @Test
    fun publicSearchReturnsSuccessAfterAccountClearDuringRequest() = runBlocking {
        val remote = FakeRemote()
        val entered = CompletableDeferred<Unit>()
        val gate = CompletableDeferred<Unit>()
        remote.searchHandler = { entered.complete(Unit); gate.await(); listOf(summary) }
        val repo = VndbRepository(remote, FakeStore("old-token"))
        repo.initialize()
        val pending = async { repo.search("沙耶") }
        withTimeout(5_000) { entered.await() }
        repo.clearAccount()
        gate.complete(Unit)
        assertEquals(VndbOutcome.Success(listOf(summary)), pending.await())
        assertTrue(repo.session.value is AccountSession.LoggedOut)
        assertNull(repo.labels.value)
    }

    @Test
    fun publicSearchReturnsOriginalErrorAfterAccountSwitchDuringRequest() = runBlocking {
        val remote = FakeRemote()
        val entered = CompletableDeferred<Unit>()
        val gate = CompletableDeferred<Unit>()
        val error = VndbError.HttpFailure(503)
        remote.searchHandler = { entered.complete(Unit); gate.await(); throw error }
        val repo = VndbRepository(remote, FakeStore("old-token"))
        repo.initialize()
        val pending = async { repo.search("沙耶") }
        withTimeout(5_000) { entered.await() }
        remote.authHandler = { AuthInfo("u999", "new_user", listOf("listread")) }
        assertTrue(repo.verifyAndSave("new-token") is VndbOutcome.Success)
        gate.complete(Unit)
        assertEquals(VndbOutcome.Failure(error), pending.await())
        assertTrue(repo.session.value is AccountSession.LoggedIn)
    }

    @Test
    fun publicDetailReturnsSuccessAfterAccountClearDuringRequest() = runBlocking {
        val remote = FakeRemote()
        val entered = CompletableDeferred<Unit>()
        val gate = CompletableDeferred<Unit>()
        remote.detailHandler = { entered.complete(Unit); gate.await(); detail }
        val repo = VndbRepository(remote, FakeStore("old-token"))
        repo.initialize()
        val pending = async { repo.detail("v17") }
        withTimeout(5_000) { entered.await() }
        repo.clearAccount()
        gate.complete(Unit)
        assertEquals(VndbOutcome.Success(detail), pending.await())
        assertTrue(repo.session.value is AccountSession.LoggedOut)
        assertTrue(repo.baselines.value.isEmpty())
    }

    @Test
    fun publicDetailReturnsOriginalErrorAfterAccountSwitchDuringRequest() = runBlocking {
        val remote = FakeRemote()
        val entered = CompletableDeferred<Unit>()
        val gate = CompletableDeferred<Unit>()
        val error = VndbError.NetworkFailure(NetworkFailureKind.Timeout)
        remote.detailHandler = { entered.complete(Unit); gate.await(); throw error }
        val repo = VndbRepository(remote, FakeStore("old-token"))
        repo.initialize()
        val pending = async { repo.detail("v17") }
        withTimeout(5_000) { entered.await() }
        remote.authHandler = { AuthInfo("u999", "new_user", listOf("listread")) }
        assertTrue(repo.verifyAndSave("new-token") is VndbOutcome.Success)
        gate.complete(Unit)
        assertEquals(VndbOutcome.Failure(error), pending.await())
        assertTrue(repo.session.value is AccountSession.LoggedIn)
    }

    @Test
    fun invalidVnIdNeverReachesNetwork() = runBlocking {
        val remote = FakeRemote()
        val repo = VndbRepository(remote, FakeStore(null))
        assertEquals(VndbOutcome.Failure(VndbError.InvalidInput), repo.detail("v17/../x"))
        assertTrue(remote.calls.isEmpty())
    }

    @Test
    fun labelsAreCachedUntilForcedAndClearedWithAccount() = runBlocking {
        val remote = FakeRemote()
        remote.labelsHandler = { LabelTable(emptyList()) }
        val repo = VndbRepository(remote, FakeStore("old-token"))
        repo.initialize()
        repo.loadLabels()
        repo.loadLabels()
        assertEquals(1, remote.calls.count { it == "labels" })
        repo.loadLabels(force = true)
        assertEquals(2, remote.calls.count { it == "labels" })
        repo.clearAccount()
        assertNull(repo.labels.value)
        assertEquals(VndbOutcome.Failure(VndbError.Unauthorized), repo.loadLabels())
    }

    @Test
    fun mineLoadsAllPagesWithExplicitUserAndMergesLatestDuplicate() = runBlocking {
        val remote = FakeRemote()
        remote.pageHandler = { _, page ->
            if (page == 1) UlistPage(listOf(entry("v1"), entry("v2")), true)
            else UlistPage(listOf(entry("v2").copy(vote = 85), entry("v3")), false)
        }
        val repo = VndbRepository(remote, FakeStore("old-token"))
        repo.initialize()
        val result = repo.loadMine()
        assertTrue(result is VndbOutcome.Success)
        val load = (result as VndbOutcome.Success).value as MineLoad.Complete
        assertEquals(listOf("v1", "v2", "v3"), load.entries.map { it.id })
        assertEquals(85, load.entries.first { it.id == "v2" }.vote)
        assertEquals(listOf("u12345" to 1, "u12345" to 2), remote.pages)
        assertEquals(load.entries, repo.mine.value)
    }

    @Test
    fun laterPageFailureKeepsLoadedEntriesAndRetryOnlyRequestsFailedPage() = runBlocking {
        val remote = FakeRemote()
        remote.pageHandler = { _, page ->
            if (page == 1) UlistPage(listOf(entry("v1")), true)
            else throw VndbError.NetworkFailure(NetworkFailureKind.Timeout)
        }
        val repo = VndbRepository(remote, FakeStore("old-token"))
        repo.initialize()
        val first = repo.loadMine() as VndbOutcome.Success
        val partial = first.value as MineLoad.Partial
        assertEquals(listOf("v1"), partial.entries.map { it.id })
        assertEquals(2, partial.failedPage)
        assertEquals(VndbError.NetworkFailure(NetworkFailureKind.Timeout), partial.error)
        assertEquals(listOf("v1"), repo.mine.value.map { it.id })

        remote.pageHandler = { _, page ->
            if (page == 2) UlistPage(listOf(entry("v2")), false) else error("page 1 must not be requested")
        }
        val retry = repo.retryMine(partial.entries, partial.failedPage) as VndbOutcome.Success
        val complete = retry.value as MineLoad.Complete
        assertEquals(listOf("v1", "v2"), complete.entries.map { it.id })
        assertEquals(listOf("u12345" to 1, "u12345" to 2, "u12345" to 2), remote.pages)
    }

    @Test
    fun baselinePublishesEmptyAsLoadedAndPermissionsGateBeforeNetwork() = runBlocking {
        val remote = FakeRemote()
        remote.baselineHandler = { _, vnId ->
            if (vnId == "v17") null else ListBaseline(vnId, 85, listOf(ListLabel(2, "Finished")), null, null)
        }
        val repo = VndbRepository(remote, FakeStore("old-token"))
        repo.initialize()
        assertEquals(VndbOutcome.Success(null), repo.loadBaseline("v17"))
        assertTrue(repo.baselines.value.containsKey("v17"))
        val loaded = repo.loadBaseline("v18") as VndbOutcome.Success
        assertEquals(85, loaded.value!!.vote)
        assertEquals(85, repo.baselines.value["v18"]!!.vote)

        val readOnly = FakeRemote()
        readOnly.authHandler = { AuthInfo("u12345", "example_user", listOf("listwrite")) }
        val gated = VndbRepository(readOnly, FakeStore("old-token"))
        gated.initialize()
        assertEquals(VndbOutcome.Failure(VndbError.Forbidden), gated.loadBaseline("v17"))
        assertEquals(VndbOutcome.Failure(VndbError.Forbidden), gated.loadMine())
        assertTrue(readOnly.calls.none { it.startsWith("baseline") || it.startsWith("page") })
    }

    @Test
    fun initializeOldReadCannotOverwriteSuccessfulVerification() = runBlocking {
        val remote = FakeRemote()
        val store = FakeStore("old-token")
        val oldAuthEntered = CompletableDeferred<Unit>()
        val oldAuthGate = CompletableDeferred<Unit>()
        remote.authHandler = { token ->
            if (token == "new-token") {
                AuthInfo("u-new", "new_user", listOf("listread", "listwrite"))
            } else {
                oldAuthEntered.complete(Unit)
                oldAuthGate.await()
                AuthInfo("u-old", "old_user", listOf("listread", "listwrite"))
            }
        }
        val repo = VndbRepository(remote, store)
        val init = async(Dispatchers.Default) { repo.initialize() }
        try {
            withTimeout(5_000) { oldAuthEntered.await() }
            val saved = repo.verifyAndSave("new-token")
            assertTrue(saved is VndbOutcome.Success)
            assertEquals("new-token", repo.currentTokenForTest())
        } finally {
            oldAuthGate.complete(Unit)
        }
        withTimeout(5_000) { init.await() }

        assertEquals("new-token", store.value)
        assertEquals("new-token", repo.currentTokenForTest())
        assertTrue(repo.hasStoredToken.value)
        val session = repo.session.value as AccountSession.LoggedIn
        assertEquals("u-new", session.account.auth.id)
        assertEquals(1L, session.generation)
    }

    @Test
    fun clearDuringInFlightVerificationWinsAndSaveDoesNotResurrect() = runBlocking {
        val remote = FakeRemote()
        val store = FakeStore("old-token")
        val repo = VndbRepository(remote, store)
        repo.initialize()
        remote.authHandler = { AuthInfo("u-new", "new_user", listOf("listread")) }
        val writeGate = CountDownLatch(1)
        store.writeGate = writeGate

        val save = async(Dispatchers.Default) { repo.verifyAndSave("new-token") }
        try {
            withTimeout(5_000) { store.writeEntered.await() }
        } catch (error: Throwable) {
            writeGate.countDown()
            throw error
        }
        val clear = async(Dispatchers.Default) { repo.clearAccount() }
        try {
            withTimeout(5_000) {
                while (repo.session.value !is AccountSession.LoggedOut) yield()
            }
            assertNull(repo.currentTokenForTest())
            assertFalse(repo.hasStoredToken.value)
        } finally {
            writeGate.countDown()
        }

        assertEquals(VndbOutcome.Stale, withTimeout(5_000) { save.await() })
        assertTrue(withTimeout(5_000) { clear.await() })
        assertTrue(repo.session.value is AccountSession.LoggedOut)
        assertNull(repo.currentTokenForTest())
        assertFalse(repo.hasStoredToken.value)
        assertNull(store.value)
    }

    @Test
    fun clearWhileVerificationAuthIsPendingSkipsStorageWrite() = runBlocking {
        val remote = FakeRemote()
        val store = FakeStore("old-token")
        val repo = VndbRepository(remote, store)
        repo.initialize()
        val authEntered = CompletableDeferred<Unit>()
        val authGate = CompletableDeferred<Unit>()
        remote.authHandler = {
            authEntered.complete(Unit)
            authGate.await()
            AuthInfo("u-new", "new_user", listOf("listread"))
        }

        val save = async(Dispatchers.Default) { repo.verifyAndSave("new-token") }
        try {
            withTimeout(5_000) { authEntered.await() }
            assertTrue(repo.clearAccount())
        } finally {
            authGate.complete(Unit)
        }

        assertEquals(VndbOutcome.Stale, withTimeout(5_000) { save.await() })
        assertEquals(0, store.writeCalls.get())
        assertNull(store.value)
        assertTrue(repo.session.value is AccountSession.LoggedOut)
        assertNull(repo.currentTokenForTest())
        assertFalse(repo.hasStoredToken.value)
    }

    @Test
    fun concurrentSavesCommitExactlyOneToken() = runBlocking {
        val remote = FakeRemote()
        val store = FakeStore("old-token")
        val repo = VndbRepository(remote, store)
        repo.initialize()
        val authAEntered = CompletableDeferred<Unit>()
        val authBEntered = CompletableDeferred<Unit>()
        val authAGate = CompletableDeferred<Unit>()
        val authBGate = CompletableDeferred<Unit>()
        remote.authHandler = { token ->
            when (token) {
                "token-A" -> {
                    authAEntered.complete(Unit)
                    authAGate.await()
                    AuthInfo("u-A", "a", listOf("listread"))
                }
                "token-B" -> {
                    authBEntered.complete(Unit)
                    authBGate.await()
                    AuthInfo("u-B", "b", listOf("listread"))
                }
                else -> error("unexpected token")
            }
        }

        val saveA = async(Dispatchers.Default) { repo.verifyAndSave("token-A") }
        val saveB = async(Dispatchers.Default) { repo.verifyAndSave("token-B") }
        try {
            withTimeout(5_000) {
                authAEntered.await()
                authBEntered.await()
            }
        } finally {
            authAGate.complete(Unit)
            authBGate.complete(Unit)
        }
        val outcomes = listOf(
            "token-A" to withTimeout(5_000) { saveA.await() },
            "token-B" to withTimeout(5_000) { saveB.await() },
        )

        val successes = outcomes.filter { it.second is VndbOutcome.Success }
        val stales = outcomes.filter { it.second == VndbOutcome.Stale }
        assertEquals(1, successes.size)
        assertEquals(1, stales.size)
        val winner = successes.single().first
        val winnerId = if (winner == "token-A") "u-A" else "u-B"
        assertEquals(winner, store.value)
        assertEquals(winner, repo.currentTokenForTest())
        assertTrue(repo.hasStoredToken.value)
        val session = repo.session.value as AccountSession.LoggedIn
        assertEquals(winnerId, session.account.auth.id)
        assertEquals(2L, session.generation)
        assertEquals(1, store.writeCalls.get())
    }

    @Test
    fun cancelledVerificationStillCommitsAfterWriteBegan() = runBlocking {
        val remote = FakeRemote()
        val store = FakeStore("old-token")
        val repo = VndbRepository(remote, store)
        repo.initialize()
        remote.authHandler = { AuthInfo("u-new", "new_user", listOf("listread")) }
        val writeGate = CountDownLatch(1)
        store.writeGate = writeGate

        val save = async(Dispatchers.Default) { repo.verifyAndSave("new-token") }
        try {
            withTimeout(5_000) { store.writeEntered.await() }
        } finally {
            save.cancel()
            writeGate.countDown()
        }
        withTimeout(5_000) { save.join() }

        val session = repo.session.value as AccountSession.LoggedIn
        assertEquals("u-new", session.account.auth.id)
        assertEquals(2L, session.generation)
        assertEquals("new-token", store.value)
        assertEquals("new-token", repo.currentTokenForTest())
        assertTrue(repo.hasStoredToken.value)
    }

    @Test
    fun labelsUseRequestLoggedGenerationAndStayOutOfCacheAfterAccountSwitch() = runBlocking {
        val remote = FakeRemote()
        val sessionStore = VndbSessionStore()
        val repo = VndbRepository(remote, FakeStore("old-token"), sessionStore)
        repo.initialize()
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        remote.labelsHandler = {
            entered.complete(Unit)
            release.await()
            LabelTable(listOf(UserLabel(2, "Finished", false)))
        }

        val outcome = callAcrossSessionSwitch(sessionStore, entered, release) {
            repo.loadLabels(force = true)
        }

        assertEquals(VndbOutcome.Stale, outcome)
        assertNull(repo.labels.value)
    }

    @Test
    fun baselineUsesRequestLoggedGenerationAndNeverCachesAcrossAccountSwitch() = runBlocking {
        val remote = FakeRemote()
        val sessionStore = VndbSessionStore()
        val repo = VndbRepository(remote, FakeStore("old-token"), sessionStore)
        repo.initialize()
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        remote.baselineHandler = { _, vnId ->
            entered.complete(Unit)
            release.await()
            ListBaseline(vnId, 85, listOf(ListLabel(2, "Finished")), null, null)
        }

        val outcome = callAcrossSessionSwitch(sessionStore, entered, release) {
            repo.loadBaseline("v17")
        }

        assertEquals(VndbOutcome.Stale, outcome)
        assertTrue(repo.baselines.value.isEmpty())
    }

    @Test
    fun clearAccountClearsMemoryBeforeSuspendingAndSurvivesCancellation() = runBlocking {
        val remote = FakeRemote()
        remote.pageHandler = { _, _ -> UlistPage(listOf(entry("v1")), false) }
        val store = FakeStore("old-token")
        val repo = VndbRepository(remote, store)
        repo.initialize()
        assertTrue(repo.loadLabels() is VndbOutcome.Success)
        assertTrue(repo.loadMine() is VndbOutcome.Success)
        assertTrue(repo.loadBaseline("v17") is VndbOutcome.Success)
        val clearGate = CountDownLatch(1)
        store.clearGate = clearGate

        val clear = async(Dispatchers.Default) { repo.clearAccount() }
        try {
            withTimeout(5_000) { store.clearEntered.await() }
            assertTrue(repo.session.value is AccountSession.LoggedOut)
            assertNull(repo.currentTokenForTest())
            assertFalse(repo.hasStoredToken.value)
            assertNull(repo.labels.value)
            assertTrue(repo.mine.value.isEmpty())
            assertTrue(repo.baselines.value.isEmpty())
            assertTrue(repo.staleVnIds.value.isEmpty())
        } finally {
            clear.cancel()
            clearGate.countDown()
        }
        withTimeout(5_000) { clear.join() }
        assertTrue(repo.session.value is AccountSession.LoggedOut)
        assertNull(repo.currentTokenForTest())
        assertFalse(repo.hasStoredToken.value)
        assertNull(repo.labels.value)
        assertTrue(repo.mine.value.isEmpty())
        assertTrue(repo.baselines.value.isEmpty())
        assertNull(store.value)
    }

    @Test
    fun initializeDuringPendingDiskClearDoesNotResurrectAccount() = runBlocking {
        val remote = FakeRemote()
        val store = FakeStore(null)
        val repo = VndbRepository(remote, store)
        remote.authHandler = { AuthInfo("u-old", "old_user", listOf("listread", "listwrite")) }
        assertTrue(repo.verifyAndSave("old-token") is VndbOutcome.Success)
        val clearGate = CountDownLatch(1)
        val readGate = CountDownLatch(1)
        store.clearGate = clearGate
        val clear = async(Dispatchers.Default) { repo.clearAccount() }
        try {
            withTimeout(5_000) { store.clearEntered.await() }
            assertTrue(repo.session.value is AccountSession.LoggedOut)
            assertNull(repo.currentTokenForTest())
            assertFalse(repo.hasStoredToken.value)
            assertEquals("old-token", store.value)

            store.readGate = readGate
            val init = async(Dispatchers.Default) { repo.initialize() }
            try {
                withTimeoutOrNull(500) { store.readEntered.await() }
            } finally {
                clearGate.countDown()
            }
            assertTrue(withTimeout(5_000) { clear.await() })
            readGate.countDown()
            withTimeout(5_000) { init.await() }

            assertTrue(repo.session.value is AccountSession.LoggedOut)
            assertNull(repo.currentTokenForTest())
            assertFalse(repo.hasStoredToken.value)
            assertNull(store.value)
        } finally {
            clearGate.countDown()
            readGate.countDown()
        }
    }

    @Test
    fun initializeQueuedBeforePendingDiskClearDoesNotResurrectAccount() = runBlocking {
        val remote = FakeRemote()
        val store = FakeStore(null)
        val repo = VndbRepository(remote, store)
        remote.authHandler = { AuthInfo("u-old", "old_user", listOf("listread", "listwrite")) }
        assertTrue(repo.verifyAndSave("seed") is VndbOutcome.Success)
        val writeGate = CountDownLatch(1)
        store.writeGate = writeGate
        val holder = async(Dispatchers.IO) { repo.verifyAndSave("holder") }
        try {
            withTimeout(5_000) { store.gatedWriteEntered.await() }
        } catch (error: Throwable) {
            writeGate.countDown()
            throw error
        }

        try {
            withContext(Dispatchers.IO) {
                val init = async(start = CoroutineStart.UNDISPATCHED) { repo.initialize() }
                val clear = async(start = CoroutineStart.UNDISPATCHED) { repo.clearAccount() }
                try {
                    assertTrue(repo.session.value is AccountSession.LoggedOut)
                    assertNull(repo.currentTokenForTest())
                    assertFalse(repo.hasStoredToken.value)
                } finally {
                    writeGate.countDown()
                }
                assertEquals(VndbOutcome.Stale, withTimeout(5_000) { holder.await() })
                assertTrue(withTimeout(5_000) { clear.await() })
                withTimeout(5_000) { init.await() }
            }
        } finally {
            writeGate.countDown()
        }

        assertNull(store.value)
        assertTrue(repo.session.value is AccountSession.LoggedOut)
        assertNull(repo.currentTokenForTest())
        assertFalse(repo.hasStoredToken.value)
    }

    @Test
    fun clearAccountReportsStoreFailureKeepsStoredTokenEntryForRetry() = runBlocking {
        val remote = FakeRemote()
        val store = FakeStore("old-token")
        val repo = VndbRepository(remote, store)
        repo.initialize()
        assertTrue(repo.loadLabels() is VndbOutcome.Success)
        store.clearResult = false

        assertFalse(repo.clearAccount())
        assertEquals("old-token", store.value)
        assertTrue(repo.session.value is AccountSession.LoggedOut)
        assertNull(repo.currentTokenForTest())
        assertTrue(repo.hasStoredToken.value)
        assertNull(repo.labels.value)

        store.clearResult = true
        assertTrue(repo.clearAccount())
        assertNull(store.value)
        assertFalse(repo.hasStoredToken.value)
        assertTrue(repo.session.value is AccountSession.LoggedOut)
        assertNull(repo.currentTokenForTest())
        assertNull(repo.labels.value)
    }

    @Test
    fun concurrentInitializeWaitsAndCanRetryAfterFirstIsCancelled() = runBlocking {
        val remote = FakeRemote()
        val store = FakeStore("old-token")
        val readGate = CountDownLatch(1)
        store.readGate = readGate
        val repo = VndbRepository(remote, store)
        val first = async(Dispatchers.Default) { repo.initialize() }
        try {
            withTimeout(5_000) { store.readEntered.await() }
            val second = async(Dispatchers.Default) { repo.initialize() }
            try {
                val secondFinishedEarly = withTimeoutOrNull(200) { second.join() }
                assertNull("second initialize must wait for the in-flight one", secondFinishedEarly)
            } finally {
                first.cancel()
                readGate.countDown()
            }
            withTimeout(5_000) { second.await() }

            assertTrue(store.readCalls.get() >= 2)
            val session = repo.session.value as AccountSession.LoggedIn
            assertEquals("u12345", session.account.auth.id)
            assertEquals(1L, session.generation)
            assertTrue(repo.hasStoredToken.value)
            assertEquals("old-token", repo.currentTokenForTest())
            assertEquals("old-token", store.value)
        } finally {
            first.cancel()
            readGate.countDown()
        }
    }

    @Test
    fun initializeRetriesAfterUnexpectedReadFailure() = runBlocking {
        val remote = FakeRemote()
        val store = FakeStore("old-token")
        store.failNextRead(IllegalStateException("read exploded"))
        val repo = VndbRepository(remote, store)

        val error = runCatching { repo.initialize() }.exceptionOrNull()
        assertTrue(error is IllegalStateException)
        withTimeout(5_000) { repo.initialize() }

        val session = repo.session.value as AccountSession.LoggedIn
        assertEquals("u12345", session.account.auth.id)
        assertEquals(1L, session.generation)
        assertTrue(repo.hasStoredToken.value)
        assertEquals("old-token", repo.currentTokenForTest())
    }

    @Test
    fun initializeAuthFailureCountsAsCompletedAndKeepsStoredToken() = runBlocking {
        val remote = FakeRemote()
        remote.authHandler = { throw VndbError.Unauthorized }
        val store = FakeStore("old-token")
        val repo = VndbRepository(remote, store)

        withTimeout(5_000) { repo.initialize() }
        assertTrue(repo.session.value is AccountSession.LoggedOut)
        assertTrue(repo.hasStoredToken.value)
        assertEquals("old-token", repo.currentTokenForTest())
        assertEquals("old-token", store.value)
        assertEquals(1, store.readCalls.get())

        remote.authHandler = { AuthInfo("u12345", "example_user", listOf("listread")) }
        repo.initialize()
        assertEquals(1, remote.calls.count { it == "authInfo" })
        assertEquals(1, store.readCalls.get())
        assertTrue(repo.session.value is AccountSession.LoggedOut)
    }

    @Test
    fun retryMineRejectsContinuationFromPreviousAccount() = runBlocking {
        val remote = FakeRemote()
        remote.pageHandler = { _, page ->
            if (page == 1) UlistPage(listOf(entry("v1")), true)
            else throw VndbError.NetworkFailure(NetworkFailureKind.Timeout)
        }
        val repo = VndbRepository(remote, FakeStore("old-token"))
        repo.initialize()
        val first = repo.loadMine() as VndbOutcome.Success
        val partial = first.value as MineLoad.Partial
        remote.authHandler = { AuthInfo("u-new", "new_user", listOf("listread")) }
        assertTrue(repo.verifyAndSave("new-token") is VndbOutcome.Success)
        val callsBefore = remote.calls.toList()
        val pagesBefore = remote.pages.toList()
        remote.pageHandler = { _, _ -> UlistPage(listOf(entry("injected")), false) }

        val result = repo.retryMine(partial.entries, partial.failedPage)

        assertEquals(VndbOutcome.Failure(VndbError.InvalidInput), result)
        assertEquals(callsBefore, remote.calls)
        assertEquals(pagesBefore, remote.pages)
        assertTrue(repo.mine.value.isEmpty())
    }

    @Test
    fun retryMineAcceptsOnlyExactActiveContinuation() = runBlocking {
        val remote = FakeRemote()
        remote.pageHandler = { _, page ->
            if (page == 1) UlistPage(listOf(entry("v1")), true)
            else throw VndbError.NetworkFailure(NetworkFailureKind.Timeout)
        }
        val repo = VndbRepository(remote, FakeStore("old-token"))
        repo.initialize()
        val first = repo.loadMine() as VndbOutcome.Success
        val partial = first.value as MineLoad.Partial
        val callsBefore = remote.calls.toList()

        assertEquals(
            VndbOutcome.Failure(VndbError.InvalidInput),
            repo.retryMine(partial.entries + entry("v99"), partial.failedPage),
        )
        assertEquals(
            VndbOutcome.Failure(VndbError.InvalidInput),
            repo.retryMine(partial.entries, 1),
        )
        assertEquals(
            VndbOutcome.Failure(VndbError.InvalidInput),
            repo.retryMine(emptyList(), partial.failedPage),
        )
        assertEquals(callsBefore, remote.calls)
        assertEquals(listOf("v1"), repo.mine.value.map { it.id })

        remote.pageHandler = { _, page ->
            if (page == 2) UlistPage(listOf(entry("v2")), false) else error("page 1 must not be requested")
        }
        val retry = repo.retryMine(partial.entries, partial.failedPage) as VndbOutcome.Success
        val complete = retry.value as MineLoad.Complete
        assertEquals(listOf("v1", "v2"), complete.entries.map { it.id })
    }

    @Test
    fun completedOrNewMineLoadInvalidatesOldContinuation() = runBlocking {
        val remote = FakeRemote()
        remote.pageHandler = { _, page ->
            if (page == 1) UlistPage(listOf(entry("v1")), true)
            else throw VndbError.NetworkFailure(NetworkFailureKind.Timeout)
        }
        val repo = VndbRepository(remote, FakeStore("old-token"))
        repo.initialize()
        val first = repo.loadMine() as VndbOutcome.Success
        val oldPartial = first.value as MineLoad.Partial

        remote.pageHandler = { _, _ -> UlistPage(listOf(entry("v9")), false) }
        val reload = (repo.loadMine() as VndbOutcome.Success).value as MineLoad.Complete
        assertEquals(listOf("v9"), reload.entries.map { it.id })
        val callsBefore = remote.calls.toList()

        assertEquals(
            VndbOutcome.Failure(VndbError.InvalidInput),
            repo.retryMine(oldPartial.entries, oldPartial.failedPage),
        )
        assertEquals(
            VndbOutcome.Failure(VndbError.InvalidInput),
            repo.retryMine(reload.entries, 2),
        )
        assertEquals(callsBefore, remote.calls)
        assertEquals(listOf("v9"), repo.mine.value.map { it.id })
    }

    private suspend fun callAcrossSessionSwitch(
        sessionStore: VndbSessionStore,
        requestEntered: CompletableDeferred<Unit>,
        releaseResponse: CompletableDeferred<Unit>,
        call: suspend () -> VndbOutcome<*>,
    ): VndbOutcome<*> {
        val lockHeld = CountDownLatch(1)
        val switchNow = CountDownLatch(1)
        val switchDone = CountDownLatch(1)
        val holder = thread(isDaemon = true, name = "vndb-session-switch") {
            synchronized(sessionStore) {
                lockHeld.countDown()
                switchNow.await()
                sessionStore.clear()
                sessionStore.establish(AuthInfo("u-switched", "switched", listOf("listread")))
                switchDone.countDown()
            }
        }
        lockHeld.await()
        val result = CompletableDeferred<VndbOutcome<*>>()
        val worker = thread(isDaemon = true, name = "vndb-read-worker") {
            try {
                result.complete(runBlocking { call() })
            } catch (error: Throwable) {
                result.completeExceptionally(error)
            }
        }
        try {
            withTimeout(5_000) {
                while (!requestEntered.isCompleted) {
                    val blockedAtOldGenerationCapture = worker.state == Thread.State.BLOCKED &&
                        worker.stackTrace.any {
                            it.className == VndbSessionStore::class.java.name &&
                                it.methodName == "currentGeneration"
                        }
                    if (blockedAtOldGenerationCapture) return@withTimeout
                    yield()
                }
            }
            switchNow.countDown()
            switchDone.await()
            withTimeout(5_000) { requestEntered.await() }
            releaseResponse.complete(Unit)
            return withTimeout(5_000) { result.await() }
        } finally {
            switchNow.countDown()
            releaseResponse.complete(Unit)
            holder.join(5_000)
            worker.join(5_000)
        }
    }
}
