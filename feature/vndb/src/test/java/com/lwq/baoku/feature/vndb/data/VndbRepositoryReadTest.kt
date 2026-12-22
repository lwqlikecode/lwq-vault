package com.lwq.baoku.feature.vndb.data

import com.lwq.baoku.feature.vndb.api.AuthInfo
import com.lwq.baoku.feature.vndb.api.LabelTable
import com.lwq.baoku.feature.vndb.api.ListBaseline
import com.lwq.baoku.feature.vndb.api.ListLabel
import com.lwq.baoku.feature.vndb.api.NetworkFailureKind
import com.lwq.baoku.feature.vndb.api.UlistEntry
import com.lwq.baoku.feature.vndb.api.UlistPage
import com.lwq.baoku.feature.vndb.api.UlistPatch
import com.lwq.baoku.feature.vndb.api.VnDetail
import com.lwq.baoku.feature.vndb.api.VnSummary
import com.lwq.baoku.feature.vndb.api.VndbError
import com.lwq.baoku.feature.vndb.api.VndbRemote
import com.lwq.baoku.feature.vndb.auth.AccountSession
import com.lwq.baoku.feature.vndb.auth.VndbTokenPersistence
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VndbRepositoryReadTest {
    private class FakeStore(var value: String?) : VndbTokenPersistence {
        var writeResult = true
        var clearResult = true
        override fun read(): String? = value
        override fun write(token: String): Boolean {
            if (!writeResult) return false
            value = token
            return true
        }
        override fun clear(): Boolean {
            value = null
            return clearResult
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
        override suspend fun ulistPage(user: String, page: Int): UlistPage {
            calls += "page:$page"
            pages += user to page
            return pageHandler(user, page)
        }
        override suspend fun baseline(user: String, vnId: String): ListBaseline? {
            calls += "baseline:$vnId"
            return baselineHandler(user, vnId)
        }
        override suspend fun labels(): LabelTable {
            calls += "labels"
            return labelsHandler()
        }
        override suspend fun patchUlist(vnId: String, patch: UlistPatch) {
            calls += "patch:$vnId"
            patchHandler(vnId, patch)
        }
    }

    private val summary = VnSummary("v17", "沙耶之歌", null, null, null, null, null)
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
    fun oldGenerationSearchIsDiscardedAfterAccountClear() = runBlocking {
        val remote = FakeRemote()
        val gate = CompletableDeferred<Unit>()
        remote.searchHandler = { gate.await(); listOf(summary) }
        val repo = VndbRepository(remote, FakeStore("old-token"))
        repo.initialize()
        val pending = async { repo.search("沙耶") }
        while (remote.calls.none { it == "search:沙耶" }) { yield() }
        repo.clearAccount()
        gate.complete(Unit)
        assertEquals(VndbOutcome.Stale, pending.await())
        assertTrue(repo.session.value is AccountSession.LoggedOut)
        assertNull(repo.labels.value)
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
}
