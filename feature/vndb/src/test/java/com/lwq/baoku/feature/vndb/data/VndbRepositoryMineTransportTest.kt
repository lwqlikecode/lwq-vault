package com.lwq.baoku.feature.vndb.data

import android.content.Context
import com.lwq.baoku.feature.vndb.api.NetworkFailureKind
import com.lwq.baoku.feature.vndb.api.UlistEntry
import com.lwq.baoku.feature.vndb.api.VndbError
import com.lwq.baoku.feature.vndb.api.VndbTransport
import com.lwq.baoku.feature.vndb.auth.AccountSession
import com.lwq.baoku.feature.vndb.auth.VndbTokenPersistence
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** 通过生产 create 装配与真实 VndbApiClient 验证 mine 页传输的跨 attempt 串行。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class VndbRepositoryMineTransportTest {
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
    )

    private class ScriptedTransport : VndbTransport(BASE) {
        class Gate {
            val entered = CountDownLatch(1)
            val release = CountDownLatch(1)
            val completed = CountDownLatch(1)
        }

        val requests = CopyOnWriteArrayList<RecordedRequest>()
        val pageCalls = AtomicInteger()
        val baselineCalls = AtomicInteger()
        val inFlight = AtomicInteger()
        val maxInFlight = AtomicInteger()
        val secondPageEntered = CountDownLatch(1)
        val gates = ConcurrentHashMap<Int, Gate>()
        val failCalls: MutableSet<Int> = ConcurrentHashMap.newKeySet()
        val moreCalls: MutableSet<Int> = ConcurrentHashMap.newKeySet()

        override fun execute(
            method: String,
            path: String,
            body: String?,
            token: String?,
            expectedStatus: Int,
        ): String {
            requests += RecordedRequest(method, path, body, token)
            return when {
                method == "GET" && path == "/authinfo" -> {
                    require(expectedStatus == 200)
                    when (token) {
                        OLD_TOKEN -> """{"id":"u12345","username":"old_user","permissions":["listread","listwrite"]}"""
                        NEW_TOKEN -> """{"id":"u54321","username":"new_user","permissions":["listread","listwrite"]}"""
                        else -> error("unexpected auth token")
                    }
                }
                method == "POST" && path == "/ulist" -> {
                    require(expectedStatus == 200)
                    if (JSONObject(body!!).has("filters")) {
                        val call = baselineCalls.incrementAndGet()
                        return if (call == 1) """{"results":[]}""" else REFRESHED_BASELINE_JSON
                    }
                    val call = pageCalls.incrementAndGet()
                    val active = inFlight.incrementAndGet()
                    maxInFlight.accumulateAndGet(active) { current, candidate -> maxOf(current, candidate) }
                    if (call >= 2) secondPageEntered.countDown()
                    try {
                        gates[call]?.let { gate ->
                            gate.entered.countDown()
                            check(gate.release.await(5, TimeUnit.SECONDS)) { "test page gate timed out" }
                            gate.completed.countDown()
                        }
                        if (call in failCalls) throw VndbError.NetworkFailure(NetworkFailureKind.Timeout)
                        val page = if (call == 1) OLD_PAGE_JSON else NEW_PAGE_JSON
                        if (call in moreCalls) page.replace("\"more\":false", "\"more\":true") else page
                    } finally {
                        inFlight.decrementAndGet()
                    }
                }
                else -> error("unexpected request: $method $path")
            }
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

    private suspend fun ready(transport: ScriptedTransport): VndbRepository {
        val repo = VndbRepository.create(context, transport, MemoryStore(OLD_TOKEN))
        repo.initialize()
        assertTrue(repo.session.value is AccountSession.LoggedIn)
        return repo
    }

    @Test
    fun newLoadMineWaitsForBlockedOldPageTransportAndOldResultIsStale() = runBlocking {
        val transport = ScriptedTransport()
        val gate = ScriptedTransport.Gate().also { transport.gates[1] = it }
        val repo = ready(transport)

        val old = async(Dispatchers.Default) { repo.loadMine() }
        try {
            assertTrue("旧页请求应真实进入阻塞传输", gate.entered.await(5, TimeUnit.SECONDS))
            assertEquals(1, transport.inFlight.get())

            val next = async(Dispatchers.Default) { repo.loadMine() }
            assertFalse(
                "旧页 transport 仍阻塞时，新 attempt 不得进入第二个页请求",
                transport.secondPageEntered.await(300, TimeUnit.MILLISECONDS),
            )
            assertEquals(1, transport.pageCalls.get())
            assertEquals(1, transport.inFlight.get())
            assertEquals(1, transport.maxInFlight.get())

            gate.release.countDown()
            assertTrue(gate.completed.await(5, TimeUnit.SECONDS))
            assertEquals(VndbOutcome.Stale, withTimeout(5_000) { old.await() })
            val result = withTimeout(5_000) { next.await() } as VndbOutcome.Success
            assertEquals(listOf("v202"), (result.value as MineLoad.Complete).entries.map { it.id })

            assertEquals("只有旧页和新 attempt 的页请求真正进入 transport", 2, transport.pageCalls.get())
            assertEquals(1, transport.maxInFlight.get())
            assertEquals(listOf("v202"), repo.mine.value.map { it.id })
            val pages = transport.requests.filter { it.method == "POST" && it.path == "/ulist" }
            assertEquals(2, pages.size)
            assertTrue(pages.all { it.token == OLD_TOKEN })
            assertTrue(pages.all { JSONObject(it.body!!).getString("user") == "u12345" })
        } finally {
            gate.release.countDown()
        }
    }

    @Test
    fun cancelledBlockedMineCallKeepsLockUntilTransportActuallyFinishes() = runBlocking {
        val transport = ScriptedTransport()
        val gate = ScriptedTransport.Gate().also { transport.gates[1] = it }
        val repo = ready(transport)

        val old = async(Dispatchers.Default) { repo.loadMine() }
        try {
            assertTrue("旧页请求应真实进入阻塞传输", gate.entered.await(5, TimeUnit.SECONDS))
            old.cancel()
            assertTrue(old.isCancelled)

            val next = async(Dispatchers.Default) { repo.loadMine() }
            assertFalse(
                "取消旧协程不得让新页请求越过仍在阻塞的旧 transport",
                transport.secondPageEntered.await(300, TimeUnit.MILLISECONDS),
            )
            assertEquals(1, transport.pageCalls.get())
            assertEquals(1, transport.inFlight.get())
            assertEquals(1, transport.maxInFlight.get())

            gate.release.countDown()
            assertTrue(gate.completed.await(5, TimeUnit.SECONDS))
            val result = withTimeout(5_000) { next.await() } as VndbOutcome.Success
            assertEquals(listOf("v202"), (result.value as MineLoad.Complete).entries.map { it.id })
            old.join()
            assertTrue(old.isCancelled)

            assertEquals(2, transport.pageCalls.get())
            assertEquals(1, transport.maxInFlight.get())
            assertEquals(listOf("v202"), repo.mine.value.map { it.id })
        } finally {
            gate.release.countDown()
        }
    }

    @Test
    fun staleAttemptWaitingForMineTransportLockDoesNotSendAnotherPage() = runBlocking {
        val transport = ScriptedTransport()
        val gate = ScriptedTransport.Gate().also { transport.gates[1] = it }
        val repo = ready(transport)

        val first = async(Dispatchers.Default) { repo.loadMine() }
        try {
            assertTrue("旧页请求应真实进入阻塞传输", gate.entered.await(5, TimeUnit.SECONDS))
            // UNDISPATCHED 保证 second 已在互斥锁上挂起，third 随后才作废 second 的 attempt。
            val second = async(Dispatchers.Default, start = CoroutineStart.UNDISPATCHED) { repo.loadMine() }
            val third = async(Dispatchers.Default, start = CoroutineStart.UNDISPATCHED) { repo.loadMine() }

            gate.release.countDown()
            assertTrue(gate.completed.await(5, TimeUnit.SECONDS))
            assertEquals(VndbOutcome.Stale, withTimeout(5_000) { first.await() })
            assertEquals(
                "等待锁期间失效的 attempt 获得锁后不得补发页请求",
                VndbOutcome.Stale,
                withTimeout(5_000) { second.await() },
            )
            val result = withTimeout(5_000) { third.await() } as VndbOutcome.Success
            assertEquals(listOf("v202"), (result.value as MineLoad.Complete).entries.map { it.id })

            assertEquals("只有 first 与 third 真正进入 transport", 2, transport.pageCalls.get())
            assertEquals(1, transport.maxInFlight.get())
            assertEquals(listOf("v202"), repo.mine.value.map { it.id })
        } finally {
            gate.release.countDown()
        }
    }

    @Test
    fun blockedMinePageKeepsCapturedTokenWhenAccountSwitchesBeforeIoDispatch() = runBlocking {
        val transport = ScriptedTransport()
        val dispatcher = HoldableDispatcher()
        val repo = VndbRepository.create(context, transport, MemoryStore(OLD_TOKEN), dispatcher)
        repo.initialize()
        assertTrue(repo.session.value is AccountSession.LoggedIn)

        dispatcher.holdAfterDispatchCount(1)
        val pending = async(Dispatchers.Default) { repo.loadMine() }
        assertTrue("页请求应已到达 IO 派发点", dispatcher.heldSignal.await(5, TimeUnit.SECONDS))
        assertEquals("派发被扣住时 transport 尚未收到页请求", 0, transport.pageCalls.get())

        assertTrue(repo.verifyAndSave(NEW_TOKEN) is VndbOutcome.Success)
        assertEquals(NEW_TOKEN, repo.currentTokenForTest())

        dispatcher.releaseHeld()
        assertEquals(VndbOutcome.Stale, withTimeout(5_000) { pending.await() })

        val page = transport.requests.single { it.method == "POST" && it.path == "/ulist" }
        assertEquals("旧页请求必须使用捕获时的 token", OLD_TOKEN, page.token)
        assertNotEquals("旧 user 不得搭配新账号 token", NEW_TOKEN, page.token)
        assertEquals("u12345", JSONObject(page.body!!).getString("user"))
        assertEquals(1, transport.pageCalls.get())
    }

    @Test
    fun cancelledBlockedMineFailureDoesNotPublishPartialOrContinuation() = runBlocking {
        val transport = ScriptedTransport()
        transport.moreCalls += 1
        val gate = ScriptedTransport.Gate().also { transport.gates[2] = it }
        transport.failCalls += 2
        val repo = ready(transport)

        val pending = async(Dispatchers.Default) { repo.loadMine() }
        try {
            assertTrue("第二页请求应真实进入阻塞传输", gate.entered.await(5, TimeUnit.SECONDS))
            pending.cancel()
            gate.release.countDown()
            assertTrue(gate.completed.await(5, TimeUnit.SECONDS))
            pending.join()
            assertTrue(pending.isCancelled)

            assertEquals("取消后失败的旧页不得发布 Partial", emptyList<UlistEntry>(), repo.mine.value)
            assertFalse(repo.mineStale.value)
            assertEquals(
                "取消后不得留下可续读的旧 continuation",
                VndbOutcome.Failure(VndbError.InvalidInput),
                repo.retryMine(emptyList(), 2),
            )
            assertEquals(2, transport.pageCalls.get())
        } finally {
            gate.release.countDown()
        }
    }

    @Test
    fun cancelledSoleLoadMineSuccessDoesNotOverwriteSentinelSnapshotOrClearMineStale() = runBlocking {
        val transport = ScriptedTransport()
        val repo = ready(transport)

        // 预置非空哨兵快照，并通过 confirmReread 把 mine 标为 stale。
        assertTrue(repo.loadMine() is VndbOutcome.Success)
        assertEquals(listOf("v101"), repo.mine.value.map { it.id })
        assertTrue(repo.loadBaseline("v17") is VndbOutcome.Success)
        assertTrue(repo.baselines.value.containsKey("v17"))
        assertNull(repo.baselines.value["v17"])
        val reread = repo.confirmReread("v17")
        assertTrue(reread is VndbOutcome.Success && reread.value != null)
        assertEquals(listOf("v101"), repo.mine.value.map { it.id })
        assertTrue("预置条件：mineStale 必须为 true", repo.mineStale.value)

        val gate = ScriptedTransport.Gate().also { transport.gates[2] = it }
        val pending = async(Dispatchers.Default) { repo.loadMine() }
        try {
            assertTrue("唯一在途 loadMine 的成功页应进入阻塞传输", gate.entered.await(5, TimeUnit.SECONDS))
            assertEquals(1, transport.inFlight.get())
            assertEquals(2, transport.pageCalls.get())
            pending.cancel()
            assertTrue(pending.isCancelled)

            gate.release.countDown()
            assertTrue(gate.completed.await(5, TimeUnit.SECONDS))
            pending.join()
            assertTrue("旧 Deferred 必须确已取消", pending.isCancelled)
            assertTrue(runCatching { pending.await() }.exceptionOrNull() is CancellationException)

            assertEquals("取消的成功结果不得覆盖哨兵 mine", listOf("v101"), repo.mine.value.map { it.id })
            assertEquals(85, repo.mine.value.single().vote)
            assertTrue("取消的成功结果不得清掉 mineStale", repo.mineStale.value)
            assertEquals(2, transport.pageCalls.get())
            assertEquals(1, transport.maxInFlight.get())
        } finally {
            gate.release.countDown()
        }
    }

    private companion object {
        const val BASE = "https://api.vndb.test/kana"
        const val OLD_TOKEN = "old-token"
        const val NEW_TOKEN = "new-token"
        const val OLD_PAGE_JSON =
            """{"results":[{"id":"v101","vote":85,"labels":[{"id":1,"label":"Playing"}],"added":1,"lastmod":1,"voted":2,"vn":{"title":"旧页"}}],"more":false}"""
        const val NEW_PAGE_JSON =
            """{"results":[{"id":"v202","vote":90,"labels":[{"id":2,"label":"Finished"}],"added":1,"lastmod":3,"voted":4,"vn":{"title":"新页"}}],"more":false}"""
        const val REFRESHED_BASELINE_JSON =
            """{"results":[{"id":"v17","vote":90,"labels":[{"id":2,"label":"Finished"}],"lastmod":3,"voted":4}]}"""
    }
}
