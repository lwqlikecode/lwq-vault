package com.lwq.baoku.feature.vndb.ui

import android.content.Context
import android.os.Looper
import com.lwq.baoku.feature.vndb.api.ListBaseline
import com.lwq.baoku.feature.vndb.api.ListLabel
import com.lwq.baoku.feature.vndb.api.NetworkFailureKind
import com.lwq.baoku.feature.vndb.api.VndbError
import com.lwq.baoku.feature.vndb.api.VndbTransport
import com.lwq.baoku.feature.vndb.auth.AccountSession
import com.lwq.baoku.feature.vndb.auth.VndbTokenPersistence
import com.lwq.baoku.feature.vndb.data.VndbRepository
import com.lwq.baoku.feature.vndb.domain.EditState
import com.lwq.baoku.feature.vndb.domain.FavoriteDraft
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@LooperMode(LooperMode.Mode.PAUSED)
class VndbWrittenUnverifiedMineConsistencyTest {
    private class MemoryStore(var token: String?) : VndbTokenPersistence {
        override fun read(): String? = token

        override fun write(token: String): Boolean {
            this.token = token
            return true
        }

        override fun clear(): Boolean {
            token = null
            return true
        }
    }

    private enum class RereadResponse {
        FAIL,
        EMPTY,
        REFRESHED,
    }

    private class PageGate {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
    }

    private class ScriptedTransport : VndbTransport(BASE) {
        val patchCalls = AtomicInteger()
        val baselineCalls = AtomicInteger()
        val pageCalls = AtomicInteger()

        @Volatile
        var rereadResponse = RereadResponse.FAIL

        @Volatile
        var baselineBeforePatch = OLD_BASELINE_JSON

        @Volatile
        var baselineAfterPatch = REFRESHED_BASELINE_JSON

        @Volatile
        var pageResponse = OLD_PAGE_JSON

        @Volatile
        var pageFailure: VndbError? = null

        @Volatile
        var pageGate: PageGate? = null

        override fun execute(
            method: String,
            path: String,
            body: String?,
            token: String?,
            expectedStatus: Int,
        ): String {
            return when {
                method == "GET" && path == "/authinfo" -> AUTH_JSON
                method == "GET" && path == "/ulist_labels" -> LABELS_JSON
                method == "POST" && path == "/ulist" -> {
                    val request = JSONObject(body!!)
                    if (request.has("filters")) {
                        baselineCalls.incrementAndGet()
                        if (patchCalls.get() == 0) {
                            baselineBeforePatch
                        } else {
                            when (rereadResponse) {
                                RereadResponse.FAIL ->
                                    throw VndbError.NetworkFailure(NetworkFailureKind.Timeout)
                                RereadResponse.EMPTY -> EMPTY_RESULTS_JSON
                                RereadResponse.REFRESHED -> baselineAfterPatch
                            }
                        }
                    } else {
                        pageCalls.incrementAndGet()
                        pageFailure?.let { throw it }
                        pageGate?.let { gate ->
                            pageGate = null
                            gate.entered.countDown()
                            check(gate.release.await(5, TimeUnit.SECONDS)) { "页面响应闸门超时" }
                        }
                        pageResponse
                    }
                }
                method == "PATCH" && path == "/ulist/v17" -> {
                    require(expectedStatus == 204)
                    patchCalls.incrementAndGet()
                    ""
                }
                else -> error("unexpected request: $method $path")
            }
        }
    }

    private fun awaitUntil(description: String, condition: () -> Boolean) {
        val deadline = System.nanoTime() + 5_000_000_000L
        while (true) {
            shadowOf(Looper.getMainLooper()).idle()
            if (condition()) return
            if (System.nanoTime() > deadline) throw AssertionError("Timed out waiting for $description")
            Thread.sleep(5)
        }
    }

    private fun readyRepository(transport: ScriptedTransport): VndbRepository {
        val context: Context = RuntimeEnvironment.getApplication()
        val repository = VndbRepository.create(context, transport, MemoryStore(OLD_TOKEN))
        kotlinx.coroutines.runBlocking { repository.initialize() }
        assertTrue(repository.session.value is AccountSession.LoggedIn)
        return repository
    }

