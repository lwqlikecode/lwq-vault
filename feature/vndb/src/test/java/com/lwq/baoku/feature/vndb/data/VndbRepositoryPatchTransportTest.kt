package com.lwq.baoku.feature.vndb.data

import android.content.Context
import com.lwq.baoku.feature.vndb.api.ListBaseline
import com.lwq.baoku.feature.vndb.api.ListLabel
import com.lwq.baoku.feature.vndb.api.NetworkFailureKind
import com.lwq.baoku.feature.vndb.api.VndbError
import com.lwq.baoku.feature.vndb.api.VndbTransport
import com.lwq.baoku.feature.vndb.auth.AccountSession
import com.lwq.baoku.feature.vndb.auth.VndbTokenPersistence
import com.lwq.baoku.feature.vndb.domain.FavoriteDraft
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class VndbRepositoryPatchTransportTest {
    private lateinit var context: Context

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
    }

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

    private data class RecordedRequest(
        val method: String,
        val path: String,
        val body: String?,
        val token: String?,
        val expectedStatus: Int,
    )

    private class ScriptedTransport : VndbTransport(BASE) {
        class Gate {
            val entered = CountDownLatch(1)
            val release = CountDownLatch(1)
            val completed = CountDownLatch(1)
        }

        enum class RereadResponse {
            REFRESHED,
            EMPTY,
            FAIL,
        }

        val requests = CopyOnWriteArrayList<RecordedRequest>()
        val patchCalls = AtomicInteger()
        val baselineCalls = AtomicInteger()
        @Volatile
        var patchGate: Gate? = null
        @Volatile
        var rereadGate: Gate? = null
        @Volatile
        var rereadResponse: RereadResponse = RereadResponse.REFRESHED

        override fun execute(
            method: String,
            path: String,
            body: String?,
            token: String?,
            expectedStatus: Int,
        ): String {
            requests += RecordedRequest(method, path, body, token, expectedStatus)
            return when {
                method == "GET" && path == "/authinfo" -> {
                    require(expectedStatus == 200)
                    when (token) {
                        OLD_TOKEN -> """{"id":"u12345","username":"old_user","permissions":["listread","listwrite"]}"""
                        NEW_TOKEN -> """{"id":"u54321","username":"new_user","permissions":["listread","listwrite"]}"""
                        else -> error("unexpected auth token")
                    }
                }
                method == "GET" && path == "/ulist_labels" -> {
                    require(expectedStatus == 200)
                    LABELS_JSON
                }
                method == "POST" && path == "/ulist" -> {
                    require(expectedStatus == 200)
                    val json = JSONObject(body!!)
                    if (json.has("filters")) {
                        baselineCalls.incrementAndGet()
                        if (patchCalls.get() == 0) {
                            OLD_BASELINE_JSON
                        } else {
                            passGate(rereadGate)
                            when (rereadResponse) {
                                RereadResponse.REFRESHED -> REFRESHED_JSON
                                RereadResponse.EMPTY -> """{"results":[]}"""
                                RereadResponse.FAIL -> throw VndbError.NetworkFailure(NetworkFailureKind.Timeout)
                            }
                        }
                    } else {
                        PAGE_JSON
                    }
                }
                method == "PATCH" && path == "/ulist/v17" -> {
                    require(expectedStatus == 204)
                    patchCalls.incrementAndGet()
                    passGate(patchGate)
                    ""
                }
                else -> error("unexpected request: $method $path")
            }
        }

        private fun passGate(gate: Gate?) {
            if (gate == null) return
            gate.entered.countDown()
            check(gate.release.await(5, TimeUnit.SECONDS)) { "test transport gate timed out" }
            gate.completed.countDown()
        }
    }

    private class HoldableDispatcher : CoroutineDispatcher() {
        private val delegate = Dispatchers.IO
        private val lock = Any()
        private var dispatchCount = 0
        private var holdAt = -1
        private var held: Pair<CoroutineContext, Runnable>? = null
        val heldSignal = CountDownLatch(1)

        fun holdAfterDispatchCount(count: Int) {
            synchronized(lock) { holdAt = dispatchCount + count }
        }

        override fun dispatch(context: CoroutineContext, block: Runnable) {
            val captured = synchronized(lock) {
                dispatchCount += 1
                if (dispatchCount == holdAt) {
                    holdAt = -1
                    (context to block).also { held = it }
                } else {
                    null
                }
            }
            if (captured != null) {
                heldSignal.countDown()
            } else {
                delegate.dispatch(context, block)
            }
        }

        fun releaseHeld() {
            val captured = synchronized(lock) { held.also { held = null } }
                ?: error("no held dispatch")
            delegate.dispatch(captured.first, captured.second)
        }
    }

    private val draft = FavoriteDraft(statusId = 2, otherIds = setOf(5), voteText = "9.0")

    private suspend fun ready(repo: VndbRepository) {
        repo.initialize()
        assertTrue(repo.session.value is AccountSession.LoggedIn)
        assertTrue(repo.loadLabels() is VndbOutcome.Success)
        assertTrue(repo.loadBaseline("v17") is VndbOutcome.Success)
        assertTrue(repo.loadMine() is VndbOutcome.Success)
    }

    private fun assertDraftRequest(request: RecordedRequest) {
        assertEquals("PATCH", request.method)
        assertEquals("/ulist/v17", request.path)
        assertEquals(204, request.expectedStatus)
        val body = JSONObject(request.body!!)
        assertEquals(
            setOf("labels_set", "labels_unset", "vote"),
            body.keys().asSequence().toSet(),
        )
        assertEquals(listOf(2, 5), body.getJSONArray("labels_set").let { array ->
            (0 until array.length()).map { array.getInt(it) }
        })
        assertEquals(listOf(1), body.getJSONArray("labels_unset").let { array ->
            (0 until array.length()).map { array.getInt(it) }
        })
        assertEquals(90, body.getInt("vote"))
    }

    @Test
    fun productionAssemblyBindsPatchTokenToCapturedGenerationBeforeIoDispatch() = runBlocking {
        val transport = ScriptedTransport()
        val dispatcher = HoldableDispatcher()
        val repo = VndbRepository.create(context, transport, MemoryStore(OLD_TOKEN), dispatcher)
        ready(repo)

        dispatcher.holdAfterDispatchCount(1)
        val pending = async(Dispatchers.Default) { repo.patchAndReread("v17", draft) }
        assertTrue("PATCH 应已通过代际/基线检查并到达 IO 派发点", dispatcher.heldSignal.await(5, TimeUnit.SECONDS))
        assertEquals("派发被扣住时 transport 尚未收到 PATCH", 0, transport.patchCalls.get())

        val switched = repo.verifyAndSave(NEW_TOKEN)
        assertTrue(switched is VndbOutcome.Success)
        assertEquals(NEW_TOKEN, repo.currentTokenForTest())
        assertEquals("u54321", (repo.session.value as AccountSession.LoggedIn).account.auth.id)

        dispatcher.releaseHeld()
        assertEquals(VndbOutcome.Stale, pending.await())

        val patch = transport.requests.single { it.method == "PATCH" }
        assertDraftRequest(patch)
        assertEquals("旧草稿的 PATCH 必须使用捕获时的 token", OLD_TOKEN, patch.token)
        assertNotEquals("旧草稿不得搭配新账号 token 发出", NEW_TOKEN, patch.token)
        assertEquals(1, transport.patchCalls.get())
        assertEquals("旧代际 204 后不得为新账号重读或发布", 1, transport.baselineCalls.get())
        assertTrue(repo.baselines.value.isEmpty())
        assertTrue(repo.staleVnIds.value.isEmpty())
        assertTrue(repo.mine.value.isEmpty())
        assertEquals(0L, repo.writeVersion.value)
        assertTrue(repo.session.value is AccountSession.LoggedIn)
    }

    @Test
    fun sameGenerationPatchKeepsCapturedTokenMethodPathAndBody() = runBlocking {
        val transport = ScriptedTransport()
        val repo = VndbRepository.create(context, transport, MemoryStore(OLD_TOKEN))
        ready(repo)

        val saved = repo.patchAndReread("v17", draft) as VndbOutcome.Success
        assertEquals(WriteResult.Committed(REFRESHED), saved.value)

        val patch = transport.requests.single { it.method == "PATCH" }
        assertDraftRequest(patch)
        assertEquals(OLD_TOKEN, patch.token)
        assertEquals(1, transport.patchCalls.get())
        assertEquals(2, transport.baselineCalls.get())
        val baselineRequests = transport.requests.filter { request ->
            request.method == "POST" &&
                request.path == "/ulist" &&
                JSONObject(request.body!!).has("filters")
        }
        assertEquals(2, baselineRequests.size)
        assertEquals("同代际强制重读必须沿用本轮捕获 token", OLD_TOKEN, baselineRequests.last().token)
        assertEquals("u12345", JSONObject(baselineRequests.last().body!!).getString("user"))
        assertFalse("仅同代际合法写回才发布结果", repo.baselines.value.isEmpty())
        assertEquals(REFRESHED, repo.baselines.value["v17"])
        assertEquals(listOf(2, 5, 7), repo.mine.value.single().labels.map { it.id })
        assertEquals(90, repo.mine.value.single().vote)
        assertEquals(1L, repo.writeVersion.value)
        assertTrue(repo.staleVnIds.value.isEmpty())
    }

    @Test
    fun forcedRereadAfter204KeepsCapturedTokenWhenAccountSwitchesBeforeIoDispatch() = runBlocking {
        val transport = ScriptedTransport()
        val dispatcher = HoldableDispatcher()
        val repo = VndbRepository.create(context, transport, MemoryStore(OLD_TOKEN), dispatcher)
        ready(repo)

        // 下一次 API 派发是 PATCH，再下一次是 204 后被强制发起的重读。
        dispatcher.holdAfterDispatchCount(2)
        val pending = async(Dispatchers.Default) { repo.patchAndReread("v17", draft) }
        assertTrue("重读应已通过重读前代际检查并到达 IO 派发点", dispatcher.heldSignal.await(5, TimeUnit.SECONDS))
        assertEquals("PATCH 已真实完成 204", 1, transport.patchCalls.get())
        assertEquals("重读被扣在 transport/取 token 之前", 1, transport.baselineCalls.get())

        val switched = repo.verifyAndSave(NEW_TOKEN)
        assertTrue(switched is VndbOutcome.Success)
        assertEquals(NEW_TOKEN, repo.currentTokenForTest())
        assertEquals("u54321", (repo.session.value as AccountSession.LoggedIn).account.auth.id)

        dispatcher.releaseHeld()
        assertEquals(VndbOutcome.Stale, pending.await())

        val baselineRequests = transport.requests.filter { request ->
            request.method == "POST" &&
                request.path == "/ulist" &&
                JSONObject(request.body!!).has("filters")
        }
        assertEquals("初始读取 + 强制重读", 2, baselineRequests.size)
        val reread = baselineRequests.last()
        assertEquals("旧代际强制重读必须使用本轮捕获 token", OLD_TOKEN, reread.token)
        assertNotEquals("换号后的重读不得晚取新账号 token", NEW_TOKEN, reread.token)
        assertEquals("u12345", JSONObject(reread.body!!).getString("user"))
        assertEquals(200, reread.expectedStatus)
        assertEquals(1, transport.patchCalls.get())
        assertTrue(repo.baselines.value.isEmpty())
        assertTrue(repo.staleVnIds.value.isEmpty())
        assertTrue(repo.mine.value.isEmpty())
        assertEquals(0L, repo.writeVersion.value)
        assertTrue(repo.session.value is AccountSession.LoggedIn)
    }

    @Test
    fun cancelWhilePatchTransportBlockedStillForcesRereadAndPublishes204() = runBlocking {
        val transport = ScriptedTransport()
        val gate = ScriptedTransport.Gate().also { transport.patchGate = it }
        val rereadGate = ScriptedTransport.Gate().also { transport.rereadGate = it }
        val repo = VndbRepository.create(context, transport, MemoryStore(OLD_TOKEN))
        ready(repo)

        val pending = async(Dispatchers.Default) { repo.patchAndReread("v17", draft) }
        assertTrue("PATCH 应真实进入阻塞传输", gate.entered.await(5, TimeUnit.SECONDS))
        pending.cancel()
        assertTrue("调用方先被取消", pending.isCancelled)
        assertFalse("取消观察时传输尚未完成 204", gate.completed.await(150, TimeUnit.MILLISECONDS))
        gate.release.countDown()
        assertTrue("随后传输才返回 204", gate.completed.await(5, TimeUnit.SECONDS))
        assertTrue("取消后仍应进入强制重读", rereadGate.entered.await(5, TimeUnit.SECONDS))
        assertEquals(
            "强制重读收尾完成前写回仍在途，必须拒绝第二次保存",
            VndbOutcome.Success(WriteResult.Busy),
            repo.patchAndReread("v17", draft),
        )
        assertEquals(1, transport.patchCalls.get())
        rereadGate.release.countDown()
        assertTrue("重读应正常返回", rereadGate.completed.await(5, TimeUnit.SECONDS))
        pending.join()
        assertTrue("取消状态不得被清理误报为正常返回", pending.isCancelled)

        assertEquals(1, transport.patchCalls.get())
        assertEquals("204 后必须执行一次强制重读", 2, transport.baselineCalls.get())
        assertEquals(REFRESHED, repo.baselines.value["v17"])
        val mine = repo.mine.value.single()
        assertEquals(listOf(2, 5, 7), mine.labels.map { it.id })
        assertEquals(90, mine.vote)
        assertEquals(10L, mine.lastmod)
        assertEquals(11L, mine.voted)
        assertEquals(1L, repo.writeVersion.value)
        assertTrue(repo.staleVnIds.value.isEmpty())
        assertFalse(repo.mineStale.value)
        assertTrue(repo.session.value is AccountSession.LoggedIn)
    }

    @Test
    fun cancelWhilePatchTransportBlockedStillMarksStaleWhenRereadFails() = runBlocking {
        assertCancelledPatchRereadFailure(ScriptedTransport.RereadResponse.FAIL)
    }

    @Test
    fun cancelWhilePatchTransportBlockedStillMarksStaleWhenRereadIsEmpty() = runBlocking {
        assertCancelledPatchRereadFailure(ScriptedTransport.RereadResponse.EMPTY)
    }

    private suspend fun CoroutineScope.assertCancelledPatchRereadFailure(
        response: ScriptedTransport.RereadResponse,
    ) {
        val transport = ScriptedTransport()
        val gate = ScriptedTransport.Gate().also { transport.patchGate = it }
        transport.rereadResponse = response
        val repo = VndbRepository.create(context, transport, MemoryStore(OLD_TOKEN))
        ready(repo)

        val pending = async(Dispatchers.Default) { repo.patchAndReread("v17", draft) }
        assertTrue("PATCH 应真实进入阻塞传输", gate.entered.await(5, TimeUnit.SECONDS))
        pending.cancel()
        assertTrue("调用方先被取消", pending.isCancelled)
        assertFalse("取消观察时传输尚未完成 204", gate.completed.await(150, TimeUnit.MILLISECONDS))
        gate.release.countDown()
        assertTrue("随后传输才返回 204", gate.completed.await(5, TimeUnit.SECONDS))
        pending.join()
        assertTrue(pending.isCancelled)

        assertEquals("只发一次 PATCH，不自动重试", 1, transport.patchCalls.get())
        assertEquals("取消后仍必须执行一次强制重读", 2, transport.baselineCalls.get())
        assertTrue("重读未成功必须标 stale", "v17" in repo.staleVnIds.value)
        assertEquals("已确认的旧快照不能被丢弃", OLD_BASELINE, repo.baselines.value["v17"])
        assertEquals(0L, repo.writeVersion.value)
        assertEquals(listOf(1, 7), repo.mine.value.single().labels.map { it.id })
        assertEquals(85, repo.mine.value.single().vote)
        assertEquals(1L, repo.mine.value.single().lastmod)
        assertEquals(2L, repo.mine.value.single().voted)
        assertTrue("取消不得漏掉未核实写回的 Mine 失效", repo.mineStale.value)
        assertTrue(repo.session.value is AccountSession.LoggedIn)
    }

    @Test
    fun emptyRereadAfterPatchIsWrittenUnverifiedAndKeepsSnapshotWithoutRetry() = runBlocking {
        val transport = ScriptedTransport()
        transport.rereadResponse = ScriptedTransport.RereadResponse.EMPTY
        val repo = VndbRepository.create(context, transport, MemoryStore(OLD_TOKEN))
        ready(repo)

        val result = repo.patchAndReread("v17", draft)
        assertEquals(VndbOutcome.Success(WriteResult.WrittenUnverified), result)
        assertEquals(1, transport.patchCalls.get())
        assertEquals(2, transport.baselineCalls.get())
        assertTrue("v17" in repo.staleVnIds.value)
        assertEquals(OLD_BASELINE, repo.baselines.value["v17"])
        assertEquals(0L, repo.writeVersion.value)

        transport.rereadResponse = ScriptedTransport.RereadResponse.REFRESHED
        assertEquals(VndbOutcome.Success(REFRESHED), repo.confirmReread("v17"))
        assertEquals("只重读不得补发 PATCH", 1, transport.patchCalls.get())
        assertEquals(3, transport.baselineCalls.get())
        assertEquals(REFRESHED, repo.baselines.value["v17"])
        assertTrue(repo.staleVnIds.value.isEmpty())
    }

    @Test
    fun generationChangeWhilePatchIsBlockedDiscards204AndReleasesWriteForNewAccount() = runBlocking {
        val transport = ScriptedTransport()
        val gate = ScriptedTransport.Gate().also { transport.patchGate = it }
        val repo = VndbRepository.create(context, transport, MemoryStore(OLD_TOKEN))
        ready(repo)

        val pending = async(Dispatchers.Default) { repo.patchAndReread("v17", draft) }
        assertTrue("旧代际 PATCH 应真实进入阻塞传输", gate.entered.await(5, TimeUnit.SECONDS))
        assertTrue(repo.verifyAndSave(NEW_TOKEN) is VndbOutcome.Success)
        gate.release.countDown()
        assertTrue(gate.completed.await(5, TimeUnit.SECONDS))
        assertEquals("旧代际 204 必须丢弃", VndbOutcome.Stale, pending.await())

        val oldPatch = transport.requests.single { it.method == "PATCH" }
        assertEquals(OLD_TOKEN, oldPatch.token)
        assertEquals(1, transport.patchCalls.get())
        assertEquals("代际变化后不得用新账号重读旧结果", 1, transport.baselineCalls.get())
        assertTrue(repo.baselines.value.isEmpty())
        assertTrue(repo.staleVnIds.value.isEmpty())
        assertTrue(repo.mine.value.isEmpty())
        assertEquals(0L, repo.writeVersion.value)

        assertTrue(repo.loadLabels() is VndbOutcome.Success)
        assertTrue(repo.loadBaseline("v17") is VndbOutcome.Success)
        val noChange = repo.patchAndReread("v17", draft)
        assertEquals(
            "旧写回收尾后必须释放在途标记，新代际可立即写回",
            VndbOutcome.Success(WriteResult.NoChange),
            noChange,
        )
        assertEquals(1, transport.patchCalls.get())
    }

    private companion object {
        const val BASE = "https://api.vndb.test/kana"
        const val OLD_TOKEN = "old-token"
        const val NEW_TOKEN = "new-token"
        val OLD_BASELINE = ListBaseline(
            "v17",
            85,
            listOf(
                ListLabel(1, "Playing"),
                ListLabel(7, "Voted"),
            ),
            1,
            2,
        )
        val REFRESHED = ListBaseline(
            "v17",
            90,
            listOf(
                ListLabel(2, "Finished"),
                ListLabel(5, "Wishlist"),
                ListLabel(7, "Voted"),
            ),
            10,
            11,
        )
        const val LABELS_JSON =
            """{"labels":[{"id":1,"label":"Playing"},{"id":2,"label":"Finished"},{"id":5,"label":"Wishlist"},{"id":7,"label":"Voted"}]}"""
        const val OLD_BASELINE_JSON =
            """{"results":[{"id":"v17","vote":85,"labels":[{"id":1,"label":"Playing"},{"id":7,"label":"Voted"}],"lastmod":1,"voted":2}]}"""
        const val REFRESHED_JSON =
            """{"results":[{"id":"v17","vote":90,"labels":[{"id":2,"label":"Finished"},{"id":5,"label":"Wishlist"},{"id":7,"label":"Voted"}],"lastmod":10,"voted":11}]}"""
        const val PAGE_JSON =
            """{"results":[{"id":"v17","vote":85,"labels":[{"id":1,"label":"Playing"},{"id":7,"label":"Voted"}],"added":1,"lastmod":1,"voted":2,"vn":{"title":"沙耶之歌"}}],"more":false}"""
    }
}
