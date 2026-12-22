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
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VndbRepositoryConfirmRereadTest {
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

    private class Remote(
        var permissions: List<String> = listOf("listread", "listwrite"),
    ) : VndbRemote {
        var baselineValue: ListBaseline? = oldBaseline
        var baselineCalls = 0
        var patchCalls = 0
        var baselineGate: CompletableDeferred<Unit>? = null
        var baselineError: VndbError? = null
        var baselineHandler: (suspend (String, String) -> ListBaseline?)? = null
        var mineEntries: List<UlistEntry> = listOf(
            entry("v17", 85, listOf(ListLabel(1, "Playing"), ListLabel(7, "Voted")), 1, 2, 3),
            entry("v18", 70, listOf(ListLabel(2, "Finished")), 4, 5, 6),
        )

        override suspend fun authInfo(token: String) = AuthInfo("u12345", "example_user", permissions)

        override suspend fun searchVn(query: String) = emptyList<VnSummary>()

        override suspend fun vnDetail(vnId: String): VnDetail? = null

        override suspend fun ulistPage(user: String, page: Int, token: String?) = UlistPage(mineEntries, false)

        override suspend fun baseline(user: String, vnId: String, token: String?): ListBaseline? {
            baselineCalls += 1
            baselineHandler?.let { return it(user, vnId) }
            baselineGate?.await()
            baselineError?.let { throw it }
            return baselineValue
        }

        override suspend fun labels() = LabelTable(
            listOf(
                UserLabel(1, "Playing", false),
                UserLabel(2, "Finished", false),
                UserLabel(5, "Wishlist", false),
                UserLabel(7, "Voted", false),
                UserLabel(99, "自定义", true),
            ),
        )

        override suspend fun patchUlist(vnId: String, patch: UlistPatch, token: String) {
            patchCalls += 1
        }
    }

    private companion object {
        val oldBaseline = ListBaseline("v17", 85, listOf(ListLabel(1, "Playing"), ListLabel(7, "Voted")), 1, 2)
        val refreshed = ListBaseline(
            "v17",
            60,
            listOf(ListLabel(2, "Finished"), ListLabel(5, "Wishlist"), ListLabel(7, "Voted")),
            40,
            41,
        )

        fun entry(
            id: String,
            vote: Int?,
            labels: List<ListLabel>,
            added: Long,
            lastmod: Long,
            voted: Long,
        ) = UlistEntry(
            id,
            vote,
            labels,
            added,
            lastmod,
            voted,
            VnSummary(id, "作品 $id", null, null, null, null, null),
        )
    }

    private suspend fun ready(remote: Remote, store: Store = Store()): VndbRepository {
        val repo = VndbRepository(remote, store)
        repo.initialize()
        assertTrue(repo.session.value is AccountSession.LoggedIn)
        assertTrue(repo.loadBaseline("v17") is VndbOutcome.Success)
        return repo
    }

    private suspend fun awaitUntil(condition: () -> Boolean) {
        withTimeout(5_000) {
            while (!condition()) yield()
        }
    }

    @Test
    fun invalidIdMissingSessionAndMissingPermissionAreRejectedBeforeRemote() = runBlocking {
        val remote = Remote()
        val repo = ready(remote)
        assertEquals(VndbOutcome.Failure(VndbError.InvalidInput), repo.confirmReread("v17/../x"))
        assertEquals(VndbOutcome.Failure(VndbError.InvalidInput), repo.confirmReread("bad"))
        assertEquals(VndbOutcome.Failure(VndbError.InvalidInput), repo.confirmReread(""))
        assertEquals("仅初始化与 ready 的基线读取可以访问远程", 1, remote.baselineCalls)
        assertEquals(0, remote.patchCalls)

        val sessionlessRemote = Remote()
        val sessionless = VndbRepository(sessionlessRemote, Store())
        assertEquals(VndbOutcome.Failure(VndbError.Unauthorized), sessionless.confirmReread("v17"))
        assertEquals(0, sessionlessRemote.baselineCalls)
        assertEquals(0, sessionlessRemote.patchCalls)

        val readOnlyRemote = Remote(permissions = listOf("listwrite"))
        val readOnly = VndbRepository(readOnlyRemote, Store("readonly-token"))
        readOnly.initialize()
        assertTrue(readOnly.session.value is AccountSession.LoggedIn)
        assertEquals(VndbOutcome.Failure(VndbError.Forbidden), readOnly.confirmReread("v17"))
        assertEquals(0, readOnlyRemote.baselineCalls)
        assertEquals(0, readOnlyRemote.patchCalls)
    }

    @Test
    fun successUpdatesBaselineClearsStaleAndBumpsWriteVersion() = runBlocking {
        val remote = Remote()
        val repo = ready(remote)
        remote.baselineValue = refreshed
        repo.markBaselineStale("v17")
        assertTrue("v17" in repo.staleVnIds.value)

        assertEquals(VndbOutcome.Success(refreshed), repo.confirmReread("v17"))

        assertEquals(refreshed, repo.baselines.value["v17"])
        assertTrue(repo.staleVnIds.value.isEmpty())
        assertEquals(1L, repo.writeVersion.value)
        assertEquals(2, remote.baselineCalls)
        assertEquals("只重读入口不得发送 PATCH", 0, remote.patchCalls)
        assertTrue(repo.mine.value.isEmpty())
        assertFalse(repo.mineStale.value)
    }

    @Test
    fun existingMineEntryIsUpdatedInPlaceAndOtherEntriesStayUntouched() = runBlocking {
        val remote = Remote()
        val repo = ready(remote)
        assertTrue(repo.loadMine() is VndbOutcome.Success)
        val before = repo.mine.value
        assertEquals(listOf("v17", "v18"), before.map { it.id })
        remote.baselineValue = refreshed
        repo.markBaselineStale("v17")

        assertEquals(VndbOutcome.Success(refreshed), repo.confirmReread("v17"))

        val after = repo.mine.value
        assertEquals(listOf("v17", "v18"), after.map { it.id })
        val updated = after[0]
        assertEquals("v17", updated.id)
        assertEquals(60, updated.vote)
        assertEquals(listOf(2, 5, 7), updated.labels.map { it.id })
        assertEquals(40L, updated.lastmod)
        assertEquals(41L, updated.voted)
        assertEquals("就地更新只改 vote/labels/lastmod/voted", before[0].added, updated.added)
        assertEquals(before[0].vn, updated.vn)
        assertEquals(before[1], after[1])
        assertFalse(repo.mineStale.value)
        assertEquals(refreshed, repo.baselines.value["v17"])
        assertTrue(repo.staleVnIds.value.isEmpty())
        assertEquals(1L, repo.writeVersion.value)
        assertEquals(0, remote.patchCalls)
    }

    @Test
    fun vnNotInBaselinesPublishesServerBaselineAndMarksMineStale() = runBlocking {
        val remote = Remote()
        remote.baselineValue = null
        val repo = ready(remote)
        assertTrue(repo.baselines.value.containsKey("v17"))
        assertNull(repo.baselines.value["v17"])
        assertTrue(repo.loadMine() is VndbOutcome.Success)
        val mineBefore = repo.mine.value
        remote.baselineValue = refreshed
        repo.markBaselineStale("v17")

        assertEquals(VndbOutcome.Success(refreshed), repo.confirmReread("v17"))

        assertEquals(refreshed, repo.baselines.value["v17"])
        assertTrue(repo.staleVnIds.value.isEmpty())
        assertEquals(1L, repo.writeVersion.value)
        assertTrue(repo.mineStale.value)
        assertEquals("未入列表时 mine 由 mineStale 标记，不就地伪造条目", mineBefore, repo.mine.value)
        assertEquals(0, remote.patchCalls)
    }

    @Test
    fun remoteNullReturnsSuccessNullAndKeepsOldBaselineWhileMarkingStale() = runBlocking {
        val remote = Remote()
        val repo = ready(remote)
        assertTrue(repo.loadMine() is VndbOutcome.Success)
        val mineBefore = repo.mine.value
        remote.baselineValue = null
        assertFalse("v17" in repo.staleVnIds.value)

        val outcome = repo.confirmReread("v17")
        val success = outcome as VndbOutcome.Success
        assertNull(success.value)
        assertTrue("远程返回 null 时该条目必须标 stale", "v17" in repo.staleVnIds.value)
        assertEquals(oldBaseline, repo.baselines.value["v17"])
        assertEquals(0L, repo.writeVersion.value)
        assertEquals(mineBefore, repo.mine.value)
        assertFalse(repo.mineStale.value)
        assertEquals(0, remote.patchCalls)
    }

    @Test
    fun remoteErrorReturnsFailureAndLeavesStateUntouched() = runBlocking {
        for (error in listOf(
            VndbError.HttpFailure(500),
            VndbError.NetworkFailure(NetworkFailureKind.Timeout),
            VndbError.Unauthorized,
        )) {
            val remote = Remote()
            val repo = ready(remote)
            assertTrue(repo.loadMine() is VndbOutcome.Success)
            val mineBefore = repo.mine.value
            remote.baselineError = error
            repo.markBaselineStale("v17")

            assertEquals(VndbOutcome.Failure(error), repo.confirmReread("v17"))

            assertEquals(oldBaseline, repo.baselines.value["v17"])
            assertTrue("失败不得清除 stale：$error", "v17" in repo.staleVnIds.value)
            assertEquals(0L, repo.writeVersion.value)
            assertEquals(mineBefore, repo.mine.value)
            assertFalse(repo.mineStale.value)
            assertEquals(0, remote.patchCalls)
            assertTrue(repo.session.value is AccountSession.LoggedIn)
        }
    }

    @Test
    fun generationChangeDuringSuccessfulRereadReturnsStaleAndAppliesNothing() = runBlocking {
        val remote = Remote()
        val repo = ready(remote)
        assertTrue(repo.loadMine() is VndbOutcome.Success)
        val gate = CompletableDeferred<Unit>()
        remote.baselineGate = gate
        remote.baselineValue = refreshed
        repo.markBaselineStale("v17")
        val pending = async { repo.confirmReread("v17") }
        awaitUntil { remote.baselineCalls >= 2 }

        assertTrue(repo.clearAccount())
        gate.complete(Unit)

        assertEquals(VndbOutcome.Stale, pending.await())
        assertTrue(repo.baselines.value.isEmpty())
        assertTrue(repo.staleVnIds.value.isEmpty())
        assertEquals(0L, repo.writeVersion.value)
        assertTrue(repo.mine.value.isEmpty())
        assertFalse(repo.mineStale.value)
        assertTrue(repo.session.value is AccountSession.LoggedOut)
        assertEquals(2, remote.baselineCalls)
        assertEquals(0, remote.patchCalls)
    }

    @Test
    fun generationChangeDuringFailedRereadReturnsStaleInsteadOfFailure() = runBlocking {
        val remote = Remote()
        val repo = ready(remote)
        assertTrue(repo.loadMine() is VndbOutcome.Success)
        val entered = CompletableDeferred<Unit>()
        val gate = CompletableDeferred<Unit>()
        remote.baselineHandler = { _, _ ->
            entered.complete(Unit)
            gate.await()
            throw VndbError.HttpFailure(500)
        }
        repo.markBaselineStale("v17")
        val pending = async { repo.confirmReread("v17") }
        awaitUntil { entered.isCompleted }

        assertTrue(repo.clearAccount())
        gate.complete(Unit)

        assertEquals(VndbOutcome.Stale, pending.await())
        assertTrue(repo.baselines.value.isEmpty())
        assertTrue(repo.staleVnIds.value.isEmpty())
        assertEquals(0L, repo.writeVersion.value)
        assertTrue(repo.mine.value.isEmpty())
        assertFalse(repo.mineStale.value)
        assertEquals(0, remote.patchCalls)
    }
}