    private fun startMine(repository: VndbRepository): VndbMineViewModel {
        val session = repository.session.value as AccountSession.LoggedIn
        return VndbMineViewModel(repository).also { vm ->
            vm.onSessionChanged(session.generation, true)
        }
    }

    private fun startDetail(repository: VndbRepository): VndbDetailViewModel {
        val vm = VndbDetailViewModel(repository, VN_ID)
        vm.loadPersonal()
        awaitUntil("详情个人基线初始加载") {
            !vm.loadingPersonal && repository.baselines.value.containsKey(VN_ID) && repository.labels.value != null
        }
        assertNull(vm.labelsError)
        assertNull(vm.baselineError)
        return vm
    }

    private fun saveAndReachRefreshFailed(
        repository: VndbRepository,
        detail: VndbDetailViewModel,
        transport: ScriptedTransport,
        expectedBaselineBeforeWrite: ListBaseline?,
    ) {
        detail.openEdit()
        detail.onDraftChanged(DRAFT)
        assertEquals(EditState.Editing(DRAFT), detail.editState)

        detail.save()
        awaitUntil("写回重读失败进入 RefreshFailed") { detail.editState is EditState.RefreshFailed }

        assertEquals(EditState.RefreshFailed(DRAFT), detail.editState)
        assertEquals("204 后只允许一次 PATCH", 1, transport.patchCalls.get())
        assertEquals("初始读取加深读失败", 2, transport.baselineCalls.get())
        assertEquals(0L, repository.writeVersion.value)
        assertEquals(expectedBaselineBeforeWrite, repository.baselines.value[VN_ID])
        assertTrue("v17" in repository.staleVnIds.value)
    }

    @Test
    fun writtenUnverifiedFailureInvalidatesPreloadedMineAndDirectReturnShowsStaleUntilReadOnlyRecovery() {
        val transport = ScriptedTransport().apply {
            rereadResponse = RereadResponse.FAIL
        }
        val repository = readyRepository(transport)
        val mine = startMine(repository)
        awaitUntil("预载 Mine 旧条目") {
            !mine.state.loading && mine.state.entries.map { it.id } == listOf(VN_ID)
        }
        assertEquals(85, mine.state.entries.single().vote)
        assertEquals(OLD_BASELINE.labels, mine.state.entries.single().labels)

        val detail = startDetail(repository)
        transport.pageFailure = VndbError.HttpFailure(503)
        saveAndReachRefreshFailed(repository, detail, transport, OLD_BASELINE)

        assertTrue(
            "204 已写入但重读失败后，已预载的 Mine 快照必须标记为失效",
            repository.mineStale.value,
        )
        awaitUntil("已存活的 Mine ViewModel 显示重载或 stale") {
            mine.state.stale || mine.state.loading
        }

        detail.dismissEdit()
        assertEquals(EditState.Closed, detail.editState)
        assertTrue("v17" in repository.staleVnIds.value)
        assertTrue("仅关闭浮层后直接回列表必须仍有 stale 或重载表现", mine.state.stale || mine.state.loading)
        try {
            awaitUntil("失效列表的重载失败落稳并显示 stale") {
                !mine.state.loading && mine.state.stale && mine.state.error != null
            }
        } catch (error: AssertionError) {
            throw AssertionError(
                "reload failure state=${mine.state}; repoStale=${repository.mineStale.value}; " +
                    "pageCalls=${transport.pageCalls.get()}; pageFailure=${transport.pageFailure}",
                error,
            )
        }
        assertEquals("Mine 旧条目在恢复前保持原值", 85, mine.state.entries.single().vote)
        assertEquals(1, transport.patchCalls.get())

        transport.pageFailure = null
        transport.pageResponse = REFRESHED_PAGE_JSON
        transport.rereadResponse = RereadResponse.REFRESHED
        detail.loadPersonal()
        awaitUntil("详情只读重读恢复新基线") {
            !detail.loadingPersonal && repository.baselines.value[VN_ID] == REFRESHED_BASELINE
        }

        assertNull(detail.labelsError)
        assertNull(detail.baselineError)
        assertEquals(REFRESHED_BASELINE, repository.baselines.value[VN_ID])
        assertFalse("恢复成功后应清除基线 stale", VN_ID in repository.staleVnIds.value)
        assertEquals("已有 Mine 条目必须同步新评分", 90, repository.mine.value.single().vote)
        assertEquals(REFRESHED_BASELINE.labels, repository.mine.value.single().labels)
        assertEquals(10L, repository.mine.value.single().lastmod)
        assertEquals(11L, repository.mine.value.single().voted)
        assertEquals("写后只读恢复必须推进版本驱动 Mine 重载", 1L, repository.writeVersion.value)
        assertEquals("只读恢复不得补发 PATCH", 1, transport.patchCalls.get())

        awaitUntil("Mine ViewModel 随版本重载后同步新收藏") {
            !mine.state.loading &&
                !mine.state.stale &&
                mine.state.entries.firstOrNull()?.vote == 90
        }
        assertEquals(repository.mine.value, mine.state.entries)
        assertFalse(repository.mineStale.value)
        assertEquals("初始载入、失效重载失败、恢复后的版本重载", 3, transport.pageCalls.get())
    }

