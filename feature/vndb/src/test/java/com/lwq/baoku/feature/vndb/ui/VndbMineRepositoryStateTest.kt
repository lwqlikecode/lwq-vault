package com.lwq.baoku.feature.vndb.ui

import android.os.Looper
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
import com.lwq.baoku.feature.vndb.api.VndbError
import com.lwq.baoku.feature.vndb.api.VndbRemote
import com.lwq.baoku.feature.vndb.api.userMessage
import com.lwq.baoku.feature.vndb.auth.AccountSession
import com.lwq.baoku.feature.vndb.auth.VndbTokenPersistence
import com.lwq.baoku.feature.vndb.data.VndbOutcome
import com.lwq.baoku.feature.vndb.data.VndbRepository
import com.lwq.baoku.feature.vndb.data.WriteResult
import com.lwq.baoku.feature.vndb.domain.FavoriteDraft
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
class VndbMineRepositoryStateTest {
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

    private class MutableRemote : VndbRemote {
        private val auth = AuthInfo("u12345", "example_user", listOf("listread", "listwrite"))
        val pages = CopyOnWriteArrayList<Int>()
        private val table = LabelTable(
            listOf(
                UserLabel(1, "Playing", false),
                UserLabel(2, "Finished", false),
                UserLabel(5, "Wishlist", false),
                UserLabel(7, "Voted", false),
            ),
        )

        @Volatile
        var baselines: Map<String, ListBaseline?> = emptyMap()

        @Volatile
        var pageHandler: suspend (Int) -> UlistPage = { UlistPage(emptyList(), false) }

        @Volatile
        var patchHandler: suspend (String, UlistPatch) -> Unit = { _, _ -> }

        override suspend fun authInfo(token: String): AuthInfo = auth

        override suspend fun searchVn(query: String): List<VnSummary> = emptyList()

        override suspend fun vnDetail(vnId: String): VnDetail? = null

        override suspend fun ulistPage(user: String, page: Int, token: String?): UlistPage {
            pages += page
            return pageHandler(page)
        }

        override suspend fun baseline(user: String, vnId: String, token: String?): ListBaseline? =
            baselines[vnId]

        override suspend fun labels(): LabelTable = table

        override suspend fun patchUlist(vnId: String, patch: UlistPatch, token: String) {
            patchHandler(vnId, patch)
        }
    }

    private fun entry(
        id: String,
        vote: Int = 70,
        labels: List<ListLabel> = listOf(ListLabel(1, "Playing")),
        voted: Long = 2,
    ) = UlistEntry(
        id = id,
        vote = vote,
        labels = labels,
        added = 1,
        lastmod = 2,
        voted = voted,
        vn = VnSummary(id, id, null, null, null, null, null),
    )

