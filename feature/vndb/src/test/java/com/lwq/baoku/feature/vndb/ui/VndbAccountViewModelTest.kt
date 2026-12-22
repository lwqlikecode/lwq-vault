package com.lwq.baoku.feature.vndb.ui

import android.os.Looper
import com.lwq.baoku.feature.vndb.api.AuthInfo
import com.lwq.baoku.feature.vndb.api.LabelTable
import com.lwq.baoku.feature.vndb.api.ListBaseline
import com.lwq.baoku.feature.vndb.api.UlistPage
import com.lwq.baoku.feature.vndb.api.UlistPatch
import com.lwq.baoku.feature.vndb.api.VnDetail
import com.lwq.baoku.feature.vndb.api.VnSummary
import com.lwq.baoku.feature.vndb.api.VndbError
import com.lwq.baoku.feature.vndb.api.VndbRemote
import com.lwq.baoku.feature.vndb.api.userMessage
import com.lwq.baoku.feature.vndb.auth.AccountSession
import com.lwq.baoku.feature.vndb.auth.VndbTokenPersistence
import com.lwq.baoku.feature.vndb.data.VndbRepository
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@LooperMode(LooperMode.Mode.PAUSED)
class VndbAccountViewModelTest {
    private class ControlledStore(initial: String?) : VndbTokenPersistence {
        private val current = AtomicReference<String?>(initial)
        val clearCalls = AtomicInteger()

        @Volatile
        var clearResult = true

        val value: String?
            get() = current.get()

        override fun read(): String? = current.get()

        override fun write(token: String): Boolean {
            current.set(token)
            return true
        }

        override fun clear(): Boolean {
            clearCalls.incrementAndGet()
            if (!clearResult) return false
            current.set(null)
            return true
        }
    }

    private class ControlledRemote : VndbRemote {
        private val auth = AuthInfo("u12345", "example_user", listOf("listread", "listwrite"))
        val authTokens = CopyOnWriteArrayList<String>()

        @Volatile
        var authHandler: suspend (String) -> AuthInfo = { auth }

        override suspend fun authInfo(token: String): AuthInfo {
            authTokens += token
            return authHandler(token)
        }

        override suspend fun searchVn(query: String): List<VnSummary> = emptyList()

        override suspend fun vnDetail(vnId: String): VnDetail? = null

        override suspend fun ulistPage(user: String, page: Int, token: String?): UlistPage = UlistPage(emptyList(), false)

        override suspend fun baseline(user: String, vnId: String, token: String?): ListBaseline? = null

        override suspend fun labels(): LabelTable = LabelTable(emptyList())

        override suspend fun patchUlist(vnId: String, patch: UlistPatch, token: String) = Unit
    }

    private fun awaitUntil(description: String, condition: () -> Boolean) {
        val deadline = System.nanoTime() + 5_000_000_000L
        while (true) {
            shadowOf(Looper.getMainLooper()).idle()
            if (condition()) return
            if (System.nanoTime() > deadline) {
                throw AssertionError("Timed out waiting for $description")
            }
            Thread.sleep(5)
        }
    }

    @Test
    fun verifyIgnoresBlankDraftAndBusyReentry() {
        val remote = ControlledRemote()
        val store = ControlledStore(null)
        val vm = VndbAccountViewModel(VndbRepository(remote, store))

        vm.verify()
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(remote.authTokens.isEmpty())
        assertFalse(vm.busy)
        assertNull(vm.message)

        vm.onTokenChange("   ")
        vm.verify()
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(remote.authTokens.isEmpty())
        assertFalse(vm.busy)
        assertNull(vm.message)

        val entered = CompletableDeferred<Unit>()
        val gate = CompletableDeferred<Unit>()
        remote.authHandler = {
            entered.complete(Unit)
            gate.await()
            AuthInfo("u12345", "example_user", listOf("listread", "listwrite"))
        }
        vm.onTokenChange("first-token")
        vm.verify()
        awaitUntil("first verification to reach the remote") { entered.isCompleted }
        assertTrue(vm.busy)

        vm.verify()
        vm.verify()
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(listOf("first-token"), remote.authTokens)

        gate.complete(Unit)
        awaitUntil("successful verification to finish") { vm.message == "已保存" && !vm.busy }
        assertEquals(listOf("first-token"), remote.authTokens)
        assertFalse(vm.messageIsError)
    }

    @Test
    fun verifyCapturesDraftBeforeCoroutineStarts() {
        val remote = ControlledRemote()
        val store = ControlledStore(null)
        val vm = VndbAccountViewModel(VndbRepository(remote, store))
        vm.onTokenChange("first-token")

        val failure = AtomicReference<Throwable?>(null)
        val caller = Thread {
            try {
                vm.verify()
            } catch (error: Throwable) {
                failure.set(error)
            }
        }
        caller.start()
        caller.join(5_000)
        assertFalse("verify() itself must not block on the repository", caller.isAlive)
        assertNull(failure.get())
        assertTrue(vm.busy)

        vm.onTokenChange("second-token")
        awaitUntil("queued verification to finish") { vm.message == "已保存" && !vm.busy }

        assertEquals(listOf("first-token"), remote.authTokens)
        assertFalse(vm.messageIsError)
    }

