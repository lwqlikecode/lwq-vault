package com.lwq.baoku.feature.vndb.ui

import android.os.Looper
import com.lwq.baoku.feature.vndb.api.AuthInfo
import com.lwq.baoku.feature.vndb.api.LabelTable
import com.lwq.baoku.feature.vndb.api.ListBaseline
import com.lwq.baoku.feature.vndb.api.NetworkFailureKind
import com.lwq.baoku.feature.vndb.api.UlistEntry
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
class VndbMineViewModelTest {
    private class MemoryStore(initial: String?) : VndbTokenPersistence {
        private var token: String? = initial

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

    private class FakeRemote : VndbRemote {
        private val auth = AuthInfo("u12345", "example_user", listOf("listread", "listwrite"))
        val pages = CopyOnWriteArrayList<Int>()

        @Volatile
        var pageHandler: suspend (Int) -> UlistPage = { UlistPage(emptyList(), false) }

        override suspend fun authInfo(token: String): AuthInfo = auth

        override suspend fun searchVn(query: String): List<VnSummary> = emptyList()

        override suspend fun vnDetail(vnId: String): VnDetail? = null

        override suspend fun ulistPage(user: String, page: Int, token: String?): UlistPage {
            pages += page
            return pageHandler(page)
        }

        override suspend fun baseline(user: String, vnId: String, token: String?): ListBaseline? = null

        override suspend fun labels(): LabelTable = LabelTable(emptyList())

        override suspend fun patchUlist(vnId: String, patch: UlistPatch, token: String) = Unit
    }

    private fun entry(id: String) = UlistEntry(
        id = id,
        vote = null,
        labels = emptyList(),
        added = null,
        lastmod = null,
        voted = null,
        vn = VnSummary(id, id, null, null, null, null, null),
    )

    private fun loggedIn(remote: FakeRemote): VndbRepository {
        val repo = VndbRepository(remote, MemoryStore("good-token"))
        runBlocking { repo.initialize() }
        assertTrue(repo.session.value is AccountSession.LoggedIn)
        return repo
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

    private fun loadPartialState(vm: VndbMineViewModel, remote: FakeRemote) {
        remote.pageHandler = { page ->
            if (page == 1) UlistPage(listOf(entry("v1")), true)
            else throw VndbError.NetworkFailure(NetworkFailureKind.Timeout)
        }
        vm.refresh()
        awaitUntil("partial mine state") {
            !vm.state.loading && vm.state.failedPage == 2 && vm.state.entries.map { it.id } == listOf("v1")
        }
        assertEquals(VndbError.NetworkFailure(NetworkFailureKind.Timeout).userMessage(), vm.state.error)
    }

    @Test
    fun refreshPublishesCompleteEntries() {
        val remote = FakeRemote()
        remote.pageHandler = { page ->
            if (page == 1) UlistPage(listOf(entry("v1"), entry("v2")), false) else error("unexpected page $page")
        }
        val vm = VndbMineViewModel(loggedIn(remote))

        vm.refresh()
        awaitUntil("complete mine state") {
            !vm.state.loading && vm.state.entries.map { it.id } == listOf("v1", "v2")
        }
        assertNull(vm.state.error)
        assertNull(vm.state.failedPage)
        assertEquals(listOf(1), remote.pages)
    }

    @Test
    fun refreshFailureLandsErrorAndNextRefreshCanSucceed() {
        val remote = FakeRemote()
        remote.pageHandler = { throw VndbError.HttpFailure(500) }
        val vm = VndbMineViewModel(loggedIn(remote))

        vm.refresh()
        awaitUntil("failed mine state") { !vm.state.loading && vm.state.error != null }
        assertEquals(VndbError.HttpFailure(500).userMessage(), vm.state.error)
        assertTrue(vm.state.entries.isEmpty())
        assertNull(vm.state.failedPage)

        remote.pageHandler = { page ->
            if (page == 1) UlistPage(listOf(entry("v1")), false) else error("unexpected page $page")
        }
        vm.refresh()
        awaitUntil("refreshed mine state") {
            !vm.state.loading && vm.state.entries.map { it.id } == listOf("v1")
        }
        assertNull(vm.state.error)
        assertNull(vm.state.failedPage)
        assertEquals(listOf(1, 1), remote.pages)
    }

    @Test
    fun partialKeepsEntriesAndRetryOnlyLoadsFailedPage() {
        val remote = FakeRemote()
        val repo = loggedIn(remote)
        val vm = VndbMineViewModel(repo)

        loadPartialState(vm, remote)
        assertEquals(listOf(1, 2), remote.pages)
        remote.pageHandler = { page ->
            if (page == 2) UlistPage(listOf(entry("v2")), false) else error("page 1 must not be requested")
        }

        vm.retryFailedPage()
        awaitUntil("retry completion") {
            !vm.state.loading && vm.state.entries.map { it.id } == listOf("v1", "v2")
        }
        assertNull(vm.state.error)
        assertNull(vm.state.failedPage)
        assertEquals(listOf(1, 2, 2), remote.pages)
        assertEquals(listOf("v1", "v2"), repo.mine.value.map { it.id })
    }

    @Test
    fun failedRetryKeepsRetryEntryAndNextRetryCompletes() {
        val remote = FakeRemote()
        val vm = VndbMineViewModel(loggedIn(remote))
        loadPartialState(vm, remote)
        var pageTwoAttempts = 0
        remote.pageHandler = { page ->
            if (page != 2) error("page 1 must not be requested")
            pageTwoAttempts += 1
            if (pageTwoAttempts == 1) throw VndbError.HttpFailure(503)
            UlistPage(listOf(entry("v2")), false)
        }

        vm.retryFailedPage()
        awaitUntil("failed retry to land as partial") {
            !vm.state.loading && vm.state.error == VndbError.HttpFailure(503).userMessage()
        }
        assertEquals(listOf("v1"), vm.state.entries.map { it.id })
        assertEquals(2, vm.state.failedPage)
        assertFalse(vm.state.loading)

        vm.retryFailedPage()
        awaitUntil("second retry completion") {
            !vm.state.loading && vm.state.entries.map { it.id } == listOf("v1", "v2")
        }
        assertNull(vm.state.error)
        assertNull(vm.state.failedPage)
        assertEquals(listOf(1, 2, 2, 2), remote.pages)
    }

    @Test
    fun retryWhileLoadingIsIgnoredAndFirstRetryStillLands() {
        val remote = FakeRemote()
        val vm = VndbMineViewModel(loggedIn(remote))
        loadPartialState(vm, remote)
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        remote.pageHandler = { page ->
            if (page != 2) error("page 1 must not be requested")
            entered.complete(Unit)
            release.await()
            UlistPage(listOf(entry("v2")), false)
        }

        vm.retryFailedPage()
        awaitUntil("first retry to reach page 2") { entered.isCompleted }
        assertTrue(vm.state.loading)
        assertEquals(listOf("v1"), vm.state.entries.map { it.id })
        assertEquals(2, vm.state.failedPage)

        vm.retryFailedPage()
        shadowOf(Looper.getMainLooper()).idle()
        assertNull("reentry must not publish the repository InvalidInput failure", vm.state.error)
        assertTrue("first retry must still be loading", vm.state.loading)
        assertEquals(listOf(1, 2, 2), remote.pages)

        release.complete(Unit)
        awaitUntil("first retry to publish v1 and v2") {
            !vm.state.loading && vm.state.entries.map { it.id } == listOf("v1", "v2")
        }
        assertNull(vm.state.error)
        assertNull(vm.state.failedPage)
        assertEquals(listOf(1, 2, 2), remote.pages)
    }
}