    private fun loggedIn(remote: MutableRemote): VndbRepository {
        val repo = VndbRepository(remote, MemoryStore("good-token"))
        runBlocking { repo.initialize() }
        assertTrue(repo.session.value is AccountSession.LoggedIn)
        assertTrue(runBlocking { repo.loadLabels() } is VndbOutcome.Success)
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

    private fun committed(result: VndbOutcome<WriteResult>): WriteResult.Committed {
        assertTrue("expected Success, got $result", result is VndbOutcome.Success)
        val value = (result as VndbOutcome.Success).value
        assertTrue("expected Committed, got $value", value is WriteResult.Committed)
        return value as WriteResult.Committed
    }

    @Test
    fun existingEntryWriteUpdatesViewModelFromRepositoryWithoutReloading() {
        val remote = MutableRemote()
        val old = ListBaseline("v1", 70, listOf(ListLabel(1, "Playing")), 1, 2)
        val refreshed = ListBaseline(
            "v1",
            90,
            listOf(ListLabel(2, "Finished"), ListLabel(7, "Voted")),
            3,
            4,
        )
        remote.baselines = mapOf("v1" to old)
        remote.pageHandler = { UlistPage(listOf(entry("v1"), entry("v2", vote = 80, labels = emptyList())), false) }
        val repo = loggedIn(remote)
        val vm = VndbMineViewModel(repo)
        vm.refresh()
        awaitUntil("initial confirmed mine entries") {
            !vm.state.loading && vm.state.entries.map { it.id } == listOf("v1", "v2")
        }
        assertEquals(listOf(1), remote.pages)
        assertTrue(runBlocking { repo.loadBaseline("v1") } is VndbOutcome.Success)
        remote.patchHandler = { vnId, _ ->
            if (vnId == "v1") remote.baselines = mapOf("v1" to refreshed)
        }

        committed(runBlocking { repo.patchAndReread("v1", FavoriteDraft(2, emptySet(), "9.0")) })

        assertEquals(1L, repo.writeVersion.value)
        assertFalse(repo.mineStale.value)
        awaitUntil("ViewModel to mirror repository in-place update") {
            val updated = vm.state.entries.firstOrNull { it.id == "v1" }
            updated?.vote == 90 && updated.labels == refreshed.labels && updated.voted == refreshed.voted
        }
        assertEquals(vm.state.entries, repo.mine.value)
        assertEquals("existing entry write must not reload the whole list", listOf(1), remote.pages)
        assertNull(vm.state.error)
    }

    @Test
    fun newEntryWriteMarksMineStaleAndReloadsFromFirstPage() {
        val remote = MutableRemote()
        val existing = entry("v1")
        val added = entry(
            "v3",
            vote = 85,
            labels = listOf(ListLabel(2, "Finished"), ListLabel(7, "Voted")),
            voted = 6,
        )
        val refreshed = ListBaseline(
            "v3",
            85,
            listOf(ListLabel(2, "Finished"), ListLabel(7, "Voted")),
            5,
            6,
        )
        remote.baselines = mapOf("v3" to null)
        remote.pageHandler = { page ->
            if (page != 1) error("unexpected page $page")
            if (remote.baselines["v3"] != null) UlistPage(listOf(added, existing), false)
            else UlistPage(listOf(existing), false)
        }
        val repo = loggedIn(remote)
        val vm = VndbMineViewModel(repo)
        vm.refresh()
        awaitUntil("initial mine before upsert") {
            !vm.state.loading && vm.state.entries.map { it.id } == listOf("v1")
        }
        assertEquals(listOf(1), remote.pages)
        assertTrue(runBlocking { repo.loadBaseline("v3") } is VndbOutcome.Success)
        remote.patchHandler = { vnId, _ ->
            if (vnId == "v3") remote.baselines = mapOf("v3" to refreshed)
        }

        committed(runBlocking { repo.patchAndReread("v3", FavoriteDraft(2, emptySet(), "8.5")) })

        assertEquals(1L, repo.writeVersion.value)
        awaitUntil("ViewModel to reload stale mine from page 1") {
            !vm.state.loading &&
                vm.state.entries.map { it.id } == listOf("v3", "v1") &&
                !repo.mineStale.value
        }
        assertFalse(vm.state.stale)
        assertEquals("initial load plus one page-1 reload", listOf(1, 1), remote.pages)
        assertEquals(85, vm.state.entries.first().vote)
        assertNull(vm.state.error)
    }

    @Test
    fun failedReloadAfterUpsertKeepsLastConfirmedEntriesAndRetryRecovers() {
        val remote = MutableRemote()
        val sentinel = entry("v1")
        val added = entry("v3", vote = 85, labels = listOf(ListLabel(2, "Finished")), voted = 6)
        val refreshed = ListBaseline("v3", 85, listOf(ListLabel(2, "Finished")), 5, 6)
        val failure = VndbError.HttpFailure(503)
        remote.baselines = mapOf("v3" to null)
        remote.pageHandler = { UlistPage(listOf(sentinel), false) }
        val repo = loggedIn(remote)
        val vm = VndbMineViewModel(repo)
        vm.refresh()
        awaitUntil("confirmed sentinel snapshot") {
            !vm.state.loading && vm.state.entries == listOf(sentinel)
        }
        assertTrue(runBlocking { repo.loadBaseline("v3") } is VndbOutcome.Success)
        remote.patchHandler = { vnId, _ ->
            if (vnId == "v3") remote.baselines = mapOf("v3" to refreshed)
        }
        remote.pageHandler = { page ->
            if (page != 1) error("unexpected page $page")
            throw failure
        }

        committed(runBlocking { repo.patchAndReread("v3", FavoriteDraft(2, emptySet(), "8.5")) })

        awaitUntil("failed stale reload to surface with preserved snapshot") {
            !vm.state.loading && vm.state.error == failure.userMessage()
        }
        assertTrue(vm.state.stale)
        assertEquals("last confirmed entries must survive reload failure", listOf(sentinel), vm.state.entries)
        assertTrue(repo.mineStale.value)
        assertEquals(listOf(1, 1), remote.pages)

        remote.pageHandler = { page ->
            if (page != 1) error("unexpected page $page")
            UlistPage(listOf(added, sentinel), false)
        }
        vm.refresh()
        awaitUntil("manual retry to refresh stale list") {
            !vm.state.loading &&
                vm.state.entries.map { it.id } == listOf("v3", "v1") &&
                vm.state.error == null &&
                !repo.mineStale.value
        }
        assertFalse(vm.state.stale)
        assertEquals(listOf(1, 1, 1), remote.pages)
    }

    @Test
    fun confirmedExistingWriteReloadsPartialMineThroughFailedPage() {
        val remote = MutableRemote()
        val existing = entry("v1")
        val old = ListBaseline("v1", 70, existing.labels, 1, 2)
        val refreshed = ListBaseline(
            "v1",
            90,
            listOf(ListLabel(2, "Finished"), ListLabel(7, "Voted")),
            3,
            4,
        )
        val missingPage = entry("v2", vote = 80, labels = emptyList())
        val failure = VndbError.HttpFailure(503)
        remote.baselines = mapOf("v1" to old)
        remote.pageHandler = { page ->
            when (page) {
                1 -> UlistPage(listOf(existing), true)
                2 -> throw failure
                else -> error("unexpected page $page")
            }
        }
        val repo = loggedIn(remote)
        val vm = VndbMineViewModel(repo)
        vm.refresh()
        awaitUntil("partial mine at failed page 2") {
            !vm.state.loading &&
                vm.state.failedPage == 2 &&
                vm.state.entries.map { it.id } == listOf("v1")
        }
        assertEquals(failure.userMessage(), vm.state.error)
        assertTrue(runBlocking { repo.loadBaseline("v1") } is VndbOutcome.Success)
        remote.patchHandler = { vnId, _ ->
            if (vnId == "v1") remote.baselines = mapOf("v1" to refreshed)
        }
        val reloadStarted = CompletableDeferred<Unit>()
        val releaseReload = CompletableDeferred<Unit>()
        remote.pageHandler = { page ->
            when (page) {
                1 -> {
                    reloadStarted.complete(Unit)
                    releaseReload.await()
                    UlistPage(listOf(entry("v1", vote = 90, labels = refreshed.labels, voted = 4)), true)
                }
                2 -> UlistPage(listOf(missingPage), false)
                else -> error("unexpected page $page")
            }
        }

        committed(runBlocking { repo.patchAndReread("v1", FavoriteDraft(2, emptySet(), "9.0")) })

        awaitUntil("automatic reload to start after writeback") { reloadStarted.isCompleted }
        assertTrue(vm.state.loading)
        releaseReload.complete(Unit)
        awaitUntil("automatic reload to settle") { !vm.state.loading }

        assertEquals(
            "the reload must survive the same repository publication and append the missing page",
            listOf("v1", "v2"),
            vm.state.entries.map { it.id },
        )
        assertNull(vm.state.failedPage)
        assertNull(vm.state.error)
        assertFalse(vm.state.stale)
        assertEquals(listOf(1, 2, 1, 2), remote.pages)
        assertEquals(repo.mine.value, vm.state.entries)
        assertEquals(90, vm.state.entries.first().vote)
    }

    @Test
    fun manualRefreshFailureKeepsConfirmedEntriesAndNextRefreshSucceeds() {
        val remote = MutableRemote()
        val sentinel = entry("v1")
        remote.pageHandler = { UlistPage(listOf(sentinel), false) }
        val repo = loggedIn(remote)
        val vm = VndbMineViewModel(repo)
        vm.refresh()
        awaitUntil("initial mine snapshot") {
            !vm.state.loading && vm.state.entries == listOf(sentinel)
        }
        remote.pageHandler = { throw VndbError.HttpFailure(500) }

        vm.refresh()
        awaitUntil("refresh failure with preserved snapshot") {
            !vm.state.loading && vm.state.error == VndbError.HttpFailure(500).userMessage()
        }

        assertEquals(listOf(sentinel), vm.state.entries)
        assertNull(vm.state.failedPage)
        val updated = entry("v1", vote = 90, labels = emptyList(), voted = 8)
        remote.pageHandler = { UlistPage(listOf(updated), false) }
        vm.refresh()
        awaitUntil("refresh recovery") {
            !vm.state.loading && vm.state.entries == listOf(updated) && vm.state.error == null
        }
        assertEquals(listOf(1, 1, 1), remote.pages)
    }

    @Test
    fun oldLoadOutcomeCannotClobberNewerRepositoryWriteSnapshot() {
        val remote = MutableRemote()
        val old = ListBaseline("v1", 70, listOf(ListLabel(1, "Playing")), 1, 2)
        val refreshed = ListBaseline(
            "v1",
            90,
            listOf(ListLabel(2, "Finished"), ListLabel(7, "Voted")),
            3,
            4,
        )
        remote.baselines = mapOf("v1" to old)
        remote.pageHandler = { UlistPage(listOf(entry("v1")), false) }
        val repo = loggedIn(remote)
        val vm = VndbMineViewModel(repo)
        vm.refresh()
        awaitUntil("initial mine") {
            !vm.state.loading && vm.state.entries.map { it.id } == listOf("v1")
        }
        assertTrue(runBlocking { repo.loadBaseline("v1") } is VndbOutcome.Success)
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        var oldPageServed = false
        remote.pageHandler = {
            if (!oldPageServed) {
                oldPageServed = true
                entered.complete(Unit)
                release.await()
                UlistPage(listOf(entry("v1", vote = 70, labels = old.labels, voted = 2), entry("v2")), false)
            } else {
                UlistPage(listOf(entry("v1", vote = 90, labels = refreshed.labels, voted = 4)), false)
            }
        }
        vm.refresh()
        awaitUntil("old mine load to reach transport") { entered.isCompleted }
        remote.patchHandler = { vnId, _ ->
            if (vnId == "v1") remote.baselines = mapOf("v1" to refreshed)
        }

        committed(runBlocking { repo.patchAndReread("v1", FavoriteDraft(2, emptySet(), "9.0")) })
        awaitUntil("repository write reflected before old response") {
            vm.state.entries.firstOrNull { it.id == "v1" }?.vote == 90
        }

        release.complete(Unit)
        awaitUntil("stale old load to settle") { !vm.state.loading }

        assertEquals(listOf("v1"), vm.state.entries.map { it.id })
        assertEquals(90, vm.state.entries.single().vote)
        assertEquals(refreshed.labels, vm.state.entries.single().labels)
        assertNull(vm.state.error)
        assertEquals(repo.mine.value, vm.state.entries)
    }

    @Test
    fun staleReloadExposesLoadingStaleAndErrorWithoutDroppingEntries() {
        val remote = MutableRemote()
        val sentinel = entry("v1")
        val added = entry("v3", vote = 85, labels = listOf(ListLabel(2, "Finished")), voted = 6)
        val refreshed = ListBaseline("v3", 85, listOf(ListLabel(2, "Finished")), 5, 6)
        remote.baselines = mapOf("v3" to null)
        remote.pageHandler = { UlistPage(listOf(sentinel), false) }
        val repo = loggedIn(remote)
        val vm = VndbMineViewModel(repo)
        vm.refresh()
        awaitUntil("initial sentinel list") {
            !vm.state.loading && vm.state.entries == listOf(sentinel)
        }
        assertTrue(runBlocking { repo.loadBaseline("v3") } is VndbOutcome.Success)
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        remote.patchHandler = { vnId, _ ->
            if (vnId == "v3") remote.baselines = mapOf("v3" to refreshed)
        }
        remote.pageHandler = { page ->
            if (page != 1) error("unexpected page $page")
            entered.complete(Unit)
            release.await()
            throw VndbError.HttpFailure(503)
        }

        committed(runBlocking { repo.patchAndReread("v3", FavoriteDraft(2, emptySet(), "8.5")) })

        awaitUntil("stale page-1 reload in flight") { entered.isCompleted }
        assertTrue(vm.state.loading)
        assertTrue(vm.state.stale)
        assertNull(vm.state.error)
        assertEquals(listOf(sentinel), vm.state.entries)
        assertEquals(listOf(1, 1), remote.pages)

        release.complete(Unit)
        awaitUntil("stale reload failure settled") {
            !vm.state.loading && vm.state.error == VndbError.HttpFailure(503).userMessage()
        }
        assertTrue(vm.state.stale)
        assertEquals(listOf(sentinel), vm.state.entries)
        assertEquals(repo.mine.value, vm.state.entries)

        remote.pageHandler = { page ->
            if (page != 1) error("unexpected page $page")
            UlistPage(listOf(added, sentinel), false)
        }
        vm.refresh()
        awaitUntil("retry clears stale and error") {
            !vm.state.loading &&
                !vm.state.stale &&
                vm.state.error == null &&
                vm.state.entries.map { it.id } == listOf("v3", "v1")
        }
    }

    @Test
    fun repeatedSessionCallbackDoesNotReloadAnAlreadyLoadedList() {
        val remote = MutableRemote()
        val sentinel = entry("v1")
        remote.pageHandler = { UlistPage(listOf(sentinel), false) }
        val repo = loggedIn(remote)
        val generation = (repo.session.value as AccountSession.LoggedIn).generation
        val vm = VndbMineViewModel(repo)

        vm.onSessionChanged(generation, canRead = true)
        awaitUntil("initial list via session callback") {
            !vm.state.loading && vm.state.entries == listOf(sentinel)
        }
        vm.onSessionChanged(generation, canRead = true)
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals("re-entering the screen for the same session keeps the loaded snapshot", listOf(1), remote.pages)
        assertEquals(listOf(sentinel), vm.state.entries)
        assertFalse(vm.state.loading)
    }
}