    @Test
    fun verifySuccessReportsSavedClearsDraftAndResetsBusy() {
        val remote = ControlledRemote()
        val store = ControlledStore(null)
        val repo = VndbRepository(remote, store)
        val vm = VndbAccountViewModel(repo)

        vm.onTokenChange("good-token")
        vm.verify()
        awaitUntil("successful verification to finish") { vm.message == "已保存" && !vm.busy }

        assertEquals("已保存", vm.message)
        assertFalse(vm.messageIsError)
        assertFalse(vm.busy)
        assertEquals("", vm.tokenDraft)
        assertEquals(listOf("good-token"), remote.authTokens)
        assertEquals("good-token", store.value)
        assertTrue(repo.hasStoredToken.value)
        assertTrue(repo.session.value is AccountSession.LoggedIn)
    }

    @Test
    fun verifyFailureShowsUserMessageKeepsDraftAndResetsBusy() {
        val remote = ControlledRemote()
        remote.authHandler = { throw VndbError.Unauthorized }
        val store = ControlledStore(null)
        val repo = VndbRepository(remote, store)
        val vm = VndbAccountViewModel(repo)

        vm.onTokenChange("bad-token")
        vm.verify()
        awaitUntil("failed verification to finish") { vm.message != null && !vm.busy }

        assertEquals(VndbError.Unauthorized.userMessage(), vm.message)
        assertTrue(vm.messageIsError)
        assertFalse(vm.busy)
        assertEquals("bad-token", vm.tokenDraft)
        assertEquals(listOf("bad-token"), remote.authTokens)
        assertNull(store.value)
        assertFalse(repo.hasStoredToken.value)
        assertTrue(repo.session.value is AccountSession.LoggedOut)
    }

    @Test
    fun verifyStaleShowsGenerationMessageAndResetsBusy() {
        val remote = ControlledRemote()
        val entered = CompletableDeferred<Unit>()
        val gate = CompletableDeferred<Unit>()
        remote.authHandler = {
            entered.complete(Unit)
            gate.await()
            AuthInfo("u12345", "example_user", listOf("listread", "listwrite"))
        }
        val store = ControlledStore(null)
        val repo = VndbRepository(remote, store)
        val vm = VndbAccountViewModel(repo)

        vm.onTokenChange("stale-token")
        vm.verify()
        awaitUntil("verification to reach the remote") { entered.isCompleted }
        assertTrue(vm.busy)

        assertTrue(runBlocking { repo.clearAccount() })
        gate.complete(Unit)
        awaitUntil("stale verification to finish") { vm.message != null && !vm.busy }

        assertEquals("账号已变化，请重新验证", vm.message)
        assertTrue(vm.messageIsError)
        assertFalse(vm.busy)
        assertEquals("stale-token", vm.tokenDraft)
        assertNull(store.value)
        assertFalse(repo.hasStoredToken.value)
    }

    @Test
    fun clearTokenReportsFailureThenAllowsRetryFromKeptStoredTokenEntry() {
        val remote = ControlledRemote()
        val store = ControlledStore("old-token")
        val repo = VndbRepository(remote, store)
        runBlocking { repo.initialize() }
        assertTrue(repo.session.value is AccountSession.LoggedIn)
        assertTrue(repo.hasStoredToken.value)
        val vm = VndbAccountViewModel(repo)

        store.clearResult = false
        vm.clearToken()
        awaitUntil("clear failure message") {
            vm.message == "本地凭据清除失败，内存会话已退出" && !vm.busy
        }
        assertEquals("本地凭据清除失败，内存会话已退出", vm.message)
        assertTrue(vm.messageIsError)
        assertFalse(vm.busy)
        assertEquals("old-token", store.value)
        assertNull(repo.currentTokenForTest())
        assertTrue(repo.session.value is AccountSession.LoggedOut)
        assertTrue("失败后必须保留 hasStoredToken 重试入口", repo.hasStoredToken.value)
        assertEquals(1, store.clearCalls.get())

        store.clearResult = true
        vm.clearToken()
        awaitUntil("clear success message") { vm.message == "已清除 token" && !vm.busy }
        assertEquals("已清除 token", vm.message)
        assertFalse(vm.messageIsError)
        assertFalse(vm.busy)
        assertNull(store.value)
        assertNull(repo.currentTokenForTest())
        assertFalse(repo.hasStoredToken.value)
        assertTrue(repo.session.value is AccountSession.LoggedOut)
        assertEquals(2, store.clearCalls.get())
    }
}
