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
import com.lwq.baoku.feature.vndb.auth.VndbTokenPersistence
import com.lwq.baoku.feature.vndb.domain.FavoriteDraft
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VndbRepositoryWriteTest {
    private class Store(var value: String? = "old-token") : VndbTokenPersistence {
        override fun read(): String? = value
        override fun write(token: String): Boolean {
            value = token
            return true
        }

        override fun clear(): Boolean {
            value = null
            return true
        }
    }

    private class Remote : VndbRemote {
        var baselineValue: ListBaseline? =
            ListBaseline("v17", 85, listOf(ListLabel(1, "Playing"), ListLabel(7, "Voted")), 1, 2)
        var patchCalls = 0
        var baselineCalls = 0
        var patchGate: CompletableDeferred<Unit>? = null
        var baselineGate: CompletableDeferred<Unit>? = null
        var patchError: VndbError? = null
        var baselineError: VndbError? = null
        var baselineHandler: (suspend (String, String) -> ListBaseline?)? = null
        var pageCalls = 0
        var pageHandler: (suspend (String, Int) -> UlistPage)? = null
        var mineEntries: List<UlistEntry> = listOf(
            UlistEntry(
                "v17",
                85,
                listOf(ListLabel(1, "Playing"), ListLabel(7, "Voted")),
                1,
                2,
                3,
                VnSummary("v17", "沙耶之歌", null, null, null, null, null),
            ),
        )
        val labelsValue = LabelTable(
            listOf(
                UserLabel(1, "Playing", false),
                UserLabel(2, "Finished", false),
                UserLabel(5, "Wishlist", false),
                UserLabel(7, "Voted", false),
                UserLabel(99, "自定义", true),
            ),
        )

        override suspend fun authInfo(token: String) =
            AuthInfo("u12345", "example_user", listOf("listread", "listwrite"))

        override suspend fun searchVn(query: String) = emptyList<VnSummary>()

        override suspend fun vnDetail(vnId: String): VnDetail? = null

        override suspend fun ulistPage(user: String, page: Int, token: String?): UlistPage {
            pageCalls += 1
            pageHandler?.let { return it(user, page) }
            return UlistPage(mineEntries, false)
        }

        override suspend fun baseline(user: String, vnId: String, token: String?): ListBaseline? {
            baselineCalls += 1
            baselineHandler?.let { return it(user, vnId) }
            baselineGate?.await()
            baselineError?.let { throw it }
            return baselineValue
        }

        override suspend fun labels() = labelsValue

        override suspend fun patchUlist(vnId: String, patch: UlistPatch, token: String) {
            patchCalls += 1
            patchGate?.await()
            patchError?.let { throw it }
        }
    }

    private suspend fun ready(remote: Remote = Remote(), store: Store = Store()): VndbRepository {
        val repo = VndbRepository(remote, store)
        repo.initialize()
        assertTrue(repo.loadLabels() is VndbOutcome.Success)
        assertTrue(repo.loadBaseline("v17") is VndbOutcome.Success)
        return repo
    }

    private val draft = FavoriteDraft(statusId = 2, otherIds = setOf(5), voteText = "8.5")
    private val oldBaseline =
        ListBaseline("v17", 85, listOf(ListLabel(1, "Playing"), ListLabel(7, "Voted")), 1, 2)

    private suspend fun awaitUntil(condition: () -> Boolean) {
        withTimeout(5_000) {
            while (!condition()) yield()
        }
    }

    @Test
    fun secondSaveIsBlockedAndBaselinePublishesOnlyAfterReread() = runBlocking {
        val remote = Remote()
        val gate = CompletableDeferred<Unit>()
        remote.patchGate = gate
        val repo = ready(remote)
        remote.baselineValue = ListBaseline(
            "v17",
            85,
            listOf(ListLabel(2, "Finished"), ListLabel(5, "Wishlist"), ListLabel(7, "Voted")),
            10,
            11,
        )
        assertTrue(repo.loadMine() is VndbOutcome.Success)
        val first = async { repo.patchAndReread("v17", draft) }
        awaitUntil { remote.patchCalls > 0 }
        assertEquals(VndbOutcome.Success(WriteResult.Busy), repo.patchAndReread("v17", draft))
        assertEquals(1, remote.patchCalls)
        assertEquals(oldBaseline, repo.baselines.value["v17"])
        assertEquals(85, repo.baselines.value["v17"]!!.vote)
        assertEquals(listOf(1, 7), repo.mine.value.single().labels.map { it.id })
        assertEquals(0L, repo.writeVersion.value)
        assertTrue(repo.staleVnIds.value.isEmpty())
        gate.complete(Unit)
        val result = first.await() as VndbOutcome.Success
        val committed = result.value as WriteResult.Committed
        assertEquals(remote.baselineValue, committed.baseline)
        assertEquals(listOf(2, 5, 7), committed.baseline.labels.map { it.id })
        assertEquals(remote.baselineValue, repo.baselines.value["v17"])
        assertEquals(85, repo.baselines.value["v17"]!!.vote)
        val mine = repo.mine.value.single()
        assertEquals(85, mine.vote)
        assertEquals(listOf(2, 5, 7), mine.labels.map { it.id })
        assertEquals(10L, mine.lastmod)
        assertEquals(11L, mine.voted)
        assertEquals(1L, repo.writeVersion.value)
        assertEquals(1, remote.patchCalls)
        assertEquals(2, remote.baselineCalls)
        assertTrue(repo.staleVnIds.value.isEmpty())
    }

    @Test
    fun rereadFailureIsWrittenUnverifiedAndNeverSendsSecondPatch() = runBlocking {
        val remote = Remote()
        val repo = ready(remote)
        assertTrue(repo.loadMine() is VndbOutcome.Success)
        remote.baselineError = VndbError.NetworkFailure(NetworkFailureKind.Timeout)
        val outcome = repo.patchAndReread("v17", draft) as VndbOutcome.Success
        assertEquals(WriteResult.WrittenUnverified, outcome.value)
        assertEquals(1, remote.patchCalls)
        assertEquals(2, remote.baselineCalls)
        assertEquals(0L, repo.writeVersion.value)
        assertTrue("v17" in repo.staleVnIds.value)
        assertEquals(oldBaseline, repo.baselines.value["v17"])
        assertEquals(85, repo.baselines.value["v17"]!!.vote)
        assertEquals(listOf(1, 7), repo.mine.value.single().labels.map { it.id })
        assertEquals(85, repo.mine.value.single().vote)
        assertTrue("已写入未核实必须使预载 Mine 失效", repo.mineStale.value)

        remote.baselineError = null
        remote.baselineValue = ListBaseline("v17", 85, listOf(ListLabel(2, "Finished")), 20, 21)
        val reread = repo.loadBaseline("v17") as VndbOutcome.Success
        assertEquals(listOf(2), reread.value!!.labels.map { it.id })
        assertFalse("v17" in repo.staleVnIds.value)
        assertEquals(1, remote.patchCalls)
        assertEquals(3, remote.baselineCalls)
    }

    @Test
    fun rejectedPatchKeepsOldBaselineAndDoesNotReread() = runBlocking {
        val remote = Remote()
        remote.patchError = VndbError.HttpFailure(500)
        val repo = ready(remote)
        assertTrue(repo.loadMine() is VndbOutcome.Success)
        val outcome = repo.patchAndReread("v17", draft)
        assertEquals(VndbOutcome.Failure(VndbError.HttpFailure(500)), outcome)
        assertEquals(1, remote.patchCalls)
        assertEquals(1, remote.baselineCalls)
        assertEquals(oldBaseline, repo.baselines.value["v17"])
        assertEquals(85, repo.baselines.value["v17"]!!.vote)
        assertEquals(0L, repo.writeVersion.value)
        assertEquals(listOf(1, 7), repo.mine.value.single().labels.map { it.id })
        assertTrue(repo.staleVnIds.value.isEmpty())
        assertFalse(repo.mineStale.value)
    }

    @Test
    fun unauthorizedOrForbiddenNeverClearsStoredTokenOrSession() = runBlocking {
        for (error in listOf(VndbError.Unauthorized, VndbError.Forbidden)) {
            val remote = Remote()
            remote.patchError = error
            val store = Store()
            val repo = ready(remote, store)
            assertEquals(VndbOutcome.Failure(error), repo.patchAndReread("v17", draft))
            assertEquals("old-token", store.value)
            assertEquals("old-token", repo.currentTokenForTest())
            assertTrue(repo.hasStoredToken.value)
            assertTrue(repo.session.value is AccountSession.LoggedIn)
            assertEquals(1, remote.patchCalls)
            assertEquals(1, remote.baselineCalls)
            assertEquals(oldBaseline, repo.baselines.value["v17"])
            assertEquals(0L, repo.writeVersion.value)
        }
    }

    @Test
    fun noChangeAndInvalidInputsNeverCallPatch() = runBlocking {
        val remote = Remote()
        val repo = ready(remote)
        val unchanged = FavoriteDraft(statusId = 1, otherIds = emptySet(), voteText = "8.5")
        assertEquals(VndbOutcome.Success(WriteResult.NoChange), repo.patchAndReread("v17", unchanged))
        assertEquals(
            VndbOutcome.Failure(VndbError.InvalidInput),
            repo.patchAndReread("v17", unchanged.copy(otherIds = setOf(7))),
        )
        assertEquals(
            VndbOutcome.Failure(VndbError.InvalidInput),
            repo.patchAndReread("v17", unchanged.copy(voteText = "10.1")),
        )
        assertEquals(
            VndbOutcome.Failure(VndbError.InvalidInput),
            repo.patchAndReread("v17/../x", draft),
        )
        assertEquals(
            VndbOutcome.Failure(VndbError.Unauthorized),
            VndbRepository(Remote(), Store()).patchAndReread("v17", draft),
        )
        assertEquals(0, remote.patchCalls)
        assertEquals(1, remote.baselineCalls)
        assertEquals(oldBaseline, repo.baselines.value["v17"])
        assertEquals(0L, repo.writeVersion.value)
        assertTrue(repo.staleVnIds.value.isEmpty())
    }

    @Test
    fun upsertFromEmptyBaselineMarksMineStaleAndStillPublishesServerBaseline() = runBlocking {
        val remote = Remote()
        remote.baselineValue = null
        val repo = ready(remote)
        val refreshed = ListBaseline("v17", 85, listOf(ListLabel(5, "Wishlist"), ListLabel(7, "Voted")), 30, 31)
        remote.baselineValue = refreshed
        val outcome = repo.patchAndReread(
            "v17",
            FavoriteDraft(statusId = null, otherIds = setOf(5), voteText = "8.5"),
        )
        val committed = (outcome as VndbOutcome.Success).value as WriteResult.Committed
        assertEquals(refreshed, committed.baseline)
        assertTrue(repo.baselines.value.containsKey("v17"))
        assertEquals(refreshed, repo.baselines.value["v17"])
        assertEquals(listOf(5, 7), repo.baselines.value["v17"]!!.labels.map { it.id })
        assertTrue(repo.mineStale.value)
        assertEquals(1L, repo.writeVersion.value)
        assertTrue(repo.staleVnIds.value.isEmpty())
        assertEquals(1, remote.patchCalls)
        assertEquals(2, remote.baselineCalls)
    }

    @Test
    fun generationChangeDuringRereadDiscardsResultAndKeepsOldSnapshot() = runBlocking {
        val remote = Remote()
        val gate = CompletableDeferred<Unit>()
        val repo = ready(remote)
        assertTrue(repo.loadMine() is VndbOutcome.Success)
        remote.baselineGate = gate
        val pending = async { repo.patchAndReread("v17", draft) }
        awaitUntil { remote.baselineCalls >= 2 }
        repo.clearAccount()
        gate.complete(Unit)
        assertEquals(VndbOutcome.Stale, pending.await())
        assertTrue(repo.baselines.value.isEmpty())
        assertEquals(0L, repo.writeVersion.value)
        assertTrue(repo.mine.value.isEmpty())
        assertTrue(repo.staleVnIds.value.isEmpty())
        assertFalse(repo.mineStale.value)
        assertTrue(repo.session.value is AccountSession.LoggedOut)
        assertEquals(1, remote.patchCalls)
        assertEquals(2, remote.baselineCalls)
    }

    @Test
    fun staleLoadBaselineCannotOverwriteCommittedOrUnverifiedWrite() = runBlocking {
        val remote = Remote()
        val repo = ready(remote)
        assertTrue(repo.loadMine() is VndbOutcome.Success)
        val oldSnapshot = remote.baselineValue!!
        val refreshed = ListBaseline(
            "v17",
            85,
            listOf(ListLabel(2, "Finished"), ListLabel(5, "Wishlist"), ListLabel(7, "Voted")),
            10,
            11,
        )

        // 第一阶段：写前发起的读带旧快照迟到，不得覆盖已提交的新基线与 mine。
        val firstReadGate = CompletableDeferred<Unit>()
        var firstReadServed = false
        remote.baselineHandler = { _, _ ->
            if (!firstReadServed) {
                firstReadServed = true
                firstReadGate.await()
                oldSnapshot
            } else {
                remote.baselineValue
            }
        }
        val staleRead = async { repo.loadBaseline("v17") }
        awaitUntil { remote.baselineCalls >= 2 }
        remote.baselineValue = refreshed
        val saved = repo.patchAndReread("v17", draft) as VndbOutcome.Success
        assertEquals(WriteResult.Committed(refreshed), saved.value)
        assertEquals(refreshed, repo.baselines.value["v17"])
        assertEquals(listOf(2, 5, 7), repo.mine.value.single().labels.map { it.id })
        assertEquals(85, repo.mine.value.single().vote)
        assertEquals(10L, repo.mine.value.single().lastmod)
        assertEquals(11L, repo.mine.value.single().voted)
        assertEquals(1L, repo.writeVersion.value)
        firstReadGate.complete(Unit)
        assertEquals(VndbOutcome.Stale, staleRead.await())
        assertEquals(refreshed, repo.baselines.value["v17"])
        assertEquals(listOf(2, 5, 7), repo.mine.value.single().labels.map { it.id })
        assertEquals(85, repo.mine.value.single().vote)
        assertEquals(10L, repo.mine.value.single().lastmod)
        assertEquals(11L, repo.mine.value.single().voted)
        assertEquals(1L, repo.writeVersion.value)
        assertTrue(repo.staleVnIds.value.isEmpty())

        // 第二阶段：写已标 stale 但未核实后，更早发起的读迟到不得清除 stale。
        val staleSnapshot = ListBaseline("v17", 85, listOf(ListLabel(2, "Finished")), 20, 21)
        val secondReadGate = CompletableDeferred<Unit>()
        var phaseTwoCalls = 0
        remote.baselineHandler = { _, _ ->
            phaseTwoCalls += 1
            when (phaseTwoCalls) {
                1 -> {
                    secondReadGate.await()
                    staleSnapshot
                }
                2 -> throw VndbError.NetworkFailure(NetworkFailureKind.Timeout)
                else -> error("unexpected baseline call $phaseTwoCalls")
            }
        }
        val lateRead = async { repo.loadBaseline("v17") }
        awaitUntil { remote.baselineCalls >= 4 }
        val unverifiedDraft = FavoriteDraft(statusId = 2, otherIds = emptySet(), voteText = "8.5")
        val second = repo.patchAndReread("v17", unverifiedDraft) as VndbOutcome.Success
        assertEquals(WriteResult.WrittenUnverified, second.value)
        assertTrue("v17" in repo.staleVnIds.value)
        assertEquals(refreshed, repo.baselines.value["v17"])
        assertEquals(1L, repo.writeVersion.value)
        secondReadGate.complete(Unit)
        assertEquals(VndbOutcome.Stale, lateRead.await())
        assertTrue("v17" in repo.staleVnIds.value)
        assertEquals(refreshed, repo.baselines.value["v17"])
        assertEquals(listOf(2, 5, 7), repo.mine.value.single().labels.map { it.id })
        assertEquals(85, repo.mine.value.single().vote)
        assertEquals(10L, repo.mine.value.single().lastmod)
        assertEquals(11L, repo.mine.value.single().voted)
        assertEquals(1L, repo.writeVersion.value)
        assertTrue("未核实写回不得清掉 Mine 失效标记", repo.mineStale.value)
        assertEquals(2, remote.patchCalls)
        assertEquals(5, remote.baselineCalls)
    }

    @Test
    fun cancellationDuringForcedRereadStillFinishesWithStaleMarker() = runBlocking {
        val remote = Remote()
        val repo = ready(remote)
        assertTrue(repo.loadMine() is VndbOutcome.Success)
        val gate = CompletableDeferred<Unit>()
        remote.baselineGate = gate
        val saved = async { repo.patchAndReread("v17", draft) }
        awaitUntil { remote.baselineCalls >= 2 }
        assertEquals(1, remote.patchCalls)
        saved.cancel()
        remote.baselineError = VndbError.NetworkFailure(NetworkFailureKind.Timeout)
        gate.complete(Unit)
        saved.join()
        assertTrue("cancelled caller must still be reported as cancelled", saved.isCancelled)

        assertTrue("204 write must be marked stale even when the caller was cancelled", "v17" in repo.staleVnIds.value)
        assertEquals(oldBaseline, repo.baselines.value["v17"])
        assertEquals(0L, repo.writeVersion.value)
        assertEquals(1, remote.patchCalls)
        assertEquals(2, remote.baselineCalls)
        assertEquals(listOf(1, 7), repo.mine.value.single().labels.map { it.id })
        assertEquals(85, repo.mine.value.single().vote)
        assertTrue("取消不得漏掉未核实写回的 Mine 失效", repo.mineStale.value)
        assertTrue(repo.session.value is AccountSession.LoggedIn)
    }

    @Test
    fun staleMineLoadCannotOverwriteCommittedWriteOrClearMineStale() = runBlocking {
        val refreshed = ListBaseline(
            "v17",
            85,
            listOf(ListLabel(2, "Finished"), ListLabel(5, "Wishlist"), ListLabel(7, "Voted")),
            10,
            11,
        )

        // 第一阶段：写前发起、在写回提交后迟到的 loadMine 必须失效，不得覆盖写回后的 mine。
        val remote = Remote()
        val repo = ready(remote)
        assertTrue(repo.loadMine() is VndbOutcome.Success)
        val oldPage = UlistPage(remote.mineEntries, false)
        val firstLoadGate = CompletableDeferred<Unit>()
        remote.pageHandler = { _, _ ->
            firstLoadGate.await()
            oldPage
        }
        val staleLoad = async { repo.loadMine() }
        awaitUntil { remote.pageCalls >= 2 }
        remote.baselineValue = refreshed
        val saved = repo.patchAndReread("v17", draft) as VndbOutcome.Success
        assertEquals(WriteResult.Committed(refreshed), saved.value)
        val updated = repo.mine.value.single()
        assertEquals(listOf(2, 5, 7), updated.labels.map { it.id })
        assertEquals(85, updated.vote)
        assertEquals(10L, updated.lastmod)
        assertEquals(11L, updated.voted)
        assertEquals(1L, repo.writeVersion.value)
        assertFalse(repo.mineStale.value)
        firstLoadGate.complete(Unit)
        assertEquals(VndbOutcome.Stale, staleLoad.await())
        val afterStaleLoad = repo.mine.value.single()
        assertEquals(listOf(2, 5, 7), afterStaleLoad.labels.map { it.id })
        assertEquals(85, afterStaleLoad.vote)
        assertEquals(10L, afterStaleLoad.lastmod)
        assertEquals(11L, afterStaleLoad.voted)
        assertEquals(1L, repo.writeVersion.value)
        assertFalse(repo.mineStale.value)
        assertEquals(refreshed, repo.baselines.value["v17"])

        // 第二阶段：空基线 upsert 已置 mineStale，写前发起的旧 loadMine 迟到不得把它清 false。
        val remote2 = Remote()
        remote2.baselineValue = null
        val repo2 = ready(remote2)
        assertTrue(repo2.loadMine() is VndbOutcome.Success)
        val oldPage2 = UlistPage(remote2.mineEntries, false)
        val secondLoadGate = CompletableDeferred<Unit>()
        remote2.pageHandler = { _, _ ->
            secondLoadGate.await()
            oldPage2
        }
        val staleLoad2 = async { repo2.loadMine() }
        awaitUntil { remote2.pageCalls >= 2 }
        val upserted = ListBaseline("v17", 85, listOf(ListLabel(5, "Wishlist"), ListLabel(7, "Voted")), 30, 31)
        remote2.baselineValue = upserted
        val upsert = repo2.patchAndReread(
            "v17",
            FavoriteDraft(statusId = null, otherIds = setOf(5), voteText = "8.5"),
        )
        assertEquals(WriteResult.Committed(upserted), (upsert as VndbOutcome.Success).value)
        assertTrue(repo2.mineStale.value)
        secondLoadGate.complete(Unit)
        assertEquals(VndbOutcome.Stale, staleLoad2.await())
        assertTrue(repo2.mineStale.value)
        assertEquals(upserted, repo2.baselines.value["v17"])
        assertEquals(1L, repo2.writeVersion.value)
        assertEquals(listOf(1, 7), repo2.mine.value.single().labels.map { it.id })

        // 第三阶段：retryMine 续读与 loadMine 共用防护，写回提交后旧 continuation 必须失效。
        val remote3 = Remote()
        val repo3 = ready(remote3)
        val pageOneEntry = remote3.mineEntries.single()
        val retryGate = CompletableDeferred<Unit>()
        var retryPhase = false
        remote3.pageHandler = { _, page ->
            if (!retryPhase) {
                if (page == 1) UlistPage(listOf(pageOneEntry), true)
                else throw VndbError.NetworkFailure(NetworkFailureKind.Timeout)
            } else if (page == 2) {
                retryGate.await()
                UlistPage(listOf(pageOneEntry), false)
            } else {
                error("unexpected page $page")
            }
        }
        val partial = (repo3.loadMine() as VndbOutcome.Success).value as MineLoad.Partial
        assertEquals(2, partial.failedPage)
        assertEquals(2, remote3.pageCalls)
        retryPhase = true
        val retry = async { repo3.retryMine(partial.entries, partial.failedPage) }
        awaitUntil { remote3.pageCalls >= 3 }
        remote3.baselineValue = refreshed
        val saved3 = repo3.patchAndReread("v17", draft) as VndbOutcome.Success
        assertEquals(WriteResult.Committed(refreshed), saved3.value)
        assertEquals(listOf(2, 5, 7), repo3.mine.value.single().labels.map { it.id })
        retryGate.complete(Unit)
        assertEquals(VndbOutcome.Stale, retry.await())
        assertEquals(listOf(2, 5, 7), repo3.mine.value.single().labels.map { it.id })
        assertEquals(85, repo3.mine.value.single().vote)
        assertEquals(10L, repo3.mine.value.single().lastmod)
        assertEquals(11L, repo3.mine.value.single().voted)
        assertEquals(1L, repo3.writeVersion.value)
    }
}
