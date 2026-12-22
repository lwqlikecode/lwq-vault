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

/** confirmReread 发布影响 mine 的结果时，mineAttempt/mineContinuation 栅栏的回归。 */
class VndbRepositoryMineRaceTest {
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
        var baselineValue: ListBaseline? = oldBaseline
        var baselineCalls = 0
        var pageCalls = 0
        var patchCalls = 0
        var pageHandler: (suspend (String, Int) -> UlistPage)? = null
        var mineEntries: List<UlistEntry> = listOf(
            entry("v17", 85, listOf(ListLabel(1, "Playing"), ListLabel(7, "Voted")), 1, 2, 3),
            entry("v18", 70, listOf(ListLabel(2, "Finished")), 4, 5, 6),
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
            90,
            listOf(ListLabel(2, "Finished"), ListLabel(5, "Wishlist"), ListLabel(7, "Voted")),
            50,
            51,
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

    private suspend fun ready(remote: Remote): VndbRepository {
        val repo = VndbRepository(remote, Store())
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

    /**
     * wasInList=true：旧 loadMine 先发起并挂起；confirmReread 成功后会就地更新 _mine 的条目。
     * 旧实现里 confirmReread 不推进 mineAttempt，旧 load 晚返仍通过 isMineAttemptCurrentLocked，
     * 用旧页数据覆盖 confirm 的就地更新并清 mineStale。
     */
    @Test
    fun staleLoadMineStartedBeforeConfirmRereadCannotOverwriteInPlaceMineUpdate() = runBlocking {
        val remote = Remote()
        val repo = ready(remote)
        assertTrue(repo.loadMine() is VndbOutcome.Success)
        assertEquals(85, repo.mine.value.first { it.id == "v17" }.vote)
        remote.baselineValue = refreshed

        val entered = CompletableDeferred<Unit>()
        val gate = CompletableDeferred<Unit>()
        var loadServed = false
        remote.pageHandler = { _, _ ->
            if (!loadServed) {
                loadServed = true
                entered.complete(Unit)
                gate.await()
                UlistPage(remote.mineEntries, false)
            } else {
                error("unexpected second page call for stale load")
            }
        }

        val staleLoad = async { repo.loadMine() }
        awaitUntil { entered.isCompleted }
        assertTrue("旧 loadMine 必须仍在挂起", staleLoad.isActive)

        // confirmReread 在旧 load 挂起期间完成：wasInList=true，就地更新 v17。
        assertEquals(VndbOutcome.Success(refreshed), repo.confirmReread("v17"))
        val updated = repo.mine.value.first { it.id == "v17" }
        assertEquals(90, updated.vote)
        assertEquals(listOf(2, 5, 7), updated.labels.map { it.id })
        assertEquals(50L, updated.lastmod)
        assertEquals(51L, updated.voted)
        assertEquals(1L, repo.writeVersion.value)
        assertFalse(repo.mineStale.value)

        gate.complete(Unit)
        assertEquals("旧 mineAttempt 的 loadMine 结果必须作废", VndbOutcome.Stale, staleLoad.await())
        assertEquals("confirmReread 的就地更新不得被旧 load 覆盖", updated, repo.mine.value.first { it.id == "v17" })
        assertEquals(90, repo.mine.value.first { it.id == "v17" }.vote)
        assertEquals(refreshed.labels, repo.mine.value.first { it.id == "v17" }.labels)
        assertFalse(repo.mineStale.value)
        assertEquals(listOf("v17", "v18"), repo.mine.value.map { it.id })
        assertEquals(refreshed, repo.baselines.value["v17"])
        assertEquals(1L, repo.writeVersion.value)
        assertEquals(0, remote.patchCalls)

        // 栅栏只作废旧 attempt；之后新的 loadMine 仍正常工作并刷新 mine。
        remote.pageHandler = null
        remote.mineEntries = listOf(
            entry("v17", 90, refreshed.labels, 1, 50, 51),
            entry("v18", 70, listOf(ListLabel(2, "Finished")), 4, 5, 6),
        )
        val reload = repo.loadMine() as VndbOutcome.Success
        val complete = reload.value as MineLoad.Complete
        assertEquals(listOf("v17", "v18"), complete.entries.map { it.id })
        assertEquals(90, repo.mine.value.first { it.id == "v17" }.vote)
        assertFalse(repo.mineStale.value)
    }

    /**
     * wasInList=false（已加载但不在列表）：旧 loadMine 挂起期间 confirmReread 成功会置 mineStale=true。
     * 旧实现里旧 load 晚返 Complete 会把 mineStale 清回 false 并把旧页发布进 _mine。
     */
    @Test
    fun staleLoadMineStartedBeforeConfirmRereadCannotClearMineStaleWhenNotInList() = runBlocking {
        val remote = Remote()
        remote.baselineValue = null
        val repo = ready(remote)
        assertTrue(repo.baselines.value.containsKey("v17"))
        assertNull(repo.baselines.value["v17"])
        remote.baselineValue = refreshed

        val entered = CompletableDeferred<Unit>()
        val gate = CompletableDeferred<Unit>()
        remote.pageHandler = { _, _ ->
            entered.complete(Unit)
            gate.await()
            UlistPage(remote.mineEntries, false)
        }

        val staleLoad = async { repo.loadMine() }
        awaitUntil { entered.isCompleted }
        assertTrue("旧 loadMine 必须仍在挂起", staleLoad.isActive)

        assertEquals(VndbOutcome.Success(refreshed), repo.confirmReread("v17"))
        assertTrue("不在列表的确认必须把 mine 标为待刷新", repo.mineStale.value)
        assertTrue("不在列表路径不发布 mine 条目", repo.mine.value.isEmpty())
        assertEquals(1L, repo.writeVersion.value)

        gate.complete(Unit)
        assertEquals("旧 mineAttempt 的 loadMine 结果必须作废", VndbOutcome.Stale, staleLoad.await())
        assertTrue("旧 load 完成后不得把 mineStale 清回 false", repo.mineStale.value)
        assertTrue("旧 load 不得发布 entries", repo.mine.value.isEmpty())
        assertEquals(refreshed, repo.baselines.value["v17"])
        assertEquals(1L, repo.writeVersion.value)
        assertEquals(0, remote.patchCalls)

        // 之后的正常 loadMine 仍可完成并清掉 mineStale。
        remote.pageHandler = null
        remote.mineEntries = listOf(entry("v17", 90, refreshed.labels, 1, 50, 51))
        val reload = repo.loadMine() as VndbOutcome.Success
        assertEquals(listOf("v17"), (reload.value as MineLoad.Complete).entries.map { it.id })
        assertFalse(repo.mineStale.value)
    }

    /**
     * 旧 continuation：loadMine 部分失败留下 mineContinuation，confirmReread 成功后就地更新 mine。
     * 旧实现不清 continuation，后续 retryMine(旧 entries/failedPage) 仍被接受并用旧页覆盖 confirm 的更新。
     */
    @Test
    fun staleRetryMineWithOldContinuationIsRejectedAfterConfirmReread() = runBlocking {
        val remote = Remote()
        val repo = ready(remote)
        remote.pageHandler = { _, page ->
            when (page) {
                1 -> UlistPage(remote.mineEntries, true)
                2 -> throw VndbError.NetworkFailure(NetworkFailureKind.Timeout)
                else -> error("unexpected page $page while creating partial")
            }
        }
        val partial = (repo.loadMine() as VndbOutcome.Success).value as MineLoad.Partial
        assertEquals(2, partial.failedPage)
        assertEquals(remote.mineEntries, repo.mine.value)
        assertEquals(85, repo.mine.value.first { it.id == "v17" }.vote)

        remote.baselineValue = refreshed
        var pageTwoCalls = 0
        remote.pageHandler = { _, page ->
            if (page == 2) {
                pageTwoCalls += 1
                UlistPage(remote.mineEntries, false)
            } else {
                error("unexpected page $page during stale retry")
            }
        }

        assertEquals(VndbOutcome.Success(refreshed), repo.confirmReread("v17"))
        val updated = repo.mine.value.first { it.id == "v17" }
        assertEquals(90, updated.vote)
        assertEquals(listOf(2, 5, 7), updated.labels.map { it.id })

        val retry = repo.retryMine(partial.entries, partial.failedPage)
        assertEquals(
            "confirmReread 成功后旧 continuation 必须失效",
            VndbOutcome.Failure(VndbError.InvalidInput),
            retry,
        )
        assertEquals("失效的 continuation 不得再请求失败页", 0, pageTwoCalls)
        assertEquals(updated, repo.mine.value.first { it.id == "v17" })
        assertEquals(90, repo.mine.value.first { it.id == "v17" }.vote)
        assertEquals(refreshed.labels, repo.mine.value.first { it.id == "v17" }.labels)
        assertFalse(repo.mineStale.value)
        assertEquals(1L, repo.writeVersion.value)
        assertEquals(0, remote.patchCalls)

        // 新的完整 loadMine 仍按正常路径恢复列表。
        remote.pageHandler = null
        remote.mineEntries = listOf(
            entry("v17", 90, refreshed.labels, 1, 50, 51),
            entry("v18", 70, listOf(ListLabel(2, "Finished")), 4, 5, 6),
        )
        val reload = repo.loadMine() as VndbOutcome.Success
        assertEquals(listOf("v17", "v18"), (reload.value as MineLoad.Complete).entries.map { it.id })
        assertFalse(repo.mineStale.value)
    }

    /**
     * 在途 retryMine：旧 loadMine 已留下 continuation，retryMine 发起并挂起在第 2 页远程；
     * confirmReread 此时成功并就地更新 mine；旧 retry 晚返不得发布旧页、不得覆盖 confirm 的更新。
     */
    @Test
    fun inFlightRetryMineStartedBeforeConfirmRereadCannotOverwriteInPlaceMineUpdate() = runBlocking {
        val remote = Remote()
        val repo = ready(remote)
        val retryEntered = CompletableDeferred<Unit>()
        val gate = CompletableDeferred<Unit>()
        var pageTwoCalls = 0
        remote.pageHandler = { _, page ->
            when (page) {
                1 -> UlistPage(remote.mineEntries, true)
                2 -> {
                    pageTwoCalls += 1
                    if (pageTwoCalls == 1) throw VndbError.NetworkFailure(NetworkFailureKind.Timeout)
                    retryEntered.complete(Unit)
                    gate.await()
                    UlistPage(remote.mineEntries, false)
                }
                else -> error("unexpected page $page")
            }
        }

        val partial = (repo.loadMine() as VndbOutcome.Success).value as MineLoad.Partial
        assertEquals(2, partial.failedPage)
        assertEquals(remote.mineEntries, repo.mine.value)
        remote.baselineValue = refreshed

        val pendingRetry = async { repo.retryMine(partial.entries, partial.failedPage) }
        awaitUntil { retryEntered.isCompleted }
        assertTrue("旧 retryMine 必须仍在挂起", pendingRetry.isActive)

        assertEquals(VndbOutcome.Success(refreshed), repo.confirmReread("v17"))
        val updated = repo.mine.value.first { it.id == "v17" }
        assertEquals(90, updated.vote)
        assertEquals(listOf(2, 5, 7), updated.labels.map { it.id })

        gate.complete(Unit)
        assertEquals("在途的旧 mineAttempt retryMine 必须作废", VndbOutcome.Stale, pendingRetry.await())
        assertEquals("旧 retry 不得覆盖 confirmReread 的就地更新", updated, repo.mine.value.first { it.id == "v17" })
        assertEquals(90, repo.mine.value.first { it.id == "v17" }.vote)
        assertEquals(refreshed.labels, repo.mine.value.first { it.id == "v17" }.labels)
        assertFalse(repo.mineStale.value)
        assertEquals(listOf("v17", "v18"), repo.mine.value.map { it.id })
        assertEquals(refreshed, repo.baselines.value["v17"])
        assertEquals(1L, repo.writeVersion.value)
        assertEquals(0, remote.patchCalls)
    }
}