    @Test
    fun emptyRereadAfterUnverifiedUpsertKeepsMineStaleUntilReadOnlyRecoveryDrivesReload() {
        val transport = ScriptedTransport().apply {
            baselineBeforePatch = EMPTY_RESULTS_JSON
            rereadResponse = RereadResponse.EMPTY
            pageResponse = SENTINEL_PAGE_JSON
        }
        val repository = readyRepository(transport)
        val mine = startMine(repository)
        awaitUntil("预载不含 v17 的 Mine") {
            !mine.state.loading && mine.state.entries.map { it.id } == listOf("v1")
        }

        val detail = startDetail(repository)
        assertNull(repository.baselines.value[VN_ID])
        transport.pageFailure = VndbError.HttpFailure(503)
        saveAndReachRefreshFailed(repository, detail, transport, null)

        assertTrue(
            "重读为空视为已写入未核实，必须使已预载的 Mine 失效",
            repository.mineStale.value,
        )
        awaitUntil("已存活的 Mine ViewModel 显示重载或 stale") {
            mine.state.stale || mine.state.loading
        }
        detail.dismissEdit()
        assertEquals(EditState.Closed, detail.editState)
        assertTrue("仅关闭后直接返回列表仍须显示 stale 或重载", mine.state.stale || mine.state.loading)
        try {
            awaitUntil("失效列表的重载失败落稳并显示 stale") {
                !mine.state.loading && mine.state.stale && mine.state.error != null
            }
        } catch (error: AssertionError) {
            throw AssertionError(
                "reload failure state=${mine.state}; repoStale=${repository.mineStale.value}; " +
                    "pageCalls=${transport.pageCalls.get()}; pageFailure=${transport.pageFailure}",
                error,
            )
        }
        assertEquals(listOf("v1"), mine.state.entries.map { it.id })

        val recoveryGate = PageGate()
        transport.pageFailure = null
        transport.pageResponse = UPSERT_PAGE_JSON
        transport.rereadResponse = RereadResponse.REFRESHED
        transport.pageGate = recoveryGate
        detail.loadPersonal()
        awaitUntil("只读恢复发布新 upsert 基线") {
            !detail.loadingPersonal && repository.baselines.value[VN_ID] == REFRESHED_BASELINE
        }

        assertEquals(REFRESHED_BASELINE, repository.baselines.value[VN_ID])
        assertFalse(VN_ID in repository.staleVnIds.value)
        assertEquals("只读恢复推进一次版本", 1L, repository.writeVersion.value)
        assertTrue("新 upsert 没有旧 Mine 条目可同步，必须保留 mineStale 驱动全量重载", repository.mineStale.value)
        assertTrue("恢复后的版本必须触发 Mine 重载", recoveryGate.entered.await(5, TimeUnit.SECONDS))
        awaitUntil("重载在途时 Mine ViewModel 暴露加载态") {
            mine.state.loading || mine.state.stale
        }
        assertEquals("重载完成前不得伪造新 upsert 条目", listOf("v1"), repository.mine.value.map { it.id })
        assertEquals(1, transport.patchCalls.get())
        assertEquals(3, transport.baselineCalls.get())

        recoveryGate.release.countDown()
        awaitUntil("新 upsert 重载完成") {
            !mine.state.loading &&
                !mine.state.stale &&
                !repository.mineStale.value &&
                mine.state.entries.map { it.id } == listOf(VN_ID, "v1")
        }

        val added = mine.state.entries.first()
        assertEquals(90, added.vote)
        assertEquals(REFRESHED_BASELINE.labels, added.labels)
        assertEquals(10L, added.lastmod)
        assertEquals(11L, added.voted)
        assertEquals(repository.mine.value, mine.state.entries)
        assertNull(mine.state.error)
        assertEquals("只读恢复不得补发 PATCH", 1, transport.patchCalls.get())
        assertEquals("初始载入、失效重载失败、恢复后的版本重载", 3, transport.pageCalls.get())
    }

