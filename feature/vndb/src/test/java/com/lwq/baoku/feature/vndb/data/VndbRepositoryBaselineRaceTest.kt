package com.lwq.baoku.feature.vndb.data

import com.lwq.baoku.feature.vndb.api.AuthInfo
import com.lwq.baoku.feature.vndb.api.LabelTable
import com.lwq.baoku.feature.vndb.api.ListBaseline
import com.lwq.baoku.feature.vndb.api.ListLabel
import com.lwq.baoku.feature.vndb.api.UlistEntry
import com.lwq.baoku.feature.vndb.api.UlistPage
import com.lwq.baoku.feature.vndb.api.UlistPatch
import com.lwq.baoku.feature.vndb.api.UserLabel
import com.lwq.baoku.feature.vndb.api.VnDetail
import com.lwq.baoku.feature.vndb.api.VnSummary
import com.lwq.baoku.feature.vndb.api.VndbRemote
import com.lwq.baoku.feature.vndb.auth.AccountSession
import com.lwq.baoku.feature.vndb.auth.VndbTokenPersistence
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** confirmReread 与 loadBaseline 交错时的 baselineRevision 栅栏回归。 */
class VndbRepositoryBaselineRaceTest {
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
        var baselineCalls = 0
        var patchCalls = 0
        var baselineHandler: (suspend (String, String) -> ListBaseline?)? = null
        var mineEntries: List<UlistEntry> = listOf(
            entry("v17", 85, listOf(ListLabel(1, "Playing"), ListLabel(7, "Voted")), 1, 2, 3),
            entry("v18", 70, listOf(ListLabel(2, "Finished")), 4, 5, 6),
        )

        override suspend fun authInfo(token: String) =
            AuthInfo("u12345", "example_user", listOf("listread", "listwrite"))

        override suspend fun searchVn(query: String) = emptyList<VnSummary>()

        override suspend fun vnDetail(vnId: String): VnDetail? = null

        override suspend fun ulistPage(user: String, page: Int, token: String?) = UlistPage(mineEntries, false)

        override suspend fun baseline(user: String, vnId: String, token: String?): ListBaseline? {
            baselineCalls += 1
            baselineHandler?.let { return it(user, vnId) }
            return oldBaseline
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
        val olderLoadSnapshot = ListBaseline("v17", 60, listOf(ListLabel(1, "Playing"), ListLabel(7, "Voted")), 5, 6)
        val confirmSnapshot = ListBaseline("v17", 90, listOf(ListLabel(2, "Finished"), ListLabel(7, "Voted")), 50, 51)
        val newerLoadSnapshot = ListBaseline(
            "v17",
            95,
            listOf(ListLabel(2, "Finished"), ListLabel(5, "Wishlist"), ListLabel(7, "Voted")),
            60,
            61,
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
     * 旧 loadBaseline 先发起并挂起；confirmReread 发布新 baseline 后旧 load 晚返。
     * 旧实现里 confirmReread 不参与 baselineRevision，旧 load 仍带着旧 revision 通过检查，
     * 会用更旧的快照覆盖 confirm 发布的新 baseline。
     */
    @Test
    fun staleLoadStartedBeforeConfirmRereadCannotOverwritePublishedBaseline() = runBlocking {
        val remote = Remote()
        val repo = ready(remote)
        assertTrue(repo.loadMine() is VndbOutcome.Success)
        repo.markBaselineStale("v17")
        assertTrue("v17" in repo.staleVnIds.value)

        val entered = CompletableDeferred<Unit>()
        val gate = CompletableDeferred<Unit>()
        var loadServed = false
        remote.baselineHandler = { _, _ ->
            if (!loadServed) {
                loadServed = true
                entered.complete(Unit)
                gate.await()
                olderLoadSnapshot
            } else {
                confirmSnapshot
            }
        }

        val staleLoad = async { repo.loadBaseline("v17") }
        awaitUntil { entered.isCompleted }
        assertTrue("旧 load 必须仍在挂起", staleLoad.isActive)

        // confirmReread 在旧 load 挂起期间发布新 baseline：清 stale、writeVersion+1、就地更新 mine。
        assertEquals(VndbOutcome.Success(confirmSnapshot), repo.confirmReread("v17"))
        assertEquals(confirmSnapshot, repo.baselines.value["v17"])
        assertTrue(repo.staleVnIds.value.isEmpty())
        assertEquals(1L, repo.writeVersion.value)
        val updatedMine = repo.mine.value.first { it.id == "v17" }
        assertEquals(90, updatedMine.vote)
        assertEquals(listOf(2, 7), updatedMine.labels.map { it.id })

        gate.complete(Unit)
        assertEquals("旧 revision 的 loadBaseline 结果不得落地", VndbOutcome.Stale, staleLoad.await())
        assertEquals("新 baseline 必须保留", confirmSnapshot, repo.baselines.value["v17"])
        assertTrue(repo.staleVnIds.value.isEmpty())
        assertEquals(1L, repo.writeVersion.value)
        assertEquals(confirmSnapshot.labels, repo.mine.value.first { it.id == "v17" }.labels)
        assertEquals(updatedMine, repo.mine.value.first { it.id == "v17" })
        assertEquals(0, remote.patchCalls)
    }

    /**
     * 旧 loadBaseline 挂起期间 confirmReread 读到远程 null：该路径同样要 fence 住旧 revision，
     * 否则迟到的旧 load 会把 confirm(null) 刚标出的 stale 清掉并发布旧快照。
     */
    @Test
    fun staleLoadStartedBeforeConfirmRereadNullCannotClearStaleMarker() = runBlocking {
        val remote = Remote()
        val repo = ready(remote)

        val entered = CompletableDeferred<Unit>()
        val gate = CompletableDeferred<Unit>()
        var loadServed = false
        remote.baselineHandler = { _, _ ->
            if (!loadServed) {
                loadServed = true
                entered.complete(Unit)
                gate.await()
                olderLoadSnapshot
            } else {
                null
            }
        }

        val staleLoad = async { repo.loadBaseline("v17") }
        awaitUntil { entered.isCompleted }
        val outcome = repo.confirmReread("v17")
        val success = outcome as VndbOutcome.Success
        assertNull(success.value)
        assertTrue("远程 null 必须标记 stale", "v17" in repo.staleVnIds.value)
        assertEquals(oldBaseline, repo.baselines.value["v17"])
        assertEquals(0L, repo.writeVersion.value)

        gate.complete(Unit)
        assertEquals("旧 revision 的 loadBaseline 结果不得落地", VndbOutcome.Stale, staleLoad.await())
        assertTrue("迟到的旧 load 不得清除 confirm(null) 标出的 stale", "v17" in repo.staleVnIds.value)
        assertEquals(oldBaseline, repo.baselines.value["v17"])
        assertEquals(0L, repo.writeVersion.value)
        assertEquals(0, remote.patchCalls)
    }

    /**
     * 反向交错：confirmReread 旧、后续 loadBaseline 新且先返回。旧 confirm 的快照较旧，
     * 不得覆盖后续 load 已发布的新 baseline，也不得递增 writeVersion。
     */
    @Test
    fun confirmRereadStartedBeforeNewerLoadCannotOverwriteNewerLoadPublication() = runBlocking {
        val remote = Remote()
        val repo = ready(remote)
        assertTrue(repo.loadMine() is VndbOutcome.Success)
        val mineBefore = repo.mine.value

        val entered = CompletableDeferred<Unit>()
        val gate = CompletableDeferred<Unit>()
        var confirmServed = false
        remote.baselineHandler = { _, _ ->
            if (!confirmServed) {
                confirmServed = true
                entered.complete(Unit)
                gate.await()
                confirmSnapshot
            } else {
                newerLoadSnapshot
            }
        }

        val pendingConfirm = async { repo.confirmReread("v17") }
        awaitUntil { entered.isCompleted }
        assertTrue("旧 confirm 必须仍在挂起", pendingConfirm.isActive)

        val loadOutcome = repo.loadBaseline("v17")
        assertEquals(VndbOutcome.Success(newerLoadSnapshot), loadOutcome)
        assertEquals(newerLoadSnapshot, repo.baselines.value["v17"])
        assertTrue(repo.staleVnIds.value.isEmpty())

        gate.complete(Unit)
        assertEquals("旧 confirm 的陈旧结果不得覆盖后续 load 发布的新 baseline", VndbOutcome.Stale, pendingConfirm.await())
        assertEquals(newerLoadSnapshot, repo.baselines.value["v17"])
        assertTrue(repo.staleVnIds.value.isEmpty())
        assertEquals("load 与旧 confirm 都不得递增 writeVersion", 0L, repo.writeVersion.value)
        assertEquals("旧 confirm 不得写入 mine", mineBefore, repo.mine.value)
        assertEquals(0, remote.patchCalls)
    }

    /**
     * confirmReread 在途时 baseline 被重新标 stale（写入/失效都会推进 revision）：
     * confirm 返回前必须复核 generation 与 revision，陈旧结果整体丢弃，不产生部分提交。
     */
    @Test
    fun confirmRereadIsDiscardedWhenBaselineRevisionChangesMidFlight() = runBlocking {
        val remote = Remote()
        val repo = ready(remote)
        assertTrue(repo.loadMine() is VndbOutcome.Success)
        val mineBefore = repo.mine.value
        val entered = CompletableDeferred<Unit>()
        val gate = CompletableDeferred<Unit>()
        remote.baselineHandler = { _, _ ->
            entered.complete(Unit)
            gate.await()
            confirmSnapshot
        }

        val pending = async { repo.confirmReread("v17") }
        awaitUntil { entered.isCompleted }
        repo.markBaselineStale("v17")
        assertTrue("v17" in repo.staleVnIds.value)

        gate.complete(Unit)
        assertEquals("revision 已变化，confirmReread 必须返回 Stale", VndbOutcome.Stale, pending.await())
        assertEquals(oldBaseline, repo.baselines.value["v17"])
        assertTrue("stale 不得被陈旧 confirm 清除", "v17" in repo.staleVnIds.value)
        assertEquals(0L, repo.writeVersion.value)
        assertEquals("陈旧 confirm 不得更新 mine", mineBefore, repo.mine.value)
        assertEquals(0, remote.patchCalls)
    }
}