    @Test
    fun readOnlyRecoveryInvalidatingInFlightRefreshMustReloadTheLatestMinePage() {
        val transport = ScriptedTransport().apply {
            rereadResponse = RereadResponse.FAIL
            pageResponse = RICH_OLD_PAGE_JSON
        }
        val repository = readyRepository(transport)
        val mine = startMine(repository)
        awaitUntil("预载含 v17 与 v18 的 Mine") {
            !mine.state.loading && mine.state.entries.map { it.id } == listOf(VN_ID, "v18")
        }
        assertEquals(70, mine.state.entries.first { it.id == "v18" }.vote)

        val detail = startDetail(repository)
        transport.pageResponse = RICH_PATCHED_PAGE_JSON
        saveAndReachRefreshFailed(repository, detail, transport, OLD_BASELINE)

        // ② WrittenUnverified 触发的自动重载成功，清掉 mineStale，但基线仍是 stale。
        awaitUntil("未核实写回后的自动重载成功") {
            !mine.state.loading &&
                !repository.mineStale.value &&
                mine.state.entries.firstOrNull { it.id == VN_ID }?.vote == 90
        }
        assertTrue("v17" in repository.staleVnIds.value)
        assertEquals(0L, repository.writeVersion.value)
        assertEquals(2, transport.pageCalls.get())
        detail.dismissEdit()
        assertEquals(EditState.Closed, detail.editState)

        // ③ 用户 refresh() 正在拉取 v18=80；响应留在闸门后，稍后才落回 Stale。
        val refreshGate = PageGate()
        transport.pageGate = refreshGate
        transport.pageResponse = RICH_REFRESHED_PAGE_JSON
        mine.refresh()
        assertTrue("用户 refresh 应真实进入在当前页请求", refreshGate.entered.await(5, TimeUnit.SECONDS))
        assertTrue(mine.state.loading)
        assertEquals(3, transport.pageCalls.get())

        // ④ 只读恢复先发布：已有 v17 条目就地更新并推进版本，作废在途 refresh。
        transport.rereadResponse = RereadResponse.REFRESHED
        detail.loadPersonal()
        awaitUntil("只读恢复发布新基线") {
            !detail.loadingPersonal && repository.baselines.value[VN_ID] == REFRESHED_BASELINE
        }
        assertEquals(REFRESHED_BASELINE, repository.baselines.value[VN_ID])
        assertFalse(VN_ID in repository.staleVnIds.value)
        assertFalse("已有条目恢复保持 mineStale=false", repository.mineStale.value)
        assertEquals(1L, repository.writeVersion.value)
        assertEquals(90, repository.mine.value.first { it.id == VN_ID }.vote)
        assertEquals("恢复前 v18 仍为旧值", 70, repository.mine.value.first { it.id == "v18" }.vote)

        refreshGate.release.countDown()
        awaitUntil("失效 refresh 与后续状态落稳") { !mine.state.loading }

        assertEquals(
            "在途 refresh 被只读恢复作废后必须补发最新重载，不能让 v18 静默停在旧值",
            80,
            mine.state.entries.first { it.id == "v18" }.vote,
        )
        assertEquals(90, mine.state.entries.first { it.id == VN_ID }.vote)
        assertEquals(repository.mine.value, mine.state.entries)
        assertNull(mine.state.error)
        assertNull(mine.state.failedPage)
        assertFalse(mine.state.stale)
        assertEquals("只允许一次替代重载", 4, transport.pageCalls.get())
        assertEquals(1, transport.patchCalls.get())
        assertEquals(3, transport.baselineCalls.get())
    }

    private companion object {
        const val BASE = "https://api.vndb.test/kana"
        const val OLD_TOKEN = "old-token"
        const val VN_ID = "v17"
        val DRAFT = FavoriteDraft(statusId = 2, otherIds = emptySet(), voteText = "9.0")
        val OLD_BASELINE = ListBaseline(
            VN_ID,
            85,
            listOf(ListLabel(1, "Playing"), ListLabel(7, "Voted")),
            1,
            2,
        )
        val REFRESHED_BASELINE = ListBaseline(
            VN_ID,
            90,
            listOf(ListLabel(2, "Finished"), ListLabel(7, "Voted")),
            10,
            11,
        )
        const val AUTH_JSON =
            """{"id":"u12345","username":"example_user","permissions":["listread","listwrite"]}"""
        const val LABELS_JSON =
            """{"labels":[{"id":1,"label":"Playing"},{"id":2,"label":"Finished"},{"id":5,"label":"Wishlist"},{"id":7,"label":"Voted"}]}"""
        const val EMPTY_RESULTS_JSON = """{"results":[]}"""
        const val OLD_BASELINE_JSON =
            """{"results":[{"id":"v17","vote":85,"labels":[{"id":1,"label":"Playing"},{"id":7,"label":"Voted"}],"lastmod":1,"voted":2}]}"""
        const val REFRESHED_BASELINE_JSON =
            """{"results":[{"id":"v17","vote":90,"labels":[{"id":2,"label":"Finished"},{"id":7,"label":"Voted"}],"lastmod":10,"voted":11}]}"""
        const val OLD_PAGE_JSON =
            """{"results":[{"id":"v17","vote":85,"labels":[{"id":1,"label":"Playing"},{"id":7,"label":"Voted"}],"added":1,"lastmod":1,"voted":2,"vn":{"title":"沙耶之歌"}}],"more":false}"""
        const val REFRESHED_PAGE_JSON =
            """{"results":[{"id":"v17","vote":90,"labels":[{"id":2,"label":"Finished"},{"id":7,"label":"Voted"}],"added":1,"lastmod":10,"voted":11,"vn":{"title":"沙耶之歌"}}],"more":false}"""
        const val SENTINEL_PAGE_JSON =
            """{"results":[{"id":"v1","vote":70,"labels":[{"id":1,"label":"Playing"}],"added":1,"lastmod":2,"voted":2,"vn":{"title":"哨兵作品"}}],"more":false}"""
        const val UPSERT_PAGE_JSON =
            """{"results":[{"id":"v17","vote":90,"labels":[{"id":2,"label":"Finished"},{"id":7,"label":"Voted"}],"added":5,"lastmod":10,"voted":11,"vn":{"title":"沙耶之歌"}},{"id":"v1","vote":70,"labels":[{"id":1,"label":"Playing"}],"added":1,"lastmod":2,"voted":2,"vn":{"title":"哨兵作品"}}],"more":false}"""
        const val RICH_OLD_PAGE_JSON =
            """{"results":[{"id":"v17","vote":85,"labels":[{"id":1,"label":"Playing"},{"id":7,"label":"Voted"}],"added":1,"lastmod":1,"voted":2,"vn":{"title":"沙耶之歌"}},{"id":"v18","vote":70,"labels":[{"id":1,"label":"Playing"}],"added":4,"lastmod":5,"voted":6,"vn":{"title":"第二部"}}],"more":false}"""
        const val RICH_PATCHED_PAGE_JSON =
            """{"results":[{"id":"v17","vote":90,"labels":[{"id":2,"label":"Finished"},{"id":7,"label":"Voted"}],"added":1,"lastmod":10,"voted":11,"vn":{"title":"沙耶之歌"}},{"id":"v18","vote":70,"labels":[{"id":1,"label":"Playing"}],"added":4,"lastmod":5,"voted":6,"vn":{"title":"第二部"}}],"more":false}"""
        const val RICH_REFRESHED_PAGE_JSON =
            """{"results":[{"id":"v17","vote":90,"labels":[{"id":2,"label":"Finished"},{"id":7,"label":"Voted"}],"added":1,"lastmod":10,"voted":11,"vn":{"title":"沙耶之歌"}},{"id":"v18","vote":80,"labels":[{"id":2,"label":"Finished"}],"added":4,"lastmod":50,"voted":51,"vn":{"title":"第二部"}}],"more":false}"""
    }
}
